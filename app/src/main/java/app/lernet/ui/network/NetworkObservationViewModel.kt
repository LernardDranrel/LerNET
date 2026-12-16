package app.lernet.ui.network

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.LocalAsn
import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.NetworkOrigin
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.IpCheckPath
import app.lernet.ui.controls.ipCheckPath
import app.lernet.ui.isPickedDocument
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class NetworkObservationUiState(
    val snapshot: NetworkSnapshot? = null,
    val previous: NetworkSnapshot? = null,
    val anchor: NetworkSnapshot? = null,
    val collecting: Boolean = false,
    val checkingIp: Boolean = false,
    val externalIp: String? = null,
    val externalIpAt: Long? = null,
    val ipSource: IpCheckPath? = null,
    val countryCode: String? = null,
    val origin: NetworkOrigin? = null,
    val ipError: String? = null,
    val notice: String? = null,
    val preparingReport: Boolean = false,
    val reportReadyAt: Long? = null,
    val writingReport: Boolean = false,
) {
    val baseline: NetworkSnapshot? get() = anchor ?: previous
}

class NetworkObservationViewModel @JvmOverloads constructor(
    application: Application,
    private val collectSnapshot: () -> NetworkSnapshot = {
        AndroidNetworkCollector(SystemRadioReader(application), ConnectivityNetworkReader(application)).collect()
    },
    private val openIpConnection: () -> HttpURLConnection = { URL(IP_URL).openConnection() as HttpURLConnection },
    private val routedClient: OkHttpClient? = null,
) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(NetworkObservationUiState())
    val state = mutable.asStateFlow()
    private var refreshJob: Job? = null
    private val ipLock = Any()

    /** Cancels the running IP request: disconnect or OkHttp cancel. */
    private var ipCancel: (() -> Unit)? = null
    private var exportJob: Job? = null
    private var ipJob: Job? = null

    @Volatile private var ipGeneration = 0L
    val reports = ReportFileReader(viewModelScope)
    private val geoIp = LocalGeoIp { application.assets.open("hop-geoip.idx") }
    private val networkIndex = LocalAsn { application.assets.open(LocalAsn.FILE_NAME) }

    private var ipPath: AppTraffic.Binding? = null

    init {
        viewModelScope.launch {
            AppTraffic.bindings.collect {
                if (ipPath?.current == false) invalidateIpCheck(AppTraffic.PATH_CHANGED)
            }
        }
        refresh()
    }

    fun toggleBaseline() {
        val state = mutable.value
        if (!state.collecting) mutable.value = state.copy(anchor = if (state.anchor == null) state.snapshot else null)
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        invalidateIpCheck()
        mutable.value = mutable.value.copy(collecting = true, notice = null)
        refreshJob = viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { collectSnapshot() }
                mutable.value = mutable.value.copy(
                    snapshot = snapshot, previous = mutable.value.snapshot,
                    externalIp = null, externalIpAt = null, countryCode = null, origin = null, ipError = null
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val next = if (mutable.value.snapshot == null) "Попробуйте ещё раз." else "Оставили предыдущий снимок. Попробуйте ещё раз."
                mutable.value = mutable.value.copy(
                    notice = UserText.withReason("Снимок не обновлён", error).trimEnd('.') + ". " + next
                )
            } finally {
                mutable.value = mutable.value.copy(collecting = false)
            }
        }
    }

    /** Freeze the path on the user action, before handing work to the IO dispatcher. */
    fun checkExternalIp() = checkExternalIp(AppTraffic.bind())

    fun checkExternalIp(binding: AppTraffic.Binding) {
        if (mutable.value.checkingIp || mutable.value.collecting) return
        if (!binding.current) return invalidateIpCheck(AppTraffic.PATH_CHANGED)
        if (binding.route == AppTraffic.Route.Closed) return invalidateIpCheck(AppTraffic.CLOSED_MESSAGE)
        val generation = ++ipGeneration
        ipPath = binding
        mutable.value = mutable.value.copy(
            checkingIp = true, ipError = null, externalIp = null, externalIpAt = null,
            ipSource = binding.route.ipCheckPath(), countryCode = null, origin = null
        )
        ipJob = viewModelScope.launch {
            try {
                val ip = withContext(Dispatchers.IO) {
                    // Use a separate pool for the current system tunnel and the authenticated listener.
                    binding.requireCurrent()
                    if (binding.route != AppTraffic.Route.Direct) return@withContext readRoutedIp(generation, binding)
                    val connection = openIpConnection()
                    val cancel = { connection.disconnect() }
                    try {
                        currentCoroutineContext().ensureActive()
                        synchronized(ipLock) {
                            if (generation != ipGeneration) throw CancellationException("Снимок обновлён")
                            ipCancel = cancel
                        }
                        connection.connectTimeout = 30_000
                        connection.readTimeout = 30_000
                        connection.instanceFollowRedirects = false
                        connection.useCaches = false
                        connection.setRequestProperty("Cache-Control", "no-cache")
                        binding.requireCurrent()
                        require(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                        connection.inputStream.use(::readExternalIp)
                    } finally {
                        connection.disconnect()
                        synchronized(ipLock) { if (ipCancel === cancel) ipCancel = null }
                    }
                }
                binding.requireCurrent()
                val (country, network) = withContext(Dispatchers.IO) {
                    val origin = try {
                        networkIndex.find(ip)
                    } catch (_: IOException) {
                        null
                    }
                    runCatching { geoIp.country(ip) }.getOrNull() to origin
                }
                binding.requireCurrent()
                if (generation == ipGeneration) {
                    mutable.value = mutable.value.copy(
                        externalIp = ip,
                        externalIpAt = System.currentTimeMillis(),
                        countryCode = country, origin = network
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == ipGeneration) {
                    ipPath = null
                    mutable.value = mutable.value.copy(
                        ipError = if (!binding.current) {
                            AppTraffic.PATH_CHANGED
                        } else {
                            UserText.withReason("Адрес не получен", error)
                        }
                    )
                }
            } finally {
                if (generation == ipGeneration) mutable.value = mutable.value.copy(checkingIp = false)
            }
        }
    }

    fun openReport(uri: Uri) {
        reports.open {
            if (!uri.isPickedDocument()) {
                null
            } else {
                getApplication<Application>().contentResolver.openInputStream(uri)
            }
        }
    }

    private var preparedReport: NetworkReportFile.Prepared? = null

    /** Freeze both captures and validate the whole file before presenting Android's document picker. */
    fun prepareExport(contents: ReportContents, reviewed: NetworkObservationUiState = mutable.value) {
        val state = mutable.value
        if (state.preparingReport || state.writingReport || preparedReport != null) return
        if (state.collecting || state.snapshot !== reviewed.snapshot || state.baseline !== reviewed.baseline) {
            mutable.value = state.copy(notice = "Снимок или сравнение изменились. Проверьте состав отчёта ещё раз.")
            return
        }
        val current = state.snapshot ?: return
        val baseline = state.baseline?.takeIf { contents.comparison && it !== current }
        mutable.value = state.copy(preparingReport = true, notice = null)
        exportJob = viewModelScope.launch {
            try {
                preparedReport = withContext(Dispatchers.IO) {
                    val report = contents.select(
                        current.copy(
                            baseline = baseline, changes = observationChanges(baseline, current)
                        )
                    )
                    NetworkReportFile.prepare(report)
                }
                mutable.value = mutable.value.copy(reportReadyAt = current.finishedAt, preparingReport = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val text = if (failure is NetworkReportFile.Invalid) {
                    failure.problem.exportHint
                } else {
                    "Не удалось подготовить отчёт. Обновите снимок и повторите."
                }
                mutable.value = mutable.value.copy(preparingReport = false, notice = text)
            }
        }
    }

    /** The ViewModel outlives a rotation. Only one picker may claim its result. */
    fun claimReport(): Long? {
        val time = mutable.value.reportReadyAt ?: return null
        mutable.value = mutable.value.copy(reportReadyAt = null)
        return time
    }

    fun cancelExport(failed: Boolean = false) {
        if (mutable.value.writingReport) return
        exportJob?.cancel()
        preparedReport = null
        mutable.value = mutable.value.copy(
            reportReadyAt = null, preparingReport = false,
            notice = if (failed) "Не удалось открыть окно сохранения. Выберите состав отчёта ещё раз." else null
        )
    }

    fun export(uri: Uri) {
        if (mutable.value.writingReport) return
        val report = preparedReport
        if (report == null || mutable.value.reportReadyAt != null || !uri.isPickedDocument()) {
            cancelExport()
            mutable.value = mutable.value.copy(notice = "Отчёт не записан. Выберите состав и файл ещё раз.")
            return
        }
        preparedReport = null
        mutable.value = mutable.value.copy(writingReport = true, notice = null)
        exportJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                        ?: error("Document unavailable")
                    output.buffered().use(report::writeTo)
                }
                mutable.value = mutable.value.copy(notice = "Снимок сохранён в выбранный файл")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.value = mutable.value.copy(notice = UserText.withReason("Не удалось сохранить", failure))
            } finally {
                mutable.value = mutable.value.copy(writingReport = false)
            }
        }
    }

    private fun invalidateIpCheck(message: String? = null) {
        ipPath = null
        val connection = synchronized(ipLock) {
            ipGeneration++
            ipCancel.also { ipCancel = null }
        }
        ipJob?.cancel()
        connection?.invoke()
        mutable.value = mutable.value.copy(
            checkingIp = false, externalIp = null, externalIpAt = null, countryCode = null, origin = null,
            ipSource = null, ipError = message
        )
    }

    override fun onCleared() {
        preparedReport = null
        reports.close()
        invalidateIpCheck()
        super.onCleared()
    }

    private suspend fun readRoutedIp(generation: Long, binding: AppTraffic.Binding): String {
        val request = Request.Builder().url(IP_URL).header("Cache-Control", "no-cache").build()
        val call = binding.client(routedClient ?: ipClient).newCall(request)
        val cancel = { call.cancel() }
        try {
            currentCoroutineContext().ensureActive()
            synchronized(ipLock) {
                if (generation != ipGeneration) throw CancellationException("Снимок обновлён")
                ipCancel = cancel
            }
            binding.requireCurrent()
            return call.execute().use { response ->
                require(response.code == 200) { "HTTP ${response.code}" }
                val body = response.body ?: error("Пустой ответ")
                body.byteStream().use(::readExternalIp)
            }
        } finally {
            call.cancel()
            synchronized(ipLock) { if (ipCancel === cancel) ipCancel = null }
        }
    }

    private companion object {
        const val IP_URL = "https://api.ipify.org"
        val ipClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build()
        }
    }
}

/** Bounded response parsing; never resolves a host name or uses Android APIs. */
internal fun readExternalIp(stream: InputStream): String {
    val bytes = ByteArray(48)
    var size = 0
    while (true) {
        val next = stream.read()
        if (next < 0) break
        require(size < bytes.size) { "Слишком длинный ответ сервиса" }
        bytes[size++] = next.toByte()
    }
    val text = String(bytes, 0, size, Charsets.UTF_8).trim()
    val valid = NetworkRouteSelection.isNumericAddress(text)
    require(valid) { "Сервис не вернул IP-адрес" }
    return text
}

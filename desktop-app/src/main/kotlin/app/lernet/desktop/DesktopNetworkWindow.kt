package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.cache
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Window
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.net.LocalProxyHttp
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.ObservationConnectionSlot
import app.lernet.desktop.observation.ObservationSnapshotHistory
import app.lernet.desktop.observation.ObservationTracePhase
import app.lernet.desktop.observation.WindowsNetworkObservation
import app.lernet.desktop.observation.WindowsObservationEvents
import app.lernet.desktop.observation.WindowsObservationTrace
import app.lernet.desktop.observation.withClientContext
import app.lernet.desktop.observation.writeObservationReport
import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.text.UserText
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.ReportFileWindow
import app.lernet.ui.controls.desktopAsn
import java.awt.Frame
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

internal class DesktopObservationAccess(
    val snapshot: () -> NetworkSnapshot = { WindowsNetworkObservation().collect() },
    val select: (owner: Frame?, suggested: String?) -> Path? = ::chooseReportFile,
    val trace: () -> WindowsObservationTrace = {
        WindowsObservationTrace(DesktopStore.defaultDirectory().resolve("network-observation").toFile())
    },
    val readEvents: (File) -> ObservationSource = { WindowsObservationEvents().readTrace(it) },
    val publicIp: (AppTraffic.Binding, ObservationConnectionSlot, Long) -> String = { path, slot, request ->
        ObservationExternalIp.read(
            path,
            onConnection = { slot.attach(it, request) },
            onCall = { slot.attach(it, request) },
        )
    },
)

private fun chooseReportFile(owner: Frame?, suggested: String?) = DesktopDocument.report(suggested).choose(owner)

/** This window never owns the VPN controller. Closing it only cancels its own observation work. */
@Composable
internal fun DesktopNetworkWindow(
    onClose: (() -> Unit)?,
    readClientContext: () -> ClientObservationContext,
    readDiagnosticLog: () -> List<String> = { emptyList() },
    scale: Int = 100,
    reducedMotion: Boolean = false,
    access: DesktopObservationAccess = remember { DesktopObservationAccess() }
) {
    val scope = rememberCoroutineScope()
    val files = remember { ReportFileReader(scope) }
    var history by remember { mutableStateOf(ObservationSnapshotHistory()) }
    val presented = history
    val snapshot = remember(presented) { presented.report }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var probeResult by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var ipPath by remember { mutableStateOf<AppTraffic.Binding?>(null) }
    var probing by remember { mutableStateOf(false) }
    val ipConnection = remember { ObservationConnectionSlot() }
    var ipJob by remember { mutableStateOf<Job?>(null) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    val trace = remember { access.trace() }
    val traceState by trace.state.collectAsState()
    LaunchedEffect(ipConnection) {
        AppTraffic.bindings.collect {
            if (ipPath?.current == false) {
                ipPath = null
                ipJob?.cancel()
                ipConnection.cancelRequest()
                probing = false
                probeResult = AppTraffic.PATH_CHANGED
            }
        }
    }
    val refresh: () -> Unit = {
        if (!busy && refreshJob?.isActive != true) {
            ipJob?.cancel()
            ipConnection.cancelRequest()
            ipPath = null
            probing = false
            probeResult = null
            exportNotice = null
            busy = true
            error = null
            refreshJob = scope.launch {
                try {
                    val clientContext = readClientContext()
                    val next = runInterruptible(Dispatchers.IO) { withClientContext(access.snapshot(), clientContext) }
                    history = history.refreshed(next)
                } catch (
                    cancelled: CancellationException
                ) {
                    throw cancelled
                } catch (
                    failure: Exception
                ) {
                    error = UserText.of(failure, "Не удалось прочитать настройки Windows")
                } finally {
                    busy = false
                }
            }
        }
    }
    DisposableEffect(trace) {
        onDispose {
            files.close()
            ipConnection.close()
            Thread({ trace.close() }, "LerNET-observation-cleanup").apply {
                isDaemon = true
                start()
            }
        }
    }
    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(traceState.phase, traceState.file) {
        val file = traceState.file
        if (traceState.phase == ObservationTracePhase.STARTING) history = history.clearRecording()
        if (traceState.phase == ObservationTracePhase.FINISHED && file != null) {
            try {
                val events = runInterruptible(Dispatchers.IO) { access.readEvents(file) }
                history = history.recorded(events)
            } catch (
                cancelled: CancellationException
            ) {
                throw cancelled
            } catch (_: Exception) {
                error = "Не удалось прочитать локальную запись событий. Снимок сети сохранён."
            }
        }
    }
    val report: @Composable (Frame?) -> Unit = { owner ->
        MaterialTheme(
            colorScheme = desktopColors, typography = desktopTypography,
            shapes = InstrumentShapes
        ) {
            ReportFileWindow(files, snapshot)
            DesktopNetworkObservation(
                snapshot, history.comparisonBaseline, busy, error, refresh,
                onOpenReport = {
                    try {
                        access.select(owner, null)?.let { path -> files.open { Files.newInputStream(path) } }
                    } catch (_: Exception) {
                        error = "Не удалось открыть окно выбора отчёта."
                    }
                },
                onExport = { selection ->
                    val captured = presented
                    val current = captured.current
                    if (captured !== history || busy) {
                        error = "Снимок или сравнение изменились. Проверьте состав отчёта ещё раз."
                    } else if (current != null && !exporting) {
                        exporting = true
                        exportNotice = null
                        error = null
                        scope.launch {
                            try {
                                val log = if (selection.includeLog) readDiagnosticLog() else emptyList()
                                val prepared = withContext(Dispatchers.IO) {
                                    val source = if (selection.comparison) captured else captured.copy(anchor = null, previous = null)
                                    NetworkReportFile.prepare(selection.select(requireNotNull(source.exportReport(log))))
                                }
                                val path = access.select(owner, "LerNET-network-${current.finishedAt}.json") ?: return@launch
                                withContext(Dispatchers.IO) { writeObservationReport(path, prepared) }
                                exportNotice = "Отчёт сохранён · $path"
                            } catch (
                                cancelled: CancellationException
                            ) {
                                throw cancelled
                            } catch (
                                invalid: NetworkReportFile.Invalid
                            ) {
                                error = invalid.problem.exportHint
                            } catch (failure: Exception) {
                                error = UserText.withReason("Не удалось сохранить отчёт", failure)
                            } finally {
                                exporting = false
                            }
                        }
                    }
                }, exporting = exporting,
                onProbe = { path ->
                    if (!probing && !busy && path.current && path.route != AppTraffic.Route.Closed) {
                        ipPath = path
                        val request = ipConnection.beginRequest()
                        probing = true
                        ipJob = scope.launch {
                            probeResult = "Запрашиваем внешний адрес у api.ipify.org…"
                            try {
                                val result = runInterruptible(Dispatchers.IO) {
                                    path.requireCurrent()
                                    access.publicIp(path, ipConnection, request)
                                }
                                if (ipConnection.isCurrent(request)) {
                                    probeResult = if (path.current) result else AppTraffic.PATH_CHANGED
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                if (ipConnection.isCurrent(request)) {
                                    ipPath = null
                                    probeResult = when {
                                        !path.current -> AppTraffic.PATH_CHANGED
                                        failure is AppTraffic.ClosedException -> AppTraffic.CLOSED_MESSAGE
                                        else -> UserText.withReason("Адрес не получен", failure).trimEnd('.') +
                                            ". Этот ответ относится только к проверке IP."
                                    }
                                }
                            } finally {
                                ipConnection.release(request)
                                if (ipConnection.isCurrent(request)) probing = false
                            }
                        }
                    }
                }, probeResult = probeResult, probing = probing, exportNotice = exportNotice,
                onStartTrace = {
                    history = history.clearRecording()
                    scope.launch { runInterruptible(Dispatchers.IO) { trace.start() } }
                },
                onStopTrace = { scope.launch { runInterruptible(Dispatchers.IO) { trace.stop() } } },
                traceRunning = traceState.active, traceSummary = traceState.title,
                stoppingTrace = traceState.phase == ObservationTracePhase.STOPPING,
                onCancel = { refreshJob?.cancel() },
                comparisonSnapshot = history.current,
                onPinBaseline = { history = history.toggleBaseline() },
                baselinePinned = history.anchor != null,
                traceStatus = traceState.title + " · " + traceState.detail + (traceState.file?.let { "\n${it.absolutePath}" } ?: ""),
            )
        }
    }
    if (onClose == null) {
        report(null)
    } else {
        Window(
            onCloseRequest = onClose, title = "Анализ сети · ${DesktopStore.windowLabel}", icon = remember { TrayPainter(TrayMark.OFF) },
            state = DesktopWindowSize.ANALYSIS.rememberState()
        ) {
            LaunchedEffect(window) { WindowsTitleBar.dark(window) }
            InstrumentAppearance(scale, reducedMotion) { report(window) }
        }
    }
}

internal object ObservationExternalIp {
    private const val URL = "https://api.ipify.org"

    private val systemClient by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .build()
    }

    fun read(
        path: AppTraffic.Binding,
        onConnection: (HttpURLConnection) -> Unit = {},
        onCall: (Call) -> Unit = {},
        routedClient: OkHttpClient? = null,
    ): String = read(
        path.proxy(), onConnection, onCall = onCall, guard = path::requireCurrent,
        policyClient = if (path.route is AppTraffic.Route.Policy) path.client(routedClient ?: systemClient) else null
    )

    /**
     * With a listener, the request always uses the authenticated local proxy. Expert uses
     * an isolated socket pool bound to the confirmed policy. Only the idle path uses the OS client.
     */
    fun read(
        access: LocalProxyAccess?,
        onConnection: (HttpURLConnection) -> Unit = {},
        openConnection: (Proxy) -> HttpURLConnection = { URI(URL).toURL().openConnection(it) as HttpURLConnection },
        onCall: (Call) -> Unit = {},
        proxyClient: (LocalProxyAccess) -> OkHttpClient = ::proxyClient,
        countryLookup: (String) -> String? = { ip ->
            LocalGeoIp { requireNotNull(javaClass.getResourceAsStream("/hop-geoip.idx")) }.country(ip)
        },
        guard: () -> Unit = {},
        policyClient: OkHttpClient? = null,
    ): String {
        guard()
        require(access == null || policyClient == null)
        val bytes = when {
            policyClient != null -> readRouted(policyClient, onCall, guard)
            access != null -> readRouted(proxyClient(access), onCall, guard)
            else -> readDirect(onConnection, openConnection, guard)
        }
        val ip = bytes.toString(Charsets.UTF_8).trim()
        check(bytes.size <= 64 && NetworkRouteSelection.isNumericAddress(ip)) { "Сервис вернул неожиданный ответ" }
        val country = runCatching { countryLookup(ip) }.getOrNull()
        val network = try {
            desktopAsn.find(ip)
        } catch (_: IOException) {
            null
        }
        guard()
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        val via = when {
            policyClient != null -> "по правилам Эксперта"
            access != null -> "через подключение LerNET"
            else -> "напрямую, по текущим маршрутам Windows"
        }
        return "Внешний ${if (':' in ip) "IPv6" else "IPv4"}: $ip${country?.let { " · страна выхода $it (локальная база)" }.orEmpty()}\n" +
            network?.let { "Сеть выхода · ${it.label}\nНа устройстве · ${it.source}\n" }.orEmpty() +
            "api.ipify.org · $time · $via. " +
            "При включённом VPN это может быть сеть сервера. По ней нельзя определить домашнего провайдера."
    }

    private fun readDirect(
        onConnection: (HttpURLConnection) -> Unit,
        openConnection: (Proxy) -> HttpURLConnection,
        guard: () -> Unit
    ): ByteArray {
        val connection = openConnection(Proxy.NO_PROXY)
        try {
            onConnection(connection)
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Accept", "text/plain")
            guard()
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            return connection.inputStream.use { it.readNBytes(65) }
        } finally {
            connection.disconnect()
        }
    }

    private fun readRouted(client: OkHttpClient, onCall: (Call) -> Unit, guard: () -> Unit): ByteArray {
        val request = Request.Builder().url(URL).header("Cache-Control", "no-cache").header("Accept", "text/plain").build()
        val call = client.newCall(request)
        try {
            onCall(call)
            guard()
            return call.execute().use { response ->
                check(response.code == 200) { "HTTP ${response.code}" }
                response.body?.byteStream()?.use { it.readNBytes(65) } ?: ByteArray(0)
            }
        } finally {
            call.cancel()
        }
    }

    internal fun proxyClient(access: LocalProxyAccess): OkHttpClient =
        LocalProxyHttp.via(OkHttpClient.Builder(), access)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .cache(null)
            .build()
}

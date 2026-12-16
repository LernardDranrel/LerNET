package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.update.ClientRelease
import app.lernet.engine.text.UserText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One release card owns at most one download or verified file. Discarding it retires late callbacks. */
internal class InstallerSession(
    private val scope: CoroutineScope,
    private val host: DesktopUpdateHost,
    private val release: ClientRelease,
) : AutoCloseable {
    private val asset = release.windowsInstaller()
    val eligible get() = asset != null && !host.separate && host.installed

    var request by mutableStateOf<Job?>(null)
        private set
    var launching by mutableStateOf(false)
        private set
    var ready by mutableStateOf<VerifiedInstaller?>(null)
        private set
    var percent by mutableIntStateOf(0)
        private set
    var message by mutableStateOf("")
        private set
    private var closed = false

    fun openPage() {
        runCatching { host.openPage(release.pageUrl) }
            .onSuccess { message = "" }.onFailure { message = "Не удалось открыть браузер" }
    }

    fun download() {
        if (closed || !eligible) return
        if (request != null || ready != null || launching) return
        val source = asset ?: return
        message = ""
        percent = 0
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val pending = coroutineContext[Job]
            try {
                val verified = host.download(release) { value -> if (request === pending) percent = value }
                if (!isActive || request !== pending) {
                    verified.close()
                    return@launch
                }
                ready = verified
                runCatching { host.recordDownload(true, source.size) }
            } catch (cancelled: CancellationException) {
                if (request === pending) message = "Скачивание отменено."
                throw cancelled
            } catch (error: Exception) {
                if (request === pending) {
                    runCatching { host.recordDownload(false, source.size) }
                    message = UserText.of(error, "Не удалось получить установщик")
                }
            } finally {
                if (request === pending) request = null
            }
        }
        request = job
        job.start()
    }

    fun cancel(job: Job) {
        if (request === job) {
            request = null
            job.cancel()
            message = "Скачивание отменено."
        }
    }

    fun discard(file: VerifiedInstaller) {
        if (!launching && ready === file) {
            file.close()
            ready = null
        }
    }

    fun install(file: VerifiedInstaller) {
        if (closed || launching || ready !== file) return
        launching = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { host.runInstaller(file) }
                message = "Установщик запущен. Продолжите обновление в его окне."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Установка отменена или файл изменился. Можно скачать его заново."
            } finally {
                file.close()
                ready = null
                launching = false
            }
        }
    }

    override fun close() {
        closed = true
        val pending = request
        request = null
        pending?.cancel()
        ready?.close()
        ready = null
    }
}

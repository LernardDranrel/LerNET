package app.lernet.engine.net.observation

import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

sealed interface ReportFileState {
    data object Closed : ReportFileState
    data object Reading : ReportFileState
    data class Open(val file: NetworkSnapshot) : ReportFileState
    data class Failed(val problem: NetworkReportFile.Problem) : ReportFileState
}

/** One file chosen by the user. Nothing is retained on close or written to the live history. */
class ReportFileReader(private val scope: CoroutineScope) : AutoCloseable {
    private val current = MutableStateFlow<ReportFileState>(ReportFileState.Closed)
    val state = current.asStateFlow()
    private var ticket = 0L
    private var job: Job? = null

    @Synchronized
    fun open(input: () -> InputStream?) {
        val token = ++ticket
        job?.cancel()
        current.value = ReportFileState.Reading
        job = scope.launch {
            val result = try {
                runInterruptible(Dispatchers.IO) {
                    val stream = input() ?: throw NetworkReportFile.Invalid(NetworkReportFile.Problem.READ)
                    stream.use { ReportFileState.Open(NetworkReportFile.read(it)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: NetworkReportFile.Invalid) {
                ReportFileState.Failed(invalid.problem)
            } catch (_: Exception) {
                ReportFileState.Failed(NetworkReportFile.Problem.READ)
            }
            synchronized(this@ReportFileReader) {
                if (ticket == token && isActive) current.value = result
            }
        }
    }

    @Synchronized
    override fun close() {
        ticket++
        job?.cancel()
        job = null
        current.value = ReportFileState.Closed
    }
}

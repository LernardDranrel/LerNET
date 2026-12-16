package app.lernet.ui.controls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.subscription.SubscriptionEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The schedule, its history and the protection notice must all describe the same completed read. */
internal sealed class SubscriptionReading(val record: SubscriptionEntry?) {
    object Loading : SubscriptionReading(null)
    object Failed : SubscriptionReading(null)
    class Ready(record: SubscriptionEntry?) : SubscriptionReading(record)
}

internal class SubscriptionScheduleState {
    var reading by mutableStateOf<SubscriptionReading>(SubscriptionReading.Loading)
        private set
    var saving by mutableStateOf(false)
        private set
    var open by mutableStateOf(false)
    var saveFailed by mutableStateOf(false)
        private set
    private var revision = 0L

    suspend fun load(read: () -> SubscriptionEntry?) {
        val token = ++revision
        val result = try {
            SubscriptionReading.Ready(withContext(Dispatchers.IO) { read() })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SubscriptionReading.Failed
        }
        if (token == revision) reading = result
    }

    fun edit() {
        saveFailed = false
        open = true
    }

    fun save(scope: CoroutineScope, change: suspend () -> SubscriptionEntry) {
        if (saving || !open) return
        open = false
        saving = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { change() }
                // A read started before this write completed cannot roll back the displayed schedule.
                revision++
                reading = SubscriptionReading.Ready(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                saving = false
            }
        }
    }
}

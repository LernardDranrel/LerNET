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

internal class SubscriptionScheduleState {
    var loading by mutableStateOf(true)
        private set
    var record by mutableStateOf<SubscriptionEntry?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var open by mutableStateOf(false)
    var saveFailed by mutableStateOf(false)
        private set
    private var revision = 0L

    suspend fun load(read: () -> SubscriptionEntry?) {
        val token = ++revision
        try {
            val result = withContext(Dispatchers.IO) { read() }
            if (token == revision) {
                record = result
                failed = false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (token == revision) {
                record = null
                failed = true
            }
        } finally {
            if (token == revision) loading = false
        }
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
                loading = false
                record = result
                failed = false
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

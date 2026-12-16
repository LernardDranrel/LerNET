package app.lernet.config.net

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional, per attempt. It follows the import coroutine onto IO. Only the aggregate
 * counts cross from OkHttp to the screen, never a URL, response header or payload.
 */
class SourceProgress : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SourceProgress>

    sealed interface Stage {
        data object Waiting : Stage
        data class Receiving(val bytes: Long, val total: Long?) : Stage
        data object Inspecting : Stage
    }

    private val current = MutableStateFlow<Stage>(Stage.Waiting)
    val stage = current.asStateFlow()
    private var lastUpdate = 0L

    /** One reader per response. Keep the first byte visible even on a very slow stream. */
    internal fun read(bytes: Long, total: Long?) {
        val now = System.nanoTime()
        val previous = current.value as? Stage.Receiving
        if (previous != null && previous.bytes > 0 && bytes != total && now - lastUpdate < 200_000_000L) return
        current.value = Stage.Receiving(bytes, total?.takeIf { it > 0 && it >= bytes })
        lastUpdate = now
    }

    internal fun inspecting() {
        current.value = Stage.Inspecting
    }
}

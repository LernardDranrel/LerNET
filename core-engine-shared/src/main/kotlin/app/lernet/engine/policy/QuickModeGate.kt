package app.lernet.engine.policy

import app.lernet.engine.RunMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An answer belongs to one source change in one visible quick panel. No session locks
 * are held while the user reads it. Callers must revalidate the captured source on return. */
class QuickModeGate : AutoCloseable {
    class Offer internal constructor(val profile: String, val folder: String?, val mode: RunMode, val boost: Boolean) {
        internal val answer = CompletableDeferred<Boolean>()
    }

    private val current = MutableStateFlow<Offer?>(null)
    val pending = current.asStateFlow()
    private var closed = false

    suspend fun confirm(profile: String, folder: String?, mode: RunMode, boost: Boolean): Boolean {
        val offer = Offer(profile, folder, mode, boost)
        synchronized(this) {
            if (closed || !current.compareAndSet(null, offer)) return false
        }
        return try {
            offer.answer.await()
        } finally {
            reply(offer, false)
        }
    }

    fun reply(offer: Offer, accept: Boolean) {
        val answer = synchronized(this) {
            if (!current.compareAndSet(offer, null)) return
            accept && !closed
        }
        offer.answer.complete(answer)
    }

    override fun close() {
        val waiting = synchronized(this) {
            closed = true
            current.value
        }
        waiting?.let { reply(it, false) }
    }
}

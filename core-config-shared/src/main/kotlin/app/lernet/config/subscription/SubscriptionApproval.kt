package app.lernet.config.subscription

import java.net.URI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A foreground answer can authorize exactly one downloaded delta.
 * Scheduling never opens a dialog and no caller holds the library write lock while waiting. */
class SubscriptionApproval {
    class Offer internal constructor(url: String, plan: RefreshPlan, val skipped: Int) {
        val host = runCatching { URI(url).host }.getOrNull()
        val insecureSource = url.startsWith("http://", true)
        val changes = plan.certificates
        val added = plan.adds.size
        val updated = plan.updates.size
        val removed = plan.removes.size
        val removalHeld = plan.removalHeld
        internal val answer = CompletableDeferred<Boolean>()
    }

    private val current = MutableStateFlow<Offer?>(null)
    val pending = current.asStateFlow()
    private val hosts = mutableSetOf<Any>()

    /** An invisible window must not leave the updater waiting for a button no one can press. */
    @Synchronized fun attach(): AutoCloseable {
        val host = Any()
        hosts.add(host)
        return AutoCloseable { detach(host) }
    }

    private fun detach(host: Any) {
        val abandoned = synchronized(this) {
            if (!hosts.remove(host) || hosts.isNotEmpty()) return
            current.value.also { current.value = null }
        }
        abandoned?.answer?.complete(false)
    }

    internal suspend fun ask(url: String, plan: RefreshPlan, skipped: Int): Boolean {
        val offer = Offer(url, plan, skipped)
        synchronized(this) {
            if (hosts.isEmpty() || !current.compareAndSet(null, offer)) return false
        }
        return try {
            offer.answer.await()
        } finally {
            reply(offer, false)
        }
    }

    fun reply(offer: Offer, accept: Boolean) {
        val allowed = synchronized(this) {
            if (!current.compareAndSet(offer, null)) return
            accept && hosts.isNotEmpty()
        }
        offer.answer.complete(allowed)
    }

    companion object {
        private const val ACTION = "Кассеты пока без изменений. Нажмите «Обновить», чтобы сравнить настройки."
        private const val GENERAL = "Изменятся настройки TLS или проверка сертификата."

        /** Only known reasons and positive counts can be shown, including after a version change. */
        fun summary(counts: Map<String, Int>): String {
            val reasons = CertificateChange.Reason.entries.mapNotNull { reason ->
                val count = counts[reason.name]?.takeIf { it > 0 } ?: return@mapNotNull null
                reason.label to count
            }
            if (reasons.isEmpty()) return GENERAL
            if (reasons.size == 1 && reasons.first().second == 1) return reasons.first().first + "."
            return reasons.joinToString("\n") { (label, count) -> "$label · $count" }
        }

        fun postponed(counts: Map<String, Int>) = summary(counts) + "\n" + ACTION
    }
}

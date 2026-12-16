package app.lernet.engine.policy

/**
 * What a «Проверить» button says while the handshake budget ([HandshakeBudget]) makes it wait:
 * the wait is shown at once instead of a silent spinner. Same words on Android and Windows;
 * the plain mode says «вы», Expert says «ты».
 */
object BudgetNotice {
    /** Whole seconds left, at least 1 (a wait that is about to end still shows «1 с»). */
    fun seconds(waitMs: Long): Int = ((waitMs.coerceAtLeast(1L) - 1L) / 1000L + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** A separate clock keeps the wait visible even beside a flag on a narrow shelf. */
    fun clock(waitMs: Long): String = "Через ${seconds(waitMs)}\u00a0с"

    /** The full reason is retained for assistive readers. */
    fun short(waitMs: Long): String = "Проверю через ${seconds(waitMs)} с, чтобы не привлекать внимание блокировщика"

    fun full(waitMs: Long, expert: Boolean): String =
        short(waitMs) + if (expert) " · можешь не ждать, результат появится здесь" else " · можете не ждать, результат появится здесь"
}

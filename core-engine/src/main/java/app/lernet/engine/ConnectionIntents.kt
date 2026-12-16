package app.lernet.engine

import app.lernet.engine.policy.QuickAttempt
import java.util.concurrent.atomic.AtomicLong

/**
 * Stop and a new user choice can supersede an in-flight write without waiting for disk I/O.
 * Synchronize on this object for a check and a decision. Never suspend while holding the lock.
 */
internal class ConnectionIntents {
    private val sequence = AtomicLong(0)
    private var reserved: QuickAttempt? = null

    @Volatile var running: QuickAttempt? = null
    val epoch: Long get() = sequence.get()

    var restoreGate: (() -> Boolean)? = null

    fun reserveQuick(member: String, expectedEpoch: Long): QuickAttempt = synchronized(this) {
        QuickAttempt(member).also { attempt ->
            when {
                epoch != expectedEpoch -> attempt.refuse("Состояние сеанса изменилось.")
                reserved?.result?.isActive == true -> attempt.refuse("Уже выполняется переключение.")
                else -> reserved = attempt
            }
        }
    }

    fun next(reason: String = "Состояние сеанса изменилось."): Long = synchronized(this) {
        reserved?.refuse(reason)
        reserved = null
        running = null
        sequence.incrementAndGet()
    }

    fun admit(attempt: QuickAttempt, profileId: String): Long? = synchronized(this) {
        if (reserved !== attempt || !attempt.result.isActive || attempt.member != profileId) {
            attempt.refuse("Состояние сеанса изменилось.")
            return@synchronized null
        }
        sequence.incrementAndGet()
    }
}

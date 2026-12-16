package app.lernet.engine.policy

import app.lernet.engine.text.UserText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Ordinary folder display changes are cheap. Boost adds session-specific outbound selectors. */
data class SessionSource(val member: String?, val folder: String?, val boost: Boolean) {
    fun needsRestartFor(next: SessionSource) =
        member != next.member || (folder != next.folder && (boost || next.boost))
}

sealed interface QuickResult {
    data object Selected : QuickResult
    data object Connected : QuickResult
    data object Current : QuickResult
    data object Cancelled : QuickResult
    data class Refused(val reason: String) : QuickResult
}

data class QuickReading(val member: String?, val status: VpnStatus, val reason: String? = null)

private val noQuickReply = QuickResult.Refused("За минуту связь через выбранный конфиг не подтвердилась.")

private fun QuickReading.resultFor(target: String): QuickResult? {
    if (member != target) return null
    return when (status) {
        VpnStatus.ONLINE -> QuickResult.Connected
        VpnStatus.OFF -> QuickResult.Refused("Сеанс остановлен.")
        VpnStatus.FAILED, VpnStatus.STOP_FAILED, VpnStatus.NO_REPLY, VpnStatus.WAITING_NETWORK, VpnStatus.RESERVE_WAIT,
        VpnStatus.NO_CONFIG, VpnStatus.ALL_SILENT, VpnStatus.JAMMED -> QuickResult.Refused(reason ?: status.text)
        else -> null
    }
}

/** For readers of a profile-labelled stream. Launch owners use a distinct receipt for each command. */
suspend fun Flow<QuickReading>.awaitQuickResult(target: String): QuickResult = withTimeoutOrNull(60_000) {
    mapNotNull { it.resultFor(target) }.first()
} ?: noQuickReply

class QuickAttempt(val member: String) {
    private val outcome = CompletableDeferred<QuickResult>()

    @Volatile private var deferredMs = 0L

    /** Do not time out a viable launch while our own scheduler is withholding its first check.
     * Count at most one handshake window. A live reply or explicit stop still completes instantly. */
    @Synchronized fun deferred(waitMs: Long) {
        deferredMs = maxOf(deferredMs, waitMs.coerceIn(0L, 60_000L))
    }
    val result: Deferred<QuickResult> get() = outcome

    fun observe(reading: QuickReading) {
        reading.resultFor(member)?.let(outcome::complete)
    }
    fun refuse(reason: String) {
        outcome.complete(QuickResult.Refused(reason))
    }

    suspend fun await(): QuickResult {
        withTimeoutOrNull(60_000) { outcome.await() }?.let { return it }
        val extra = deferredMs
        if (extra > 0) withTimeoutOrNull(extra) { outcome.await() }?.let { return it }
        outcome.complete(
            if (extra == 0L) {
                noQuickReply
            } else {
                QuickResult.Refused("Проверку пришлось отложить. Ответ через выбранный конфиг пока не подтверждён.")
            }
        )
        return outcome.await()
    }
}

/** Identity matters. Two consecutive attempts can finish with the very same result between frames. */
class QuickFeedback(
    val name: String,
    val result: QuickResult? = null,
    private val requestedId: String? = null,
    private val folder: Boolean = false,
    private val onDismiss: (QuickFeedback) -> Unit = {},
) {
    fun visibleFor(id: String?, isFolder: Boolean): Boolean = when (result) {
        QuickResult.Connected, QuickResult.Selected, QuickResult.Current -> requestedId == null || requestedId == id && folder == isFolder
        null, is QuickResult.Refused, QuickResult.Cancelled -> true
    }

    val pending get() = result == null

    fun dismiss() {
        if (!pending) onDismiss(this)
    }

    val text: String get() = when (result) {
        null -> "Переключаем · $name"
        QuickResult.Selected -> "Выбрано для подключения · $name"
        QuickResult.Connected -> "Трафик проходит · $name"
        QuickResult.Current -> "Уже выбрано · $name"
        QuickResult.Cancelled -> "Смена режима отменена"
        is QuickResult.Refused -> "Переход на «$name» не подтверждён · ${result.reason}"
    }
}

class QuickSwitch(private val scope: CoroutineScope) {
    private val current = MutableStateFlow<QuickFeedback?>(null)
    val feedback = current.asStateFlow()

    fun clearFinished() {
        current.update { it?.takeIf(QuickFeedback::pending) }
    }

    fun pick(name: String, id: String? = null, folder: Boolean = false, action: suspend () -> QuickResult) {
        val before = current.value
        val pending = QuickFeedback(name, requestedId = id, folder = folder)
        if (before?.pending == true || !current.compareAndSet(before, pending)) return
        scope.launch {
            val result = try {
                action()
            } catch (cancelled: CancellationException) {
                current.value = null
                throw cancelled
            } catch (error: Exception) {
                QuickResult.Refused(UserText.of(error, "Не удалось сменить конфиг"))
            }
            current.value = QuickFeedback(name, result, id, folder) { receipt ->
                current.compareAndSet(receipt, null)
            }
        }
    }
}

package app.lernet.engine.policy

import app.lernet.engine.text.UserText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface QuickResult {
    data object Selected : QuickResult
    data object Connected : QuickResult
    data object Current : QuickResult
    data class Refused(val reason: String) : QuickResult
}

data class QuickReading(val member: String?, val status: VpnStatus, val reason: String? = null)

private val noQuickReply = QuickResult.Refused("За минуту связь через выбранный конфиг не подтвердилась.")

private fun QuickReading.resultFor(target: String): QuickResult? {
    if (member != target) return null
    return when (status) {
        VpnStatus.ONLINE -> QuickResult.Connected
        VpnStatus.OFF -> QuickResult.Refused("Сеанс остановлен.")
        VpnStatus.FAILED, VpnStatus.STOP_FAILED, VpnStatus.NO_REPLY, VpnStatus.WAITING_NETWORK,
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
    val result: Deferred<QuickResult> get() = outcome

    fun observe(reading: QuickReading) { reading.resultFor(member)?.let(outcome::complete) }
    fun refuse(reason: String) { outcome.complete(QuickResult.Refused(reason)) }

    suspend fun await(): QuickResult {
        withTimeoutOrNull(60_000) { outcome.await() }?.let { return it }
        outcome.complete(noQuickReply)
        return outcome.await()
    }
}

data class QuickFeedback(val name: String, val result: QuickResult? = null) {
    val pending get() = result == null
    val text: String get() = when (result) {
        null -> "Переключаем · $name"
        QuickResult.Selected -> "Выбрано для подключения · $name"
        QuickResult.Connected -> "Трафик проходит · $name"
        QuickResult.Current -> "Уже выбрано · $name"
        is QuickResult.Refused -> "Переход на «$name» не подтверждён · ${result.reason}"
    }
}

class QuickSwitch(private val scope: CoroutineScope) {
    private val current = MutableStateFlow<QuickFeedback?>(null)
    val feedback = current.asStateFlow()

    fun clearFinished() { current.update { it?.takeIf(QuickFeedback::pending) } }

    fun pick(name: String, action: suspend () -> QuickResult) {
        val before = current.value
        if (before?.pending == true || !current.compareAndSet(before, QuickFeedback(name))) return
        scope.launch {
            val result = try { action() } catch (cancelled: CancellationException) {
                current.value = null
                throw cancelled
            } catch (error: Exception) {
                QuickResult.Refused(UserText.of(error, "Не удалось сменить конфиг"))
            }
            current.value = QuickFeedback(name, result)
        }
    }
}

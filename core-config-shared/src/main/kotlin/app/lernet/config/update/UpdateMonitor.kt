package app.lernet.config.update

import app.lernet.config.net.AppTraffic
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

data class UpdateState(
    val automatic: Boolean,
    val checking: Boolean = false,
    val release: ClientRelease? = null,
    val message: String = "Источник обновлений — стабильные релизы на GitHub",
    val published: ClientRelease? = null,
    val announce: Boolean = false,
    val lastAttempt: Long? = null,
    val preferenceError: Boolean = false,
) {
    val lastAttemptLabel: String? get() = lastAttempt?.let {
        val style = DateFormat.SHORT
        "Последняя проверка · " + DateFormat.getDateTimeInstance(
            style,
            style,
            Locale.forLanguageTag("ru")
        ).format(Date(it))
    }
}

/** A check and its result belong to the same route lifetime. Preferences and logs are fallible. */
class UpdateMonitor(
    private val currentVersion: String,
    readAutomatic: () -> Boolean,
    private val writeAutomatic: (Boolean) -> Unit,
    readLastCheck: () -> Long,
    private val writeLastCheck: (Long) -> Unit,
    private val fetch: (suspend () -> ClientRelease)? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val note: (String) -> Unit = {},
    private val isolated: Boolean = ReleaseUpdates.versionParts(currentVersion) == null,
) {
    private val busy = AtomicBoolean(false)
    private val initial = runCatching { readAutomatic() }
    private val last = runCatching { readLastCheck() }
    private var automaticError = initial.isFailure
    private var stampError = last.isFailure
    private val mutable = MutableStateFlow(
        UpdateState(
            initial.getOrDefault(false),
            lastAttempt = last.getOrNull()?.takeIf { it > 0L && it <= now() },
            preferenceError = automaticError || stampError
        )
    )
    val state = mutable.asStateFlow()

    @Synchronized fun automatic(enabled: Boolean) {
        automaticError = runCatching { writeAutomatic(enabled) }.isFailure
        mutable.update {
            if (automaticError) {
                it.copy(preferenceError = true)
            } else {
                it.copy(automatic = enabled, preferenceError = stampError, announce = it.announce && enabled)
            }
        }
    }

    @Synchronized private fun saveAttempt(time: Long) {
        stampError = runCatching { writeLastCheck(time) }.isFailure
        mutable.update { it.copy(preferenceError = automaticError || stampError) }
    }

    private fun untilNext(time: Long): Long {
        val start = state.value.lastAttempt ?: return 0L
        val age = time - start
        return if (age in 0 until DAY) DAY - age else 0L
    }

    /** Active only while the host UI is alive. No background job or wake-up after exit. */
    suspend fun watch() {
        while (currentCoroutineContext().isActive && state.value.automatic) {
            check()
            delay(untilNext(now()).coerceIn(60_000L, 3_600_000L))
        }
    }

    private fun record(result: String) {
        runCatching { note(DiagnosticJournal.wire(DiagEvent.UPDATE_RESULT, DiagKind.EDGE, "outcome" to result)) }
    }

    suspend fun check(manual: Boolean = false) {
        currentCoroutineContext().ensureActive()
        if (!busy.compareAndSet(false, true)) return
        var checking = false
        try {
            val time = now()
            if (!manual && (!state.value.automatic || untilNext(time) > 0 || AppTraffic.route == AppTraffic.Route.Closed)) return
            val binding = AppTraffic.bind()
            // No request can leave the device while the route is closed. Keep the last actual attempt.
            binding.proxy()
            checking = true
            mutable.update {
                it.copy(
                    checking = true, release = null, published = null, announce = false,
                    message = "Проверяем релизы…", lastAttempt = time
                )
            }
            val latest = withContext(Dispatchers.IO) {
                // A failed request counts too. A failed disk write must not crash or spin.
                saveAttempt(time)
                ensureActive()
                binding.proxy()
                fetch?.invoke() ?: ReleaseUpdates.latest(binding)
            }
            binding.requireCurrent()
            val comparable = !isolated && ReleaseUpdates.versionParts(currentVersion) != null
            val available = latest.takeIf { comparable && ReleaseUpdates.isNewer(it.version, currentVersion) }
            val result = when {
                !comparable -> "Основная версия LerNET · v${latest.version}. Проверка не обновляет эту сборку."
                available != null -> "Доступен LerNET v${latest.version}"
                ReleaseUpdates.isNewer(currentVersion, latest.version) -> "Установленная версия новее стабильной v${latest.version}"
                else -> "У вас актуальная версия LerNET v${currentVersion.removePrefix("v")}"
            }
            record(
                if (!comparable) {
                    "separate"
                } else if (available == null) {
                    "current"
                } else {
                    "newer"
                }
            )
            mutable.update {
                it.copy(
                    release = available, published = latest, message = result,
                    announce = !manual && it.automatic && available != null
                )
            }
        } catch (cancelled: CancellationException) {
            mutable.update { it.copy(message = "Проверка прервана. Можно повторить её вручную.") }
            throw cancelled
        } catch (failure: Exception) {
            record("fail")
            val reason = when (failure) {
                is AppTraffic.ClosedException -> AppTraffic.CLOSED_MESSAGE
                is AppTraffic.PathChangedException -> "Подключение изменилось. Проверьте обновления ещё раз."
                is ReleaseUpdates.RateLimited -> "GitHub ограничил частоту проверок. Попробуйте позже."
                else -> "Не удалось проверить обновления. Проверьте доступ к GitHub и повторите."
            }
            mutable.update { it.copy(message = reason, release = null, published = null, announce = false) }
        } finally {
            if (checking) mutable.update { it.copy(checking = false) }
            busy.set(false)
        }
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}

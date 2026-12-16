package app.lernet.engine.policy

import app.lernet.engine.text.StatusWords

/** Starting a core does not prove an application request went through the tunnel. */
enum class TunnelReachability { UNCHECKED, VERIFIED, RETRYING, NO_REPLY }

enum class VpnTone { OFF, PROGRESS, WARNING, GOOD, BAD }
enum class VpnAction { CONNECT, DISCONNECT, WAIT }

/** User-visible session state shared by the power button, strip and system indicator. */
enum class VpnStatus(val text: String, val tone: VpnTone, val action: VpnAction) {
    OFF(StatusWords.OFF, VpnTone.OFF, VpnAction.CONNECT),
    STARTING(StatusWords.CONNECTING, VpnTone.PROGRESS, VpnAction.DISCONNECT),
    RECONNECTING(StatusWords.RECONNECTING, VpnTone.PROGRESS, VpnAction.DISCONNECT),
    CHECKING("Проверяем соединение…", VpnTone.WARNING, VpnAction.DISCONNECT),
    ONLINE(StatusWords.CONNECTED, VpnTone.GOOD, VpnAction.DISCONNECT),
    RETRYING("Нет ответа · перепроверяем", VpnTone.WARNING, VpnAction.DISCONNECT),
    NO_REPLY(StatusWords.NO_REPLY, VpnTone.BAD, VpnAction.DISCONNECT),
    WAITING_NETWORK("Ждём сеть", VpnTone.WARNING, VpnAction.DISCONNECT),
    NO_CONFIG(StatusWords.NO_LINK_HELD, VpnTone.WARNING, VpnAction.DISCONNECT),
    JAMMED(StatusWords.JAMMED, VpnTone.WARNING, VpnAction.DISCONNECT),
    ALL_SILENT(StatusWords.HOLD, VpnTone.WARNING, VpnAction.DISCONNECT),
    STOPPING("Отключаем…", VpnTone.PROGRESS, VpnAction.WAIT),
    STOP_FAILED("Не удалось остановить VPN", VpnTone.BAD, VpnAction.DISCONNECT),
    FAILED(StatusWords.FAILED, VpnTone.BAD, VpnAction.CONNECT),
    RESERVE_WAIT("Резерв ответил · ждём смены", VpnTone.WARNING, VpnAction.DISCONNECT);

    val needsAttention: Boolean get() = tone == VpnTone.BAD || this == RECONNECTING || (tone == VpnTone.WARNING && this != CHECKING)

    val isAwaitingResult: Boolean
        get() = tone == VpnTone.PROGRESS || this == CHECKING || this == RETRYING || this == RESERVE_WAIT

    /** The console has separate slots for the problem and the next action. */
    val consoleTitle: String get() = when (this) {
        JAMMED -> "Ответы задерживаются"
        ALL_SILENT -> "Серверы молчат"
        RESERVE_WAIT -> "Резерв ответил"
        else -> text
    }

    fun scheduledTitle(reading: PathReading?): String = if (reading is PathReading.Waiting) {
        when (this) {
            CHECKING -> "Ждём проверки"
            RETRYING -> "Пока нет ответа"
            else -> consoleTitle
        }
    } else {
        consoleTitle
    }

    fun consoleHint(next: String? = null, reading: PathReading? = null): String? = when (this) {
        CHECKING, RETRYING -> (reading as? PathReading.Waiting)?.let { "Проверим через ${it.seconds} с" }
        WAITING_NETWORK -> "Продолжим автоматически"
        RESERVE_WAIT -> next?.let { "Смена через $it" } ?: "Готовим смену"
        JAMMED -> "Соединение сохраняем"
        ALL_SILENT -> next?.takeIf(String::isNotBlank)?.let { "Проверим через " + it.replace(' ', '\u00a0') }
            ?: "Проверим снова"
        else -> null
    }

    /** The exit strip describes the current state, even with a proxy profile selected. */
    fun exitLabel(proxy: Boolean): String = when (this) {
        OFF -> "Отключён"
        STARTING -> "Запуск"
        RECONNECTING -> "Перезапуск"
        CHECKING, RETRYING -> "Проверка"
        ONLINE -> if (proxy) "Через прокси" else "Через VPN"
        NO_REPLY -> "Нет ответа"
        WAITING_NETWORK -> "Нет сети"
        RESERVE_WAIT -> "Ждём смены"
        NO_CONFIG, JAMMED, ALL_SILENT -> "Удержание"
        STOPPING -> "Остановка"
        STOP_FAILED, FAILED -> "Ошибка"
    }

    fun withHold(
        hold: LinkHold?,
        tried: Boolean,
        waitingForNetwork: Boolean = false,
        reservePending: Boolean = false,
    ): VpnStatus = when {
        action != VpnAction.DISCONNECT || this == STOP_FAILED -> this
        waitingForNetwork -> WAITING_NETWORK
        reservePending && this != STARTING -> RESERVE_WAIT
        this == NO_REPLY -> NO_REPLY
        tried -> NO_CONFIG
        hold == LinkHold.ALL_SILENT -> ALL_SILENT
        hold == LinkHold.JAMMED -> JAMMED
        else -> this
    }

    companion object {
        fun running(reachability: TunnelReachability): VpnStatus = when (reachability) {
            TunnelReachability.UNCHECKED -> CHECKING
            TunnelReachability.VERIFIED -> ONLINE
            TunnelReachability.RETRYING -> RETRYING
            TunnelReachability.NO_REPLY -> NO_REPLY
        }
    }
}

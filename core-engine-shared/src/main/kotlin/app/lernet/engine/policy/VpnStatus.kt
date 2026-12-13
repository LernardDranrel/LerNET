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
    WAITING_NETWORK("Нет сети · VPN держим", VpnTone.WARNING, VpnAction.DISCONNECT),
    NO_CONFIG(StatusWords.NO_LINK_HELD, VpnTone.WARNING, VpnAction.DISCONNECT),
    JAMMED(StatusWords.JAMMED, VpnTone.WARNING, VpnAction.DISCONNECT),
    ALL_SILENT(StatusWords.HOLD, VpnTone.WARNING, VpnAction.DISCONNECT),
    STOPPING("Отключаем…", VpnTone.PROGRESS, VpnAction.WAIT),
    STOP_FAILED("Не удалось остановить VPN", VpnTone.BAD, VpnAction.DISCONNECT),
    FAILED(StatusWords.FAILED, VpnTone.BAD, VpnAction.CONNECT);

    val needsAttention: Boolean get() = tone == VpnTone.BAD || this == RECONNECTING || (tone == VpnTone.WARNING && this != CHECKING)

    val isAwaitingResult: Boolean
        get() = tone == VpnTone.PROGRESS || this == CHECKING || this == RETRYING

    /** The exit strip describes the current state, even with a proxy profile selected. */
    fun exitLabel(proxy: Boolean): String = when (this) {
        OFF -> "Отключён"
        STARTING -> "Запуск"
        RECONNECTING -> "Перезапуск"
        CHECKING, RETRYING -> "Проверка"
        ONLINE -> if (proxy) "Через прокси" else "Через VPN"
        NO_REPLY -> "Нет ответа"
        WAITING_NETWORK -> "Нет сети"
        NO_CONFIG, JAMMED, ALL_SILENT -> "Удержание"
        STOPPING -> "Остановка"
        STOP_FAILED, FAILED -> "Ошибка"
    }

    fun withHold(hold: LinkHold?, tried: Boolean, waitingForNetwork: Boolean = false): VpnStatus = when {
        action != VpnAction.DISCONNECT || this == STOP_FAILED -> this
        waitingForNetwork -> WAITING_NETWORK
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

package app.lernet.engine.text

import app.lernet.engine.policy.BudgetNotice
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone

/**
 * The words of the plain-mode home screen, one copy for both platforms. Android keeps them in string
 * resources (for TalkBack and plurals); `PlatformTextParityTest` checks that every resource below equals
 * the value here, so the phone and Windows cannot drift apart again.
 */
object HomeWords {
    /** The home page without a single config: the same title, text and button on both platforms. */
    const val NO_CONFIGS_TITLE = "Конфигов пока нет"
    const val NO_CONFIGS_BODY = "Добавьте ссылку на сервер, файл конфига или подписку от вашего VPN-сервиса. " +
        "После этого здесь появится кнопка подключения."
    const val ADD_CONFIG = "+ Добавить конфиг"

    const val TAP_CONNECT = "Нажмите, чтобы подключить"
    const val TAP_DISCONNECT = "Нажмите, чтобы отключить"
    const val RESERVE_ACTIVE = "Работает резерв"

    // The config line (mockup m1).
    const val RULES = "Правила"
    const val CHANGE = "Сменить ›"
    const val NO_FOLDER = "без папки"
    const val AUTOSWAP = "автосмена"
    const val PROXY_MODE = "режим прокси"
    fun folder(name: String) = "папка «$name»"

    /** «папка «Работа» · автосмена · режим прокси» — the same order on both platforms. */
    fun profileSubtitle(folderName: String?, autoSwap: Boolean, proxyMode: Boolean): String = listOfNotNull(
        folderName?.let(::folder) ?: NO_FOLDER,
        AUTOSWAP.takeIf { folderName != null && autoSwap },
        PROXY_MODE.takeIf { proxyMode },
    ).joinToString(" · ")

    /** Printed paper has room for a short stamp. The inspection carries the unabridged legend. */
    fun paperSubtitle(folderName: String?, autoSwap: Boolean, proxyMode: Boolean): String {
        if (!proxyMode && !autoSwap) return profileSubtitle(folderName, autoSwap, proxyMode)
        return listOfNotNull(
            folderName?.let { "«$it»" } ?: NO_FOLDER,
            "авто".takeIf { folderName != null && autoSwap }, "прокси".takeIf { proxyMode }
        ).joinToString(" · ")
    }

    // The «Связь» card.
    const val LINK_TITLE = "Связь"
    const val CHECK = "Проверить"
    const val CHECKING_BUTTON = "Проверяем…"
    const val CHECK_LIVE = "Проверить выход"
    const val PATH_CHANGED = "Подключение изменилось. Повторите проверку."
    const val INTERNET = "Интернет через VPN"
    const val INTERNET_PROXY = "Интернет через прокси"
    const val LAST_TUNNEL_CHECK = "Последняя проверка VPN"
    const val LAST_PROXY_CHECK = "Последняя проверка прокси"
    const val WAIT_NETWORK = "Ждём сеть"
    const val WAIT_NETWORK_HINT = "Когда сеть вернётся, LerNET сам проверит выход."
    const val WAIT_COUNTERS = "Ждём показания"
    const val NO_COUNTERS = "Нет свежего замера"
    const val SERVER = "Сервер"
    const val SPEED = "Скорость"
    const val TOTAL = "Передано"
    const val PATH = "Путь до сервера"
    const val TRACE_NOTICE = "Проверка запускается только по кнопке. Запросы к серверу могут идти мимо VPN."
    const val TRACE_CHECK = "Проверить путь"
    const val CHECKING = "проверяем…"
    const val UNCHECKED = "не проверено"
    const val NO_ANSWER = "нет ответа"
    const val WHEN_CONNECTED = "после подключения"
    const val PATH_CHECK = "проверить ›"
    fun works(ms: Long) = "работает · $ms мс"
    fun answers(ms: Long) = "отвечает · $ms мс"

    data class TunnelReading(val text: String, val tone: VpnTone = VpnTone.OFF)

    const val DIAGNOSTIC_PATH = "Путь через выход"
    const val PATH_BUSY = "Сеанс изменился или ядро занято. Повторите проверку, когда VPN выключен."
    fun lastDiagnostic(millis: Long?) = millis?.let { TunnelReading(works(it), VpnTone.GOOD) }
        ?: TunnelReading(NO_ANSWER, VpnTone.BAD)

    /** Keep an explicit check separate when it disagrees with the status of the whole session. */
    fun distinctCheck(reading: TunnelReading, measured: Boolean, millis: Long?): TunnelReading? {
        if (!measured) return null
        val last = lastDiagnostic(millis)
        if (last == reading) return null
        // A past answer is useful history. It cannot turn a pending or failed route green.
        return if (millis != null) TunnelReading("был ответ за $millis мс") else last
    }

    /** A profile probe can supply a duration. The session itself confirms whether traffic passed. */
    fun tunnelReading(status: VpnStatus, latencyMs: Long?): TunnelReading = when (status) {
        VpnStatus.ONLINE -> TunnelReading(latencyMs?.let(::works) ?: "работает", VpnTone.GOOD)
        VpnStatus.NO_REPLY -> TunnelReading(NO_ANSWER, VpnTone.BAD)
        VpnStatus.OFF, VpnStatus.FAILED -> TunnelReading(WHEN_CONNECTED)
        VpnStatus.STOPPING -> TunnelReading(status.text)
        VpnStatus.STARTING, VpnStatus.RECONNECTING, VpnStatus.CHECKING, VpnStatus.RETRYING -> TunnelReading(CHECKING)
        VpnStatus.WAITING_NETWORK -> TunnelReading(WAIT_NETWORK)
        VpnStatus.RESERVE_WAIT -> TunnelReading("ожидается смена", VpnTone.WARNING)
        VpnStatus.NO_CONFIG, VpnStatus.JAMMED, VpnStatus.ALL_SILENT, VpnStatus.STOP_FAILED ->
            TunnelReading(UNCHECKED)
    }

    fun pathValue(hops: String, country: String?) = listOfNotNull(hops, country?.takeIf(String::isNotBlank)).joinToString(" · ") + " ›"

    /** «↑ 2 КБ/с ↓ 50 КБ/с» */
    fun pair(up: String, down: String) = "↑ $up ↓ $down"

    const val JOURNAL_ROW = "Журнал запросов ›"
    const val ATTENTION_LESS = "Свернуть"
    fun attentionMore(n: Int) = "Ещё $n"

    // Hold and failure on the home (the status strip has its own short forms in [StatusWords]).
    const val HOLDING = "Нет связи · ищем выход"
    const val FAILED = "Не удалось подключиться"
    const val OTHER_FOLDER = "Конфиг из другой папки"
    const val TURN_OFF = "Выключить VPN"
    const val TURN_OFF_PROXY = "Выключить прокси"
    const val TURN_OFF_NOTE = "Если выключить VPN, LerNET прекратит попытки восстановить связь."
    const val RETRY = "Повторить"
    const val OTHER_CONFIG = "Другой конфиг"
    const val DETAILS = "Подробнее"
    const val HIDE_DETAILS = "Скрыть"
    const val PROXY_NOTE = "В режиме прокси через LerNET идут только приложения, в которых он указан. Адрес и пароль доступны в настройках."
}

/** Byte counts and speeds in the same units on both platforms: Б, КБ, МБ, ГБ with one decimal from КБ up. */
object TrafficUnits {
    fun bytes(value: Long): String {
        val v = value.coerceAtLeast(0)
        return when {
            v >= 1L shl 30 -> one(v / (1L shl 30).toDouble()) + " ГБ"
            v >= 1L shl 20 -> one(v / (1L shl 20).toDouble()) + " МБ"
            v >= 1024L -> one(v / 1024.0) + " КБ"
            else -> "$v Б"
        }
    }

    fun rate(bytesPerSecond: Long): String = bytes(bytesPerSecond) + "/с"

    /** «1,5»; «2» without «,0». Russian decimal comma whatever the system locale is. */
    private fun one(x: Double): String {
        val tenths = Math.round(x * 10)
        return if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10},${tenths % 10}"
    }
}

/** The one-line connection status above secondary screens and pages (audit G1), the same on both platforms. */
object StatusWords {
    const val CONNECTED = "Подключено"
    fun connected(profile: String?, dnsOk: Boolean) =
        listOfNotNull(CONNECTED, profile?.takeIf(String::isNotBlank), DNS_OK.takeIf { dnsOk }).joinToString(" · ")
    const val DNS_OK = "DNS работает"
    const val CONNECTING = "Подключаемся…"
    const val RECONNECTING = "Переподключаемся…"
    const val OFF = "Отключено"
    const val FAILED = "Не удалось подключиться"
    const val NO_LINK_HELD = "Нет связи · ищем выход"
    const val HOLD = "Серверы не отвечают · проверим снова"
    const val JAMMED = "Ответы задерживаются · держим подключение"
    const val NO_REPLY = "Нет ответа через VPN"

    /** Short label when Expert owns the link (tray / notification title). */
    const val EXPERT = "Эксперт"
    const val EXPERT_WAIT = "Своя схема · ждём сеть"
    const val EXPERT_CHECK = "Своя схема · проверяем выход"
    const val EXPERT_APPLY = "Своя схема · применяем изменения"
    const val EXPERT_FAULT = "Своя схема · есть сбой"

    /** Tray tooltip and notification titles: «LerNET · …». */
    fun chrome(status: String) = "LerNET · $status"
}

/**
 * The one line under a config in the phone's drawer and in the narrow Windows column, the same words on both:
 * «Работает · 142 мс», «Сервер отвечает · 38 мс», «Через VPN не работает», «Сервер не отвечает».
 * No protocol names: the plain mode does not speak TCP or VLESS.
 */
object ConfigCheckWords {
    enum class Tone { OK, BAD, NEUTRAL }

    data class Line(val text: String, val tone: Tone, val compactText: String = text)

    const val CHECKING = "Проверяем…"

    fun line(
        checking: Boolean,
        budgetWaitMs: Long?,
        serverOk: Boolean,
        serverMs: Long?,
        serverChecked: Boolean,
        tunnelMs: Long?,
        tunnelFailed: Boolean,
    ): Line? = when {
        budgetWaitMs != null -> Line(
            BudgetNotice.short(budgetWaitMs), Tone.NEUTRAL,
            BudgetNotice.clock(budgetWaitMs)
        )
        checking -> Line(CHECKING, Tone.NEUTRAL)
        tunnelMs != null -> Line("Работает · $tunnelMs мс", Tone.OK, "VPN · $tunnelMs мс")
        tunnelFailed -> Line("Через VPN не работает", Tone.BAD, "Сбой VPN")
        serverOk -> Line(
            serverMs?.let { "Сервер отвечает · $it мс" } ?: "Сервер отвечает", Tone.NEUTRAL,
            serverMs?.let { "$it мс" } ?: "Отвечает"
        )
        serverChecked -> Line("Сервер не отвечает", Tone.BAD, "Нет ответа")
        else -> null
    }
}

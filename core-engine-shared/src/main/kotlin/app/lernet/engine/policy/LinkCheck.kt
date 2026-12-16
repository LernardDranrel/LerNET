package app.lernet.engine.policy

/**
 * «Проверить связь» — one algorithm for Android and Windows, on top of the handshake budget.
 *
 * Every step that opens a connection takes the budget first (of the active server when it goes through the
 * VPN, of the checked server when it goes straight to it), and checks run one by one with a random pause
 * (BackupRotation.buttonGapMs). No gentle step starts a second core: a full path through another config is
 * measured only by a conscious «Полная проверка» (DIAGNOSTIC) or when the user switches/connects to it.
 *
 * With the VPN on, «До сервера» for a non-active config is always a direct dial (outside the tunnel).
 * Checking another config through the live tunnel would only prove the *active* path still works.
 */
object LinkCheck {
    /** One step's limit; the same as the tunnel checks of the monitor. */
    const val TIMEOUT_MS: Int = TunnelProbeSchedule.CHECK_TIMEOUT_MS.toInt()

    /** A separate handshake is an explicit user choice. */
    enum class Intensity {
        GENTLE,
        FULL,
    }

    const val GENTLE_LABEL = "Проверить"
    const val FULL_LABEL = "Полная проверка"
    const val FULL_CONFIRM_TITLE = "Полная проверка пути?"
    const val FULL_CONFIRM_BODY =
        "Откроется отдельное подключение к серверу (ещё одно рукопожатие). " +
            "Нужно только для диагностики, когда щадящей проверки мало. Продолжить?"
    const val FULL_CONFIRM = "Проверить полностью"

    enum class Plan {
        /** One fresh request to the check address through the running VPN. */
        RUNNING_VPN,

        /** Not measured now: the full path of another config is checked on switching to it. */
        ON_SWITCH,

        /** Not measured now: checked when the user connects. */
        ON_CONNECT,

        /** Conscious full check: temporary core / full path for this config (extra handshake). */
        DIAGNOSTIC,
    }

    /** A user check of a spare cassette goes directly to that endpoint. Platform code handles TCP vs UDP. */
    fun plan(active: Boolean, vpnRunning: Boolean, intensity: Intensity = Intensity.GENTLE): Plan = when {
        active && vpnRunning -> Plan.RUNNING_VPN
        intensity == Intensity.FULL -> Plan.DIAGNOSTIC
        vpnRunning -> Plan.ON_SWITCH
        else -> Plan.ON_CONNECT
    }

    /** The words under «Интернет через VPN» when it was not measured, the same on both platforms. */
    fun notMeasured(fullPath: Plan): String? = when (fullPath) {
        Plan.RUNNING_VPN, Plan.DIAGNOSTIC -> null
        Plan.ON_SWITCH -> "Проверим при переключении"
        Plan.ON_CONNECT -> "Проверим при подключении"
    }
}

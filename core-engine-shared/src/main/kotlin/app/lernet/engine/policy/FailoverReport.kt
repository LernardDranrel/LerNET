package app.lernet.engine.policy

/** One config tried during a folder failover, with the plain reason it was not used. */
data class FailoverAttempt(val name: String, val reason: String, val atMs: Long, val profileId: String? = null)

/** Only describe protection the platform actually reported for the current session. */
enum class TrafficBoundary(val description: String, val attention: Boolean = false) {
    PROXY("Через прокси работают только приложения, в которых он указан. Другие соединения LerNET не блокирует."),
    ANDROID_ON("Android подтвердил блокировку соединений без VPN."),
    ANDROID_OFF("Блокировка без VPN выключена. При остановке VPN приложения могут выйти в сеть напрямую.", true),
    ANDROID_UNKNOWN("Android не подтвердил блокировку соединений без VPN. Проверьте её в системных настройках.", true),
    WINDOWS_ACTIVE("Windows применяет защиту LerNET для подключений вне VPN."),
    WINDOWS_CLOSED("Доступ к сети ограничен, пока LerNET восстанавливает адаптер VPN."),
    WINDOWS_OFF("Защита вне VPN выключена. При остановке туннеля возможен прямой доступ в сеть.", true),
    WINDOWS_UNCONFIRMED("Windows не подтвердила защиту вне VPN. Возможен прямой доступ в сеть.", true),
}

data class FailoverReport(
    val groupName: String?,
    val attempts: List<FailoverAttempt>,
    val nextRetry: String?,
    val groupId: String? = null,
) {
    companion object {
        const val MAX_ROWS = 8

        /** Latest result per config, so a repeated pass updates rows instead of growing the list. */
        fun merge(
            previous: FailoverReport?,
            groupName: String?,
            fresh: List<FailoverAttempt>,
            nextRetry: String?,
            groupId: String? = null
        ): FailoverReport {
            val old = previous?.takeIf {
                if (groupId == null) it.groupId == null && it.groupName == groupName else it.groupId == groupId
            }?.attempts.orEmpty()
            val latest = (old + fresh).asReversed().distinctBy { (it.profileId != null) to (it.profileId ?: it.name) }
            return FailoverReport(groupName, latest.take(MAX_ROWS).asReversed(), nextRetry, groupId)
        }
    }
}

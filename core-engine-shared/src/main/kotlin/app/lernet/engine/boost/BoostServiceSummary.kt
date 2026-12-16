package app.lernet.engine.boost

/** The button, full report and system notification must agree even when services differ. */
class BoostServiceSummary internal constructor(statuses: Collection<BoostServiceStatus>) {
    enum class State { SWITCH_ERROR, BLOCKED, NO_RESERVE, CHECKING, RESERVE, NORMAL }

    val state: State
    val reserves: Int
    val allOnline: Boolean

    init {
        val phases = statuses.map { it.phase }
        reserves = phases.count { it == BoostPhase.RESERVE }
        allOnline = phases.isNotEmpty() && phases.all { it == BoostPhase.ONLINE }
        state = when {
            BoostPhase.SWITCH_ERROR in phases -> State.SWITCH_ERROR
            BoostPhase.BLOCKED in phases -> State.BLOCKED
            BoostPhase.NO_RESERVE in phases -> State.NO_RESERVE
            BoostPhase.CHECKING in phases || BoostPhase.DEGRADED in phases -> State.CHECKING
            reserves > 0 -> State.RESERVE
            else -> State.NORMAL
        }
    }

    /** Never include hosts, service names or profile IDs in a notification. */
    val description: String?
        get() = when (state) {
            State.SWITCH_ERROR -> "не удалось сменить выход"
            State.BLOCKED -> "часть сервисов заблокирована"
            State.NO_RESERVE -> "нет рабочего резерва"
            State.CHECKING -> "проверяем выходы"
            State.RESERVE -> "на резерве $reserves"
            State.NORMAL -> null
        }
}

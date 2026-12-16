package app.lernet.engine.expert

import app.lernet.engine.policy.ExpertExitCommand
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.TunIdentity

/** One instance for each acknowledged manifest. The engine holds its session
 * mutex while dispatching, including while the native operation completes. */
internal class NativeExitCommands(
    private val session: ExpertNativeSession,
    private val ack: ExpertNativeAck,
    private val identity: TunIdentity,
    private val tags: Map<ExpertExitKey, String>,
) {
    private val orders = mutableMapOf<ExpertExitKey, Long>()

    private fun checkedTag(key: ExpertExitKey, command: ExpertExitCommand): String {
        command.checkCurrent(identity, ack.revision, orders[key] ?: 0L)
        val tag = tags[key] ?: error("Выход отсутствует в действующей схеме.")
        orders[key] = command.order
        return tag
    }

    fun wake(key: ExpertExitKey, command: ExpertExitCommand) = session.wakeExit(ack, checkedTag(key, command))
    fun recover(key: ExpertExitKey, command: ExpertExitCommand) = session.recoverExit(ack, checkedTag(key, command))
    fun sleep(key: ExpertExitKey, command: ExpertExitCommand) = session.sleepExit(ack, checkedTag(key, command))
}

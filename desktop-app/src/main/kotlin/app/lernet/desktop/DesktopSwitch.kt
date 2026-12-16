package app.lernet.desktop

import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.text.UserText
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Revalidate the exact source both before the expensive preview and at the durable commit. */
internal class DesktopSwitch(
    private val liveSession: DesktopSession,
    private val workers: DesktopWorkers,
    private val assembly: DesktopAssembly,
    val restriction: () -> String?,
    private val advanceIntent: (QuickAttempt?) -> Long,
    private val launch: (QuickAttempt?, StoredState, WindowsSimpleConnection?) -> Unit,
    private val failed: (String) -> Unit,
) {
    private val shelf = liveSession.shelf
    private val mutable = shelf.mutable
    private val state = liveSession.state
    private val connectLock = liveSession.lock
    private val tunnel = liveSession.tunnel

    fun select(choice: WindowsSelection, quick: QuickAttempt? = null) = Change(choice, null, quick).run()
    fun apply(offer: WindowsRestart) = Change(null, offer, null).run()

    internal fun offerSavedRoutes(owner: String, rules: List<StoredRule>): WindowsRouteApply? {
        val source = synchronized(connectLock) {
            liveSession.active?.takeIf {
                liveSession.wants(it.intentGeneration) && tunnel.captureRunningLaunch() === it.launch
            }
        } ?: return null
        val saved = state.value.saved
        if (saved.rules.filter { it.profileId == owner } != rules) return null
        return runCatching { WindowsRouteApply.offer(source, saved, owner) }.getOrNull()
    }

    fun restartAllowed(offer: WindowsRestart): Boolean {
        if (workers.launching ||
            state.value.waitingForNetwork ||
            restriction() != null ||
            !offer.canApply(
                liveSession.active, tunnel.captureRunningLaunch(), liveSession.generation.get(),
                liveSession.wants(offer.generation), state.value.saved
            )
        ) {
            return false
        }
        val member = offer.saved.profiles.firstOrNull { it.id == offer.source.profileId } ?: return false
        // Saving Boost or a diagram cannot implicitly confirm a different pending run mode.
        return liveSession.effectiveMode(member) == (if (offer is WindowsModeApply) offer.mode else offer.source.mode)
    }

    fun applySavedRoutes(offer: WindowsRouteApply) = apply(offer)

    private inner class Change(
        private val choice: WindowsSelection?,
        private val offer: WindowsRestart?,
        private val quick: QuickAttempt?,
    ) {
        private val expected = choice?.generation ?: requireNotNull(offer).generation
        private var ticket = expected

        private fun changed(): Boolean {
            val reason = "Сеанс или источник изменился. Переключение отменено."
            quick?.refuse(reason)
            shelf.showMessage(reason)
            return false
        }

        private fun permitted(): Boolean {
            if (workers.launching || liveSession.generation.get() != expected) return false
            if (choice != null && !liveSession.choiceCurrent(choice)) return false
            if (offer != null && !restartAllowed(offer)) return false
            return !liveSession.expertReserved.value && restriction() == null
        }

        private fun reserve(): Boolean? = synchronized(connectLock) {
            if (workers.changing || !permitted() || state.value.connectionWork == ConnectionWork.STOPPING) return null
            workers.startSwitch()
            liveSession.activeOrRecovering(tunnel.state.value).also { active ->
                if (active) {
                    mutable.update {
                        it.copy(
                            connectionWork = ConnectionWork.PREPARING,
                            connectionError = null, message = "Переключаем подключение"
                        )
                    }
                }
            }
        }

        fun run(): Boolean {
            val restart = reserve() ?: return changed()
            if (!restart) {
                try {
                    return applySelection(false)
                } finally {
                    workers.finishSwitch()
                }
            }
            thread(name = "lernet-windows-switch", isDaemon = true) {
                try {
                    applySelection(true)
                } catch (error: Exception) {
                    val reason = UserText.of(error, "Не удалось переключить подключение")
                    quick?.refuse(reason)
                    synchronized(connectLock) {
                        if (ticket == liveSession.generation.get()) failed(reason)
                    }
                } finally {
                    workers.finishSwitch()
                }
            }
            return true
        }

        private fun validPreview(): Boolean {
            val proposed = choice?.updated ?: requireNotNull(offer).saved
            val valid = runCatching { assembly.preview(proposed.selectedProfileId, proposed).isValid }.getOrDefault(false)
            if (!valid) {
                val reason = "Проверьте конфиг и его схему. Текущее подключение оставлено без изменений."
                quick?.refuse(reason)
                shelf.showMessage(reason)
            }
            return valid
        }

        private fun confirm(restart: Boolean): StoredState? = synchronized(shelf) {
            if (!permitted() || restart != liveSession.activeOrRecovering(tunnel.state.value)) return null
            if (choice != null && choice.updated != choice.before && !shelf.change { choice.updated }) {
                quick?.refuse(state.value.message)
                return null
            }
            state.value.saved
        }

        private fun applySelection(restart: Boolean): Boolean {
            if (restart && !validPreview()) return false
            return synchronized(connectLock) {
                val confirmed = confirm(restart)
                if (confirmed == null) {
                    if (liveSession.generation.get() != expected || !permitted()) changed()
                    return@synchronized false
                }
                // Invalidate the old monitor only after the new selection is durably saved.
                if (restart || quick != null) {
                    ticket = advanceIntent(quick)
                    if (restart) {
                        liveSession.desired = false
                        check(tunnel.stop(waitForExit = true)) { "Не удалось остановить предыдущее подключение" }
                    }
                    val reapply = offer?.takeUnless { it is WindowsModeApply }?.source
                    launch(quick, confirmed, reapply)
                }
                true
            }
        }
    }
}

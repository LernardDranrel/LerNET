package app.lernet.ui.controls

import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostInventory
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.policy.VpnStatus

/** The selected source, saved preference and installed Boost plan may all differ. */
data class BoostSession(
    val selectedFolderId: String? = null,
    val status: VpnStatus = VpnStatus.OFF,
    val expert: Boolean = false,
    val launch: BoostLaunch? = null,
    val savedExits: SavedBoostExits? = null,
) {
    /** A last event can arrive while a different folder or the Expert already owns the panel. */
    fun quickSummary(activity: BoostActivity?): String? = selectedFolderId?.let { current(it, activity)?.summary() }
}

/** The native attempt also changes during an automatic recovery under the same user request. */
data class BoostLaunch(val attempt: Long?, val epoch: Long = 0L)

/** Everything displayed when a user opens a folder or reviews its connection settings. */
internal data class BoostSetup(
    val name: String,
    val folderId: String,
    val members: List<Pair<String, String>>,
    val draft: FolderConnection,
    val saved: FolderConnection = draft,
    val autoSwap: Boolean = false,
    val savedAutoSwap: Boolean = autoSwap,
    val inventory: BoostInventory? = null,
) {
    val names = members.toMap()
    val settings get() = draft.boost
    val dirty get() = draft != saved || autoSwap != savedAutoSwap
    val problem = settings.validationError()

    fun readingSelection(session: BoostSession, state: BoostActivity?): Boolean =
        session.savedExits != null && members.isNotEmpty() && inventory == null &&
            (settings.enabled || saved.boost.enabled || state?.resetFailed == true)

    private fun hasReserve(session: BoostSession): Boolean {
        if (!settings.enabled || names.size < 2) return false
        if (session.savedExits == null) return true
        return inventory != null && inventory.eligible >= 2
    }

    fun canChoose(session: BoostSession): Boolean {
        if (session.expert || session.selectedFolderId == folderId || problem != null) return false
        if (!hasReserve(session)) return false
        return session.status in setOf(VpnStatus.OFF, VpnStatus.FAILED) || session.transition() == null
    }

    fun canRestart(session: BoostSession, state: BoostActivity?): Boolean {
        if (session.expert || session.selectedFolderId != folderId || session.transition() != null || problem != null) return false
        // Neither platform can reconfigure a running proxy after the original primary has been replaced.
        return when {
            readingSelection(session, state) || inventory?.primaryChanged == true -> false
            state?.resetFailed == true -> names.isNotEmpty()
            !hasReserve(session) -> false
            inventory != null && (inventory.additional.isNotEmpty() || inventory.changed.isNotEmpty()) -> true
            else -> state?.installed?.matches(draft, names.keys) != true || state.pauseReason != null
        }
    }

    override fun toString() = "BoostSetup(members=${names.size}, edited=$dirty)"
}

/** The review retains the original action, even if a newer screen model arrives before the tap. */
internal class BoostReview(val setup: BoostSetup, session: BoostSession, val submit: () -> Unit) {
    private val launch = session.launch
    private val selection = session.savedExits

    fun current(next: BoostSetup, session: BoostSession): Boolean {
        if (launch != session.launch || setup.copy(inventory = null) != next.copy(inventory = null)) return false
        return selection === session.savedExits || setup.inventory?.sameSelection(next.inventory) == true
    }
}

internal class BoostAction(val restart: Boolean, val accept: () -> Unit) {
    val tag get() = if (restart) "boost-reconnect" else "boost_choose_folder"

    fun label(dirty: Boolean) = when {
        restart && dirty -> "Сохранить и переподключиться"
        restart -> "Переподключить папку"
        dirty -> "Сохранить и выбрать папку"
        else -> "Выбрать папку на пульте"
    }
}

internal class BoostChanges(
    val save: () -> Unit,
    val choose: (() -> Unit)?,
    val reconnect: (() -> Unit)?,
    val openSettings: (() -> Unit)? = null,
)

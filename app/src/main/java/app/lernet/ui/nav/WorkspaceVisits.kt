package app.lernet.ui.nav

import android.R as AndroidR
import androidx.annotation.StringRes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import app.lernet.R
import app.lernet.ui.config.ConfigEditorViewModel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.importcfg.ImportViewModel
import app.lernet.ui.routes.RouteEditorViewModel

/** Navigation outside the active page must respect the same draft as the Back button.
 * A later popUpTo(Home) would otherwise remove a hidden editor without warning. */
internal class WorkspaceVisits(
    private val nav: NavHostController,
    private val owner: NavBackStackEntry?,
    private val protection: () -> Protection?,
) {
    enum class Protection(@param:StringRes @get:StringRes val title: Int, @param:StringRes @get:StringRes val body: Int) {
        IMPORT(R.string.import_unsaved_title, R.string.import_unsaved_body),
        CONFIG(R.string.cfg_unsaved_title, R.string.cfg_unsaved_body),
        ROUTES(R.string.routes_unsaved_title, R.string.routes_unsaved_body),
        BUSY(R.string.workspace_busy_title, R.string.workspace_busy_body),
    }

    private class Visit(val route: String, val tab: Boolean, val replaceEditor: Boolean, val arrived: () -> Unit)
    private class Offer(val reason: Protection, val visit: Visit)
    private var question by mutableStateOf<Offer?>(null)
    private fun current() = owner != null && nav.currentBackStackEntry === owner

    private fun NavBackStackEntry.editorAddress(): String? = when (destination.route) {
        Dest.Config.route -> arguments?.getString(PROFILE_ID_ARGUMENT)?.let(Dest.Config::of)
        Dest.Routes.route -> arguments?.getString(PROFILE_ID_ARGUMENT)?.let(Dest.Routes::of)
        Dest.Import.route -> Dest.Import.of(arguments?.getString(Dest.Import.FOLDER))
        else -> null
    }

    private fun String.screenName() = substringBefore('/').substringBefore('?')

    fun open(route: String, tab: Boolean = false, arrived: () -> Unit = {}) {
        if (!current() || question != null) return
        val editing = owner?.editorAddress()
        if (editing == route) return arrived()
        val visit = Visit(route, tab, editing != null && editing.screenName() == route.screenName(), arrived)
        val reason = protection()
        if (reason != null) {
            question = Offer(reason, visit)
        } else {
            enter(visit, discard = false)
        }
    }

    private fun enter(visit: Visit, discard: Boolean) {
        if (!current()) return
        if (visit.tab && visit.route == Dest.Home.route) {
            nav.popBackStack(Dest.Home.route, false)
        } else {
            nav.navigate(visit.route) {
                if (visit.tab) {
                    popUpTo(Dest.Home.route)
                } else if (discard || visit.replaceEditor) {
                    popUpTo(requireNotNull(owner).destination.id) { inclusive = true }
                }
                // Single-top keeps the ViewModelStore when only the arguments change.
                // A different cassette, owner or import folder must acquire a fresh draft,
                // even if popping a discarded draft exposes an older editor underneath.
                launchSingleTop = !discard && !visit.replaceEditor
            }
        }
        visit.arrived()
    }

    private fun accept(offered: Offer) {
        if (offered !== question || !current()) return
        question = null
        // Saving may have started while an action from a previous frame was still queued.
        val now = protection()
        if (now != null && now != offered.reason) {
            question = Offer(now, offered.visit)
        } else if (now != Protection.BUSY) {
            enter(offered.visit, discard = now != null)
        }
    }

    @Composable fun Confirmation() {
        val offer = question ?: return
        val close = { if (question === offer) question = null }
        val busy = offer.reason == Protection.BUSY
        InstrumentDialog(
            close, title = { Text(stringResource(offer.reason.title)) },
            scroll = rememberScrollState(),
            text = { Text(stringResource(offer.reason.body)) },
            dismissButton = if (busy) {
                null
            } else {
                (
                    {
                        InstrumentKey(close, Modifier.testTag("workspace_stay")) { Text(stringResource(R.string.cancel)) }
                    }
                    )
            },
            confirmButton = {
                if (busy) {
                    InstrumentKey(close, Modifier.testTag("workspace_wait")) { Text(stringResource(AndroidR.string.ok)) }
                } else {
                    InstrumentAuxKey({ accept(offer) }, Modifier.testTag("workspace_discard")) {
                        Text(stringResource(R.string.routes_leave), color = LightGuide.problem)
                    }
                }
            }
        )
    }
}

/** Read the current view model on activation, without recomposing the whole workspace on every keystroke. */
@Composable
internal fun rememberWorkspaceVisits(nav: NavHostController, entry: NavBackStackEntry?): WorkspaceVisits {
    val read: () -> WorkspaceVisits.Protection? = when (entry?.destination?.route) {
        Dest.Config.route -> hiltViewModel<ConfigEditorViewModel>(requireNotNull(entry))::protection
        Dest.Routes.route -> hiltViewModel<RouteEditorViewModel>(requireNotNull(entry))::protection
        Dest.Import.route -> hiltViewModel<ImportViewModel>(requireNotNull(entry))::protection
        else -> ({ null })
    }
    return remember(nav, entry) { WorkspaceVisits(nav, entry, read) }
}

private fun ConfigEditorViewModel.protection(): WorkspaceVisits.Protection? {
    val current = state.value
    return when {
        current.busy -> WorkspaceVisits.Protection.BUSY
        current.dirty -> WorkspaceVisits.Protection.CONFIG
        else -> null
    }
}

private fun RouteEditorViewModel.protection(): WorkspaceVisits.Protection? {
    val current = state.value
    return when {
        current.saving -> WorkspaceVisits.Protection.BUSY
        !current.loading && !current.routesLocked && !current.saved -> WorkspaceVisits.Protection.ROUTES
        else -> null
    }
}

private fun ImportViewModel.protection(): WorkspaceVisits.Protection? {
    val current = state.value
    return when {
        current.busy -> WorkspaceVisits.Protection.BUSY
        current.reading || current.input.isNotBlank() || current.displayName.isNotBlank() -> WorkspaceVisits.Protection.IMPORT
        else -> null
    }
}

package app.lernet.ui.home

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.LibraryItem
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.text.ShelfCheck
import app.lernet.ui.controls.LibraryResults
import app.lernet.ui.controls.rememberLibraryResults

/** Focus and results have different lifetimes. Dismissing the keyboard can uncover matches while the query stays active. */
internal class DrawerSearch(
    queryState: MutableState<String>,
    filterState: MutableState<LibraryFilter>,
    activeState: MutableState<Boolean>,
    private val focus: FocusManager,
    private val keyboard: SoftwareKeyboardController?,
) {
    var query by queryState
    var filter by filterState
    var searching by activeState
    var requestSearchFocus by mutableStateOf(false)
    val searchFocus = FocusRequester()
    val dismissFocus = FocusRequester()
    var searchFocused by mutableStateOf(false)

    fun start() {
        searching = true
        requestSearchFocus = true
    }

    fun showKeyboard() {
        searchFocus.requestFocus()
        keyboard?.show()
        requestSearchFocus = false
    }

    fun dismissInput() {
        if (searching) {
            keyboard?.hide()
            focus.clearFocus(force = true)
        }
        requestSearchFocus = false
    }

    fun finishSearch() {
        dismissInput()
        searching = false
        query = ""
        filter = LibraryFilter.ALL
    }
}

@Composable
internal fun rememberDrawerSearch(visible: Boolean): DrawerSearch {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val queryState = rememberSaveable { mutableStateOf("") }
    val filterState = rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    val activeState = rememberSaveable { mutableStateOf(false) }
    val search = remember(focus, keyboard) { DrawerSearch(queryState, filterState, activeState, focus, keyboard) }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var sawSearchKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(visible, search.searching, imeVisible) {
        with(search) {
            if (!visible) {
                finishSearch()
            } else if (searching && searchFocused && sawSearchKeyboard && !imeVisible) {
                if (query.isBlank() && filter == LibraryFilter.ALL) finishSearch() else dismissInput()
            }
            sawSearchKeyboard = visible && searching && imeVisible
        }
    }
    return search
}

internal fun ProfileProbe?.shelfCheck(): ShelfCheck = when {
    this == null || interrupted -> ShelfCheck.UNMEASURED
    else -> ShelfCheck.of(running, reachable, if (tunnelChecked) tunnelMs != null else null)
}

@Composable
internal fun DrawerScope.results(): LibraryResults {
    val probes = catalog.probes
    val inventory = remember(profiles, groups) {
        val folders = groups.flatMap { group -> group.profileIds.map { it to group } }.toMap()
        profiles.map { profile ->
            val owner = folders[profile.id]
            LibraryItem(
                profile.id, profile.name, names.owner(profile.id), owner?.connection?.countries?.get(profile.id),
                SubscriptionFolders.owned(profile.subscriptionUrl), profile.selectedOutbound(), names.profiles[profile.id]
            )
        }
    }
    val failed = remember(probes) {
        probes.filterValues {
            val check = it.shelfCheck()
            check == ShelfCheck.SERVER_DOWN || check == ShelfCheck.PATH_DOWN
        }.keys
    }
    return rememberLibraryResults(inventory, search.query, search.filter, failed, window.visible && search.searching, names.folders)
}

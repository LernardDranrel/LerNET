package app.lernet.ui.diag

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.engine.live.LiveConn
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.JournalSelection
import app.lernet.ui.controls.JournalTape
import kotlinx.coroutines.flow.Flow

internal class DiagNavigation(
    val onBack: () -> Unit,
    val onOpenNetwork: () -> Unit = {},
    val onOpenTrace: (() -> Unit)? = null,
    val onCheckSite: ((SiteObservation) -> Unit)? = null,
)

internal class JournalSource(
    val events: Flow<DiagEvent>,
    val readSessionJournal: suspend () -> List<String> = { emptyList() },
    val exitNames: () -> SiteExitNames? = { null },
)

/** Only the search and active page survive recreation. Request details always belong to this session. */
internal class JournalSession(
    val deck: JournalTape,
    val listState: LazyListState,
    val selection: JournalSelection<LiveConn>,
    query: MutableState<String>,
    filter: MutableState<JournalFilter>,
    technical: MutableState<Boolean>,
    logQuery: MutableState<String>,
) {
    var query by query
    var filter by filter
    var technical by technical
    var logQuery by logQuery
    var related by mutableStateOf<JournalRelation?>(null)
    var copyOptions by mutableStateOf(false)
    var clear by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)

    val filtering: Boolean
        get() = query.isNotEmpty() || filter != JournalFilter.ALL || deck.moment != null || related != null

    fun show(match: JournalRelation?) {
        query = ""
        filter = JournalFilter.ALL
        deck.focus(null)
        related = match
    }

    fun jump() {
        clear = false
        copyOptions = false
        related = null
        query = ""
        filter = JournalFilter.ALL
        selection.close()
        technical = false
    }
}

@Composable
internal fun rememberJournalSession(deck: JournalTape): JournalSession {
    val listState = rememberLazyListState()
    val query = rememberSaveable { mutableStateOf("") }
    val filter = rememberSaveable { mutableStateOf(JournalFilter.ALL) }
    val technical = rememberSaveable { mutableStateOf(false) }
    val logQuery = rememberSaveable { mutableStateOf("") }
    val session = remember(deck, listState) {
        JournalSession(deck, listState, JournalSelection(), query, filter, technical, logQuery)
    }
    BackHandler(enabled = session.technical) { session.technical = false }
    LaunchedEffect(session.related) { if (session.related != null) session.listState.scrollToItem(0) }
    LaunchedEffect(deck.pendingJump) {
        if (deck.pendingJump) {
            session.jump()
            session.listState.scrollToItem(0)
            deck.jumped()
        }
    }
    return session
}

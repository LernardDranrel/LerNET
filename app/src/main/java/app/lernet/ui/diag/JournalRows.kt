package app.lernet.ui.diag

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.text.JournalWords

/** One lookup table for row labels, package search and the pinned details sheet. */
internal class JournalRows(
    val visible: List<LiveConn>,
    val faces: JournalFaces,
    val title: (LiveConn) -> String,
) {
    fun tape(source: JournalSource): ConnectionTape? {
        val names = source.exitNames()
        return ConnectionTape.capture(
            visible.mapNotNull { row -> row.siteObservation()?.let { names?.apply(it) ?: it } }
        )
    }
}

@Composable
internal fun JournalSession.rememberRows(rows: List<LiveConn>, pinned: LiveConn?): JournalRows {
    val owners = rememberJournalFaces(rows, pinned)
    val moment = deck.moment
    val system = stringResource(R.string.diag_system)
    val shared = stringResource(R.string.journal_shared_uid)
    fun title(row: LiveConn): String = when (val face = owners.face(row)) {
        is AppFace.Installed -> face.label
        AppFace.System -> system
        AppFace.Unknown -> JournalWords.UNKNOWN_APP
        is AppFace.Shared -> shared.format(face.uid)
        is AppFace.Uid -> JournalWords.uidLabeled(face.uid)
        is AppFace.Pid -> "pid ${face.pid}"
    }
    fun searchTitle(row: LiveConn): String = when (val face = owners.face(row)) {
        is AppFace.Installed -> "${face.label} ${face.packageName}"
        is AppFace.Shared -> title(row) + face.candidates.joinToString(" ") { " ${it.label} ${it.packageName}" }
        else -> title(row)
    }
    val visible = remember(rows, query, filter, moment, owners, system, shared, related) {
        rows.filter {
            moment?.includes(it.createdAt) != false &&
                related?.matches(relatedFields(it)) != false &&
                journalMatches(it, if (query.isBlank()) "" else searchTitle(it), query, filter)
        }
    }
    return JournalRows(visible, owners, ::title)
}

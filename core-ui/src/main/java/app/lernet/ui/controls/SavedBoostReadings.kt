package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.lernet.engine.boost.BoostProbeIndex
import app.lernet.engine.boost.SavedBoostExits

/** Loading a new reference must never show the previous library's ranking for a frame. */
@Composable
internal fun savedBoostReadings(
    library: SavedBoostExits?,
    index: BoostProbeIndex,
    members: List<Pair<String, String>>,
): Map<String, String?> {
    if (library == null) return emptyMap()
    val needed = remember(index, members) { index.measuredMembers(members) }
    if (needed.isEmpty()) return emptyMap()
    return key(library, needed) {
        val unknown = remember { needed.associateWith<String, String?> { null } }
        produceState(initialValue = unknown) {
            value = library.fingerprints(needed)
        }.value
    }
}

package app.lernet.ui.controls

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Follow a row while it is visible to the collector. Eviction or ID reuse seals the last
 * rendered reading. The frozen traffic summary supplies its own reading from the outset.
 * No request data is written to saved state or the filesystem. */
class JournalSelection<T : Any>(initialId: String? = null) {
    private class Pick<T>(val id: String, var last: T?, var frozen: Boolean)
    private var pick by mutableStateOf(initialId?.let { Pick<T>(it, null, false) })
    val id: String? get() = pick?.id

    fun open(id: String, row: T, frozen: Boolean = false) {
        pick = Pick(id, row, frozen)
    }
    fun close() {
        pick = null
    }

    data class Reading<T>(val row: T, val frozen: Boolean)

    @Composable
    fun reading(live: T?, sameRequest: (T, T) -> Boolean): Reading<T>? {
        val selected = pick ?: return null
        val last = selected.last
        val frozen = selected.frozen || last != null && (live == null || !sameRequest(last, live))
        val row = (if (frozen) last else live) ?: return null
        // Discarded recompositions cannot advance a record the user has not seen.
        SideEffect {
            selected.last = row
            selected.frozen = frozen
        }
        return Reading(row, frozen)
    }
}

private val requestDate = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm:ss", Locale.ROOT)

@Composable
fun JournalReadingStamp(startedAt: Long, frozen: Boolean) {
    val zone = ZoneId.systemDefault()
    val time = remember(startedAt, zone) {
        startedAt.takeIf { it > 0L }?.let { requestDate.format(Instant.ofEpochMilli(it).atZone(zone)) }
    }
    if (!frozen && time == null) return
    Column {
        if (time != null) {
            Text(
                "Начало · $time", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (frozen) {
            Text(
                "Снимок записи. Данные больше не обновляются.", Modifier.testTag("journal_snapshot"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

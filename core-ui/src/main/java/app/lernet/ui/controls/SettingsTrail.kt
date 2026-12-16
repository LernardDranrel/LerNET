package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** A short path through the related settings links. Only public panel ids and scroll offsets are saved. */
@Stable
class SettingsTrail private constructor(initial: List<Stop>) {
    private data class Stop(val panel: SettingPanel?, val offset: Int = 0)
    private var stops by mutableStateOf(initial)

    constructor() : this(listOf(Stop(null)))

    var returnTo by mutableStateOf<SettingPanel?>(null)
        private set
    val panel get() = stops.last().panel
    val previous get() = stops.dropLast(1).lastOrNull()?.panel
    val offset get() = stops.last().offset

    fun open(target: SettingPanel, fromOffset: Int) {
        if (panel == target) return
        val existing = stops.indexOfFirst { it.panel == target }
        stops = if (existing >= 0) {
            stops.take(existing + 1)
        } else {
            stops.dropLast(1) + stops.last().copy(offset = fromOffset.coerceAtLeast(0)) + Stop(target)
        }
    }

    fun back() {
        if (panel == null) return
        returnTo = panel
        stops = stops.dropLast(1)
    }

    internal fun encode() = stops.map { "${it.panel?.screenId.orEmpty()}:${it.offset}" }

    companion object {
        private fun decode(record: String, first: Boolean): Stop? {
            val key = record.substringBefore(':')
            val offset = record.substringAfter(':').toIntOrNull()?.takeIf { it >= 0 } ?: return null
            if (first && key.isEmpty()) return Stop(null, offset)
            val panel = SettingPanel.entries.firstOrNull { it.screenId == key } ?: return null
            return Stop(panel, offset)
        }

        internal fun restore(saved: List<String>): SettingsTrail {
            val stops = mutableListOf<Stop>()
            for (record in saved.take(SettingPanel.entries.size + 1)) {
                val stop = decode(record, stops.isEmpty())?.takeUnless { next -> stops.any { it.panel == next.panel } } ?: break
                stops += stop
            }
            return if (stops.firstOrNull()?.panel == null && stops.isNotEmpty()) SettingsTrail(stops) else SettingsTrail()
        }

        internal val saver = listSaver<SettingsTrail, String>(save = { it.encode() }, restore = { restore(it) })
    }
}

@Composable
fun rememberSettingsTrail() = rememberSaveable(saver = SettingsTrail.saver) { SettingsTrail() }

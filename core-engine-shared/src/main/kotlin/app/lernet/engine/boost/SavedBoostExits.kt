package app.lernet.engine.boost

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * A report can be opened hours after the last launch. Resolve only measured cassettes,
 * off the UI thread, against the same immutable library snapshot as the displayed names.
 * A missing outbound is unknown. It never authenticates an archived measurement.
 */
class SavedBoostExits private constructor(private val read: suspend (Set<String>) -> Map<String, NormalizedOutbound?>) {
    suspend fun fingerprints(ids: Set<String>): Map<String, String?> =
        if (ids.isEmpty()) emptyMap() else withContext(Dispatchers.Default) { signatures(read(ids)) }

    /** Invoked for the open folder only. No database lookup, socket or test request. */
    suspend fun inventory(ids: Set<String>, installed: BoostInstallation?): BoostInventory = withContext(Dispatchers.Default) {
        val current = read(ids)
        val entries = current.mapValues { (_, exit) ->
            ensureActive()
            BoostExitOptions.inspect(exit).eligibility
        }
        BoostInventory(entries, signatures(current), installed)
    }

    private suspend fun signatures(rows: Map<String, NormalizedOutbound?>) = rows.mapValues { (_, exit) ->
        coroutineContext.ensureActive()
        exit?.singBoxJson?.let(::boostFingerprint)
    }

    companion object {
        fun from(rows: List<Profile>) = from(rows, Profile::id, Profile::selectedOutbound)

        fun <T> from(rows: List<T>, id: (T) -> String, selected: (T) -> NormalizedOutbound?) = SavedBoostExits { needed ->
            val known = needed.associateWithTo(linkedMapOf<String, NormalizedOutbound?>()) { null }
            for (row in rows) {
                val key = id(row)
                if (key !in needed) continue
                coroutineContext.ensureActive()
                known[key] = selected(row)
            }
            known
        }
    }
}

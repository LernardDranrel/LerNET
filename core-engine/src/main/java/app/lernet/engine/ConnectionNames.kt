package app.lernet.engine

import app.lernet.config.model.Profile
import java.util.concurrent.ConcurrentHashMap

/** Library edits must not rename an already recorded exit. */
internal class ConnectionNames {

    /** Names of profiles this session ran, so «Что пробовали» can name the config that failed first. */
    val launched = ConcurrentHashMap<String, String>()

    @Volatile var library: Map<String, String> = emptyMap()

    fun displayName(profile: Profile) = library[profile.id] ?: profile.name

    fun launchName(id: String, session: InstalledSession): String? {
        val installed = session.boost?.candidates?.firstOrNull()?.takeIf { it.profileId == id }?.tag?.let(session.labels::get)
        return installed ?: launched[id] ?: library[id]
    }
}

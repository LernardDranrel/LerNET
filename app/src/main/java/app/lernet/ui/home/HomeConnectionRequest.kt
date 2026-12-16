package app.lernet.ui.home

import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.SimplePathOrigin
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.SessionSource
import app.lernet.settings.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Resolve from persisted settings, not a screen flow that may still show the previous selection. */
internal data class HomeConnectionRequest(
    val profile: Profile,
    val settings: AppSettings,
    val folder: Group? = null,
) {
    val mode: RunMode get() = RunMode.resolve(profile.modeOverride, settings.mode)

    /** A notification tap can restore a mounted source, never the default first item after a deletion. */
    val isMountedSource: Boolean get() = if (folder == null) {
        settings.selectedFolderId == null && settings.activeProfileId == profile.id
    } else {
        settings.selectedFolderId == folder.id && profile.id in folder.profileIds
    }
}

internal fun homeConnectionRequest(
    settings: AppSettings,
    profiles: List<Profile>,
    requestedProfileId: String? = null,
): HomeConnectionRequest? {
    val profile = if (requestedProfileId != null) {
        profiles.firstOrNull { it.id == requestedProfileId }
    } else {
        profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()
    }
    return profile?.let { HomeConnectionRequest(it, settings) }
}

/** A mounted folder stays mounted after a move. Its next member must belong to that folder. */
internal data class LibrarySource(val profile: String?, val folder: String?) {
    constructor(saved: AppSettings) : this(saved.activeProfileId, saved.selectedFolderId)

    fun resolve(profiles: List<Profile>, groups: List<Group>): LibrarySource {
        val selected = groups.firstOrNull { it.id == folder }
        val available = profiles.mapTo(hashSetOf()) { it.id }
        if (selected == null) {
            val current = if (profile == null || profile in available) profile else profiles.firstOrNull()?.id
            return LibrarySource(current, null)
        }
        if (profile in available && profile in selected.profileIds) return this
        return LibrarySource(selected.profileIds.firstOrNull { it in available }, folder)
    }
}

private class ReviewedPath(profileId: String, folder: Group?, library: LibrarySnapshot) {
    private val group = library.groups.firstOrNull { profileId in it.profileIds }?.id
    private val owner = group?.let(RouteOwners::group) ?: profileId
    private val rules = library.rules.filter { it.profileId == owner }
    private val members = folder?.profileIds?.toSet().orEmpty()
    private val reserves = selectedProfiles(library)

    private fun selectedProfiles(from: LibrarySnapshot) = from.profiles.filter { it.id in members }.associateBy { it.id }

    fun matches(profileId: String, current: LibrarySnapshot): Boolean =
        current.groups.firstOrNull { profileId in it.profileIds }?.id == group &&
            current.rules.filter { it.profileId == owner } == rules &&
            selectedProfiles(current) == reserves
}

/** A prompt grants exactly one transition, even across a rotation or a late system result. */
internal class HomeActivation(
    val epoch: Long,
    val origin: AppSettings,
    val profile: Profile,
    val folder: Group?,
    live: ConnectionSnapshot,
    library: LibrarySnapshot,
    val restartAt: SimplePathOrigin? = null,
) {
    val mode = RunMode.resolve(profile.modeOverride, origin.mode)
    val replacing = isSessionActive(live.state)
    val source = SessionSource(profile.id, folder?.id, folder?.connection?.boost?.enabled == true)
    private val previous = live.activeProfileId.takeIf { replacing }
    private val previousMode = live.mode
    private val path = ReviewedPath(profile.id, folder, library)

    fun current(
        epochNow: Long,
        snapshot: ConnectionSnapshot,
        settings: AppSettings,
        library: LibrarySnapshot,
        selected: Boolean = false,
    ): Boolean {
        if (!sameSession(epochNow, snapshot)) return false
        val expectedId = if (selected) profile.id else origin.activeProfileId
        val expectedFolder = if (selected) folder?.id else origin.selectedFolderId
        if (expectedId != settings.activeProfileId ||
            expectedFolder != settings.selectedFolderId ||
            !origin.sameLaunch(settings) ||
            library.profiles.none { it == profile }
        ) {
            return false
        }
        // A single cassette inherits the rules of its folder. A mounted folder can also use its reserves.
        if (!path.matches(profile.id, library)) return false
        return folder == null ||
            profile.id in folder.profileIds &&
            library.groups.any {
                it.id == folder.id && it.copy(hasRoutes = folder.hasRoutes) == folder
            }
    }

    private fun sameSession(epochNow: Long, snapshot: ConnectionSnapshot): Boolean {
        if (epochNow != epoch || snapshot.cleanup != EngineCleanup.NONE) return false
        if (restartAt != null && snapshot.pathOrigin(epochNow) != restartAt) return false
        // A transport failure can be the reason to switch. Only the original session may fail in its place.
        if (replacing && snapshot.state == ConnectionState.FAILED) {
            return snapshot.activeProfileId == null || snapshot.activeProfileId == previous
        }
        return replacing == isSessionActive(snapshot.state) && matchesPrevious(snapshot)
    }

    private fun matchesPrevious(snapshot: ConnectionSnapshot) =
        !replacing || previous == snapshot.activeProfileId && previousMode == snapshot.mode
}

/** Main-thread owner. Delivery is buffered until a host is listening. Late unsolicited answers do nothing. */
internal class HomePermissions {
    private val events = Channel<HomeEvent>(Channel.BUFFERED)
    val requests = events.receiveAsFlow()
    private var pending: Pair<HomeEvent, CompletableDeferred<Boolean>>? = null

    fun request(event: HomeEvent): CompletableDeferred<Boolean>? {
        if (pending != null) return null
        val answer = CompletableDeferred<Boolean>()
        pending = event to answer
        if (!events.trySend(event).isSuccess) {
            pending = null
            return null
        }
        return answer
    }

    fun complete(event: HomeEvent, granted: Boolean): Boolean {
        val (expected, answer) = pending ?: return false
        if (event != expected) return false
        pending = null
        return answer.complete(granted)
    }
}

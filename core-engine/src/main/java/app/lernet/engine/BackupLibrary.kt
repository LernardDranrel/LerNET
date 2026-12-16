package app.lernet.engine

import app.lernet.config.model.Profile
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun interface FolderCandidates {
    suspend fun profile(id: String): Profile?
}

/** One source of candidates per round. Load rules only when an exit has proved that it works. */
internal class BackupLibrary(
    private val resolve: suspend (String) -> Pair<Profile, List<RuleNodeRecord>>?,
    val onSelected: suspend (FailoverSelection) -> Unit,
    private val read: (suspend (List<String>) -> Map<String, Profile>)?,
) {
    suspend fun candidates(ids: List<String>): FolderCandidates {
        val batch = read ?: return FolderCandidates { id -> target(id)?.first }
        // A failed bulk read is not permission to fall through to a different copy of the library.
        val profiles = optionalBackup("inventory") { batch(ids) }.orEmpty()
        return FolderCandidates { id -> profiles[id]?.takeIf { it.selectedOutboundId == id } }
    }

    suspend fun target(id: String, verified: Profile? = null): Pair<Profile, List<RuleNodeRecord>>? =
        optionalBackup("rules") { resolve(id) }?.takeIf { (profile, _) ->
            profile.selectedOutboundId == id && profile.selectedOutbound() != null &&
                (verified == null || verified.samePath(profile))
        }

    private fun Profile.samePath(other: Profile) =
        id == other.id && selectedOutbound() == other.selectedOutbound() &&
            dnsJson == other.dnsJson && dnsPolicy == other.dnsPolicy
}

/** A stopped library read or background dial must not cancel the controller that requested it. */
internal suspend inline fun <T> optionalBackup(operation: String, block: () -> T?): T? {
    val result = try {
        block()
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        LerNetLog.w("BackupLibrary", "Backup $operation unavailable (${failure.javaClass.simpleName})")
        return null
    }
    currentCoroutineContext().ensureActive()
    return result
}

/** No sample is distinct from a measured timeout. A cancelled owner must never publish either one. */
internal suspend inline fun <T> probeSample(block: () -> Result<T>?): Result<T>? {
    val result = try {
        block()
    } catch (failure: Exception) {
        Result.failure<T>(failure)
    }
    currentCoroutineContext().ensureActive()
    return when (result?.exceptionOrNull()) {
        is TimeoutCancellationException -> result
        is CancellationException -> null
        else -> result
    }
}

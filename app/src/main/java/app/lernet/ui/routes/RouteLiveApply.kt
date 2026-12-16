package app.lernet.ui.routes

import app.lernet.config.repo.EditedRoutes
import app.lernet.config.repo.LibraryRoutes
import app.lernet.engine.AppliedRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.SimplePathOrigin
import app.lernet.engine.pathOrigin
import app.lernet.routing.CompiledRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Capture the active path before the write. Offer an apply only after checking that exact path again. */
internal class RouteLiveApply(
    private val routes: LibraryRoutes,
    private val controller: ConnectionController,
    private val editor: MutableStateFlow<RouteEditorUiState>,
    private val scope: CoroutineScope,
    private val finish: (String?) -> Unit,
) {
    class Candidate(val profileId: String, val origin: SimplePathOrigin, val mode: RunMode)
    private data class ApplyRequest(
        val profileId: String,
        val origin: SimplePathOrigin,
        val revision: EditedRoutes,
        val nextOwner: String?,
    )
    private var pendingApply: ApplyRequest? = null
    private var applyWatch: Job? = null

    suspend fun affected(owner: String, compiled: CompiledRoute): Candidate? {
        val current = controller.snapshot.value
        val origin = current.pathOrigin(controller.intentEpoch)
        val id = current.activeProfileId ?: return null
        if (current.state !in setOf(ConnectionState.CONNECTED, ConnectionState.RECONNECTING)) return null
        if (!withContext(Dispatchers.Default) { controller.rulesWouldChange(compiled) == true }) return null
        return Candidate(id, origin, current.mode).takeIf { routes.ownerForProfile(id).first == owner }
    }

    suspend fun afterSave(candidate: Candidate?, saved: EditedRoutes, nextOwner: String?) {
        if (candidate == null) return finish(nextOwner)
        val origin = candidate.origin
        try {
            val offer = if (origin.live) {
                routes.currentTarget(candidate.profileId, saved)?.takeIf { profile ->
                    controller.diagnostics.ownsLivePath(origin, AppliedRoutes.source(profile))
                }
            } else {
                null
            }
            if (offer == null) {
                editor.update { it.copy(saveNote = saveNote()) }
                return
            }
            val request = ApplyRequest(offer.id, origin, saved, nextOwner)
            pendingApply = request
            editor.update { it.copy(question = RouteQuestion.Apply(RouteApplyTarget(offer.name, candidate.mode))) }
            watchApply(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The database has already committed. Never tell the editor to repeat that write.
            applyFailure()
        }
    }

    private fun applyFailure() {
        editor.update { it.copy(question = null, saveNote = RouteSaveNote.VERIFICATION_FAILED) }
    }

    private fun saveNote() = if (controller.snapshot.value.waitingForNetwork) {
        RouteSaveNote.NETWORK_UNAVAILABLE
    } else {
        RouteSaveNote.SOURCE_CHANGED
    }

    /** Stop offering a restart as soon as the network, process or cassette behind the dialog changes. */
    private fun watchApply(request: ApplyRequest) {
        applyWatch?.cancel()
        applyWatch = scope.launch {
            controller.snapshot.map { it.pathOrigin(controller.intentEpoch) }.first { it != request.origin }
            if (pendingApply !== request) return@launch
            pendingApply = null
            editor.update { it.copy(question = null, saveNote = saveNote()) }
        }
    }

    private fun takeApply(): ApplyRequest? {
        applyWatch?.cancel()
        applyWatch = null
        return pendingApply.also { pendingApply = null }
    }

    fun accept() {
        val request = takeApply() ?: return
        editor.update { it.copy(question = null, saving = true) }
        scope.launch {
            try {
                val profile = routes.currentTarget(request.profileId, request.revision)
                if (profile != null && controller.reapplyRoutes(profile, request.revision.nodes, request.origin)) {
                    finish(request.nextOwner)
                } else {
                    editor.update { it.copy(saveNote = saveNote()) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                applyFailure()
            } finally {
                editor.update { it.copy(saving = false) }
            }
        }
    }

    fun dismiss() {
        val request = takeApply() ?: return
        editor.update { it.copy(question = null) }
        finish(request.nextOwner)
    }
}

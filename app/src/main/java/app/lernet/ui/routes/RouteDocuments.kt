package app.lernet.ui.routes

import app.lernet.config.parse.newId
import app.lernet.config.repo.EditedRoutes
import app.lernet.config.repo.LibraryRoutes
import app.lernet.config.repo.RouteEditConflict
import app.lernet.config.repo.RouteOwners
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.toRuleNode
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteSteps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns exactly one Room revision. All writes compare against the revision that was opened or just saved. */
internal class RouteDocuments(
    private val navOwnerId: String,
    private val routes: LibraryRoutes,
    private val editor: MutableStateFlow<RouteEditorUiState>,
    private val scope: CoroutineScope,
    private val sheets: RouteSheets,
    private val history: RouteBoardHistory,
    private val live: RouteLiveApply,
) {
    private var loadedRevision: EditedRoutes? = null

    fun open() {
        history.clear()
        editor.update { it.copy(loading = true, routesLocked = false, fieldErrors = emptyList()) }
        scope.launch {
            try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                editor.update {
                    it.copy(
                        loading = false, saved = true, routesLocked = true,
                        fieldErrors = listOf("Не удалось открыть схему. Возможно, источник удалён или перемещён в папку.")
                    )
                }
            }
        }
    }

    private suspend fun load() {
        if (RouteOwners.isGroup(navOwnerId)) {
            publishLoaded(routes.open(navOwnerId))
            return
        }
        val (_, ownerGroup) = routes.ownerForProfile(navOwnerId)
        if (ownerGroup != null) {
            editor.update {
                it.copy(
                    ownerId = navOwnerId,
                    profileName = routes.ownerDisplayName(navOwnerId),
                    loading = false,
                    routesLocked = true,
                    routingOwnerGroupName = ownerGroup.name,
                    routingOwnerGroupId = ownerGroup.id,
                    nodes = emptyList(),
                )
            }
            return
        }
        publishLoaded(routes.open(navOwnerId))
    }

    private suspend fun publishLoaded(revision: EditedRoutes) {
        loadedRevision = revision
        history.clear()
        val loaded = revision.nodes
        val seeded = RouteFolders.seedMissingElse(loaded, navOwnerId, ::newId)
        val layout = CanvasGraph.decode(revision.layout)
        editor.update {
            it.copy(
                ownerId = navOwnerId,
                profileName = routes.ownerDisplayName(navOwnerId),
                nodes = seeded,
                draftNodeIds = emptySet(),
                loading = false,
                layout = layout,
                extraPipes = CanvasGraph.savedPipeNames(layout),
                routesLocked = false,
                routingOwnerGroupName = null,
                routingOwnerGroupId = null,
                saved = loaded.isEmpty() || seeded == loaded,
            )
        }
    }

    fun save(nextOwner: String? = null) {
        val original = loadedRevision ?: return
        val edit = editor.value
        if (!edit.boardEditable) return
        editor.update { it.copy(saving = true) }
        scope.launch {
            try {
                persist(original, edit, nextOwner)
            } catch (error: CancellationException) {
                throw error
            } catch (_: RouteEditConflict) {
                editor.update {
                    it.copy(
                        saved = false,
                        fieldErrors = listOf(
                            "Источник изменился. Черновик остался здесь. Чтобы не потерять правки, сохраните его через перенос схемы и " +
                                "откройте источник заново.",
                        )
                    )
                }
            } catch (error: Exception) {
                LerNetLog.e("LerNet.RouteEditor", "save failed", error)
                editor.update { it.copy(fieldErrors = listOf("Не удалось сохранить маршруты. Изменения остались в редакторе.")) }
            } finally {
                editor.update { it.copy(saving = false) }
            }
        }
    }

    private suspend fun persist(original: EditedRoutes, edit: RouteEditorUiState, nextOwner: String?) {
        val ordered = edit.nodes.map { it.copy(profileId = edit.ownerId) }
        if (!complete(edit, ordered)) return
        val compiled = withContext(Dispatchers.Default) {
            RouteCompiler.compile(ordered.map { it.toRuleNode() }, RoutePlatform.ANDROID)
        }
        if (!compiled.isValid) {
            val errors = compiled.errors.map { "${it.field}: ${it.message}" }
            editor.update { it.copy(fieldErrors = errors, nodes = ordered) }
            return
        }
        val candidate = live.affected(edit.ownerId, compiled)
        val saved = routes.save(original, ordered, CanvasGraph.encode(edit.layout))
        loadedRevision = saved
        history.clear()
        val unchanged = editor.value.nodes == ordered && editor.value.layout == edit.layout
        editor.update {
            it.copy(
                fieldErrors = emptyList(), saved = unchanged, steps = RouteSteps(), question = null, saveNote = null,
                draftNodeIds = it.draftNodeIds - ordered.map { node -> node.id }.toSet(),
            )
        }
        if (unchanged) live.afterSave(candidate, saved, nextOwner)
    }

    private fun complete(edit: RouteEditorUiState, ordered: List<RuleNodeRecord>): Boolean {
        val inactive = androidInactiveRuleIds(ordered)
        val incomplete = ordered.firstOrNull { node ->
            !node.isElseRule() && node.id !in inactive && RuleSheetGate.isIncomplete(node.shownConditions())
        } ?: return true
        sheets.begin(incomplete.id, edit)
        editor.update { it.copy(nodes = ordered, fieldErrors = RuleSheetGate.errors(incomplete.shownConditions())) }
        return false
    }
}

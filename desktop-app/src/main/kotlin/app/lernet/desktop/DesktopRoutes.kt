package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.expert.MapButton
import app.lernet.routing.RouteSteps
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteHistoryKeys
import app.lernet.ui.controls.RouteOwnerChoice
import app.lernet.ui.controls.RouteOwnerDirectory
import app.lernet.ui.controls.routeHistoryShortcuts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val routeBorder = LightGuide.outline
internal val routeText = LightGuide.ink
internal val routeMuted = LightGuide.muted
internal val routeBlue = LightGuide.accent
internal val routeRed = LightGuide.problem
internal val routeAmber = LightGuide.warning
internal val routeCard = LightGuide.panel

@Composable
fun DesktopRoutes(
    saved: StoredState,
    controller: DesktopController,
    preferredOwnerId: String? = null,
    onShowing: (String?, Int, Boolean) -> Unit = { _, _, _ -> }
) {
    val directory = remember(saved.groups, saved.profiles) {
        RouteOwnerDirectory(
            saved.groups.map { RouteOwnerChoice("grp_${it.id}", it.name, folder = true) } +
                saved.profiles.map { profile ->
                    RouteOwnerChoice(
                        profile.id, profile.name, routingOwner = profile.groupId?.let { "grp_$it" } ?: profile.id,
                        editable = !SubscriptionFolders.owned(profile.subscriptionUrl)
                    )
                }
        )
    }
    fun effective(id: String?) = id?.let { directory[it] }?.routingOwner?.takeIf { directory[it]?.editable == true }
    // A failover can change the active member while the user is editing another scheme.
    var ownerId by rememberSaveable(preferredOwnerId) {
        mutableStateOf(
            effective(preferredOwnerId)
                ?: effective(saved.selectedProfileId) ?: directory.primary.firstOrNull()?.id
        )
    }
    val owner = ownerId?.let { directory[it] }?.takeIf { it.editable } ?: directory.primary.firstOrNull()
    if (owner == null) {
        SideEffect { onShowing(null, 0, false) }
        RouteEmpty("Здесь будут правила", "Создайте папку или добавьте кассету в библиотеку, чтобы собрать первую схему.")
        return
    }
    val activeOwner = owner.id
    val prompts = rememberRoutePrompts(activeOwner, controller)
    val draft = prompts.draft.value
    val graph = rememberRouteGraph(activeOwner, draft)
    val selection = rememberRouteSelection(activeOwner, graph)
    val editor = DesktopRouteEditor(controller, saved, directory, owner, graph, selection, prompts) { ownerId = it }
    SideEffect { onShowing(directory.label(owner), graph.rules.size, graph.dirty) }
    editor.EditorContent()
}

@Composable
private fun DesktopRouteEditor.EditorContent() {
    LaunchedEffect(activeOwner, saved) {
        if (!draft.dirty) draft = controller.routes.get(activeOwner)
    }
    LaunchedEffect(graph.named, selectedChannel) {
        if (selectedChannel != null && selectedChannel !in graph.named) {
            selectedChannel = null
        }
    }
    val session by controller.tunnel.state.collectAsState()
    val previewProblem = routePreviewProblem(session)
    RouteDialogs(session)
    val steps = remember(activeOwner, draft, saved) { controller.routes.steps(activeOwner, draft) }
    Column(Modifier.fillMaxSize().routeHistoryShortcuts(steps, !blocked, ::step)) {
        DraftActions(steps)
        RouteNotes(previewProblem)
        Branches()
    }
}

@Composable
private fun DesktopRouteEditor.routePreviewProblem(session: TunnelSnapshot): String? {
    var previewProblem by remember(activeOwner, graph.rules, saved, session.attemptId, session.status) { mutableStateOf<String?>(null) }
    LaunchedEffect(activeOwner, graph.rules, saved, session.attemptId, session.status) {
        previewProblem = withContext(Dispatchers.Default) {
            try {
                controller.assembly.routePreview(saved, activeOwner, graph.rules)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Сборка схемы не завершилась. Проверьте конфиг и условия правил."
            }
        }
    }
    return previewProblem
}

@Composable
private fun DesktopRouteEditor.DraftActions(steps: RouteSteps) {
    if (graph.waiting > 0) {
        InstrumentAuxKey(
            { detachedOpen = true },
            Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag("detached_open")
        ) {
            Text("Вне схемы · ${graph.waiting}")
        }
    }
    if (graph.dirty || steps.available) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val commands: @Composable (Modifier) -> Unit = { width ->
                Row(width, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MapButton(
                        "Сбросить", { discardDraft = true }, enabled = graph.dirty && !blocked,
                        modifier = Modifier.weight(1f).testTag("routes_reset")
                    )
                    MapButton(
                        "Сохранить", { saveDraft() }, primary = true, enabled = graph.dirty && !blocked,
                        modifier = Modifier.weight(1f).testTag("routes_save")
                    )
                }
            }
            val status: @Composable (Modifier) -> Unit = { width ->
                Row(width, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (steps.available) RouteHistoryKeys(steps, !blocked, compact = true, change = { step(it) })
                    Text(
                        if (graph.dirty) "Есть несохранённые изменения" else "Как в сохранённой схеме",
                        Modifier.weight(1f), color = routeMuted, fontSize = 13.sp
                    )
                }
            }
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (maxWidth < 556.dp * scale) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    status(Modifier.fillMaxWidth())
                    commands(Modifier.fillMaxWidth())
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    status(Modifier.weight(1f))
                    commands(Modifier.width(214.dp * scale))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DesktopRouteEditor.RouteNotes(previewProblem: String?) {
    if (draftError != null) {
        Text(draftError.orEmpty(), color = routeRed, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
    }
    if (ownerGroup != null) {
        Surface(color = Color(0xFF302B1D), shape = RoundedCornerShape(10.dp)) {
            Text(
                "Сейчас действуют правила «${directory.name(ownerGroup)}». Личные правила заработают после выхода из папки.",
                color = LightGuide.warning, modifier = Modifier.padding(10.dp), fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(10.dp))
    }
    previewProblem?.let { error ->
        Surface(color = Color(0xFF402B30), shape = RoundedCornerShape(10.dp)) {
            Text(error, color = routeRed, modifier = Modifier.padding(10.dp), fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun RouteEmpty(title: String, description: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = routeText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(description, color = routeMuted, fontSize = 13.sp)
        }
    }
}

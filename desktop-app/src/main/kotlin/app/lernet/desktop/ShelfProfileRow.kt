@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.policy.BudgetNotice
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.ui.controls.CassetteActions
import app.lernet.ui.controls.CassetteBench
import app.lernet.ui.controls.CassetteDetails
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LocalCassetteActions
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.RemoveProfileDialog
import app.lernet.ui.controls.ShelfOrder

@Composable
internal fun ShelfContent.ProfileRow(profile: StoredProfile, group: StoredGroup?, hover: ShelfHover, condensed: Boolean) {
    DisposableEffect(profile.id) { onDispose { drag.profileBounds.remove(profile.id) } }
    val insertion = hover.target?.takeIf { it.zone.profileId == profile.id }?.after
    ShelfProfile(this, profile, group, condensed).Render(insertion)
}

private class ShelfProfile(
    val content: ShelfContent,
    val profile: StoredProfile,
    val group: StoredGroup?,
    val condensed: Boolean,
) {
    val session = content.session
    val library = session.saved
    val names = session.names
    val displayName = names.profiles.getValue(profile.id)
    val compact = session.interaction.compact
    val probe = session.probes[profile.id]
    val owned = SubscriptionFolders.owned(profile.subscriptionUrl)
    val selected = !session.management && library.selectedFolderId == null && profile.id == library.selectedProfileId
    val dragging = content.drag.draggingId == profile.id
    val controller = session.controller

    fun select() = session.selectProfile(profile.id)

    fun moveTo(destination: String?) {
        if (controller.library.setGroup(profile.id, destination) && destination != null) session.openFolder(destination)
    }
}

@Composable
private fun ShelfProfile.Render(insertionAfter: Boolean?) {
    var pendingDelete by remember(profile) { mutableStateOf<DesktopProfileRemoval?>(null) }
    fun requestDelete() {
        pendingDelete = DesktopProfileRemoval(profile, library)
    }
    pendingDelete?.let { target ->
        if (target.matches(library)) {
            RemoveProfileDialog(
                displayName, target.ruleCount, profile.groupId != null, { pendingDelete = null },
                {
                    pendingDelete = null
                    controller.library.delete(target)
                },
            )
        } else {
            SideEffect { pendingDelete = null }
        }
    }
    val focus = remember { FocusRequester() }
    val dragOffset = content.drag.dragDelta
    val rowModifier = Modifier.fillMaxWidth().padding(
        start = when {
            group == null -> 0.dp
            condensed -> 14.dp
            else -> 28.dp
        }
    ).testTag(
        "library_profile_" + profile.id
    )
        .onGloballyPositioned { content.drag.profileBounds[profile.id] = it.boundsInWindow() }
    LibraryRow(
        modifier = rowModifier.insertionEdge(insertionAfter)
            .graphicsLayer {
                translationY = if (dragging) dragOffset.y else 0f
                shadowElevation = if (dragging) 20f else 0f
            }
            .focusRequester(focus).focusable()
            .onPreviewKeyEvent { event ->
                if (owned) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                    requestDelete()
                    true
                } else {
                    false
                }
            }
            .clickable(enabled = !dragging) {
                focus.requestFocus()
                select()
            },
        selected = selected, lifted = dragging,
    ) {
        Body(::requestDelete)
    }
}

@Composable
private fun ShelfProfile.Body(requestDelete: () -> Unit) {
    Column(
        Modifier.padding(
            start = if (condensed) 7.dp else 12.dp,
            end = 8.dp,
            top = if (compact) 6.dp else 10.dp,
            bottom = if (compact) 6.dp else 10.dp
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!condensed) {
                ProfileGlyph()
                Spacer(Modifier.width(9.dp))
            }
            Label(Modifier.weight(1f))
            Menu(requestDelete)
        }
        if (!compact) Metrics()
        val wait = probe?.budgetWaitMs
        if (!compact && wait != null) {
            Text(BudgetNotice.short(wait), color = muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ShelfProfile.Label(modifier: Modifier) {
    val assignedCountry = group?.connection?.countries?.get(profile.id)
    Column(modifier) {
        Text(
            displayName, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
        LibraryProfileDetails(profile.name, assignedCountry, profile.selectedOutbound?.singBoxJson, showCassette = condensed) {
            if (!compact) return@LibraryProfileDetails
            // One short line under the name, word for word as the phone's drawer (shared ConfigCheckWords).
            if (probe == null) {
                profile.selectedOutbound?.type?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it.uppercase(), style = MaterialTheme.typography.labelSmall,
                        color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            configCheckLine(probe)?.let { line ->
                CompactLabel(
                    line.text, line.compactText,
                    color = when (line.tone) {
                        ConfigCheckWords.Tone.OK -> green
                        ConfigCheckWords.Tone.BAD -> desktopColors.error
                        ConfigCheckWords.Tone.NEUTRAL -> muted
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (probe?.budgetWaitMs != null) 2 else 1,
                )
            }
        }
    }
}

@Composable
private fun ShelfProfile.Menu(requestDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    Box {
        InstrumentIconKey(
            onClick = { menu = true },
            modifier = Modifier.size(32.dp).testTag(
                "library_manage_" +
                    profile.id
            ).semantics { contentDescription = "Действия с конфигом " + displayName }
        ) {
            KeyIcon(KeyGlyph.MoreVertical)
        }
        if (menu) {
            CassetteBench(
                details(),
                CassetteActions(
                    close = { menu = false },
                    probe = { controller.probes.check(listOf(profile.id)) },
                    copy = { content.duplicate(profile) },
                    open = { session.openEditor(profile) },
                    compare = session.compare?.let { open -> { open(profile.id) } },
                    select = if (!session.management && !selected) ::select else null,
                    local = if (owned) null else localActions(requestDelete) { folderMenu = true },
                ),
            )
        }
        if (folderMenu) {
            val groups = library.groups.filter { !SubscriptionFolders.owned(it.subscriptionUrl) }
            MoveProfileDialog(
                displayName, profile.groupId,
                groups.map { it.id to names.folders.getValue(it.id) }, { folderMenu = false }, { destination ->
                    folderMenu = false
                    moveTo(destination)
                }
            )
        }
    }
}

private fun ShelfProfile.localActions(remove: () -> Unit, move: () -> Unit): LocalCassetteActions {
    val siblings = session.grouped[group?.id].orEmpty()
    return LocalCassetteActions(
        rules = {
            if (group == null) session.commands.onProfileRoutes(profile.id) else session.commands.onGroupRoutes(group.id)
        },
        rename = { controller.library.rename(profile.id, it) },
        move = move,
        remove = remove,
        order = ShelfOrder(
            earlier = if (siblings.firstOrNull()?.id == profile.id) null else ({ controller.library.moveProfile(profile.id, -1) }),
            later = if (siblings.lastOrNull()?.id == profile.id) null else ({ controller.library.moveProfile(profile.id, 1) }),
        ),
    )
}

private fun ShelfProfile.details() =
    CassetteDetails(
        profile.name,
        profile.selectedOutbound?.type?.uppercase() ?: "Конфиг",
        names.owner(profile.id) ?: if (owned) "Подписка" else "Без папки",
        configCheckLine(probe)?.text ?: "Нет измерения",
        probe?.checking == true,
        displayName = displayName,
        measurementDetail = probe?.let { result ->
            val line = configCheckLine(result)
            if (line?.tone != ConfigCheckWords.Tone.BAD) {
                null
            } else {
                (if (result.tunnelFailed) result.tunnelMessage else result.message)
                    .lineSequence().firstOrNull()?.trim()?.takeIf {
                        it.isNotEmpty() && !it.equals(line.text, ignoreCase = true)
                    }
            }
        },
    )

@Composable
private fun ShelfProfile.Metrics() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val server = probe?.takeUnless { it.latencyIsEndToEnd || it.directCheckUnavailable }
        ProbeMiniMetric(
            "До сервера",
            when {
                server?.checking == true -> "Проверяем…"
                server?.latencyMs != null -> "Отвечает"
                server?.noResponse == true -> "Нет ответа"
                else -> "Не проверено"
            },
            server?.latencyMs?.let { "$it мс" } ?: "—", server?.latencyMs != null, Modifier.weight(1f)
        )
        ProbeMiniMetric(
            "Через выход",
            when {
                probe?.tunnelLatencyMs != null -> "Работает"
                probe?.checking == true && probe.latencyIsEndToEnd -> "Проверяем…"
                // «Проверим при переключении» is not a failure: LinkCheck measures another config's full path on switching.
                probe?.tunnelFailed == true -> "Не работает"
                else -> "Не проверено"
            },
            probe?.tunnelLatencyMs?.let { "$it мс" } ?: "—",
            probe?.tunnelLatencyMs != null, Modifier.weight(1f)
        )
        TooltipArea(tooltip = { HoverHint("Проверить связь") }) {
            InstrumentAuxKey(
                onClick = { controller.probes.check(listOf(profile.id)) }, enabled = probe?.checking != true,
                modifier = Modifier.size(28.dp).semantics { contentDescription = "Проверить связь" },
                contentPadding = PaddingValues(0.dp)
            ) { PingGlyph(blue) }
        }
    }
}

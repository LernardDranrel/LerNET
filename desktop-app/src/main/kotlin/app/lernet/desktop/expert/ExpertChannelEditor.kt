package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.RemovePolicyChannel
import app.lernet.ui.controls.rememberExitTiming

@Composable
internal fun ExpertChannelEditor(
    original: PolicyChannel,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    onSave: (PolicyChannel) -> Unit,
    onDelete: () -> Unit,
    pending: Boolean = false,
    current: NetworkPolicy = state.draft,
) {
    var name by remember(original.id) { mutableStateOf(original.name) }
    var target by remember(original.id) { mutableStateOf(original.target) }
    val timing = rememberExitTiming(original.lifecycle, original.id)
    val links = remember(current, original.id) { PolicyChannelLinks(current, original.id) }
    val writable = !pending && !state.busy
    val removable = writable && links.inputs.isEmpty() && current.hasSameChannel(state, original)
    val owners = rememberPolicyOwners(state)
    val existing = state.draft.channels.any { it.id == original.id }
    var deleting by remember(original.id) { mutableStateOf(false) }
    val modified = name != original.name || target != original.target || timing.modified
    val direct = links.protected && target.permitsDirect()
    RouteEditorModal(
        "Общий канал",
        onDismiss,
        RouteCommit(
            { timing.value()?.let { onSave(original.copy(name = name.trim(), target = target, lifecycle = it)) } },
            canSave = name.isNotBlank() && timing.value() != null && writable && !direct,
            modified = modified,
            pending = pending,
        ),
    ) {
        EditorPersistenceNotice(state, pending)
        Text(owners.name(original.owner), color = ExpertColors.muted, fontSize = 13.sp)
        InstrumentField(
            name,
            { name = it },
            Modifier.fillMaxWidth().testTag("expert_channel_name"),
            input = FieldInput(singleLine = true),
            content = FieldContent(label = { Text("Название канала") }),
        )
        ExpertMessage(
            "Один физический выход",
            "Канал связан с ветками по идентификатору. Переименование не создаёт новое соединение и не разрывает связи."
        )
        if (existing) {
            Text("Входящие связи", color = ExpertColors.text, fontWeight = FontWeight.Medium)
            PolicyChannelInputs(links, owners)
        }
        ExpertTargetEditor(target, original.owner, state, links.protected, links = links.rules) { if (!pending) target = it }
        ExitTimingEditor(timing, enabled = !pending)
        DeleteChannelLink(existing, links.inputs.isEmpty(), removable) { deleting = true }
    }
    if (deleting) {
        RemovePolicyChannel(original.name, { deleting = false }, removable) {
            deleting = false
            if (removable) onDelete()
        }
    }
}

private fun NetworkPolicy.hasSameChannel(state: ExpertUiState, original: PolicyChannel) =
    revision == state.draft.revision && channels.singleOrNull { it.id == original.id } == original

@Composable
private fun DeleteChannelLink(existing: Boolean, unused: Boolean, removable: Boolean, remove: () -> Unit) {
    if (existing && unused) {
        InstrumentAuxKey(remove, Modifier.testTag("expert_channel_delete"), enabled = removable) {
            Text("Удалить неиспользуемый канал", color = ExpertColors.red)
        }
    } else if (!unused) {
        Text(
            "Для удаления сначала переведите все входящие ветки и пути по умолчанию на другую цель.",
            color = ExpertColors.muted, fontSize = 12.sp
        )
    }
}

private fun PolicyTarget.permitsDirect() = this == PolicyTarget.Direct || targetFallback(this) == UnavailableFallback.DIRECT

package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings

/** A form for editing a draft only. The caller owns persistence and its acknowledgement. */
@Composable
fun ExpertDnsDialog(
    draft: PolicyDnsSettings,
    onChange: (PolicyDnsSettings) -> Unit,
    onSave: (PolicyDnsSettings) -> Unit,
    onDismiss: () -> Unit,
    networkNote: String,
    platformNote: String? = null,
    saving: Boolean = false,
    editable: Boolean = true,
    failure: String? = null,
    reducedMotion: Boolean = false,
) {
    val candidate = draft.copy(server = draft.server.trim())
    val enabled = editable && !saving
    val canSave = enabled && candidate.isValid()
    val cancel = { if (!saving) onDismiss() }
    val save = { if (canSave) onSave(candidate) }
    val content: @Composable () -> Unit = {
        var details by rememberSaveable { mutableStateOf(false) }
        val shape = RoundedCornerShape(22.dp)
        Column(
            Modifier.padding(14.dp).widthIn(max = 500.dp).fillMaxWidth().heightIn(max = 670.dp)
                .testTag("expert_dns_panel").clip(shape)
                .background(Brush.verticalGradient(listOf(LightGuide.elevated, LightGuide.surface, LightGuide.surface)))
                .border(1.dp, LightGuide.bevel, shape)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && event.isCtrlPressed && canSave) {
                        save()
                        true
                    } else false
                }
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DnsHeader()
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                DnsSourceSwitch(draft.mode, enabled, reducedMotion) { onChange(draft.copy(mode = it)) }
                DnsPath(candidate, reducedMotion)
                val typeScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                Box(Modifier.fillMaxWidth().heightIn(min = 100.dp + 90.dp * typeScale)) {
                    if (draft.mode == PolicyDnsMode.CUSTOM) {
                        DnsIpv4Field(candidate.server, { onChange(draft.copy(server = it)) }, enabled, unicastOnly = true)
                    } else {
                        SystemDnsSource()
                    }
                }
                InstrumentDisclosure(details, "Какие запросы изменятся") { details = !details }
                if (details) {
                    DnsDetail(if (draft.mode == PolicyDnsMode.SYSTEM) networkNote
                        else "Если выбранный сервер недоступен, LerNET покажет ошибку. Резервный сервер для этого режима не задан.")
                    DnsDetail("Адрес VPN-сервера разрешается через исходную сеть. Защищённые ветки используют DNS своего выхода. " +
                        "Приложения со своим DoH могут выбирать DNS самостоятельно.")
                    platformNote?.let { DnsDetail(it) }
                }
                failure?.let {
                    Text(
                        it, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            HorizontalDivider(color = LightGuide.rim)
            Text("Правки попадут в черновик и вступят в силу после применения схемы.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LightGuideKey("Отмена", cancel, Modifier.weight(.40f), enabled = !saving)
                LightGuideKey(
                    if (saving) "Сохраняем…" else "Сохранить", save,
                    Modifier.weight(.60f).testTag("expert_dns_save"), enabled = canSave, primary = true,
                )
            }
        }
    }
    if (LocalInspectionMode.current) content()
    else Dialog(cancel, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
}

@Composable
private fun DnsHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        val shape = RoundedCornerShape(12.dp)
        Box(
            Modifier.size(43.dp).background(LightGuide.well, shape).border(1.dp, LightGuide.rim, shape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(24.dp)) {
                val a = size.width
                for (line in listOf(.25f, .5f, .75f)) {
                    drawLine(LightGuide.accent.copy(alpha = .7f), Offset(a * .20f, a * line), Offset(a * .76f, a * line), 1.4.dp.toPx(), StrokeCap.Round)
                    drawCircle(LightGuide.accent, 1.6.dp.toPx(), Offset(a * .76f, a * line))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("DNS Эксперта", color = LightGuide.ink, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            Text("Разрешение имён в прямых ветках", color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DnsSourceSwitch(mode: PolicyDnsMode, enabled: Boolean, reducedMotion: Boolean, onSelect: (PolicyDnsMode) -> Unit) {
    val frame = RoundedCornerShape(13.dp)
    Row(
        Modifier.fillMaxWidth().selectableGroup().background(LightGuide.well, frame)
            .border(1.dp, LightGuide.rim, frame).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(PolicyDnsMode.SYSTEM to "Исходная сеть", PolicyDnsMode.CUSTOM to "Свой сервер").forEach { (value, label) ->
            val selected = mode == value
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val fill by animateColorAsState(
                if (selected) LightGuide.selection else LightGuide.well,
                tween(if (reducedMotion) 0 else 155), label = "dns-source",
            )
            val shape = RoundedCornerShape(9.dp)
            Row(
                Modifier.weight(1f).heightIn(min = 45.dp).clip(shape).background(fill)
                    .border(1.dp, if (focused || selected) LightGuide.accent.copy(alpha = if (focused) 1f else .52f) else LightGuide.well, shape)
                    .selectable(selected, enabled = enabled, role = Role.RadioButton, interactionSource = interaction,
                        indication = null, onClick = { if (!selected) onSelect(value) })
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Canvas(Modifier.size(11.dp)) {
                    drawCircle(if (selected) LightGuide.accent else LightGuide.rim, 3.8.dp.toPx())
                    drawCircle(if (selected) LightGuide.onSelection else LightGuide.well, 1.5.dp.toPx())
                }
                Text(label, Modifier.padding(start = 5.dp), color = if (selected) LightGuide.ink else LightGuide.muted,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun DnsPath(draft: PolicyDnsSettings, reducedMotion: Boolean) {
    val custom = draft.mode == PolicyDnsMode.CUSTOM
    val addressReady = !custom || draft.isValid()
    val name = when {
        !custom -> "DNS сети"
        addressReady -> draft.server
        else -> "Проверь адрес"
    }
    val rail by animateColorAsState(
        if (addressReady) LightGuide.accent else LightGuide.rim,
        tween(if (reducedMotion) 0 else 175), label = "dns-preview-path",
    )
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(draft.mode, addressReady, reducedMotion) {
        if (addressReady && !reducedMotion) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(360))
        } else {
            pulse.snapTo(1f)
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().background(LightGuide.well, shape).border(1.dp, LightGuide.rim, shape)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            Text("Предпросмотр", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            Text("Прямой DNS", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
        }
        Canvas(Modifier.weight(1f).height(22.dp)) {
            val y = size.height / 2
            val radius = 3.dp.toPx()
            val width = 1.25.dp.toPx()
            val start = Offset(radius, y)
            val end = Offset(size.width - radius, y)
            drawLine(rail.copy(alpha = .54f), start, end, width, StrokeCap.Round)
            if (addressReady) {
                drawLine(rail, Offset(size.width * .42f, y), Offset(size.width * .59f, y), width * 1.5f, StrokeCap.Round)
                if (pulse.value < 1f) {
                    val x = start.x + (end.x - start.x) * pulse.value
                    drawCircle(rail.copy(alpha = 1f - pulse.value), radius * .85f, Offset(x, y))
                }
            }
            drawCircle(rail, radius, start)
            drawCircle(rail, radius, end)
        }
        Column(Modifier.widthIn(min = 122.dp), horizontalAlignment = Alignment.End) {
            Text("Сервер", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            Text(name, Modifier.testTag("expert_dns_path_target"), color = if (addressReady) LightGuide.ink else LightGuide.muted,
                style = MaterialTheme.typography.titleSmall, fontFamily = if (addressReady && custom) FontFamily.Monospace else null,
                fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun SystemDnsSource() {
    val shape = RoundedCornerShape(13.dp)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Источник адреса", color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 59.dp).background(LightGuide.well, shape)
                .border(1.dp, LightGuide.rim, shape).padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(13.dp)) {
                drawCircle(LightGuide.accent.copy(alpha = .31f), 5.dp.toPx())
                drawCircle(LightGuide.accent, 2.4.dp.toPx())
            }
            Text("Настройки текущей сети", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
        }
        Text("Источник обновится при смене подключения.", color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun InstrumentDisclosure(open: Boolean, label: String, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Canvas(Modifier.size(10.dp)) {
            val a = size.width
            val lines = if (open) listOf(Offset(.15f * a, .65f * a), Offset(.50f * a, .30f * a), Offset(.85f * a, .65f * a))
                else listOf(Offset(.30f * a, .15f * a), Offset(.65f * a, .50f * a), Offset(.30f * a, .85f * a))
            drawLine(LightGuide.accent, lines[0], lines[1], 1.5.dp.toPx(), StrokeCap.Round)
            drawLine(LightGuide.accent, lines[1], lines[2], 1.5.dp.toPx(), StrokeCap.Round)
        }
        Text(if (open) "Свернуть подробности" else label, color = LightGuide.accent, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun DnsDetail(text: String) {
    Text(text, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
}

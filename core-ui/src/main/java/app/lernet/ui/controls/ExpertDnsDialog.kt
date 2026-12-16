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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        val note: @Composable () -> Unit = {
            Text(
                "Правки попадут в черновик и вступят в силу после применения схемы.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        val confirm: @Composable (Modifier) -> Unit = {
            LightGuideKey(
                if (saving) "Сохраняем…" else "Сохранить", save,
                it.testTag("expert_dns_save"), enabled = canSave, primary = true,
            )
        }
        BoxWithConstraints(Modifier.padding(12.dp).widthIn(max = 500.dp).heightIn(max = 670.dp)) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val stack = maxWidth < 222.dp * scale
            val compact = maxHeight < 445.dp * scale || stack
            val scrollControls = maxHeight < (if (stack) 184.dp else 128.dp) * scale
            val controls: @Composable () -> Unit = {
                if (stack) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        confirm(Modifier.fillMaxWidth())
                        LightGuideKey("Отмена", cancel, Modifier.fillMaxWidth(), enabled = !saving)
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LightGuideKey("Отмена", cancel, Modifier.weight(.40f), enabled = !saving)
                        confirm(Modifier.weight(.60f))
                    }
                }
            }
            val gap = if (compact) 9.dp else 14.dp
            Column(
                Modifier.fillMaxWidth().testTag("expert_dns_panel").clip(shape)
                    .background(Brush.verticalGradient(listOf(LightGuide.elevated, LightGuide.surface, LightGuide.surface)))
                    .border(1.dp, LightGuide.bevel, shape)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && event.isCtrlPressed && canSave) {
                            save()
                            true
                        } else {
                            false
                        }
                    }
                    .padding(if (compact) 12.dp else 18.dp),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                if (!compact) DnsHeader()
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    if (compact) DnsHeader()
                    DnsSourceSwitch(draft.mode, enabled, reducedMotion) { onChange(draft.copy(mode = it)) }
                    DnsPath(candidate, reducedMotion)
                    Box(Modifier.fillMaxWidth().heightIn(min = if (compact) 0.dp else 100.dp + 90.dp * scale)) {
                        if (draft.mode == PolicyDnsMode.CUSTOM) {
                            DnsIpv4Field(candidate.server, { onChange(draft.copy(server = it)) }, enabled, unicastOnly = true)
                        } else {
                            SystemDnsSource()
                        }
                    }
                    failure?.let { problem ->
                        DnsDetail(problem, problem = true, reveal = true)
                    }
                    InstrumentDisclosure(details, "Какие запросы изменятся") { details = !details }
                    if (details) {
                        DnsDetail(
                            if (draft.mode == PolicyDnsMode.SYSTEM) {
                                networkNote
                            } else {
                                "Если выбранный сервер недоступен, LerNET покажет ошибку. Резервный сервер для этого режима не задан."
                            },
                            reveal = true
                        )
                        DnsDetail(
                            "Адрес VPN-сервера разрешается через исходную сеть. Защищённые ветки используют DNS своего выхода. " +
                                "Приложения со своим DoH могут выбирать DNS самостоятельно."
                        )
                        platformNote?.let { DnsDetail(it) }
                    }
                    if (compact) note()
                    if (scrollControls) controls()
                }
                if (!scrollControls) {
                    HorizontalDivider(color = LightGuide.rim)
                    if (!compact) note()
                    controls()
                }
            }
        }
    }
    if (LocalInspectionMode.current) {
        content()
    } else {
        InstrumentWindow(cancel, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
    }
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
                    drawLine(
                        LightGuide.accent.copy(alpha = .7f),
                        Offset(a * .20f, a * line),
                        Offset(a * .76f, a * line),
                        1.4.dp.toPx(),
                        StrokeCap.Round
                    )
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
    BoxWithConstraints(
        Modifier.fillMaxWidth().selectableGroup().background(LightGuide.well, frame)
            .border(1.dp, LightGuide.rim, frame).padding(4.dp)
    ) {
        val option: @Composable (PolicyDnsMode, String, Modifier) -> Unit = { value, label, slot ->
            val selected = mode == value
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val fill by animateColorAsState(
                if (selected) LightGuide.selection else LightGuide.well,
                tween(if (reducedMotion) 0 else 155), label = "dns-source",
            )
            val shape = RoundedCornerShape(9.dp)
            Row(
                slot.heightIn(min = 48.dp).clip(shape).background(fill)
                    .border(
                        1.dp,
                        if (focused || selected) LightGuide.accent.copy(alpha = if (focused) 1f else .52f) else LightGuide.well,
                        shape
                    )
                    .selectable(
                        selected, enabled = enabled, role = Role.RadioButton, interactionSource = interaction,
                        indication = null, onClick = { if (!selected) onSelect(value) }
                    )
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Canvas(Modifier.size(11.dp)) {
                    drawCircle(if (selected) LightGuide.accent else LightGuide.rim, 3.8.dp.toPx())
                    drawCircle(if (selected) LightGuide.onSelection else LightGuide.well, 1.5.dp.toPx())
                }
                Text(
                    label, Modifier.padding(start = 5.dp), color = if (selected) LightGuide.ink else LightGuide.muted,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
        if (maxWidth < 214.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                option(PolicyDnsMode.SYSTEM, "Исходная сеть", Modifier.fillMaxWidth())
                option(PolicyDnsMode.CUSTOM, "Свой сервер", Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                option(PolicyDnsMode.SYSTEM, "Исходная сеть", Modifier.weight(1f))
                option(PolicyDnsMode.CUSTOM, "Свой сервер", Modifier.weight(1f))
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
        else -> "Проверьте адрес"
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
    val conductor: @Composable (Modifier) -> Unit = { modifier ->
        Canvas(modifier.height(22.dp)) {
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
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(LightGuide.well, shape)
            .border(1.dp, LightGuide.rim, shape).padding(horizontal = 11.dp, vertical = 10.dp)
    ) {
        val density = LocalDensity.current
        val compact = maxWidth < 271.dp * density.fontScale.coerceAtLeast(1f)
        val address: @Composable () -> Unit = {
            val mono = addressReady && custom
            val typeSize = if (mono && compact) {
                with(density) {
                    minOf(13.sp.toPx(), maxWidth.toPx() / 9.8f).toSp()
                }
            } else {
                13.sp
            }
            Text(
                name, Modifier.fillMaxWidth().testTag("expert_dns_path_target"),
                color = if (addressReady) LightGuide.ink else LightGuide.muted,
                style = MaterialTheme.typography.titleSmall, fontFamily = if (mono) FontFamily.Monospace else null,
                fontSize = typeSize, textAlign = TextAlign.End
            )
        }
        if (compact) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Прямой DNS", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    conductor(Modifier.weight(1f))
                }
                address()
            }
        } else {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column {
                    Text("Предпросмотр", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    Text("Прямой DNS", color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
                }
                conductor(Modifier.weight(1f))
                Column(Modifier.widthIn(max = 139.dp * density.fontScale.coerceAtLeast(1f)), horizontalAlignment = Alignment.End) {
                    Text("Сервер", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    address()
                }
            }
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
            val lines = if (open) {
                listOf(Offset(.15f * a, .65f * a), Offset(.50f * a, .30f * a), Offset(.85f * a, .65f * a))
            } else {
                listOf(Offset(.30f * a, .15f * a), Offset(.65f * a, .50f * a), Offset(.30f * a, .85f * a))
            }
            drawLine(LightGuide.accent, lines[0], lines[1], 1.5.dp.toPx(), StrokeCap.Round)
            drawLine(LightGuide.accent, lines[1], lines[2], 1.5.dp.toPx(), StrokeCap.Round)
        }
        Text(if (open) "Свернуть подробности" else label, color = LightGuide.accent, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun DnsDetail(text: String, problem: Boolean = false, reveal: Boolean = false) {
    val target = remember { BringIntoViewRequester() }
    if (reveal) {
        LaunchedEffect(text.takeIf { problem }) {
            withFrameNanos { }
            target.bringIntoView()
        }
    }
    Text(
        text, color = if (problem) LightGuide.problem else LightGuide.muted,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(target)
            .then(if (problem) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
    )
}

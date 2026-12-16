package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.text.SettingsWords

@Composable
fun EngineDefaultsPanel(
    defaults: EngineDefaults,
    dnsPolicy: DnsPolicy,
    onDnsPolicy: (DnsPolicy) -> Unit,
    onDnsServer: (String) -> Unit,
    onMtu: (Int) -> Unit,
    onSingleChannel: (Boolean) -> Unit,
    onFragmentTls: (Boolean) -> Unit,
    onKeyShare: (RealityKeyShare) -> Unit,
) {
    val mtuRange = 1280..9000
    val validMtu: (String) -> Boolean = { it.toIntOrNull()?.let(mtuRange::contains) == true }
    var mtu by rememberSettingDraft(defaults.tunMtu.toString(), validMtu) { onMtu(it.toInt()) }
    val keyShare = RealityKeyShare.fromStorage(defaults.realityKeyShare)
    var details by rememberSaveable { mutableStateOf(false) }
    InstrumentPlate(Modifier.testTag("settings_experts")) {
        Text("Наследуемые значения", style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        HorizontalDivider(color = LightGuide.rim)
        InstrumentSelector(
            "Как отправлять DNS", dnsPolicy, listOf(DnsPolicy.PROFILE, DnsPolicy.TUNNEL, DnsPolicy.UNDERLAY),
            {
                when (it) {
                    DnsPolicy.PROFILE -> "По профилю"
                    DnsPolicy.TUNNEL -> "Через туннель"
                    DnsPolicy.UNDERLAY -> "Напрямую"
                }
            }, onDnsPolicy, "settings_dns"
        )
        DirectDnsEditor(defaults.directDnsServer, onDnsServer)
        InstrumentNumberField(
            "MTU туннеля", mtu, { mtu = it }, mtuRange, unit = SettingsWords.BYTES,
            error = if (validMtu(mtu)) null else SettingsWords.MTU_RANGE, initial = defaults.tunMtu,
            trailingKeys = true
        )
        Column {
            SettingsSwitchRow(
                SettingsWords.XHTTP_SINGLE, defaults.xmuxChannels == XhttpMode.SINGLE_CHANNEL,
                onSingleChannel, Modifier.testTag("settings_xmux_single")
            )
            SettingsSwitchRow(
                SettingsWords.TLS_FRAGMENT, defaults.tlsRecordFragment,
                onFragmentTls, Modifier.testTag("settings_tls_fragment")
            )
        }
        InstrumentSelector(
            SettingsWords.KEY_SHARE, keyShare,
            listOf(
                RealityKeyShare.AUTO,
                RealityKeyShare.HYBRID,
                RealityKeyShare.CLASSICAL
            ),
            {
                when (it) {
                    RealityKeyShare.AUTO -> SettingsWords.KEY_SHARE_AUTO
                    RealityKeyShare.HYBRID -> SettingsWords.KEY_SHARE_HYBRID
                    RealityKeyShare.CLASSICAL -> SettingsWords.KEY_SHARE_CLASSICAL
                }
            }, onKeyShare, "settings_reality_key_share"
        )
        InstrumentDisclosure(details, "Подробнее о параметрах") { details = !details }
        if (details) {
            val notes = listOf(
                "Когда применяются изменения" to listOf(SettingsWords.EXPERTS_SCOPE, SettingsWords.AUTO_APPLY),
                "DNS" to listOf(
                    SettingsWords.DNS_DEFAULT_HELP, SettingsWords.DNS_EXPLAINED, SettingsWords.DIRECT_DNS_HELP,
                    "Потяните барабан вверх или вниз. Нажмите на число для ввода или вставки.", SettingsWords.DNS_MULTIPLE_HELP
                ),
                "MTU" to listOf(SettingsWords.MTU_HELP, SettingsWords.MTU_RANGE, SettingsWords.MTU_TUNING),
                "XHTTP" to listOf(SettingsWords.XHTTP_EXPLAINED, SettingsWords.XHTTP_TUNING, SettingsWords.XHTTP_DEFAULT_HELP),
                "TLS и Reality" to listOf(SettingsWords.TLS_HELP, SettingsWords.TLS_FRAGMENT_HELP, SettingsWords.KEY_SHARE_HELP),
            )
            for ((title, lines) in notes) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                lines.forEach { Text(it, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
internal fun <T> InstrumentSelector(title: String, selected: T, options: List<T>, label: (T) -> String, select: (T) -> Unit, tag: String) {
    var expanded by remember(options, selected) { mutableStateOf(false) }
    val menu = if (expanded) rememberDialogDecision(options to selected) else null
    val close = { if (menu?.close() == true) expanded = false }
    fun pick(value: T) {
        if (menu?.close() != true) return
        expanded = false
        if (value != selected) select(value)
    }
    val angle by animateFloatAsState(
        -42f + 84f * options.indexOf(selected).coerceAtLeast(0) / (options.size - 1).coerceAtLeast(1),
        tween(if (LocalInstrumentMotionReduced.current) 0 else 150), label = "selector detent"
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(InstrumentShapes.small).background(LightGuide.well)
                    .border(1.dp, LightGuide.rim, InstrumentShapes.small).clickable(role = Role.Button) { expanded = true }
                    .semantics { contentDescription = title + ", " + label(selected) }.testTag(tag)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(instrumentPlate("knob"), null, Modifier.size(32.dp).rotate(angle))
                Text(label(selected), Modifier.weight(1f), color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium)
                Canvas(Modifier.size(12.dp)) {
                    val a = size.width
                    drawLine(LightGuide.muted, Offset(a * .14f, a * .36f), Offset(a * .50f, a * .72f), 1.4.dp.toPx(), StrokeCap.Round)
                    drawLine(LightGuide.muted, Offset(a * .50f, a * .72f), Offset(a * .86f, a * .36f), 1.4.dp.toPx(), StrokeCap.Round)
                }
            }
            if (expanded && options.size > 6) {
                val rows = options.mapIndexed { index, value -> index.toString() to label(value) }
                ChoiceSheet(title, rows, close, chosen = options.indexOf(selected).toString()) { key ->
                    pick(options[key.toInt()])
                }
            } else {
                InstrumentMenu(expanded, close) {
                    for ((index, value) in options.withIndex()) {
                        InstrumentMenuItem(
                            text = { Text(label(value)) }, onClick = { pick(value) },
                            modifier = Modifier.testTag(tag + "_option_" + index),
                            trailingIcon = { if (value == selected) Text("✓") }
                        )
                    }
                }
            }
        }
    }
}

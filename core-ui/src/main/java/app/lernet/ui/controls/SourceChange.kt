package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryLabels
import app.lernet.engine.RunMode

class SourceCaption(val name: String, val folder: String?, private val owner: String?) {
    fun label(moment: String): String = when {
        folder != null -> "$moment · $folder"
        owner != null -> "$moment · кассета из «$owner»"
        else -> moment
    }
}

fun LibraryLabels.sourceCaption(profileId: String, fallback: String, folderId: String?) =
    SourceCaption(profiles[profileId] ?: fallback, folders[folderId], owner(profileId))

@Composable
fun SourceChange(current: SourceCaption?, next: SourceCaption, proxy: Boolean, boost: Boolean, currentMode: RunMode?) {
    val now = current?.label("Сейчас")
    val after = next.label("После смены")
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("source_change")) {
        val wide = maxWidth >= 405.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (wide && current != null) {
                SwitchImpact(proxy, boost)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val before = when (currentMode) {
                        RunMode.PROXY -> "Прокси"
                        RunMode.FULL_VPN -> "VPN"
                        null -> "Сейчас"
                    }
                    val afterMode = if (proxy) "Прокси" else "VPN"
                    ChangeCassette(now.orEmpty(), current.name, before, LightGuide.muted, Modifier.weight(1f).testTag("source_before"))
                    ChangeCassette(after, next.name, afterMode, LightGuide.accent, Modifier.weight(1f).testTag("source_after"))
                }
            } else {
                if (current != null) CompactSource(now.orEmpty(), current, false)
                CompactSource(after, next, true)
                SwitchImpact(proxy, boost)
            }
        }
    }
}

@Composable
private fun CompactSource(label: String, source: SourceCaption, target: Boolean) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.width(35.dp), contentAlignment = Alignment.Center) { LibraryMediaGlyph(source.folder != null) }
        Column(Modifier.weight(1f)) {
            Text(label, color = if (target) LightGuide.accent else LightGuide.muted, style = MaterialTheme.typography.labelMedium)
            Text(source.name, color = LightGuide.ink, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ChangeCassette(label: String, name: String, mode: String, tone: Color, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // The print area can fit a mode at every supported size. Never clip a user-supplied name on it.
        CassetteFace("", mode, "", modifier = Modifier.widthIn(max = 300.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InstrumentLamp(tone)
            Text(label, color = tone, style = MaterialTheme.typography.labelLarge)
        }
        Text(name, color = LightGuide.ink, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun SourceChangeExpired(dismiss: () -> Unit) {
    val close = rememberDialogDecision().once(dismiss)
    InstrumentDialog(
        onDismissRequest = close, modifier = Modifier.testTag("source_change_expired"),
        title = { Text("Выбор устарел") }, scroll = rememberScrollState(),
        text = { Text("Сеанс или библиотека изменились. Чтобы сменить подключение, выбери источник ещё раз.") },
        confirmButton = { LightGuideKey("Закрыть", close, Modifier.fillMaxWidth()) }
    )
}

@Composable
fun SwitchImpact(proxy: Boolean, boost: Boolean = false) {
    Text(
        "Текущий сеанс прервётся. " + modeDescription(proxy, boost), Modifier.testTag("switch_impact"),
        style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink
    )
}

@Composable
fun ModeChangeDialog(proxy: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    val decision = rememberDialogDecision(proxy)
    val cancel = decision.once(dismiss)
    key(decision) {
        InstrumentDialog(
            onDismissRequest = cancel, modifier = Modifier.testTag("mode_change_dialog"),
            title = { Text(if (proxy) "Включить прокси?" else "Включить VPN?") },
            scroll = rememberScrollState(), text = {
                Column(Modifier.fillMaxWidth()) { SwitchImpact(proxy) }
            }, confirmButton = { SpringCommand("Отмена", "Включить", true, cancel, decision.once(confirm)) }
        )
    }
}

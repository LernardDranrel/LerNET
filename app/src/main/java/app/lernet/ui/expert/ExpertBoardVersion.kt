package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide

/** A template can be open in the editor while the tunnel is using another template or an older revision. */
internal class ExpertBoardVersion(state: ExpertUiState) {
    private val runtime = requireNotNull(state.runtime)
    private val running = runtime.phase == ExpertSessionPhase.RUNNING
    private val sameTemplate = state.appliedTemplateId == state.selectedTemplateId
    private val active = state.templates.firstOrNull { it.id == state.appliedTemplateId }?.name
    private val applied = running && active != null && runtime.appliedPolicy != null && runtime.appliedRevision != null
    private val sameRevision = applied && sameTemplate && !runtime.hasPendingPolicy()
    private val dirty = runtime.hasDraftChanges
    val selected = state.templates.firstOrNull { it.id == state.selectedTemplateId }?.name
    val errorCount = (runtime.errors + runtime.draftErrors).distinct().size
    val hasActions = dirty ||
        errorCount > 0 ||
        runtime.appliedPolicy?.let { it != runtime.draft } == true ||
        (running && runtime.hasPendingPolicy())

    val current = sameRevision && !dirty && !runtime.applying
    val status = when {
        errorCount > 0 -> "Ошибки · $errorCount"
        dirty -> "Черновик"
        runtime.applying -> "Применение"
        sameRevision -> "В туннеле"
        applied -> "Не применён"
        else -> "Сохранён"
    }

    val details = when {
        !running -> null
        !applied -> "Пока нет подтверждения, какая схема действует в туннеле."
        !sameTemplate -> "В туннеле действует другой шаблон «$active»."
        !sameRevision -> "В туннеле действует предыдущая версия этого шаблона."
        dirty -> "В туннеле действует сохранённая версия этого шаблона."
        else -> "В туннеле действует эта версия."
    }
}

@Composable
internal fun ExpertBoardHeader(version: ExpertBoardVersion, openDetails: () -> Unit, onPathCheck: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        val compact = maxWidth < 338.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val path = stringResource(R.string.expert_section_simulation)
        val button = Modifier.fillMaxHeight().heightIn(min = 40.dp)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tag = if (version.hasActions) "expert_schema_changes" else "expert_schema_version"
            InstrumentAuxKey(openDetails, Modifier.weight(1f).then(button).testTag(tag)) {
                if (compact) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        BoardStateLabel(version)
                        BoardTemplateName(version.selected)
                    }
                } else {
                    BoardTemplateName(version.selected, Modifier.weight(1f).padding(end = 4.dp))
                    BoardStateLabel(version)
                }
                KeyIcon(KeyGlyph.Next, Modifier.padding(start = 4.dp).size(14.dp))
            }
            InstrumentAuxKey(
                onPathCheck,
                button.testTag("expert_tab_simulation").semantics { contentDescription = path }
            ) {
                Text(if (compact) stringResource(R.string.expert_section_simulation_short) else path)
            }
        }
    }
}

@Composable
private fun BoardStateLabel(version: ExpertBoardVersion) {
    val light = when {
        version.errorCount > 0 -> MaterialTheme.colorScheme.error
        version.current -> LightGuide.success
        version.hasActions -> LightGuide.warning
        else -> LightGuide.muted
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        InstrumentLamp(light)
        Text(version.status, style = MaterialTheme.typography.labelSmall, color = light)
    }
}

@Composable
private fun BoardTemplateName(name: String?, modifier: Modifier = Modifier) {
    Text(
        name ?: "Шаблон", modifier,
        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge
    )
}

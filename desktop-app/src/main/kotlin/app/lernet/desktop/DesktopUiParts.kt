package app.lernet.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.VpnTone
import app.lernet.ui.controls.FailoverPanel
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.NameplateDialog
import java.nio.file.Path

@Composable
internal fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    NameplateDialog(title, initial, "Сохранить", onDismiss, onSave)
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, compact: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    InstrumentCard(
        modifier.fillMaxWidth(), border = BorderStroke(1.dp, desktopColors.outlineVariant.copy(alpha = .75f)),
        colors = CardDefaults.cardColors(containerColor = panel)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 6.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 12.dp), content = content
        )
    }
}

internal fun vpnColor(tone: VpnTone): Color = when (tone) {
    VpnTone.OFF -> muted
    VpnTone.PROGRESS -> blue
    VpnTone.WARNING -> hold
    VpnTone.GOOD -> green
    VpnTone.BAD -> desktopColors.error
}

internal fun chooseTransferFile(report: (String) -> Unit, suggestedName: String? = null): Path? = try {
    DesktopDocument.archive(suggestedName).choose()
} catch (_: Exception) {
    report("Не удалось открыть окно выбора файла. Повторите попытку.")
    null
}

@Composable
internal fun FailoverReportCard(
    report: FailoverReport,
    boundary: TrafficBoundary,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
) {
    FailoverPanel(report, boundary, Modifier.fillMaxWidth().padding(bottom = 14.dp), actions)
}

/** Fluent-style InfoBar: a coloured edge, a title, an optional message and actions on the right. */
@Composable
internal fun InfoBar(
    title: String,
    message: String?,
    tone: Color,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    Surface(
        color = tone.copy(alpha = .10f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, tone.copy(alpha = .35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    modifier = Modifier.heightIn(max = 162.dp).verticalScroll(rememberScrollState()),
                    fontWeight = FontWeight.SemiBold,
                    color = if (tone == muted) desktopColors.onSurface else tone
                )
                message?.takeIf { it.isNotBlank() }?.let {
                    SelectionContainer { Text(it, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                }
            }
            actions()
        }
    }
}

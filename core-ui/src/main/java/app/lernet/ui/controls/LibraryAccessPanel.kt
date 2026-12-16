package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The cartridge is at rest. Network health and traffic are unknown until a source has been read. */
@Composable
fun LibraryAccessPanel(
    caption: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    hint: String? = null,
    retry: (() -> Unit)? = null,
    retryLabel: String = "Повторить",
    other: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val short = compact || maxHeight < 320.dp * LocalDensity.current.fontScale
        Column(
            Modifier.widthIn(max = 468.dp).fillMaxWidth()
                .then(if (compact) Modifier.instrumentPlate(true) else Modifier)
                .padding(if (compact) 14.dp else 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!short) {
                    Box(Modifier.widthIn(max = 268.dp)) { CassetteFace(CassettePrint("", name = "LerNET", detail = "")) }
                } else if (compact) {
                    LibraryMediaGlyph(false)
                }
                Text(
                    caption,
                    Modifier.testTag("library_opening").semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (retry == null) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    },
                    textAlign = TextAlign.Center,
                    color = if (retry == null) LightGuide.ink else LightGuide.warning,
                    style = if (short) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium
                )
                hint?.let {
                    Text(it, color = LightGuide.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                }
                other?.invoke()
            }
            if (retry != null) InstrumentCommand(retry, Modifier.fillMaxWidth().testTag("library_retry")) { Text(retryLabel) }
        }
    }
}

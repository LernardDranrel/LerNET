package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The action stays reachable when a long name is ellipsized or text is enlarged. */
@Composable
fun LibraryUndoStrip(message: String, undo: () -> Unit, dismiss: () -> Unit, modifier: Modifier = Modifier) {
    LibraryActionStrip(message, "Отменить", "undo_delete", undo, dismiss, modifier.testTag("library_undo"))
}

/** Only an explicit press can open the returned id. A delayed click cannot consume a
 * later copy. The shelf may render one frame before its backing list is refreshed. */
@Composable
fun LibraryCopyStrip(
    id: String,
    name: String?,
    consume: (String) -> Boolean,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accessibility = LocalAccessibilityManager.current
    val current = rememberUpdatedState(consume)
    LaunchedEffect(id) {
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                12_000L, containsIcons = true,
                containsText = true, containsControls = true
            ) ?: 12_000L
        )
        current.value(id)
    }
    if (name != null) {
        LibraryActionStrip(name, "Открыть копию", "library_open_copy", {
            if (consume(id)) open(id)
        }, { consume(id) }, modifier.testTag("library_copy"))
    }
}

@Composable
private fun LibraryActionStrip(
    message: String,
    caption: String,
    actionTag: String,
    accept: () -> Unit,
    dismiss: () -> Unit,
    modifier: Modifier,
) {
    Surface(
        modifier.widthIn(max = 580.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = LightGuide.panel, shape = InstrumentShapes.small, shadowElevation = 6.dp
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(6.dp)) {
            val label: @Composable (Modifier) -> Unit = { space ->
                Text(
                    message, space.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            val actions: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    InstrumentKey(accept, Modifier.weight(1f, fill = false).heightIn(min = 48.dp).testTag(actionTag)) { Text(caption) }
                    InstrumentIconKey(dismiss, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(actionTag + "_dismiss")) {
                        KeyIcon(KeyGlyph.Close, description = "Закрыть")
                    }
                }
            }
            val captionSize = rememberTextMeasurer().measure(
                caption, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            ).size
            val minimum = with(LocalDensity.current) { captionSize.width.toDp() + 92.dp + 136.dp * fontScale }
            if (maxWidth < minimum) {
                Column(
                    Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    label(Modifier.fillMaxWidth())
                    actions()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    label(Modifier.weight(1f))
                    actions()
                }
            }
        }
    }
}

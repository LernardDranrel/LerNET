package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ReportPage(val id: String, val title: String, val section: String)

/** A report chapter gives direct access to its sheets through one tab. */
@Composable
fun ReportPageIndex(pages: List<ReportPage>, selectedId: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val page = pages.firstOrNull { it.id == selectedId } ?: pages.firstOrNull() ?: return
    val groups = remember(pages) { pages.groupBy(ReportPage::section) }
    var open by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 3.dp, bottomEnd = 3.dp)
    Row(modifier.fillMaxWidth().testTag("report-index"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEach { (chapter, leaves) ->
            val current = page.section == chapter
            Box(Modifier.weight(1f)) {
                val finish = {
                    focus.clearFocus()
                    ime?.hide()
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape)
                    .then(if (current) Modifier.paperStock() else Modifier.background(LightGuide.panel))
                    .border(1.dp, if (current) LightGuide.paperShade else LightGuide.rim, shape)
                    .selectable(current, role = Role.Tab) {
                        finish()
                        if (leaves.size == 1) onSelect(leaves.single().id) else open = chapter
                    }.testTag("report-chapter-" + chapter).padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center) {
                    Text(chapter, style = MaterialTheme.typography.labelMedium,
                        color = if (current) LightGuide.paperInk else LightGuide.ink, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                InstrumentMenu(open == chapter, { open = null }) {
                    leaves.forEach { leaf ->
                        InstrumentMenuItem(
                            text = { Text(leaf.title) },
                            onClick = {
                                open = null
                                if (leaf.id != selectedId) onSelect(leaf.id)
                            },
                            modifier = Modifier.semantics { selected = leaf.id == selectedId }
                                .testTag("report-page-" + leaf.id),
                        )
                    }
                }
            }
        }
    }
}

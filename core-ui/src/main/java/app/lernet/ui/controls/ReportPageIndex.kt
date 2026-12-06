package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class ReportPage(val id: String, val title: String, val section: String)

/** Every leaf is directly selectable from the paper index, including leaves in another chapter. */
@Composable
fun ReportPageIndex(pages: List<ReportPage>, selectedId: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val page = pages.firstOrNull { it.id == selectedId } ?: pages.firstOrNull() ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(modifier.fillMaxWidth().clip(InstrumentShapes.small).background(LightGuide.well)
        .border(1.dp, if (focused) LightGuide.accent else LightGuide.rim, InstrumentShapes.small).hoverable(interaction)
        .clickable(interaction, indication = null, role = Role.Button, onClickLabel = "Открыть оглавление отчёта") {
            focus.clearFocus()
            ime?.hide()
            open = true
        }.testTag("report-index").padding(4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).clip(InstrumentShapes.extraSmall).paperStock()
            .padding(start = 13.dp, end = 8.dp, top = 5.dp, bottom = 5.dp)) {
            if (page.section.isNotBlank() && page.section != page.title) {
                Text(page.section, color = LightGuide.paperInk, style = MaterialTheme.typography.labelSmall)
            }
            Text(page.title, color = LightGuide.paperInk, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        LinkedKeyFace("Оглавление", KeyGlyph.Menu, interaction, LocalInstrumentMotionReduced.current)
    }
    if (open) {
        val groups = remember(pages) { pages.groupBy { it.section } }
        val index = groups.entries.takeWhile { it.key != page.section }.sumOf { 1 + it.value.size }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
        InstrumentDialog({ open = false }, title = { Text("Оглавление") }, text = {
            LazyColumn(Modifier.fillMaxWidth(), state = list) {
                groups.forEach { (heading, leaves) ->
                    item("chapter:$heading") { GroupLegend(heading) }
                    items(leaves, key = { "page:" + it.id }) { leaf ->
                        val current = leaf.id == page.id
                        InstrumentJackRow(leaf.title, "", "", onOpen = {
                            open = false
                            if (!current) onSelect(leaf.id)
                        }, modifier = Modifier.libraryObjectSurface(current).semantics { selected = current }
                            .testTag("report-page-" + leaf.id))
                    }
                }
            }
        }, confirmButton = { InstrumentAuxKey({ open = false }) { Text("Закрыть") } })
    }
}

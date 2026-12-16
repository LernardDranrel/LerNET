package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderRemoval
import app.lernet.engine.text.ConfigListWords

@Composable
fun RemoveLibraryItem(
    title: String,
    name: String,
    detail: String,
    dismiss: () -> Unit,
    confirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    val decision = rememberDialogDecision(Triple(title, name, detail))
    val cancel = decision.once(dismiss)
    key(decision) {
        InstrumentDialog(
            onDismissRequest = cancel, layout = DialogLayout(modifier = modifier),
            title = { Text(title) }, scroll = rememberScrollState(), text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 7.dp),
                        color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
                    )
                    Text(detail, color = LightGuide.muted)
                }
            }, dismissButton = { LightGuideKey("Отмена", cancel) }, confirmButton = {
                InstrumentCommand(
                    decision.once(confirm), Modifier.testTag("library_confirm_delete"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LightGuide.errorContainer, contentColor = LightGuide.onErrorContainer
                    )
                ) { Text("Удалить") }
            }
        )
    }
}

@Composable
fun RemoveProfileDialog(name: String, rules: Int, inFolder: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    val detail = buildString {
        append(if (rules > 0) "Из библиотеки исчезнут конфиг и его личные правила ($rules)." else "Конфиг будет удалён из библиотеки.")
        if (inFolder) append(" Папка и её правила останутся.")
    }
    RemoveLibraryItem("Удалить конфиг?", name, detail, dismiss, confirm)
}

@Composable
fun RemoveLibraryFolder(target: FolderRemoval, dismiss: () -> Unit, confirm: () -> Unit) {
    val count = ConfigListWords.configCount(target.profileIds.size)
    val detail = when {
        target.subscription ->
            "В подписке $count. Удалятся сама подписка, её конфиги и правила. " +
                "Ваши отдельные копии останутся. Отменить это действие нельзя."
        target.profileIds.isEmpty() -> "Папка пуста. Её настройки и правила будут удалены."
        else ->
            "В папке $count. После удаления конфиги сохранятся со своими правилами в разделе «Без папки». " +
                "Общие правила и настройки папки будут удалены. Сразу после удаления можно нажать «Отменить»."
    }
    RemoveLibraryItem(
        if (target.subscription) "Удалить подписку?" else "Удалить папку?",
        target.name, detail, dismiss, confirm
    )
}

@Composable
fun MoveProfileDialog(
    name: String,
    currentFolder: String?,
    folders: List<Pair<String, String>>,
    dismiss: () -> Unit,
    move: (String?) -> Unit,
    choosePosition: (() -> Unit)? = null,
    labels: DestinationLabels = DestinationLabels(),
) {
    var selected by rememberSaveable(name, currentFolder) { mutableStateOf(currentFolder) }
    var search by rememberSaveable(name, currentFolder) { mutableStateOf("") }
    val targets = remember(folders) { listOf(null to "Без папки") + folders }
    val visible = remember(targets, search) { targets.filter { it.second.contains(search.trim(), ignoreCase = true) } }
    val offered = selected
    val canMove = selected != currentFolder && visible.any { it.first == selected }
    val decision = rememberDialogDecision(Triple(name, currentFolder, folders) to offered)
    val cancel = decision.once(dismiss)
    val state = rememberLazyListState()
    LaunchedEffect(search) { state.scrollToItem(0) }
    LaunchedEffect(visible, selected) {
        if (selected != currentFolder && visible.none { it.first == selected }) selected = currentFolder
    }
    InstrumentDialog(onDismissRequest = cancel, title = { Text(labels.title) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DestinationSearch(folders.size, search) { search = it }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 430.dp)
                    .testTag("library_destinations").selectableGroup(),
                state = state
            ) {
                if (search.isBlank() && name.isNotEmpty()) item("source") { SourceName(name) }
                items(visible, key = { (id, _) -> id?.let { "folder/$it" } ?: "root" }) { (id, label) ->
                    DestinationRow(id, label, selected == id, currentFolder == id) { selected = id }
                }
                destinationHints(
                    empty = visible.isEmpty(),
                    noFolders = folders.isEmpty() && currentFolder == null && choosePosition == null,
                    choosePosition = choosePosition?.takeIf { search.isBlank() }?.let { decision.once(it) },
                )
            }
        }
    }, confirmButton = {
        key(decision, canMove) {
            SpringCommand("Отмена", labels.confirmLabel, canMove, cancel) {
                if (canMove && canCommitDestination(targets, offered, selected, search) && decision.close()) move(offered)
            }
        }
    })
}

private fun canCommitDestination(
    targets: List<Pair<String?, String>>,
    offered: String?,
    selected: String?,
    search: String,
): Boolean = offered == selected && targets.any { it.first == offered && it.second.contains(search.trim(), ignoreCase = true) }

@Composable
private fun DestinationSearch(count: Int, search: String, update: (String) -> Unit) {
    if (count > 6 || search.isNotEmpty()) {
        InstrumentSearch(
            search, update, "Найти папку", Modifier.fillMaxWidth(), wellHeight = 46.dp,
            inputModifier = Modifier.testTag("library_destination_search")
        )
    }
}

@Composable
private fun SourceName(name: String) {
    Text(
        name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 6.dp),
        color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
    )
}

@Composable
private fun DestinationRow(id: String?, label: String, selected: Boolean, current: Boolean, choose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).libraryObjectSurface(selected)
            .testTag(if (id == null) "destination_root" else "destination_folder_$id")
            .selectable(selected, role = Role.RadioButton, onClick = choose)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LibraryMediaGlyph(folder = id != null)
        Text(label, Modifier.weight(1f))
        if (current) Text("Сейчас", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
    }
}

private fun LazyListScope.destinationHints(empty: Boolean, noFolders: Boolean, choosePosition: (() -> Unit)?) {
    if (empty) item("empty") { Text("Совпадений нет", Modifier.padding(8.dp), color = LightGuide.muted) }
    if (noFolders) {
        item("hint") {
            Text(
                "В библиотеке пока нет обычных папок. Создайте папку через меню добавления.",
                Modifier.padding(8.dp), color = LightGuide.muted
            )
        }
    }
    if (choosePosition != null) {
        item("position") {
            InstrumentAuxKey(choosePosition, Modifier.fillMaxWidth().testTag("library_choose_position")) {
                Text("Указать место в библиотеке")
            }
        }
    }
}

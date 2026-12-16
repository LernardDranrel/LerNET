package app.lernet.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.routing.PatternSign
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.TabLayout
import app.lernet.ui.controls.TabOptions
import app.lernet.ui.controls.TabOverflow
import app.lernet.ui.controls.ToggleLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WindowsProgramPicker(
    initial: List<String>,
    defaultPath: Boolean,
    close: () -> Unit,
    bypass: Boolean = false,
    apply: (List<String>) -> Unit,
) {
    val draft = remember { ProgramSelection(initial, defaultPath, bypass) }
    val source = LocalProgramSource.current
    val job = rememberCoroutineScope()
    val listing = rememberProgramListing(source, draft.lookup, includeInstalled = true)
    val entries by remember(draft, listing.entries) { derivedStateOf { draft.visible(listing.entries) } }
    val scroll = rememberLazyListState()
    LaunchedEffect(draft.category, draft.query, draft.fullPath) { scroll.scrollToItem(0) }
    InstrumentDialog(
        { if (!draft.choosing) close() },
        title = { Text((if (bypass) "В обход VPN · " else "Программы · ") + draft.selected.size) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                draft.Filters { draft.choose(source, job) }
                DialogList(
                    Modifier.fillMaxWidth().weight(1f, fill = false).testTag("program-list"), state = scroll,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (draft.category == ProgramGroup.SELECTED) {
                        selectedProcesses(draft)
                    } else {
                        catalogue(draft, listing, source, entries)
                    }
                }
            }
        },
        dismissButton = { InstrumentAuxKey(close, Modifier.testTag("program-cancel"), enabled = !draft.choosing) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand({ apply(draft.selected) }, Modifier.testTag("program-apply"), enabled = !draft.choosing) {
                Text(if (bypass) "Сохранить" else "Выбрать")
            }
        }
    )
}

@Composable
private fun ProgramSelection.Filters(choose: () -> Unit) {
    InstrumentSearch(
        query, { query = it }, "Название, файл или путь", Modifier.fillMaxWidth(),
        inputModifier = Modifier.testTag("program-search")
    )
    InstrumentTabs(
        ProgramGroup.entries,
        category,
        { it.title },
        { category = it },
        options = TabOptions(tag = { "program-" + it.name }),
        layout = TabLayout(overflow = TabOverflow.WRAP),
    )
    if (category != ProgramGroup.SELECTED) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (bypass) {
                Text("По имени файла", Modifier.weight(1f), color = LightGuide.ink)
            } else {
                InstrumentTabs(
                    listOf(false, true),
                    fullPath,
                    { if (it) "Полный путь" else "Имя файла" },
                    { fullPath = it },
                    Modifier.weight(1f),
                    options = TabOptions(tag = { "program-path-" + it }),
                )
            }
            InstrumentAuxKey({ choose() }, Modifier.testTag("program-file"), enabled = !choosing) {
                Text(if (choosing) "…" else "+ .exe")
            }
        }
        Text(
            when {
                bypass -> "Все копии с таким именем пойдут напрямую. Регистр букв важен."
                fullPath -> "Только указанный файл. Регистр букв важен."
                else -> "Все программы с точно таким именем, даже из других папок. Регистр букв важен."
            },
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    if (pickingError) {
        Text(
            "Не удалось выбрать программу. Проверьте файл или введите имя вручную.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.problem
        )
    }
}

// Never read a file mentioned only by a saved or imported rule.
private fun LazyListScope.selectedProcesses(draft: ProgramSelection) {
    val selected = draft.selected
    val query = draft.query
    val bypass = draft.bypass
    val indices = selected.indices.filter { selected[it].contains(query.trim(), true) }
    if (indices.isEmpty()) {
        item {
            Text(if (selected.isEmpty()) "Программы ещё не выбраны" else "Нет совпадений")
        }
    }
    itemsIndexed(indices) { _, i ->
        val raw = selected[i]
        val label = if (bypass) {
            raw
        } else {
            (if (PatternSign.negated(raw)) "Кроме " else "") + PatternSign.body(raw)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            InstrumentIconKey(
                { draft.remove(raw) },
                Modifier.size(48.dp).testTag("program-remove-" + i)
            ) {
                KeyIcon(KeyGlyph.Close, description = "Убрать " + label)
            }
        }
    }
}

private fun LazyListScope.catalogue(
    draft: ProgramSelection,
    listing: ProgramListing,
    source: ProgramSource,
    entries: List<WindowsAppEntry>,
) {
    val marks = draft.selected.associateBy { if (draft.bypass) it else PatternSign.body(it) }
    val pending = listing.pending
    val retry = listing.retryCaption
    if (pending == ProgramScan.RUNNING || pending != null && draft.category != ProgramGroup.RUNNING) {
        item {
            val label =
                if (pending == ProgramScan.RUNNING) "Ищем запущенные программы…" else "Ищем установленные программы…"
            Text(label, color = LightGuide.muted)
        }
    } else if (retry != null) {
        item {
            InstrumentAuxKey({ draft.lookup++ }, Modifier.fillMaxWidth().testTag("program-retry")) { Text(retry) }
        }
    } else if (entries.isEmpty()) {
        item {
            Text("Нет совпадений. Можно указать файл .exe.")
        }
    }
    itemsIndexed(entries, key = { _, app -> app.executable.absolutePath }) { i, app ->
        val name = draft.identity(app)
        draft.ProgramRow(source, i, app, name, marks[name])
    }
}

@Composable
private fun ProgramSelection.ProgramRow(source: ProgramSource, i: Int, app: WindowsAppEntry, name: String, marked: String?) {
    val icon by produceState<ImageBitmap?>(null, app.executable) {
        value = withContext(Dispatchers.IO) {
            try {
                source.icon(app)
            } catch (_: RuntimeException) {
                null
            }
        }
    }
    val allowed = marked != null || usable(name)
    InstrumentToggleRow(
        marked != null,
        { toggle(name) },
        Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("program-item-" + i),
        allowed,
        Role.Checkbox,
        layout = ToggleLayout(gap = 8.dp, padding = PaddingValues(vertical = 5.dp)),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            icon?.let { Image(it, null, Modifier.fillMaxSize()) } ?: Text(app.label.take(1))
        }
        Column(Modifier.weight(1f)) {
            Text(app.label)
            Text(
                app.executable.absolutePath, color = LightGuide.muted,
                style = MaterialTheme.typography.bodySmall
            )
            if (!allowed) {
                Text(
                    if (!bypass && !fullPath) {
                        "Для этого имени выберите полный путь"
                    } else {
                        "Не удалось определить имя файла"
                    },
                    color = LightGuide.warning,
                    style = MaterialTheme.typography.labelSmall
                )
            } else if (!bypass && marked != null && PatternSign.negated(marked)) {
                Text("Исключение", color = LightGuide.warning, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePatterns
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
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Consult the Windows catalogue only when the owner opens this picker. */
internal interface ProgramSource {
    fun current(): List<WindowsAppEntry> = emptyList()
    fun entries(): List<WindowsAppEntry>
    fun choose(): File?
    fun icon(entry: WindowsAppEntry): ImageBitmap?
}

private object InstalledPrograms : ProgramSource {
    override fun current() = WindowsAppCatalog.running()
    override fun entries() = WindowsAppCatalog.installed()
    override fun choose() = chooseWindowsExecutable()
    override fun icon(entry: WindowsAppEntry) = WindowsProcessIdentity.resolveObservation(entry.executable.absolutePath)?.icon
}

internal val LocalProgramSource = staticCompositionLocalOf<ProgramSource> { InstalledPrograms }
private enum class Group(val title: String) {
    ALL("Все"),
    RUNNING("Запущены"),
    INSTALLED("Установлены"),
    SELECTED("Выбраны"),
}

@Composable
internal fun WindowsProgramPicker(
    initial: List<String>,
    defaultPath: Boolean,
    close: () -> Unit,
    bypass: Boolean = false,
    apply: (List<String>) -> Unit,
) {
    val source = LocalProgramSource.current
    val job = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initial.distinct()) }
    var fullPath by remember {
        val modes = initial.map { RoutePatterns.processPath(PatternSign.body(it)) }.distinct()
        mutableStateOf(!bypass && (modes.singleOrNull() ?: defaultPath))
    }
    var category by remember { mutableStateOf(Group.ALL) }
    var choosing by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf(0) }
    var pickingError by remember { mutableStateOf(false) }
    val listing = rememberProgramListing(source, lookup, includeInstalled = true)
    val catalog = listing.entries
    var picked by remember { mutableStateOf<List<WindowsAppEntry>>(emptyList()) }
    fun identity(entry: WindowsAppEntry) = if (fullPath) entry.executable.absolutePath else entry.processName
    fun usable(value: String): Boolean = if (bypass) {
        RoutePatterns.processFileName(value)
    } else {
        !value.startsWith('!') && RoutePatterns.token(ConditionKind.PROCESS, value, fullPath) == value
    }
    fun toggle(value: String) {
        selected = when {
            !bypass -> RoutePatterns.select(selected, value)
            value in selected -> selected - value
            else -> selected + value
        }
    }
    val entries = remember(catalog, picked, category, query) {
        val text = query.trim()
        (catalog + picked).distinctBy { it.executable.absolutePath }.filter { entry ->
            val matches = when (category) {
                Group.ALL -> true
                Group.RUNNING -> entry.running
                Group.INSTALLED -> entry.installed
                Group.SELECTED -> false
            }
            matches && (entry.label.contains(text, true) || entry.executable.absolutePath.contains(text, true))
        }
    }
    val marks = remember(selected) { selected.associateBy { if (bypass) it else PatternSign.body(it) } }
    val scroll = rememberLazyListState()
    LaunchedEffect(category, query, fullPath) { scroll.scrollToItem(0) }
    fun choose() {
        if (choosing) return
        choosing = true
        pickingError = false
        job.launch {
            try {
                val file = withContext(Dispatchers.IO) { source.choose() } ?: return@launch
                val entry = WindowsAppEntry(file.nameWithoutExtension, file)
                val value = identity(entry)
                if (!usable(value)) {
                    pickingError = true
                    return@launch
                }
                picked = picked + entry
                // Keep a saved exclusion until it is explicitly removed or edited.
                if (selected.none { (if (bypass) it else PatternSign.body(it)) == value }) selected = selected + value
                query = value
                category = Group.ALL
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pickingError = true
            } finally {
                choosing = false
            }
        }
    }
    InstrumentDialog(
        { if (!choosing) close() }, title = {
            Text((if (bypass) "В обход VPN · " else "Программы · ") + selected.size)
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                InstrumentSearch(
                    query, { query = it }, "Название, файл или путь", Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("program-search")
                )
                InstrumentTabs(
                    Group.entries, category, { it.title }, { category = it },
                    tag = { "program-" + it.name }, wrapWhenNarrow = true
                )
                if (category != Group.SELECTED) {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (bypass) {
                            Text("По имени файла", Modifier.weight(1f), color = LightGuide.ink)
                        } else {
                            InstrumentTabs(
                                listOf(false, true), fullPath, { if (it) "Полный путь" else "Имя файла" },
                                { fullPath = it }, Modifier.weight(1f), tag = { "program-path-" + it }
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
                DialogList(
                    Modifier.fillMaxWidth().weight(1f, fill = false).testTag("program-list"), state = scroll,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (category == Group.SELECTED) {
                        val indices = selected.indices.filter { selected[it].contains(query.trim(), true) }
                        if (indices.isEmpty()) {
                            item {
                                Text(if (selected.isEmpty()) "Программы ещё не выбраны" else "Нет совпадений")
                            }
                        }
                        // Never read a file mentioned only by a saved or imported rule.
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
                                    { selected = selected.filterIndexed { index, _ -> i != index } },
                                    Modifier.size(48.dp).testTag("program-remove-" + i)
                                ) {
                                    KeyIcon(KeyGlyph.Close, description = "Убрать " + label)
                                }
                            }
                        }
                    } else {
                        val pending = listing.pending
                        val retry = listing.retryCaption
                        if (pending == ProgramScan.RUNNING || pending != null && category != Group.RUNNING) {
                            item {
                                val label =
                                    if (pending == ProgramScan.RUNNING) "Ищем запущенные программы…" else "Ищем установленные программы…"
                                Text(label, color = LightGuide.muted)
                            }
                        } else if (retry != null) {
                            item {
                                InstrumentAuxKey({ lookup++ }, Modifier.fillMaxWidth().testTag("program-retry")) { Text(retry) }
                            }
                        } else if (entries.isEmpty()) {
                            item {
                                Text("Нет совпадений. Можно указать файл .exe.")
                            }
                        }
                        itemsIndexed(entries, key = { _, app -> app.executable.absolutePath }) { i, app ->
                            val name = identity(app)
                            val marked = marks[name]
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
                                marked != null, { toggle(name) },
                                Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("program-item-" + i),
                                allowed, Role.Checkbox, gap = 8.dp, padding = PaddingValues(vertical = 5.dp)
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
                    }
                }
            }
        },
        dismissButton = { InstrumentAuxKey(close, Modifier.testTag("program-cancel"), enabled = !choosing) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand({ apply(selected) }, Modifier.testTag("program-apply"), enabled = !choosing) {
                Text(if (bypass) "Сохранить" else "Выбрать")
            }
        }
    )
}

private fun chooseWindowsExecutable(): File? {
    var chosen: File? = null
    SwingUtilities.invokeAndWait {
        chosen = DesktopDocument.program().choose()?.toFile()
    }
    return chosen?.also { file ->
        require(file.extension.equals("exe", ignoreCase = true) && file.isFile) { "Expected a Windows executable" }
    }
}

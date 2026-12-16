package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.routing.ConditionKind
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePatterns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ProgramGroup(val title: String) {
    ALL("Все"),
    RUNNING("Запущены"),
    INSTALLED("Установлены"),
    SELECTED("Выбраны"),
}

/** File-name exclusions preserve exact case. Rule conditions can also use paths and negative patterns. */
internal class ProgramSelection(initial: List<String>, defaultPath: Boolean, val bypass: Boolean) {
    var query by mutableStateOf("")
    var selected by mutableStateOf(initial.distinct())
        private set
    var fullPath by mutableStateOf(initialPath(initial, defaultPath))
    var category by mutableStateOf(ProgramGroup.ALL)
    var choosing by mutableStateOf(false)
        private set
    var pickingError by mutableStateOf(false)
        private set
    var lookup by mutableStateOf(0)
    private var picked by mutableStateOf<List<WindowsAppEntry>>(emptyList())

    private fun initialPath(initial: List<String>, defaultPath: Boolean): Boolean {
        val modes = initial.map { RoutePatterns.processPath(PatternSign.body(it)) }.distinct()
        return !bypass && (modes.singleOrNull() ?: defaultPath)
    }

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

    fun remove(raw: String) {
        selected = selected - raw
    }

    fun visible(catalog: List<WindowsAppEntry>): List<WindowsAppEntry> {
        val text = query.trim()
        return (catalog + picked).distinctBy { it.executable.absolutePath }.filter { entry ->
            val matches = when (category) {
                ProgramGroup.ALL -> true
                ProgramGroup.RUNNING -> entry.running
                ProgramGroup.INSTALLED -> entry.installed
                ProgramGroup.SELECTED -> false
            }
            matches && (entry.label.contains(text, true) || entry.executable.absolutePath.contains(text, true))
        }
    }

    fun choose(source: ProgramSource, scope: CoroutineScope) {
        if (choosing) return
        choosing = true
        pickingError = false
        scope.launch {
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
                category = ProgramGroup.ALL
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pickingError = true
            } finally {
                choosing = false
            }
        }
    }
}

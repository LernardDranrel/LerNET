package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class ProgramScan { RUNNING, INSTALLED }

/** Keep only the last successful read of each source, and only while its panel is composed. */
internal data class ProgramListing(
    val running: List<WindowsAppEntry> = emptyList(),
    val installed: List<WindowsAppEntry> = emptyList(),
    val entries: List<WindowsAppEntry> = emptyList(),
    val pending: ProgramScan? = ProgramScan.RUNNING,
    val runningFailed: Boolean = false,
    val installedFailed: Boolean = false,
) {
    val retryCaption: String? get() = when {
        pending != null -> null
        runningFailed && installedFailed -> "Оба списка недоступны. Повторить"
        runningFailed -> "Не удалось обновить запущенные программы. Повторить"
        installedFailed -> "Не удалось обновить установленные программы. Повторить"
        else -> null
    }
}

@Composable
internal fun rememberProgramListing(source: ProgramSource, reload: Int, includeInstalled: Boolean): ProgramListing {
    var listing by remember(source, includeInstalled) { mutableStateOf(ProgramListing()) }
    LaunchedEffect(source, reload, includeInstalled) {
        listing = listing.copy(pending = ProgramScan.RUNNING)
        val active = readPrograms(source::current)
        val running = active ?: listing.running
        val interim = listing.copy(
            running = running,
            entries = if (listing.installed.isEmpty()) running else listing.entries,
            pending = if (includeInstalled) ProgramScan.INSTALLED else null,
            runningFailed = active == null,
        )
        listing = interim
        if (includeInstalled) {
            val result = readPrograms(source::entries)
            val installed = result ?: interim.installed
            listing = interim.copy(
                installed = installed,
                entries = withContext(Dispatchers.IO) { mergePrograms(running, installed) },
                pending = null,
                installedFailed = result == null,
            )
        }
    }
    return listing
}

private suspend fun readPrograms(load: () -> List<WindowsAppEntry>): List<WindowsAppEntry>? =
    try {
        withContext(Dispatchers.IO) { load() }
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

/** Preserve the early rows and add applications that were not already running. */
private fun mergePrograms(running: List<WindowsAppEntry>, installed: List<WindowsAppEntry>): List<WindowsAppEntry> {
    val byPath = WindowsAppCatalog.merge(running + installed).associateBy { it.executable.absolutePath }
    val paths = running.mapTo(linkedSetOf()) { it.executable.absolutePath }
    return paths.mapNotNull(byPath::get) + byPath.filterKeys { it !in paths }.values
}

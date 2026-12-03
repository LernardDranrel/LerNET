package app.lernet.ui.controls

import androidx.compose.runtime.*
import app.lernet.config.transfer.RouteScheme
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberSchemeFiles(finish: (RouteScheme?, String?) -> Unit): SchemeFiles {
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(finish)
    fun choose(document: RouteScheme?) {
        val dialog = FileDialog(null as Frame?, if (document == null) "Загрузить схему" else "Выгрузить схему",
            if (document == null) FileDialog.LOAD else FileDialog.SAVE)
        val path = try {
            if (document != null) dialog.file = "LerNET-route.json"
            dialog.isVisible = true
            dialog.file?.let { Path.of(dialog.directory, it) }
        } finally { dialog.dispose() }
        if (path == null) { done(null, null); return }
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    if (document == null) Files.newInputStream(path).use(RouteScheme::read)
                    else {
                        val temp = Files.createTempFile(path.parent, ".lernet-", ".tmp")
                        try {
                            Files.writeString(temp, document.encode())
                            try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
                            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING) }
                        } finally { Files.deleteIfExists(temp) }
                        null
                    }
                }
                done(loaded, if (document != null) "Сохранено в ${path.fileName}" else null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { done(null, e.localizedMessage ?: "Не удалось прочитать или записать схему") }
        }
    }
    return SchemeFiles({ choose(null) }, ::choose)
}

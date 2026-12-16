package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.RouteScheme
import app.lernet.desktop.DesktopDocument
import app.lernet.desktop.writeSelectedFile
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun exchangeScheme(path: Path, document: RouteScheme?): RouteScheme? {
    if (document == null) return Files.newInputStream(path).use(RouteScheme::read)
    val text = document.encode()
    writeSelectedFile(path) { it.write(text.encodeToByteArray(throwOnInvalidSequence = true)) }
    return null
}

@Composable
internal fun rememberSchemeFiles(finish: (RouteScheme?, String?) -> Unit): SchemeFiles {
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(finish)
    var busy by remember { mutableStateOf(false) }
    fun choose(document: RouteScheme?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val path = DesktopDocument.scheme(document != null).choose()
                if (path == null) {
                    done(null, null)
                } else {
                    val loaded = withContext(Dispatchers.IO) { exchangeScheme(path, document) }
                    done(loaded, if (document != null) "Файл схемы сохранён" else null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                done(null, error.schemeFileError(document != null))
            } finally {
                busy = false
            }
        }
    }
    return SchemeFiles({ choose(null) }, ::choose, busy)
}

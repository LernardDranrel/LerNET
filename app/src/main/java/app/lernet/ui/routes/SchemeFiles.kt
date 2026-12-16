package app.lernet.ui.routes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.config.transfer.RouteScheme
import app.lernet.ui.controls.SchemeFiles
import app.lernet.ui.controls.schemeFileError
import app.lernet.ui.isPickedDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READING = "read"

@Composable
internal fun rememberSchemeFiles(finish: (RouteScheme?, String?) -> Unit): SchemeFiles {
    val resolver = LocalContext.current.contentResolver
    val export: PendingSchemeExport = viewModel()
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(finish)
    var request by rememberSaveable { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    fun busy() = request != null || preparing || processing
    fun io(writing: Boolean, work: () -> RouteScheme?) {
        processing = true
        scope.launch {
            try {
                processScheme(writing, work) { document, message -> done(document, message) }
            } finally {
                processing = false
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (request == READING) {
            request = null
            if (uri == null) {
                done(null, null)
            } else {
                io(false) {
                    require(uri.isPickedDocument())
                    requireNotNull(resolver.openInputStream(uri)).use(RouteScheme::read)
                }
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        request?.takeUnless { it == READING }?.let { token ->
            request = null
            export.deliver(token, uri, done) { destination, bytes ->
                io(true) {
                    require(destination.isPickedDocument())
                    requireNotNull(resolver.openOutputStream(destination, "wt")).use { out -> out.write(bytes) }
                    null
                }
            }
        }
    }
    return SchemeFiles(open = {
        if (!busy()) {
            request = READING
            try {
                open.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            } catch (_: Exception) {
                request = null
                done(null, "Выбор файла недоступен. Проверьте системное приложение «Файлы».")
            }
        }
    }, save = { document ->
        if (!busy()) {
            preparing = true
            scope.launch {
                try {
                    prepareExport(document, export, { request = it }, { save.launch("LerNET-route.json") }) {
                        done(null, it)
                    }
                } finally {
                    preparing = false
                }
            }
        }
    }, busy = busy())
}

private suspend fun processScheme(
    writing: Boolean,
    work: () -> RouteScheme?,
    done: (RouteScheme?, String?) -> Unit,
) {
    try {
        val document = withContext(Dispatchers.IO) { work() }
        done(document, if (writing) "Файл схемы сохранён" else null)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        done(null, error.schemeFileError(writing))
    }
}

private suspend fun prepareExport(
    document: RouteScheme,
    export: PendingSchemeExport,
    pending: (String?) -> Unit,
    launch: () -> Unit,
    failed: (String) -> Unit,
) {
    var token: String? = null
    try {
        val bytes = withContext(Dispatchers.Default) { document.encode().toByteArray(Charsets.UTF_8) }
        token = export.stage(bytes)
        pending(token)
        launch()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        token?.let(export::take)
        pending(null)
        failed(error.schemeFileError(true))
    }
}

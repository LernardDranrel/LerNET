package app.lernet.ui.routes

import app.lernet.ui.controls.SchemeFiles

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.lernet.config.transfer.RouteScheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberSchemeFiles(finish: (RouteScheme?, String?) -> Unit): SchemeFiles {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(finish)
    var staged by rememberSaveable { mutableStateOf<String?>(null) }
    val resolver = context.contentResolver
    fun io(work: suspend () -> Pair<RouteScheme?, String?>) = scope.launch {
        try { val (document, message) = withContext(Dispatchers.IO) { work() }; done(document, message) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { done(null, e.localizedMessage ?: "Не удалось прочитать или записать схему") }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) io { requireNotNull(resolver.openInputStream(uri)).use(RouteScheme::read) to null }
        else done(null, null)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val name = staged
        staged = null
        if (name != null) io {
            val file = File(context.cacheDir, name)
            try {
                if (uri != null) requireNotNull(resolver.openOutputStream(uri, "wt")).use { out -> file.inputStream().use { it.copyTo(out) } }
                null to if (uri != null) "Файл схемы сохранён" else null
            } finally { file.delete() }
        } else done(null, null)
    }
    return SchemeFiles({ open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, { document ->
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val text = document.encode()
                    File.createTempFile("route-", ".json", context.cacheDir).also { it.writeText(text) }
                }
                staged = file.name
                save.launch("LerNET-route.json")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { done(null, e.localizedMessage ?: "Не удалось выгрузить схему") }
        }
    })
}

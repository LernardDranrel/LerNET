package app.lernet.log

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.redact.SecretRedactor
import app.lernet.ui.PendingDocument
import app.lernet.ui.isPickedDocument
import app.lernet.ui.launchSystemActivity
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only a successfully closed file may acknowledge the previous session. Cancellation leaves it pending. */
@Composable
internal fun rememberJournalExport(onCrashSaved: () -> Unit = {}): (Boolean) -> Unit {
    val context = LocalContext.current.applicationContext
    val acknowledge by rememberUpdatedState(onCrashSaved)
    var fromCrash by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var writing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val previousSession = fromCrash ?: return@rememberLauncherForActivityResult
        fromCrash = null
        if (uri != null) {
            val store = (context as? LerNetApp)?.logStore
            if (store == null) {
                LogShare.showFailure(context)
            } else {
                writing = true
                LogShare.saveSession(context, store, uri) { success ->
                    writing = false
                    if (success && previousSession) acknowledge()
                }
            }
        }
    }
    return { previousSession ->
        if (writing) {
            Toast.makeText(context, R.string.journal_writing, Toast.LENGTH_SHORT).show()
        } else if (fromCrash == null) {
            fromCrash = previousSession
            if (!launchSystemActivity { picker.launch(LogShare.SUGGESTED_NAME) }) {
                fromCrash = null
                LogShare.showFailure(context)
            }
        }
    }
}

internal class PendingRecordingExport : PendingDocument<String>()

@Composable
internal fun rememberRecordingExport(pending: PendingRecordingExport): (String) -> Unit {
    val context = LocalContext.current.applicationContext
    var request by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val id = request ?: return@rememberLauncherForActivityResult
        request = null
        val recording = pending.take(id)
        when {
            uri == null -> Unit
            recording == null -> Toast.makeText(context, R.string.journal_recording_expired, Toast.LENGTH_LONG).show()
            else -> LogShare.saveText(context, recording, uri)
        }
    }
    return { recording ->
        if (request == null) {
            request = pending.stage(recording)
            if (!launchSystemActivity { picker.launch("lernet-live.txt") }) {
                request?.let(pending::take)
                request = null
                Toast.makeText(context, R.string.expert_picker_missing, Toast.LENGTH_LONG).show()
            }
        }
    }
}

internal enum class JournalExport(@param:StringRes val message: Int, val canAcknowledge: Boolean) {
    SAVED(R.string.logs_saved, true),
    GAPS(R.string.journal_saved_gaps, true),
    PARTIAL(R.string.journal_saved_partial, false)
}

object LogShare {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    const val SUGGESTED_NAME = "LerNET-journal.txt"

    fun saveSession(context: Context, store: AppLogStore, uri: Uri, onComplete: (Boolean) -> Unit = {}) =
        save(context.applicationContext, uri, onComplete, store::writeShareBundle)

    fun saveText(context: Context, text: String, uri: Uri) =
        save(context.applicationContext, uri, {}) {
            it.write(SecretRedactor.redact(text).toByteArray(Charsets.UTF_8))
            JournalExport.SAVED
        }

    private fun save(context: Context, uri: Uri, onComplete: (Boolean) -> Unit, write: (OutputStream) -> JournalExport) {
        scope.launch {
            var report = JournalExport.PARTIAL
            val saved = uri.isPickedDocument() &&
                writeDocument({ context.contentResolver.openOutputStream(uri, "wt") }) {
                    report = write(it)
                }
            withContext(Dispatchers.Main) {
                if (saved) {
                    val duration = if (report == JournalExport.SAVED) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                    Toast.makeText(context, report.message, duration).show()
                } else {
                    showFailure(context)
                }
                onComplete(saved && report.canAcknowledge)
            }
        }
    }

    /** Includes opening, writing, flushing and closing. A provider can report failure at any of those steps. */
    internal suspend fun writeDocument(open: () -> OutputStream?, write: (OutputStream) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { requireNotNull(open()).buffered().use(write) }.isSuccess
        }

    internal fun showFailure(context: Context) {
        Toast.makeText(context, R.string.logs_save_failed, Toast.LENGTH_SHORT).show()
    }
}

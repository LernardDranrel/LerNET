package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.LibraryCopyStrip
import app.lernet.ui.controls.LightGuide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberProfileCopy(): DesktopProfileCopy {
    val scope = rememberCoroutineScope()
    return remember(scope) { DesktopProfileCopy(scope) }
}

/** The latest copy is an offer to inspect it. Mounting a source remains a separate action. */
internal class DesktopProfileCopy(private val scope: CoroutineScope) {
    private var id by mutableStateOf<String?>(null)
    private var failed by mutableStateOf(false)
    var writing by mutableStateOf(false)
        private set
    val visible get() = writing || id != null || failed

    fun start(save: suspend () -> String?) {
        if (writing) return
        writing = true
        failed = false
        id = null
        scope.launch {
            try {
                id = save()
                failed = id == null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                writing = false
            }
        }
    }

    private fun consume(expected: String): Boolean {
        if (expected != id) return false
        id = null
        return true
    }

    @Composable
    fun Status(name: (String) -> String?, open: (String) -> Unit) {
        if (writing) {
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(240)
                slow = true
            }
            if (slow) Text("Копируем кассету…", Modifier.testTag("library_copy_pending"))
        } else if (failed) {
            InstrumentAuxKey({ failed = false }, Modifier.fillMaxWidth().testTag("library_copy_issue")) {
                Text("Не удалось создать копию · Закрыть", color = LightGuide.problem)
            }
        }
        id?.let { copy -> LibraryCopyStrip(copy, name(copy), ::consume, open) }
    }
}

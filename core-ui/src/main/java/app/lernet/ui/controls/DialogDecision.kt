package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Only the first decision on this exact prompt may reach the caller, even before Compose disposes it. */
class DialogDecision<T : Any> internal constructor(initial: T) {
    internal var options by mutableStateOf(initial)
        private set
    private var open = true

    internal fun update(shown: T, next: T) {
        if (open && options === shown) options = next
    }

    fun close(): Boolean {
        if (!open) return false
        open = false
        return true
    }

    fun once(action: () -> Unit): () -> Unit = { if (close()) action() }

    internal fun accept(shown: T): Boolean = options === shown && close()
}

@Composable
fun rememberDialogDecision(identity: Any? = Unit): DialogDecision<Unit> = rememberDialogOptions(Unit, identity)

@Composable
internal fun <T : Any> rememberDialogOptions(initial: T, identity: Any? = Unit): DialogDecision<T> {
    val consent = remember(identity) { DialogDecision(initial) }
    DisposableEffect(consent) { onDispose { consent.close() } }
    return consent
}

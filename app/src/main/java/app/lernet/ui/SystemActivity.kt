package app.lernet.ui

import android.content.ActivityNotFoundException
import java.util.concurrent.CancellationException

/** A device may lack a document provider or its administrator may restrict a settings screen. */
internal fun launchSystemActivity(action: () -> Unit): Boolean = try {
    action()
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: IllegalStateException) {
    false
}

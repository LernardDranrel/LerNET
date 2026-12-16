package app.lernet.ui.routes

import android.net.Uri
import app.lernet.config.transfer.RouteScheme
import app.lernet.ui.PendingDocument

internal class PendingSchemeExport : PendingDocument<ByteArray>() {
    /** Consume the token even if the user closed the picker. Never truncate after process death. */
    fun deliver(
        token: String,
        uri: Uri?,
        done: (RouteScheme?, String?) -> Unit,
        write: (Uri, ByteArray) -> Unit,
    ) {
        val bytes = take(token)
        when {
            uri == null -> done(null, null)
            bytes == null -> done(null, "Схема не записана. Откройте её заново и повторите выгрузку.")
            else -> write(uri, bytes)
        }
    }
}

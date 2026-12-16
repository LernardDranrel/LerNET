package app.lernet.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import java.util.UUID

/** Accept a document selected through the Android picker. No raw filesystem paths. */
internal fun Uri.isPickedDocument(): Boolean =
    scheme == ContentResolver.SCHEME_CONTENT && !authority.isNullOrBlank()

/** Keep the approved payload in memory. Only the opaque ticket survives in Android's saved state. */
internal abstract class PendingDocument<T : Any> : ViewModel() {
    private var ticket: String? = null
    private var data: T? = null

    fun stage(content: T): String = UUID.randomUUID().toString().also {
        ticket = it
        data = content
    }

    fun take(id: String): T? {
        if (ticket != id) return null
        return data.also { forget() }
    }

    fun forget() {
        ticket = null
        data = null
    }

    override fun onCleared() = forget()
}

package app.lernet.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

// ClipDescription.EXTRA_IS_SENSITIVE, including on devices below API 33.
// Only the OS decides whether to suppress a clipboard preview.
private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"

/** Copy only on a user command. The service can refuse access or reject a large Binder message.
 * Never log the exception or read the clipboard back to check a potentially private value. */
internal fun Context.copyUserText(text: String, sensitive: Boolean = true): Boolean {
    return try {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("LerNET", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        true
    } catch (_: Exception) {
        false
    }
}

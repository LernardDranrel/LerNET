package app.lernet.desktop

import androidx.compose.runtime.staticCompositionLocalOf
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.SystemFlavorMap
import java.awt.datatransfer.Transferable

/** Only invoked on a copy command. Tests supply a local Clipboard, never the device clipboard. */
internal val LocalUserCopy = staticCompositionLocalOf<(String) -> Boolean> {
    { text -> UserClipboard.write(text) }
}

internal object UserClipboard {
    // https://learn.microsoft.com/windows/win32/dataxchg/clipboard-formats#cloud-clipboard-and-clipboard-history-formats
    private const val EXCLUDE = "ExcludeClipboardContentFromMonitorProcessing"
    private val marker = DataFlavor("application/x-lernet-local-clipboard;class=\"[B\"", "Local only")

    /** Publish the native history opt-out and the text together. Never read or clear an older clip. */
    fun write(text: String, destination: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard }): Boolean {
        return try {
            val formats = SystemFlavorMap.getDefaultFlavorMap() as? SystemFlavorMap ?: return false
            // Only our private, non-text flavor has this mapping. Never change the system text flavors.
            formats.setNativesForFlavor(marker, arrayOf(EXCLUDE))
            destination().setContents(LocalText(text), null)
            true
        } catch (_: Exception) {
            false
        }
    }

    private class LocalText(value: String) : Transferable {
        private val selection = StringSelection(value)
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(marker) + selection.transferDataFlavors
        override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == marker || selection.isDataFlavorSupported(flavor)
        override fun getTransferData(flavor: DataFlavor): Any =
            if (flavor == marker) byteArrayOf(1) else selection.getTransferData(flavor)
    }
}

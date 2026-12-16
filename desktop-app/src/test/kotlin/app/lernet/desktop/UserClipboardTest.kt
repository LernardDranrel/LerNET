package app.lernet.desktop

import com.google.common.truth.Truth.assertThat
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.SystemFlavorMap
import org.junit.Test

class UserClipboardTest {
    @Test fun historyOptOutAccompaniesTheOriginalUnicodeTextInOneTransferable() {
        val target = Clipboard("local test")
        val expected = "Пример пароля · синтетический"
        val table = SystemFlavorMap.getDefaultFlavorMap() as SystemFlavorMap
        val before = table.getNativesForFlavor(DataFlavor.stringFlavor)
        repeat(2) { assertThat(UserClipboard.write(expected) { target }).isTrue() }
        val payload = target.getContents(null)
        val marker = payload.transferDataFlavors.single {
            "ExcludeClipboardContentFromMonitorProcessing" in table.getNativesForFlavor(it)
        }
        assertThat(payload.isDataFlavorSupported(marker)).isTrue()
        assertThat(payload.getTransferData(marker) as ByteArray).isNotEmpty()
        assertThat(payload.getTransferData(DataFlavor.stringFlavor)).isEqualTo(expected)
        assertThat(table.getNativesForFlavor(DataFlavor.stringFlavor)).isEqualTo(before)
        assertThat(payload.toString()).doesNotContain(expected)
    }

    @Test fun aLockedClipboardIsNeverReportedAsCopied() {
        assertThat(UserClipboard.write("sample") { error("busy") }).isFalse()
        assertThat(UserClipboard.write("sample") { throw SecurityException("blocked") }).isFalse()
    }
}

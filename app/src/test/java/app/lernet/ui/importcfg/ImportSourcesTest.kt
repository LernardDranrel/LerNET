package app.lernet.ui.importcfg

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportSourcesTest {
    private val resolver get() = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private fun offer(bytes: ByteArray): Uri = Uri.parse("content://input.test/file").also {
        shadowOf(resolver).registerInputStream(it, bytes.inputStream())
    }

    private val message = "trojan://local@localhost:443#Москва"

    @Test fun realPickerStreamsDecodeUtf8AndLargeQrImages() {
        val size = 2400
        val matrix = QRCodeWriter().encode(message, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val image = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        image.compress(Bitmap.CompressFormat.PNG, 100, out)
        image.recycle()
        assertEquals(message, (ImportSources.readQr(resolver, offer(out.toByteArray())) as ImportSources.Result.Text).value)
        val bom = "\uFEFF $message ".toByteArray()
        assertEquals(message, (ImportSources.readText(resolver, offer(bom)) as ImportSources.Result.Text).value)
        assertEquals(ImportSources.Result.Unreadable, ImportSources.readText(resolver, offer(byteArrayOf(-62))))
        assertEquals(ImportSources.Result.Unreadable, ImportSources.readText(resolver, offer(byteArrayOf(65, 0))))
        assertEquals(ImportSources.Result.TooLarge, ImportSources.readText(resolver, offer(ByteArray(ImportSources.MAX_FILE_BYTES + 1))))
        assertEquals(ImportSources.Result.Unreadable, ImportSources.readQr(resolver, offer(bom)))
    }
}

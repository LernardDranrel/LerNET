package app.lernet.desktop

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopQrTest {
    private val message = "trojan://local@localhost:443#Москва"

    @Test fun realPickerStreamsDecodeUtf8AndLargeQrImages() {
        val size = 2400
        val matrix = QRCodeWriter().encode(message, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, size, size, pixels, 0, size)
        val file = Files.createTempFile("lernet-qr-fixture", ".png")
        try {
            ImageIO.write(image, "png", file.toFile())
            assertEquals(message, DesktopQr.readFile(file))
            Files.writeString(file, "bad")
            assertNull(DesktopQr.decodeFile(file))
            assertTrue(runCatching { DesktopQr.readFile(file) }.isFailure)
        } finally {
            image.flush()
            Files.deleteIfExists(file)
        }
    }
}

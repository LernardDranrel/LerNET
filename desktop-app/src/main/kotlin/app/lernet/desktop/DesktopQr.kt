package app.lernet.desktop

import app.lernet.config.parse.ImportText
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.awt.image.BufferedImage
import java.nio.file.Path
import javax.imageio.ImageIO

/** QR from a picture — same idea as Android ImportSources.QrDecoder (ZXing core, no network). */
object DesktopQr {
    fun decodeFile(file: Path): String? = runCatching { readFile(file) }.getOrNull()

    fun readFile(file: Path, checkActive: () -> Unit = {}): String? {
        ImageIO.createImageInputStream(file.toFile())?.use { input ->
            if (input.length() > ImportText.QR_LIMIT) throw ImportText.TooLarge(ImportText.QR_LIMIT)
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull()
                ?: error("Не удалось прочитать картинку")
            try {
                reader.setInput(input, true, true)
                val sample = ImportText.qrSample(reader.getWidth(0), reader.getHeight(0))
                val options = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
                checkActive()
                val image = reader.read(0, options)
                return try {
                    checkActive()
                    decode(image)?.trim()?.takeIf(String::isNotEmpty)
                } finally {
                    image.flush()
                }
            } finally {
                reader.dispose()
            }
        }
        error("Нет доступа к файлу")
    }

    fun decode(image: BufferedImage): String? {
        val width = image.width
        val height = image.height
        if (width !in 1..ImportText.QR_SIDE || height !in 1..ImportText.QR_SIDE) return null
        val argb = IntArray(width * height)
        image.getRGB(0, 0, width, height, argb, 0, width)
        val source = RGBLuminanceSource(width, height, argb)
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
        for (bitmap in listOf(BinaryBitmap(HybridBinarizer(source)), BinaryBitmap(GlobalHistogramBinarizer(source)))) {
            try {
                return MultiFormatReader().decode(bitmap, hints).text
            } catch (_: NotFoundException) {
            } catch (_: Exception) {
            }
        }
        return null
    }
}

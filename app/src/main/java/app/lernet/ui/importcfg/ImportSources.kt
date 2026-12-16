package app.lernet.ui.importcfg

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import app.lernet.config.parse.ImportText
import app.lernet.ui.isPickedDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.CancellationException

/**
 * Audit N16: a config can come from a file or from a picture with a QR code.
 * Everything stays on the phone: the file is read through the system picker (no storage permission),
 * the QR code is read by ZXing core — a plain Java library, no network and no Google Play services.
 */
internal object ImportSources {
    /** Config files are text; a larger file is almost surely the wrong one. */
    const val MAX_FILE_BYTES = ImportText.CONFIG_LIMIT

    sealed interface Result {
        class Text(val value: String) : Result
        data object TooLarge : Result
        data object PictureTooLarge : Result
        data object Unreadable : Result
        data object NoQr : Result
    }

    fun readText(resolver: ContentResolver, uri: Uri, checkActive: () -> Unit = {}): Result = try {
        require(uri.isPickedDocument())
        resolver.openInputStream(uri)?.use { Result.Text(ImportText.read(it, MAX_FILE_BYTES, checkActive)) } ?: Result.Unreadable
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ImportText.TooLarge) {
        Result.TooLarge
    } catch (_: Exception) {
        Result.Unreadable
    }

    fun readQr(resolver: ContentResolver, uri: Uri, checkActive: () -> Unit = {}): Result {
        if (!uri.isPickedDocument()) return Result.Unreadable
        return try {
            // Content providers can yield a different stream on the next open. Read only once.
            val bytes = resolver.openInputStream(uri)?.use { ImportText.readBytes(it, ImportText.QR_LIMIT, checkActive) }
                ?: return Result.Unreadable
            decodePicture(bytes, checkActive)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ImportText.TooLarge) {
            Result.PictureTooLarge
        } catch (_: Exception) {
            Result.Unreadable
        }
    }

    private fun decodePicture(bytes: ByteArray, checkActive: () -> Unit): Result {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImportText.qrSample(bounds.outWidth, bounds.outHeight)
        }
        checkActive()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return Result.Unreadable
        return try {
            val w = bitmap.width
            val h = bitmap.height
            if (w !in 1..ImportText.QR_SIDE || h !in 1..ImportText.QR_SIDE) return Result.Unreadable
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            checkActive()
            val text = QrDecoder.decode(pixels, w, h)
            if (text.isNullOrBlank()) Result.NoQr else Result.Text(text.trim())
        } finally {
            bitmap.recycle()
        }
    }
}

/** Pure part, checked by a JVM test with a QR code drawn by ZXing itself. */
internal object QrDecoder {
    fun decode(argb: IntArray, width: Int, height: Int): String? {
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

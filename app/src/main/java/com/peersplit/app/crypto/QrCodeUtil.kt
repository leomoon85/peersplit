package com.peersplit.app.crypto

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Generates and decodes QR code bitmaps for air-gapped peer group invites and ledger sync.
 */
object QrCodeUtil {

    /**
     * Generates an Android Bitmap representing a QR Code of the given content.
     * Encodes at 1:1 module resolution and scales by an exact integer factor so
     * high-density group invite QR codes have crisp, uniform modules.
     */
    fun generateQrBitmap(
        content: String,
        widthPx: Int = 1024,
        heightPx: Int = 1024
    ): Bitmap {
        val ecLevel = if (content.length > 500) ErrorCorrectionLevel.L else ErrorCorrectionLevel.M
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ecLevel,
            EncodeHintType.MARGIN to 4,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )

        val writer = QRCodeWriter()
        val rawMatrix = writer.encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val matrixWidth = rawMatrix.width
        val matrixHeight = rawMatrix.height
        val targetSize = maxOf(widthPx, heightPx)
        val scale = maxOf(2, targetSize / maxOf(matrixWidth, matrixHeight))
        val outWidth = matrixWidth * scale
        val outHeight = matrixHeight * scale

        val pixels = IntArray(outWidth * outHeight)
        for (my in 0 until matrixHeight) {
            val baseY = my * scale
            for (mx in 0 until matrixWidth) {
                val color = if (rawMatrix[mx, my]) Color.BLACK else Color.WHITE
                val baseX = mx * scale
                for (dy in 0 until scale) {
                    val rowOffset = (baseY + dy) * outWidth + baseX
                    for (dx in 0 until scale) {
                        pixels[rowOffset + dx] = color
                    }
                }
            }
        }
        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, outWidth, 0, 0, outWidth, outHeight)
        return bitmap
    }

    /**
     * Decodes a QR code string from an Android Bitmap image.
     */
    fun decodeQrBitmap(bitmap: Bitmap): String? {
        val softBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            bitmap
        }
        val width = softBitmap.width
        val height = softBitmap.height
        val pixels = IntArray(width * height)
        softBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val source = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.CHARACTER_SET to "UTF-8"
        )
        val reader = MultiFormatReader()

        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: Exception) {
            try {
                reader.reset()
                reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text
            } catch (_: Exception) {
                null
            }
        }
    }
}

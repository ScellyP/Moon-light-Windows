package com.scell.moonlight.sync

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Pure-JVM QR matrix generator so UI layers can render crisp pairing QR codes without AWT dependencies.
 */
object QrCodeEncoder {
    data class Matrix(
        val size: Int,
        val bits: BooleanArray,
    )

    fun encode(payload: String, preferredSize: Int = 256): Matrix {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
        )
        val bitMatrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, preferredSize, preferredSize, hints)
        val w = bitMatrix.width
        val h = bitMatrix.height
        val size = minOf(w, h)
        val bits = BooleanArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bits[y * size + x] = bitMatrix.get(x, y)
            }
        }
        return Matrix(size = size, bits = bits)
    }
}

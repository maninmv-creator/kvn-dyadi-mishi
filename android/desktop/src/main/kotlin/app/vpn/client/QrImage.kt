package app.vpn.client

import app.vpn.client.ui.encodeQr
import java.awt.image.BufferedImage

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import javax.imageio.ImageIO

fun saveQrImage(value: String, file: File) {
    val qr = encodeQr(value, 768)
    val image = BufferedImage(qr.width, qr.height, BufferedImage.TYPE_BYTE_BINARY)
    val pixels = IntArray(qr.width * qr.height) { i ->
        if (qr[i % qr.width, i / qr.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    image.setRGB(0, 0, qr.width, qr.height, pixels, 0, qr.width)
    check(ImageIO.write(image, "PNG", file))
}

internal fun readQrImage(file: File): String? = runCatching {
    if (file.length() !in 1L..20_000_000L) return null
    val input = ImageIO.createImageInputStream(file) ?: return null
    input.use {
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
        try {
            reader.input = input
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width.toLong() * height > 16_000_000L) return null
            val image = reader.read(0)
            val pixels = image.getRGB(0, 0, width, height, null, 0, width)
            val source = RGBLuminanceSource(width, height, pixels)
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
        } finally { reader.dispose() }
    }
}.getOrNull()

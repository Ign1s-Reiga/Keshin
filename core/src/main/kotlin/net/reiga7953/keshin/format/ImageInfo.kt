package net.reiga7953.keshin.format

/** PNG のヘッダーから幅と高さだけ読む。 */
object PngInfo {
    private val SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun size(png: ByteArray): Pair<Int, Int>? {
        if (png.size < 24 || !png.copyOfRange(0, 8).contentEquals(SIG)) return null
        if (String(png, 12, 4, Charsets.US_ASCII) != "IHDR") return null
        fun int(o: Int) = ((png[o].toInt() and 0xFF) shl 24) or ((png[o + 1].toInt() and 0xFF) shl 16) or
            ((png[o + 2].toInt() and 0xFF) shl 8) or (png[o + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }

    /** IHDR の色の種類（0 はグレースケール、2 は RGB、3 はパレット、4 はグレースケールと透明度、6 は RGBA）。PNG でなければ null */
    fun colorType(png: ByteArray): Int? {
        if (size(png) == null || png.size < 26) return null
        return png[25].toInt() and 0xFF
    }
}

/** JPEG の SOF から幅と高さだけ読む。 */
object JpegInfo {
    fun size(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 4 || (b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return null
        var i = 2
        while (i + 4 <= b.size) {
            if ((b[i].toInt() and 0xFF) != 0xFF) return null
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue }
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue }
            if (marker == 0xD9 || marker == 0xDA) return null
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 2) return null
            val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof) {
                if (i + 9 > b.size) return null
                val h = ((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF)
                val w = ((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)
                return if (w > 0 && h > 0) w to h else null
            }
            i += 2 + len
        }
        return null
    }
}

/** 小さな PNG を書く（試験用など）。 */
object PngWriter {
    /** [argb] は 0xAARRGGBB を幅×高さぶん */
    fun rgba(width: Int, height: Int, argb: IntArray): ByteArray {
        require(argb.size == width * height)
        val raw = java.io.ByteArrayOutputStream()
        for (y in 0 until height) {
            raw.write(0)
            for (x in 0 until width) {
                val c = argb[y * width + x]
                raw.write(c ushr 16 and 0xFF); raw.write(c ushr 8 and 0xFF); raw.write(c and 0xFF); raw.write(c ushr 24 and 0xFF)
            }
        }
        val out = java.io.ByteArrayOutputStream()
        val d = java.io.DataOutputStream(out)
        d.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            d.writeInt(data.size)
            val t = type.toByteArray(Charsets.US_ASCII)
            d.write(t); d.write(data)
            val crc = java.util.zip.CRC32().apply { update(t); update(data) }
            d.writeInt(crc.value.toInt())
        }
        val ihdr = java.io.ByteArrayOutputStream().also { o ->
            java.io.DataOutputStream(o).apply { writeInt(width); writeInt(height); write(byteArrayOf(8, 6, 0, 0, 0)) }
        }.toByteArray()
        chunk("IHDR", ihdr)
        val z = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(z).use { it.write(raw.toByteArray()) }
        chunk("IDAT", z.toByteArray())
        chunk("IEND", ByteArray(0))
        d.flush()
        return out.toByteArray()
    }
}

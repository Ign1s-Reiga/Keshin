package net.reiga7953.keshin.texture

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * テクスチャの縮小。ほかの人のアバターを表示するとき、クライアント設定の上限より大きいテクスチャを縮める。
 * ファイルとキャッシュは元のまま置き、GPU に載せる画像だけを縮める。
 */
object TextureScale {

    /** 長い辺が [maxSize] 以下になる大きさ。縦横比を保ち、どちらの辺も 1 以上。上限以下ならそのまま */
    fun fit(width: Int, height: Int, maxSize: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxSize > 0)
        val longest = max(width, height)
        if (longest <= maxSize) return width to height
        val scale = maxSize.toDouble() / longest
        return (width * scale).roundToInt().coerceIn(1, maxSize) to (height * scale).roundToInt().coerceIn(1, maxSize)
    }

    /**
     * RGBA 8 bit の画像（左上から行ごと）を [newWidth]×[newHeight] に縮める。拡大はしない。
     * 元の画素が新しい画素に重なる面積で平均する。透明な画素の色が混ざって縁が黒ずまないように、
     * 色に透明度を掛けてから平均し、最後に戻す。
     */
    fun downscale(rgba: ByteArray, width: Int, height: Int, newWidth: Int, newHeight: Int): ByteArray {
        require(rgba.size == width * height * 4)
        require(newWidth in 1..width && newHeight in 1..height)
        val src = FloatArray(width * height * 4)
        for (i in 0 until width * height) {
            val o = i * 4
            val a = (rgba[o + 3].toInt() and 0xFF) / 255f
            src[o] = (rgba[o].toInt() and 0xFF) * a
            src[o + 1] = (rgba[o + 1].toInt() and 0xFF) * a
            src[o + 2] = (rgba[o + 2].toInt() and 0xFF) * a
            src[o + 3] = a * 255f
        }

        // 横を縮める
        val mid = FloatArray(newWidth * height * 4)
        val columns = weights(width, newWidth)
        for (y in 0 until height) {
            for (d in 0 until newWidth) {
                val o = (y * newWidth + d) * 4
                for ((s, w) in columns[d]) {
                    val i = (y * width + s) * 4
                    for (c in 0 until 4) mid[o + c] += src[i + c] * w
                }
            }
        }

        // 縦を縮める
        val dst = FloatArray(newWidth * newHeight * 4)
        val rows = weights(height, newHeight)
        for (d in 0 until newHeight) {
            for ((s, w) in rows[d]) {
                for (x in 0 until newWidth) {
                    val o = (d * newWidth + x) * 4
                    val i = (s * newWidth + x) * 4
                    for (c in 0 until 4) dst[o + c] += mid[i + c] * w
                }
            }
        }

        val out = ByteArray(newWidth * newHeight * 4)
        for (i in 0 until newWidth * newHeight) {
            val o = i * 4
            val a = dst[o + 3]
            if (a <= 0f) continue // 色も透明度も 0
            val k = 255f / a
            for (c in 0 until 3) out[o + c] = (dst[o + c] * k).roundToInt().coerceIn(0, 255).toByte()
            out[o + 3] = a.roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /** 新しい画素ごとに、重なる元の画素の番号と、重なる長さの割合（合計 1） */
    private fun weights(oldLength: Int, newLength: Int): Array<List<Pair<Int, Float>>> {
        val ratio = oldLength.toDouble() / newLength
        return Array(newLength) { d ->
            val start = d * ratio
            val end = (d + 1) * ratio
            val list = ArrayList<Pair<Int, Float>>()
            for (s in floor(start).toInt() until min(ceil(end).toInt(), oldLength)) {
                val overlap = min(end, s + 1.0) - max(start, s.toDouble())
                if (overlap > 0) list += s to (overlap / ratio).toFloat()
            }
            list
        }
    }
}

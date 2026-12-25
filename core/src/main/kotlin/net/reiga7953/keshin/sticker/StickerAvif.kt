package net.reiga7953.keshin.sticker

import org.glavo.avif.AvifFrame
import org.glavo.avif.AvifImageReader
import org.glavo.avif.AvifPixelFormat

/** 読んだステッカー。[frames] は [width] × [height] の ARGB（アルファは乗算していない。上の行から）、[durationsMs] はコマの長さ */
class DecodedSticker(val width: Int, val height: Int, val frames: List<IntArray>, val durationsMs: IntArray) {
    val animated: Boolean get() = frames.size > 1

    /** 1 周の長さ（ミリ秒。止まった絵なら 0） */
    val loopMs: Long get() = if (animated) durationsMs.sumOf { it.toLong() } else 0L

    /** 始まりから [elapsedMs] たったときに出すコマ（繰り返す） */
    fun frameAt(elapsedMs: Long): Int {
        if (!animated) return 0
        val loop = loopMs
        if (loop <= 0) return 0
        var t = Math.floorMod(elapsedMs, loop)
        for (i in durationsMs.indices) {
            t -= durationsMs[i]
            if (t < 0) return i
        }
        return durationsMs.size - 1
    }
}

/**
 * ステッカーの AVIF を読む（クライアントで使う）。純 Java のデコーダー javif（org.glavo:avif）を使うので、どの OS でも動く。
 * サーバーが作ったものしか届かないが、壊れたものやおかしな大きさのものは断る
 */
object StickerAvif {
    /** 読む絵の長い辺とコマ数の上限（サーバーが作るものより少し広く取る） */
    const val MAX_SIDE = 1024
    const val MAX_FRAMES = 200

    /** 動く絵でコマの長さが分からないときの長さ（ミリ秒） */
    const val DEFAULT_FRAME_MS = 100

    fun decode(bytes: ByteArray): DecodedSticker {
        try {
            AvifImageReader.open(bytes).use { reader ->
                val info = reader.info()
                val w = info.width()
                val h = info.height()
                if (w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE) throw StickerException("bad AVIF size (${w}x$h)")
                val count = if (info.animated()) info.frameCount() else 1
                if (count !in 1..MAX_FRAMES) throw StickerException("bad AVIF frame count ($count)")
                val durations = IntArray(count) { DEFAULT_FRAME_MS }
                val sequence = info.sequenceInfo()
                if (count > 1 && sequence != null && sequence.mediaTimescale() > 0) {
                    val d = sequence.frameDurations()
                    for (i in 0 until minOf(count, d.size)) {
                        durations[i] = (d[i].toLong() * 1000L / sequence.mediaTimescale()).toInt().coerceAtLeast(1)
                    }
                }
                val frames = (0 until count).map { i -> argb8(reader.readFrame(i), w, h) }
                return DecodedSticker(w, h, frames, if (count == 1) intArrayOf(0) else durations)
            }
        } catch (e: StickerException) {
            throw e
        } catch (e: Exception) {
            throw StickerException("cannot decode AVIF: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** コマを 8 ビットの ARGB にする（16 ビットのコマは上の 8 ビットを取る） */
    private fun argb8(frame: AvifFrame, w: Int, h: Int): IntArray {
        if (frame.width() != w || frame.height() != h) throw StickerException("AVIF frame size differs")
        if (frame.pixelFormat() == AvifPixelFormat.ARGB_8888) return frame.intPixels()
        val wide = frame.longPixels()
        return IntArray(wide.size) { i ->
            val p = wide[i]
            val a = (p ushr 56).toInt() and 0xFF
            val r = (p ushr 40).toInt() and 0xFF
            val g = (p ushr 24).toInt() and 0xFF
            val b = (p ushr 8).toInt() and 0xFF
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

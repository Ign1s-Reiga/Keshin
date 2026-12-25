package net.reiga7953.keshin.sticker

import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** ステッカーの上限（設計書「ステッカー」） */
data class StickerLimits(
    /** 送られてくる元のファイルの大きさ */
    val maxInputBytes: Int = 4 * 1024 * 1024,
    /** 元の絵の縦横（GIF は画面の大きさとコマの大きさ） */
    val maxSourceSide: Int = 4096,
    /** 元の GIF のコマ数 */
    val maxSourceFrames: Int = 1000,
    /** 止まった絵の長い辺（これより大きければ縮める） */
    val maxStillSide: Int = 512,
    /** 動く絵の長い辺 */
    val maxAnimatedSide: Int = 256,
    /** 動く絵のコマ数（多ければ間引いて長さを足す） */
    val maxFrames: Int = 100,
    /** 出来た AVIF の大きさ */
    val maxAvifBytes: Int = 1024 * 1024,
)

/** ステッカーを受け付けない理由。[reason] はログ向けの短い文 */
class StickerException(val reason: String) : Exception(reason)

/** 受け付ける元の形式 */
enum class StickerFormat(val imageIoName: String) {
    PNG("png"),
    JPEG("jpeg"),
    GIF("gif"),
}

/**
 * AVIF に渡す前の絵。[frames] はどれも [width] × [height] の TYPE_INT_ARGB（アルファは乗算していない）、
 * [durationsMs] はコマの長さ（ミリ秒）。1 コマなら止まった絵
 */
class StickerFrames(val width: Int, val height: Int, val frames: List<BufferedImage>, val durationsMs: IntArray) {
    val animated: Boolean get() = frames.size > 1
}

/**
 * ステッカーの元のファイル（PNG・JPEG・GIF）を、AVIF に渡すコマにする（サーバーで使う）。
 *
 * - 形式は先頭のバイトで見分け、拡張子は見ない。それ以外は断る
 * - 中身を読む前に縦横を調べ、[StickerLimits.maxSourceSide] を超えるものは断る（小さなファイルで巨大な絵を作らせない）
 * - GIF はコマを重ね方（残す・背景に戻す・前に戻す）どおりに重ねて、1 枚ずつの絵にする。コマの長さが 0〜1（1/100 秒）なら 0.1 秒とみなす（ブラウザと同じ）
 * - 止まった絵は長い辺 [StickerLimits.maxStillSide]、動く絵は [StickerLimits.maxAnimatedSide] まで縮める。動く絵のコマが
 *   [StickerLimits.maxFrames] より多ければ、同じ数ずつまとめて先頭のコマだけ残し、長さは足す
 */
object StickerSource {
    /** GIF のコマの長さが短すぎるとき（0〜1/100 秒）に使う長さ（ミリ秒） */
    const val SHORT_GIF_DELAY_MS = 100

    fun detect(bytes: ByteArray): StickerFormat? {
        fun startsWith(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        return when {
            startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> StickerFormat.PNG
            startsWith(0xFF, 0xD8, 0xFF) -> StickerFormat.JPEG
            startsWith(0x47, 0x49, 0x46, 0x38, 0x37, 0x61) || startsWith(0x47, 0x49, 0x46, 0x38, 0x39, 0x61) -> StickerFormat.GIF
            else -> null
        }
    }

    fun read(bytes: ByteArray, limits: StickerLimits = StickerLimits()): StickerFrames {
        if (bytes.size > limits.maxInputBytes) throw StickerException("file too large (${bytes.size} bytes)")
        val format = detect(bytes) ?: throw StickerException("not a PNG, JPEG or GIF file")
        val raw = withReader(format, bytes) { reader -> if (format == StickerFormat.GIF) readGif(reader, limits) else readStill(reader, limits) }
        val reduced = reduce(raw, limits.maxFrames)
        val maxSide = if (reduced.animated) limits.maxAnimatedSide else limits.maxStillSide
        val (w, h) = fit(reduced.width, reduced.height, maxSide)
        if (w == reduced.width && h == reduced.height) return reduced
        return StickerFrames(w, h, reduced.frames.map { scale(it, w, h) }, reduced.durationsMs)
    }

    /** 長い辺を [maxSide] 以下にした大きさ（大きくはしない。どちらの辺も 1 以上） */
    fun fit(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val k = maxSide.toDouble() / longest
        return max(1, (width * k).roundToInt()) to max(1, (height * k).roundToInt())
    }

    /** コマを [maxFrames] 以下にする。同じ数ずつまとめて先頭のコマを残し、まとめたコマの長さを足す */
    fun reduce(frames: StickerFrames, maxFrames: Int): StickerFrames {
        val n = frames.frames.size
        if (n <= maxFrames) return frames
        val step = ceil(n.toDouble() / maxFrames).toInt()
        val kept = ArrayList<BufferedImage>()
        val durations = ArrayList<Int>()
        var i = 0
        while (i < n) {
            kept += frames.frames[i]
            var sum = 0L
            for (j in i until minOf(n, i + step)) sum += frames.durationsMs[j]
            durations += sum.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            i += step
        }
        return StickerFrames(frames.width, frames.height, kept, durations.toIntArray())
    }

    private fun <T> withReader(format: StickerFormat, bytes: ByteArray, block: (ImageReader) -> T): T {
        val reader = ImageIO.getImageReadersByFormatName(format.imageIoName).asSequence().firstOrNull()
            ?: throw StickerException("no ImageIO reader for ${format.imageIoName}")
        val input = ImageIO.createImageInputStream(ByteArrayInputStream(bytes)) ?: throw StickerException("cannot open the image")
        try {
            reader.setInput(input, false, false)
            return block(reader)
        } catch (e: StickerException) {
            throw e
        } catch (e: Exception) {
            throw StickerException("cannot read the image: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            reader.dispose()
            input.close()
        }
    }

    private fun checkSize(width: Int, height: Int, limits: StickerLimits) {
        if (width <= 0 || height <= 0) throw StickerException("empty image")
        if (width > limits.maxSourceSide || height > limits.maxSourceSide) throw StickerException("image too large (${width}x$height)")
    }

    private fun readStill(reader: ImageReader, limits: StickerLimits): StickerFrames {
        val w = reader.getWidth(0)
        val h = reader.getHeight(0)
        checkSize(w, h, limits)
        return StickerFrames(w, h, listOf(argb(reader.read(0))), intArrayOf(0))
    }

    private fun readGif(reader: ImageReader, limits: StickerLimits): StickerFrames {
        val count = reader.getNumImages(true)
        if (count <= 0) throw StickerException("no frames")
        if (count > limits.maxSourceFrames) throw StickerException("too many frames ($count)")
        // 画面の大きさ（無ければ最初のコマの大きさ）
        val screen = reader.streamMetadata?.let { m -> child(m.getAsTree(GIF_STREAM) as IIOMetadataNode, "LogicalScreenDescriptor") }
        var width = screen?.getAttribute("logicalScreenWidth")?.toIntOrNull() ?: 0
        var height = screen?.getAttribute("logicalScreenHeight")?.toIntOrNull() ?: 0
        if (width <= 0 || height <= 0) {
            width = reader.getWidth(0)
            height = reader.getHeight(0)
        }
        checkSize(width, height, limits)

        val canvas = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val frames = ArrayList<BufferedImage>(count)
        val durations = IntArray(count)
        for (i in 0 until count) {
            checkSize(reader.getWidth(i), reader.getHeight(i), limits)
            val tree = reader.getImageMetadata(i).getAsTree(GIF_IMAGE) as IIOMetadataNode
            val descriptor = child(tree, "ImageDescriptor")
            val control = child(tree, "GraphicControlExtension")
            val left = descriptor?.getAttribute("imageLeftPosition")?.toIntOrNull() ?: 0
            val top = descriptor?.getAttribute("imageTopPosition")?.toIntOrNull() ?: 0
            val disposal = control?.getAttribute("disposalMethod") ?: "none"
            val delay = control?.getAttribute("delayTime")?.toIntOrNull() ?: 0
            val image = reader.read(i)

            val previous = if (disposal == "restoreToPrevious") copy(canvas) else null
            val g = canvas.createGraphics()
            g.composite = AlphaComposite.SrcOver
            g.drawImage(image, left, top, null)
            g.dispose()
            frames += copy(canvas)
            durations[i] = if (delay <= 1) SHORT_GIF_DELAY_MS else delay * 10

            when (disposal) {
                "restoreToBackgroundColor" -> {
                    val c = canvas.createGraphics()
                    c.composite = AlphaComposite.Clear
                    c.fillRect(left, top, image.width, image.height)
                    c.dispose()
                }
                "restoreToPrevious" -> previous?.let { p -> p.copyData(canvas.raster) }
            }
        }
        return StickerFrames(width, height, frames, if (count == 1) intArrayOf(0) else durations)
    }

    private fun child(node: IIOMetadataNode, name: String): IIOMetadataNode? {
        var n = node.firstChild
        while (n != null) {
            if (n is IIOMetadataNode && n.nodeName == name) return n
            n = n.nextSibling
        }
        return null
    }

    private fun copy(image: BufferedImage): BufferedImage {
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        image.copyData(out.raster)
        return out
    }

    private fun argb(image: BufferedImage): BufferedImage {
        if (image.type == BufferedImage.TYPE_INT_ARGB) return image
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.composite = AlphaComposite.Src
        g.drawImage(image, 0, 0, null)
        g.dispose()
        return out
    }

    /**
     * [width] × [height] に縮める。半分ずつ縮めてから最後に合わせる（1 回で大きく縮めると細い線が消えるため）。
     * 縁が黒ずまないよう、アルファを乗算した形で縮めてから戻す
     */
    fun scale(image: BufferedImage, width: Int, height: Int): BufferedImage {
        var current = convert(image, BufferedImage.TYPE_INT_ARGB_PRE)
        while (current.width / 2 >= width && current.height / 2 >= height) {
            current = resize(current, current.width / 2, current.height / 2)
        }
        if (current.width != width || current.height != height) current = resize(current, width, height)
        return convert(current, BufferedImage.TYPE_INT_ARGB)
    }

    private fun resize(image: BufferedImage, width: Int, height: Int): BufferedImage {
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.composite = AlphaComposite.Src
        g.drawImage(image, 0, 0, width, height, null)
        g.dispose()
        return out
    }

    private fun convert(image: BufferedImage, type: Int): BufferedImage {
        if (image.type == type) return image
        val out = BufferedImage(image.width, image.height, type)
        val g = out.createGraphics()
        g.composite = AlphaComposite.Src
        g.drawImage(image, 0, 0, null)
        g.dispose()
        return out
    }

    private const val GIF_STREAM = "javax_imageio_gif_stream_1.0"
    private const val GIF_IMAGE = "javax_imageio_gif_image_1.0"
}

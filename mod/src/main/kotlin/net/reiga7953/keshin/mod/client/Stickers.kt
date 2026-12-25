package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.AddressMode
import com.mojang.blaze3d.textures.FilterMode
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.reiga7953.keshin.format.KeshinHash
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.StickerAddS2C
import net.reiga7953.keshin.mod.network.StickerClearC2S
import net.reiga7953.keshin.mod.network.StickerDataS2C
import net.reiga7953.keshin.mod.network.StickerEntry
import net.reiga7953.keshin.mod.network.StickerFetchC2S
import net.reiga7953.keshin.mod.network.StickerNeedS2C
import net.reiga7953.keshin.mod.network.StickerPlaceC2S
import net.reiga7953.keshin.mod.network.StickerPlacement
import net.reiga7953.keshin.mod.network.StickerReadyS2C
import net.reiga7953.keshin.mod.network.StickerRemoveS2C
import net.reiga7953.keshin.mod.network.StickerRulesS2C
import net.reiga7953.keshin.mod.network.StickerUploadC2S
import net.reiga7953.keshin.net.ChunkAssembler
import net.reiga7953.keshin.net.ChunkSplitter
import net.reiga7953.keshin.sticker.DecodedSticker
import net.reiga7953.keshin.sticker.StickerAvif
import net.reiga7953.keshin.sticker.StickerSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * ステッカー（設計書「ステッカー」）のクライアント側。
 *
 * - 絵は `keshin/stickers/` の PNG・JPEG・GIF（名前順に [MAX_MENU] 個まで ActionMenu に出す。アイコンはその絵を縮めたもの）
 * - 選ぶと、照準の先 [REACH] 以内のブロックの面に貼る（面が無ければ目の前 [FLOAT_DISTANCE] に、こちらを向けて浮かせる）。
 *   サーバーへは元のファイルのハッシュと置き方だけを送り、サーバーが求めたら（まだ AVIF に変えていなければ）ファイルを 1 tick [UPLOAD_CHUNKS_PER_TICK] 片ずつ送る
 * - 届いたステッカーの絵（AVIF）は持っていなければ取りに行き、別スレッドで読んでコマごとにテクスチャにする。同じ絵は共有し、使うものが無くなったら手放す
 * - 描くのは今のディメンションのものだけ。面に貼ったものは表だけ、浮かせたものは両面。明るさそのまま
 */
object Stickers {
    const val MAX_MENU = 11

    /** 絵の長い辺（m） */
    private const val SIZE = 0.75

    private const val REACH = 8.0
    private const val FLOAT_DISTANCE = 2.0
    private const val SURFACE_OFFSET = 0.01
    private const val UPLOAD_CHUNKS_PER_TICK = 4

    /** 描く距離（m） */
    private const val VIEW_DISTANCE = 96.0

    /** 受け取る AVIF の大きさの上限 */
    private const val MAX_AVIF_BYTES = 8 * 1024 * 1024

    /** 絵のテクスチャの合計の上限（バイト）。超える絵は読まない */
    private const val MAX_TEXTURE_BYTES = 256L * 1024 * 1024

    /** 覚えておく元のファイルの数（サーバーに求められたら送る） */
    private const val MAX_SOURCES = 8

    private const val ICON_SIZE = 48
    private const val FULL_BRIGHT = 0xF000F0
    private val EXTENSIONS = setOf("png", "jpg", "jpeg", "gif")

    /** 手元のステッカー。[icon] はメニューのアイコン（読めなければ null） */
    class Local(val path: Path, val name: String, val icon: Identifier?)

    private class Upload(val hash: String, val bytes: ByteArray) {
        var next = 0
        val total = ChunkSplitter.chunkCount(bytes.size)
    }

    /** 絵（AVIF のハッシュごと） */
    private class Art {
        var frames: List<Identifier> = emptyList()
        var decoded: DecodedSticker? = null
        var start = 0L
        var bytes = 0L
        var failed = false
        val ready: Boolean get() = frames.isNotEmpty()
    }

    private class StickerTexture(label: String, image: NativeImage) : DynamicTexture({ label }, image) {
        init {
            sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, false)
        }
    }

    var rules = StickerRulesS2C(false, 0)
        private set

    private val icons = HashMap<Path, Pair<Long, Identifier>>()
    private var iconSerial = 0
    private val sources = LinkedHashMap<String, ByteArray>()
    private var upload: Upload? = null
    private val placed = LinkedHashMap<Int, StickerEntry>()
    private val arts = HashMap<String, Art>()
    private val downloads = HashMap<String, ChunkAssembler>()
    private var textureBytes = 0L
    private var artSerial = 0
    private val decoder = Executors.newSingleThreadExecutor { r -> Thread(r, "keshin-sticker-decoder").apply { isDaemon = true } }

    private val folder: Path get() = Minecraft.getInstance().gameDirectory.toPath().resolve("keshin").resolve("stickers")

    private fun dimension(): String? = Minecraft.getInstance().level?.dimension()?.identifier()?.toString()

    // ------------------------------------------------------------------ 手元のファイルとメニュー

    /** 手元のステッカー（名前順に [MAX_MENU] 個まで）。フォルダーが無ければ作る */
    fun list(): List<Local> {
        val dir = folder
        runCatching { Files.createDirectories(dir) }
        val files = runCatching {
            Files.list(dir).use { s ->
                s.filter { Files.isRegularFile(it) && it.fileName.toString().substringAfterLast('.', "").lowercase() in EXTENSIONS }
                    .sorted(compareBy<Path> { it.fileName.toString().lowercase() }).limit(MAX_MENU.toLong()).toList()
            }
        }.getOrDefault(emptyList())
        return files.map { Local(it, it.fileName.toString().substringBeforeLast('.'), icon(it)) }
    }

    /** メニューのアイコン（最初のコマを縮めたもの）。ファイルが変わったら作り直す */
    private fun icon(path: Path): Identifier? {
        val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)
        icons[path]?.let { (time, id) -> if (time == modified) return id else Minecraft.getInstance().textureManager.release(id) }
        val image = runCatching {
            if (Files.size(path) > max(rules.maxUploadBytes, 1) * 2L) return null
            ImageIO.read(path.toFile())
        }.getOrNull() ?: return null
        val (w, h) = StickerSource.fit(image.width, image.height, ICON_SIZE)
        val small = StickerSource.scale(image, w, h)
        // 正方形の真ん中に置く
        val native = NativeImage(ICON_SIZE, ICON_SIZE, true)
        val ox = (ICON_SIZE - w) / 2
        val oy = (ICON_SIZE - h) / 2
        for (y in 0 until h) for (x in 0 until w) native.setPixel(ox + x, oy + y, small.getRGB(x, y))
        val id = KeshinMod.id("sticker_icon/${iconSerial++}")
        Minecraft.getInstance().textureManager.register(id, StickerTexture("Keshin sticker icon", native))
        icons[path] = modified to id
        return id
    }

    /** 選んだステッカーを置く */
    fun place(local: Local) {
        val mc = Minecraft.getInstance()
        if (mc.player == null) return
        if (!rules.enabled) return ClientAvatarManager.toast("message.keshin.sticker.unavailable")
        val bytes = runCatching { Files.readAllBytes(local.path) }.getOrNull() ?: return ClientAvatarManager.toast("message.keshin.sticker.unreadable", local.name)
        if (bytes.size > rules.maxUploadBytes) return ClientAvatarManager.toast("message.keshin.sticker.refused.too_large")
        if (StickerSource.detect(bytes) == null) return ClientAvatarManager.toast("message.keshin.sticker.refused.bad_image")
        val placement = aim() ?: return
        val hash = KeshinHash.of(bytes)
        sources.remove(hash)
        sources[hash] = bytes
        while (sources.size > MAX_SOURCES) sources.remove(sources.keys.first())
        if (ClientNetwork.sendToServer(StickerPlaceC2S(hash, placement))) ClientAvatarManager.toast("message.keshin.sticker.placing", local.name)
        else ClientAvatarManager.toast("message.keshin.sticker.unavailable")
    }

    /** 自分のステッカーをすべて消す */
    fun clearMine() {
        if (ClientNetwork.sendToServer(StickerClearC2S())) ClientAvatarManager.toast("message.keshin.sticker.cleared")
    }

    /**
     * 照準の先の置き方。ブロックの面に当たればその面に貼る（横の面なら絵の上は空の向き、床と天井なら自分の向き）。
     * 当たらなければ目の前に、こちらを向けて浮かせる
     */
    private fun aim(): StickerPlacement? {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return null
        val level = mc.level ?: return null
        val camera = mc.gameRenderer.mainCamera()
        val origin = camera.position()
        val f = camera.forwardVector()
        val dir = Vec3(f.x().toDouble(), f.y().toDouble(), f.z().toDouble())
        val horizontal = Vec3(dir.x, 0.0, dir.z).let { if (it.lengthSqr() < 1e-6) Vec3.directionFromRotation(0f, player.yRot) else it.normalize() }
        val hit: BlockHitResult = level.clip(ClipContext(origin, origin.add(dir.scale(REACH)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        if (hit.type == HitResult.Type.BLOCK) {
            val face: Direction = hit.direction
            val n = Vec3(face.stepX.toDouble(), face.stepY.toDouble(), face.stepZ.toDouble())
            val up = if (abs(n.y) < 0.5) Vec3(0.0, 1.0, 0.0) else horizontal
            val c = hit.location.add(n.scale(SURFACE_OFFSET))
            return StickerPlacement(c.x, c.y, c.z, n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), up.x.toFloat(), up.y.toFloat(), up.z.toFloat(), true)
        }
        val c = origin.add(dir.scale(FLOAT_DISTANCE))
        val n = dir.scale(-1.0)
        var up = Vec3(0.0, 1.0, 0.0).subtract(n.scale(n.y))
        if (up.lengthSqr() < 1e-4) up = horizontal
        up = up.normalize()
        return StickerPlacement(c.x, c.y, c.z, n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), up.x.toFloat(), up.y.toFloat(), up.z.toFloat(), false)
    }

    // ------------------------------------------------------------------ 通信

    fun onRules(p: StickerRulesS2C) {
        rules = p
    }

    fun onNeed(p: StickerNeedS2C) {
        val bytes = sources[p.source] ?: return
        upload = Upload(p.source, bytes)
    }

    fun onReady(p: StickerReadyS2C) {
        if (p.avif.isNotEmpty()) return
        val key = "message.keshin.sticker.refused.${p.reason}"
        ClientAvatarManager.toast(if (net.minecraft.locale.Language.getInstance().has(key)) key else "message.keshin.sticker.refused.failed")
    }

    fun onAdd(p: StickerAddS2C) {
        val here = dimension() ?: return
        for (s in p.stickers) {
            if (s.dimension != here) continue
            placed[s.id] = s
            request(s.avif)
        }
    }

    fun onRemove(p: StickerRemoveS2C) {
        for (id in p.ids) placed.remove(id)
        releaseUnused()
    }

    fun onData(p: StickerDataS2C) {
        val art = arts[p.avif] ?: return
        if (art.ready || art.failed) return
        val asm = downloads[p.avif] ?: runCatching { ChunkAssembler(p.avif, p.totalBytes, maxBytes = MAX_AVIF_BYTES) }.getOrNull()?.also { downloads[p.avif] = it } ?: return fail(p.avif)
        when (val r = asm.accept(p.index, p.total, p.data)) {
            is ChunkAssembler.Result.Progress -> Unit
            is ChunkAssembler.Result.Rejected -> fail(p.avif)
            is ChunkAssembler.Result.Complete -> {
                downloads.remove(p.avif)
                val bytes = r.bytes
                decoder.execute {
                    val decoded = runCatching { StickerAvif.decode(bytes) }
                    Minecraft.getInstance().execute { loaded(p.avif, decoded) }
                }
            }
        }
    }

    private fun request(hash: String) {
        if (arts.containsKey(hash)) return
        arts[hash] = Art()
        ClientNetwork.sendToServer(StickerFetchC2S(hash))
    }

    private fun fail(hash: String) {
        downloads.remove(hash)
        arts[hash]?.failed = true
    }

    /** 読んだ絵をコマごとにテクスチャにする（描画スレッド） */
    private fun loaded(hash: String, result: Result<DecodedSticker>) {
        val art = arts[hash] ?: return
        val decoded = result.getOrElse { e ->
            KeshinMod.LOGGER.warn("ステッカーの絵を読めませんでした: {}", e.message)
            art.failed = true
            return
        }
        val bytes = decoded.width.toLong() * decoded.height * 4 * decoded.frames.size
        if (textureBytes + bytes > MAX_TEXTURE_BYTES) {
            art.failed = true
            return
        }
        val serial = artSerial++
        val tm = Minecraft.getInstance().textureManager
        art.frames = decoded.frames.mapIndexed { i, pixels ->
            val native = NativeImage(decoded.width, decoded.height, false)
            for (y in 0 until decoded.height) for (x in 0 until decoded.width) native.setPixel(x, y, pixels[y * decoded.width + x])
            val id = KeshinMod.id("sticker/$serial/$i")
            tm.register(id, StickerTexture("Keshin sticker", native))
            id
        }
        art.decoded = decoded
        art.start = System.currentTimeMillis()
        art.bytes = bytes
        textureBytes += bytes
    }

    /** 使うステッカーが無くなった絵を手放す */
    private fun releaseUnused() {
        val used = placed.values.mapTo(HashSet()) { it.avif }
        val it = arts.entries.iterator()
        val tm = Minecraft.getInstance().textureManager
        while (it.hasNext()) {
            val (hash, art) = it.next()
            if (hash in used) continue
            art.frames.forEach { id -> tm.release(id) }
            textureBytes -= art.bytes
            downloads.remove(hash)
            it.remove()
        }
    }

    fun tick() {
        // ほかのディメンションのものは捨てる（移ったら、サーバーがそこのものをまとめて送ってくる）
        val here = dimension()
        if (placed.isNotEmpty() && placed.values.any { it.dimension != here }) {
            placed.values.removeIf { it.dimension != here }
            releaseUnused()
        }
        val u = upload ?: return
        repeat(UPLOAD_CHUNKS_PER_TICK) {
            if (u.next >= u.total) {
                upload = null
                return
            }
            ClientNetwork.sendToServer(StickerUploadC2S(u.hash, u.bytes.size, u.next, u.total, ChunkSplitter.chunk(u.bytes, u.next)))
            u.next++
        }
        if (u.next >= u.total) upload = null
    }

    fun clear() {
        placed.clear()
        releaseUnused()
        sources.clear()
        upload = null
        rules = StickerRulesS2C(false, 0)
    }

    // ------------------------------------------------------------------ 描画

    /** 世界の描画で、ステッカーの板を出す（SubmitCustomGeometryEvent） */
    fun submit(e: SubmitCustomGeometryEvent) {
        if (placed.isEmpty()) return
        val here = dimension() ?: return
        val camera = e.levelRenderState.cameraRenderState.pos
        val now = System.currentTimeMillis()
        for (s in placed.values) {
            if (s.dimension != here) continue
            val art = arts[s.avif] ?: continue
            val decoded = art.decoded ?: continue
            if (!art.ready) continue
            val p = s.placement
            val cx = p.x - camera.x
            val cy = p.y - camera.y
            val cz = p.z - camera.z
            if (cx * cx + cy * cy + cz * cz > VIEW_DISTANCE * VIEW_DISTANCE) continue
            val texture = art.frames[decoded.frameAt(now - art.start).coerceIn(0, art.frames.size - 1)]
            val longest = max(decoded.width, decoded.height).toDouble()
            val hw = SIZE * decoded.width / longest / 2
            val hh = SIZE * decoded.height / longest / 2
            // 右 = 上 × 表（表を見る人の右）
            val rx = p.uy * p.nz - p.uz * p.ny
            val ry = p.uz * p.nx - p.ux * p.nz
            val rz = p.ux * p.ny - p.uy * p.nx
            val rl = sqrt((rx * rx + ry * ry + rz * rz).toDouble())
            if (rl < 1e-6) continue
            fun corner(sx: Double, sy: Double) = floatArrayOf(
                (cx + rx / rl * hw * sx + p.ux * hh * sy).toFloat(),
                (cy + ry / rl * hw * sx + p.uy * hh * sy).toFloat(),
                (cz + rz / rl * hw * sx + p.uz * hh * sy).toFloat(),
            )
            // 表から見て左下・右下・右上・左上（反時計回り）
            val quad = arrayOf(corner(-1.0, -1.0), corner(1.0, -1.0), corner(1.0, 1.0), corner(-1.0, 1.0))
            val uv = arrayOf(floatArrayOf(0f, 1f), floatArrayOf(1f, 1f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f))
            val type = if (p.surface) RenderTypes.textPolygonOffset(texture) else RenderTypes.text(texture)
            e.submitNodeCollector.submitCustomGeometry(e.poseStack, type) { pose, buffer ->
                for (i in 0 until 4) buffer.addVertex(pose, quad[i][0], quad[i][1], quad[i][2]).setUv(uv[i][0], uv[i][1]).setLight(FULL_BRIGHT).setColor(-0x1)
                // 浮かせたものは裏からも見える（裏から見ると左右が逆になる）
                if (!p.surface) for (i in 3 downTo 0) buffer.addVertex(pose, quad[i][0], quad[i][1], quad[i][2]).setUv(uv[i][0], uv[i][1]).setLight(FULL_BRIGHT).setColor(-0x1)
            }
        }
    }
}

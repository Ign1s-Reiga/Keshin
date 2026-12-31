package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.anim.BodyEmote
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.format.KeshinFormatException
import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.mod.network.ActionKind
import net.reiga7953.keshin.mod.network.AvatarActionC2S
import net.reiga7953.keshin.mod.network.AvatarActionS2C
import net.reiga7953.keshin.mod.network.AvatarAnnounceS2C
import net.reiga7953.keshin.mod.network.AvatarChunkC2S
import net.reiga7953.keshin.mod.network.AvatarChunkS2C
import net.reiga7953.keshin.mod.network.AvatarDownloadRequestC2S
import net.reiga7953.keshin.mod.network.AvatarParamsC2S
import net.reiga7953.keshin.mod.network.AvatarParamsS2C
import net.reiga7953.keshin.mod.network.AvatarPublishC2S
import net.reiga7953.keshin.mod.network.AvatarRulesS2C
import net.reiga7953.keshin.mod.network.AvatarUploadRequestS2C
import net.reiga7953.keshin.mod.network.MAX_MANIFEST_BYTES
import net.reiga7953.keshin.mod.network.P2pInfoS2C
import net.reiga7953.keshin.mod.network.P2pStateC2S
import net.reiga7953.keshin.p2p.AvatarManifest
import net.reiga7953.keshin.p2p.ManifestException
import net.reiga7953.keshin.net.ChunkAssembler
import net.reiga7953.keshin.net.ChunkSplitter
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.store.HashStore
import net.reiga7953.keshin.store.LocalAvatarFolder
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 読み込み済みのアバター 1 体ぶん。姿勢・ギミック・エモートの計算は [driver] がまとめて行う。
 * [hash] はアバターの識別子（目録の SHA-256）。
 * [own] は自分のアバターか。ほかの人のアバターだけ、テクスチャをクライアント設定の上限まで縮める。
 */
class LoadedAvatar(val hash: String, val avatar: Avatar, val own: Boolean = false) {
    val driver = AvatarDriver(avatar)

    /** 前のフレームの時刻（ナノ秒）。経過時間の計算に使う */
    var lastFrameNanos = 0L

    /** 最後に姿勢を計算したときの置き方（揺れものを掴むときに、世界とモデル空間を行き来するのに使う） */
    var placement: net.reiga7953.keshin.spring.Placement? = null

    /** 最後に姿勢を計算したときの、手と指・global のコライダーの世界の形（ほかの人の揺れものに当てる。[HandContacts]） */
    var handCapsules: List<HandContacts.WorldCapsule> = emptyList()

    /** 最後に姿勢を計算したフレーム（AvatarRenderHook.frame） */
    var posedFrame = -1L

    /** バニラがこのプレイヤーに決めた手足の角度。プレイヤーを描くたびに読み直す */
    val vanilla = net.reiga7953.keshin.mod.client.render.VanillaBody()

    /**
     * 目の高さ（モデルの中でのメートル）。この目がバニラのカメラの高さに来るように拡大して描く。
     * 自分のアバターはメニューで調整して保存し、ほかの人のアバターは持ち主から届いた値を使う
     */
    var eyeHeight: Float = HeightScale.defaultEyeHeight(avatar.meta.baseHeight)

    // 一人称の腕。初めて一人称で描くときに作る（描画スレッドだけで使う）
    private val rightArm by lazy(LazyThreadSafetyMode.NONE) { net.reiga7953.keshin.anim.FirstPersonArm.build(avatar, right = true) }
    private val leftArm by lazy(LazyThreadSafetyMode.NONE) { net.reiga7953.keshin.anim.FirstPersonArm.build(avatar, right = false) }

    /** 一人称で描く腕。上腕か手の骨が無ければ null */
    fun firstPersonArm(right: Boolean): net.reiga7953.keshin.anim.FirstPersonArm? = if (right) rightArm else leftArm

    /** 変換シェーダー（設計書「変換シェーダーの本番の作り」）。入っていなければ null */
    val converted: net.reiga7953.keshin.mod.client.render.ConvertedAvatar? =
        if (avatar.shaders.isEmpty) null else net.reiga7953.keshin.mod.client.render.ConvertedAvatar(this)

    /**
     * 持ち主が選んだ描き方（変換シェーダーか）。自分のアバターはアバター選択画面で選んで保存し、ほかの人のアバターは持ち主から届いた値を使う。
     * 何も届いていなければ変換シェーダー
     */
    var useConverted: Boolean = true

    /**
     * 変換シェーダーで描こうとしているか（用意しているあいだも含む。接線の変形はこのときだけ行う）。
     * ほかの人のアバターは、クライアント設定「ほかの人の変換シェーダーを使う」がオンのときだけ
     */
    val wantsConverted: Boolean get() = useConverted && converted != null && (own || KeshinClientConfig.convertedForOthers())

    /**
     * テクスチャは描画スレッドで初めて使うときに作る（AvatarTextures）。外すときに消し、変換シェーダーのパイプラインも返す。
     * テクスチャはアバター（[hash]）ごとなので、同じアバターをほかの人も着ていれば消さない（その人が使い続ける）
     */
    fun close() {
        if (ClientAvatarManager.loaded.values.none { it !== this && it.hash == hash }) AvatarTextures.release(hash)
        converted?.release()
    }
}

/**
 * クライアントのアバター管理。
 *
 * - `<ゲームフォルダ>/keshin/avatars/` … 自分で置く `.keshin`
 * - `<ゲームフォルダ>/keshin/cache/` … アバターのキャッシュ（ファイルの SHA-256 名）
 * - `<ゲームフォルダ>/keshin/cache/partial/` … P2P で受け取り途中のもの
 * - `<ゲームフォルダ>/keshin/params/<識別子>.properties` … 保存するパラメーター（ギミックのオン・オフなど）
 * - `<ゲームフォルダ>/keshin/settings/<識別子>.properties` … アバターごとの設定（目の高さ・描き方）
 *
 * 他人のアバターは、まずキャッシュ、なければ P2P で集め、届くまではバニラのスキンで表示する。
 * サーバーが本体を中継していれば、10 秒たっても持っている人とつながらないときにサーバーから受け取る。
 * サーバーは本体の中身を見ないので、規約の申告と上限（[AvatarRulesS2C]）はここで守る。
 */
object ClientAvatarManager {
    private const val UPLOAD_CHUNKS_PER_TICK = 4
    private const val CACHE_BYTES = 2L * 1024 * 1024 * 1024
    /** サーバーから受け取る本体の大きさの上限。サーバー設定で選べるいちばん大きな値と同じ */
    private val MAX_DOWNLOAD_BYTES = AvatarRulesS2C.AVATAR_KIB_RANGE.last * 1024
    private const val FALLBACK_MS = 10_000L

    private val root get() = Minecraft.getInstance().gameDirectory.toPath().resolve("keshin")
    val folder by lazy { LocalAvatarFolder(root.resolve("avatars")) }
    private val cache by lazy { HashStore(root.resolve("cache"), CACHE_BYTES) }
    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "keshin-avatar-loader").apply { isDaemon = true } }

    /** プレイヤー UUID → 読み込み済みアバター（描画スレッドから読む） */
    val loaded = ConcurrentHashMap<UUID, LoadedAvatar>()

    /** サーバーから知らされたアバター */
    private class Announced(val avatarId: String, val manifest: AvatarManifest, val relayFull: Boolean, val at: Long)

    /** プレイヤー UUID → 知らされたアバター */
    private val wanted = HashMap<UUID, Announced>()

    /** P2P で集め始めたアバターの識別子 */
    private val fetching = HashSet<String>()
    private val downloads = HashMap<String, ChunkAssembler>()

    /** ダウンロードを頼んだハッシュ（同じものを何度も頼まない） */
    private val requested = HashSet<String>()

    /** 読めなかったか、サーバーの決まりに合わなかったアバター（何度も読み直さない） */
    private val rejected = HashSet<String>()

    /** サーバーの決まり。読み込み用のスレッドからも読む */
    @Volatile
    private var rules = AvatarRulesS2C.DEFAULT

    /** 読み込みが終わる前に届いたパラメーター・表情・目の高さ・描き方 */
    private val pendingParams = HashMap<UUID, HashMap<Int, Float>>()
    private val pendingExpression = HashMap<UUID, Pair<Int, Int>>()
    private val pendingEyeHeight = HashMap<UUID, Float>()
    private val pendingConverted = HashMap<UUID, Boolean>()

    /** 自分のアバターの目録 */
    private class Mine(val manifest: AvatarManifest)

    private var mine: Mine? = null
    private var uploadBytes: ByteArray? = null
    private var uploadHash = ""
    private val uploadQueue = ArrayDeque<Int>()
    private var tickCount = 0
    private var savedDirtyTicks = -1

    /** 自分のアバター */
    val self: LoadedAvatar?
        get() = Minecraft.getInstance().player?.uuid?.let { loaded[it] }

    /** 着ているアバターのファイル（元のスキンなら null）。アバター選択画面で、どの行を着ているかを出すのに使う */
    var selectedEntry: LocalAvatarFolder.Entry? = null
        private set

    /** 読み込み中のアバターのファイル。読み終えるか、読めなかったら null に戻す */
    var loadingEntry: LocalAvatarFolder.Entry? = null
        private set

    /** 最後に出したメッセージと、出した時刻（ミリ秒）。画面を開いているとアクションバーが見えないので、画面にも出す */
    var lastMessage: Component? = null
        private set
    var lastMessageAt = 0L
        private set

    // ------------------------------------------------------------------ 自分のアバター

    /** ActionMenu とアバター選択画面から呼ぶ。null ならバニラのスキンに戻す。 */
    fun select(entry: LocalAvatarFolder.Entry?) {
        val mc = Minecraft.getInstance()
        val selfId = mc.player?.uuid ?: return
        if (entry == null) {
            saveParams()
            mine?.let { ClientP2p.forget(it.manifest.id) }
            mine = null; uploadBytes = null; uploadQueue.clear()
            selectedEntry = null; loadingEntry = null
            loaded.remove(selfId)?.close()
            SpringGrabs.forget(selfId)
            ClientNetwork.sendToServer(AvatarPublishC2S(ByteArray(0)))
            return
        }
        val r = rules
        loadingEntry = entry
        // 読み終えたか、読めなかったとき（描画スレッドで呼ぶ）。あとから別のアバターを選んでいれば、そちらの表示は残す
        fun finished() {
            if (loadingEntry == entry) loadingEntry = null
        }
        loader.execute {
            try {
                val bytes = Files.readAllBytes(entry.path)
                // ほかの人が表示できるかを、サーバーの決まりで先に確かめる
                val avatar = KeshinReader.read(bytes, r.limits())
                if (r.requireLicenseConfirmed && !avatar.meta.licenseConfirmed) {
                    mc.execute { finished(); toast("message.keshin.license_required") }
                    return@execute
                }
                cache.write(bytes)
                val manifest = AvatarManifest.build(bytes)
                val manifestBytes = manifest.encode()
                mc.execute {
                    finished()
                    if (manifestBytes.size > MAX_MANIFEST_BYTES) {
                        toast("message.keshin.avatar_too_large", bytes.size / (1024 * 1024)); return@execute
                    }
                    saveParams()
                    mine = Mine(manifest)
                    selectedEntry = entry
                    val la = LoadedAvatar(manifest.id, avatar, own = true)
                    loadParams(la)
                    loadSettings(la)
                    replace(selfId, la)
                    ClientP2p.serve(manifest, cache.path(manifest.fileHashHex))
                    ClientNetwork.sendToServer(AvatarPublishC2S(manifestBytes))
                    toast("message.keshin.avatar_selected", avatar.meta.name)
                }
            } catch (e: KeshinFormatException) {
                mc.execute { finished(); toast("message.keshin.avatar_invalid", e.message ?: "") }
            } catch (e: Exception) {
                KeshinMod.LOGGER.error("アバターを読めませんでした: {}", entry.path, e)
                mc.execute { finished(); toast("message.keshin.avatar_invalid", e.toString()) }
            }
        }
    }

    fun onJoin() {
        val mc = Minecraft.getInstance()
        val selfId = mc.player?.uuid ?: return
        val settings = KeshinClientConfig.settings()
        ClientP2p.start(selfId, settings, root.resolve("cache"))
        ClientNetwork.sendToServer(P2pStateC2S(settings.enabled))
        // サーバーに入り直したら、選んでいるアバターをもう一度知らせる
        val m = mine ?: return
        ClientP2p.serve(m.manifest, cache.path(m.manifest.fileHashHex))
        ClientNetwork.sendToServer(AvatarPublishC2S(m.manifest.encode()))
    }

    fun onLeave() {
        saveParams()
        ClientP2p.stop()
        val selfId = Minecraft.getInstance().player?.uuid
        loaded.entries.removeIf { (id, a) -> (id != selfId).also { if (it) a.close() } }
        wanted.clear(); fetching.clear(); downloads.clear(); requested.clear(); rejected.clear(); uploadQueue.clear(); uploadBytes = null
        pendingParams.clear(); pendingExpression.clear(); pendingEyeHeight.clear(); pendingConverted.clear()
        Stamps.clear()
        SpringGrabs.clear()
        TestNpc.clear()
        rules = AvatarRulesS2C.DEFAULT
    }

    /** サーバーの決まり（入ったときに届く） */
    fun onRules(p: AvatarRulesS2C) {
        rules = p
    }

    // ------------------------------------------------------------------ 試し用の NPC

    /**
     * 試し用の NPC（[TestNpc]）に [entry] のアバターを着せる。読めたら描画スレッドで [done] を呼ぶ。
     * 自分が着ているのと同じファイルなら、読み込んだものとテクスチャを使い回す（読み直さない）。
     * 自分にしか見えないので、規約の申告は確かめない（大きさの上限はサーバーの決まりで確かめる）
     */
    fun loadForNpc(id: UUID, entry: LocalAvatarFolder.Entry, done: () -> Unit) {
        val me = self
        if (me != null && selectedEntry?.path == entry.path) {
            replace(id, LoadedAvatar(me.hash, me.avatar, own = true).also { it.eyeHeight = me.eyeHeight; it.useConverted = me.useConverted })
            done()
            return
        }
        val mc = Minecraft.getInstance()
        val r = rules
        loader.execute {
            try {
                val bytes = Files.readAllBytes(entry.path)
                val avatar = KeshinReader.read(bytes, r.limits())
                val hash = AvatarManifest.build(bytes).id
                mc.execute {
                    replace(id, LoadedAvatar(hash, avatar, own = true).also { loadSettings(it) })
                    done()
                }
            } catch (e: KeshinFormatException) {
                mc.execute { toast("message.keshin.avatar_invalid", e.message ?: "") }
            } catch (e: Exception) {
                KeshinMod.LOGGER.error("試し用の NPC のアバターを読めませんでした: {}", entry.path, e)
                mc.execute { toast("message.keshin.avatar_invalid", e.toString()) }
            }
        }
    }

    /** 試し用の NPC を消した */
    fun forgetNpc(id: UUID) {
        loaded.remove(id)?.close()
        SpringGrabs.forget(id)
    }

    /** サーバーの UDP 受付のポート。住所はゲームの接続先（Connection#getRemoteAddress）。シングルプレイの中のサーバーのように、ネットワークの住所でなければ何もしない */
    fun onP2pInfo(p: P2pInfoS2C) {
        if (p.udpPort !in 1..65535) { ClientP2p.setServerStun(null); return }
        val remote = Minecraft.getInstance().connection?.connection?.remoteAddress as? InetSocketAddress ?: return
        ClientP2p.setServerStun(InetSocketAddress(remote.address, p.udpPort))
    }

    /** サーバーが本体を求めている（中継が有効なときだけ） */
    fun onUploadRequest(p: AvatarUploadRequestS2C) {
        val m = mine ?: return
        if (p.hash != m.manifest.fileHashHex) return
        loader.execute {
            val bytes = cache.read(p.hash) ?: return@execute
            Minecraft.getInstance().execute { if (mine === m) startUpload(p.hash, bytes) }
        }
    }

    private fun startUpload(hash: String, bytes: ByteArray) {
        uploadBytes = bytes; uploadHash = hash
        uploadQueue.clear()
        uploadQueue.addAll(0 until ChunkSplitter.chunkCount(bytes.size))
    }

    fun tick() {
        val bytes = uploadBytes
        if (bytes != null) {
            repeat(UPLOAD_CHUNKS_PER_TICK) {
                val i = uploadQueue.removeFirstOrNull() ?: return@repeat
                val total = ChunkSplitter.chunkCount(bytes.size)
                ClientNetwork.sendToServer(AvatarChunkC2S(uploadHash, bytes.size, i, total, ChunkSplitter.chunk(bytes, i)))
            }
            if (uploadQueue.isEmpty()) uploadBytes = null
        }
        if (++tickCount % 20 == 0) checkFetches()
        // ギミックの変化を送る
        val me = self ?: return
        val changed = me.driver.gimmicks.drainChangedSynced()
        if (changed.isNotEmpty()) {
            ClientNetwork.sendToServer(AvatarParamsC2S(me.hash, changed.map { it.first }.toIntArray(), changed.map { it.second }.toFloatArray()))
        }
        // 保存するパラメーターは、変わってから 2 秒後に書く
        if (savedDirtyTicks > 0 && --savedDirtyTicks == 0) saveParams()
    }

    /**
     * 1 秒ごと: 近くからいなくなった人を P2P から外し、P2P で受け取れていないアバターは、
     * サーバーが中継していればサーバーから受け取る
     */
    private fun checkFetches() {
        val level = Minecraft.getInstance().level ?: return
        for (id in ClientP2p.connectedPeers()) if (level.getPlayerByUUID(id) == null) ClientP2p.peerLeft(id)
        val now = System.currentTimeMillis()
        val p2p = ClientP2p.running
        for ((player, a) in wanted) {
            if (!a.relayFull || a.avatarId in rejected) continue
            if (loaded[player]?.hash == a.avatarId) continue
            if (p2p && now - a.at < FALLBACK_MS) continue
            val st = ClientP2p.status[a.avatarId]
            val stuck = !p2p || a.avatarId !in fetching || st == null || st.holders == 0
            if (!stuck) continue
            val hash = a.manifest.fileHashHex
            if (cache.contains(hash)) continue // キャッシュにあれば知らされたときに読んでいる
            if (requested.add(hash) && !ClientNetwork.sendToServer(AvatarDownloadRequestC2S(hash))) requested.remove(hash)
        }
    }

    // ------------------------------------------------------------------ 自分の操作（ActionMenu から）

    fun setParam(index: Int, value: Float) {
        val me = self ?: return
        me.driver.gimmicks.setParam(index, value)
        if (me.avatar.gimmick.parameters.getOrNull(index)?.saved == true) savedDirtyTicks = 40
    }

    fun param(index: Int): Float = self?.driver?.gimmicks?.params?.getOrNull(index) ?: 0f

    fun playEmote(emote: BodyEmote?) {
        val me = self ?: return
        if (emote == null) me.driver.emotes.stop() else me.driver.playEmote(emote.id)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.EMOTE, emote?.id ?: 0))
    }

    fun setExpression(index: Int) {
        val me = self ?: return
        me.driver.setExpression(index)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.EXPRESSION, index))
    }

    fun setGesture(gesture: Int) {
        val me = self ?: return
        me.driver.setGesture(gesture)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.GESTURE, gesture))
    }

    /** 描いたときの目を [meters] だけ上げる（負なら下げる）。保存して、ほかの人にも知らせる */
    fun nudgeEyeHeight(meters: Float) {
        val me = self ?: return
        setEyeHeight(me, HeightScale.nudgeEyeHeight(me.eyeHeight, meters, me.avatar.meta.baseHeight))
    }

    /** 目の高さを初期値（全体の高さの 0.9 倍）に戻す */
    fun resetEyeHeight() {
        val me = self ?: return
        setEyeHeight(me, HeightScale.defaultEyeHeight(me.avatar.meta.baseHeight))
    }

    private fun setEyeHeight(me: LoadedAvatar, eyeHeight: Float) {
        me.eyeHeight = eyeHeight
        saveSettings(me)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.EYE_HEIGHT, ActionKind.encodeEyeHeight(eyeHeight)))
        toast("message.keshin.eye_height", String.format(java.util.Locale.ROOT, "%.3f", eyeHeight))
    }

    /** 自分のアバターを変換シェーダーで描くか（アバター選択画面の「見た目」）。保存して、ほかの人にも知らせる */
    fun setUseConverted(value: Boolean) {
        val me = self ?: return
        if (me.useConverted == value) return
        me.useConverted = value
        saveSettings(me)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.SHADER, shaderValue(value)))
    }

    private fun shaderValue(useConverted: Boolean): Int = if (useConverted) ActionKind.SHADER_CONVERTED else ActionKind.SHADER_MOD

    // ------------------------------------------------------------------ アバターごとの設定

    private fun settingsFile(hash: String): Path = root.resolve("settings").resolve("$hash.properties")

    private fun loadSettings(la: LoadedAvatar) {
        val file = settingsFile(la.hash)
        if (!Files.isRegularFile(file)) return
        val props = Properties()
        runCatching { Files.newBufferedReader(file).use { props.load(it) } }
        props.getProperty(EYE_HEIGHT_KEY)?.toFloatOrNull()?.takeIf { it.isFinite() }?.let { v ->
            val base = la.avatar.meta.baseHeight
            la.eyeHeight = v.coerceIn(base * 0.3f, base * 1.2f)
        }
        when (props.getProperty(SHADER_KEY)) {
            SHADER_CONVERTED -> la.useConverted = true
            SHADER_MOD -> la.useConverted = false
        }
    }

    private fun saveSettings(la: LoadedAvatar) {
        val props = Properties()
        props.setProperty(EYE_HEIGHT_KEY, la.eyeHeight.toString())
        props.setProperty(SHADER_KEY, if (la.useConverted) SHADER_CONVERTED else SHADER_MOD)
        runCatching {
            val file = settingsFile(la.hash)
            Files.createDirectories(file.parent)
            Files.newBufferedWriter(file).use { props.store(it, "Keshin avatar settings") }
        }
    }

    private const val EYE_HEIGHT_KEY = "eyeHeight"

    /** 描き方の欄。値は [SHADER_CONVERTED] か [SHADER_MOD]（無ければ変換シェーダー） */
    private const val SHADER_KEY = "shader"
    private const val SHADER_CONVERTED = "converted"
    private const val SHADER_MOD = "mod"

    // ------------------------------------------------------------------ 保存するパラメーター

    private fun paramsFile(hash: String): Path = root.resolve("params").resolve("$hash.properties")

    private fun loadParams(la: LoadedAvatar) {
        val file = paramsFile(la.hash)
        if (!Files.isRegularFile(file)) return
        val props = Properties()
        runCatching { Files.newBufferedReader(file).use { props.load(it) } }
        la.avatar.gimmick.parameters.forEachIndexed { i, p ->
            if (p.saved) props.getProperty(p.name)?.toFloatOrNull()?.let { la.driver.gimmicks.setParam(i, it) }
        }
    }

    private fun saveParams() {
        savedDirtyTicks = -1
        val me = self ?: return
        val props = Properties()
        me.avatar.gimmick.parameters.forEachIndexed { i, p -> if (p.saved) props.setProperty(p.name, me.driver.gimmicks.params[i].toString()) }
        if (props.isEmpty) return
        runCatching {
            val file = paramsFile(me.hash)
            Files.createDirectories(file.parent)
            Files.newBufferedWriter(file).use { props.store(it, "Keshin saved parameters") }
        }
    }

    /** 今のパラメーターをすべて送る（サーバーがアバターを受け付けた直後に、ほかの人へ伝えるため） */
    private fun sendFullSnapshot(me: LoadedAvatar) {
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.EYE_HEIGHT, ActionKind.encodeEyeHeight(me.eyeHeight)))
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.SHADER, shaderValue(me.useConverted)))
        val idx = me.avatar.gimmick.parameters.indices.filter { me.avatar.gimmick.parameters[it].synced }
        if (idx.isEmpty()) return
        ClientNetwork.sendToServer(AvatarParamsC2S(me.hash, idx.toIntArray(), FloatArray(idx.size) { me.driver.gimmicks.params[idx[it]] }))
        me.driver.gimmicks.drainChangedSynced()
    }

    // ------------------------------------------------------------------ 他人のアバター

    fun onAnnounce(p: AvatarAnnounceS2C) {
        val selfId = Minecraft.getInstance().player?.uuid
        if (p.player == selfId) {
            // サーバーが自分のアバターを受け付けた
            if (p.avatarId == mine?.manifest?.id) self?.let { sendFullSnapshot(it) }
            return
        }
        if (p.avatarId.isEmpty()) {
            wanted.remove(p.player)
            loaded.remove(p.player)?.close()
            ClientP2p.peerLeft(p.player)
            SpringGrabs.forget(p.player)
            return
        }
        val manifest = try {
            AvatarManifest.decode(p.manifest, rules.limits().maxFileBytes.toLong())
        } catch (e: ManifestException) {
            KeshinMod.LOGGER.warn("目録を読めません: {}", e.message); return
        }
        if (manifest.id != p.avatarId) return
        wanted[p.player] = Announced(p.avatarId, manifest, p.relayFull, System.currentTimeMillis())
        val current = loaded[p.player]
        if (current?.hash == p.avatarId) return
        // 前のアバターは外し、新しいものが届くまではバニラのスキンにする
        if (current != null) {
            loaded.remove(p.player)?.close()
            pendingParams.remove(p.player); pendingExpression.remove(p.player); pendingEyeHeight.remove(p.player); pendingConverted.remove(p.player)
            SpringGrabs.forget(p.player)
        }
        if (p.avatarId in rejected) return
        val fileHash = manifest.fileHashHex
        if (cache.contains(fileHash)) {
            loadFromCache(fileHash, p.avatarId)
            return
        }
        // 同じアバターを使っている近くの人全員から集める
        val holders = wanted.filterValues { it.avatarId == p.avatarId }.keys
        if (ClientP2p.running) {
            fetching += p.avatarId
            ClientP2p.need(manifest, holders) { bytes ->
                fetching -= p.avatarId
                if (bytes == null) { KeshinMod.LOGGER.warn("アバター {} の照合に失敗しました", p.avatarId); return@need }
                loader.execute { cache.write(bytes) }
                loadBytes(p.avatarId, bytes)
            }
        }
    }

    fun onParams(p: AvatarParamsS2C) {
        val target = loaded[p.player]
        if (target != null && target.hash == p.hash) {
            for (i in p.indices.indices) target.driver.gimmicks.setParam(p.indices[i], p.values[i])
        } else {
            val m = pendingParams.getOrPut(p.player) { HashMap() }
            for (i in p.indices.indices) m[p.indices[i]] = p.values[i]
        }
    }

    fun onAction(p: AvatarActionS2C) {
        if (p.kind == ActionKind.STAMP) {
            Stamps.show(p.player, p.value)
            return
        }
        if (p.kind == ActionKind.EYE_HEIGHT) {
            if (p.value !in ActionKind.EYE_HEIGHT_RANGE) return
            val eyeHeight = ActionKind.decodeEyeHeight(p.value)
            pendingEyeHeight[p.player] = eyeHeight
            loaded[p.player]?.let { applyEyeHeight(it, eyeHeight) }
            return
        }
        if (p.kind == ActionKind.SHADER) {
            if (p.value != ActionKind.SHADER_MOD && p.value != ActionKind.SHADER_CONVERTED) return
            val converted = p.value == ActionKind.SHADER_CONVERTED
            pendingConverted[p.player] = converted
            loaded[p.player]?.useConverted = converted
            return
        }
        val target = loaded[p.player]
        if (p.kind != ActionKind.EMOTE) pendingExpression[p.player] = p.kind to p.value
        target?.let { applyAction(it, p.kind, p.value) }
    }

    /** ほかの人から届いた目の高さ。壊れた値で極端な大きさにならないよう、全体の高さの 0.3〜1.2 倍に収める */
    private fun applyEyeHeight(target: LoadedAvatar, eyeHeight: Float) {
        val base = target.avatar.meta.baseHeight
        target.eyeHeight = eyeHeight.coerceIn(base * 0.3f, base * 1.2f)
    }

    private fun applyAction(target: LoadedAvatar, kind: Int, value: Int) {
        when (kind) {
            ActionKind.EMOTE -> if (value == 0) target.driver.emotes.stop() else target.driver.playEmote(value)
            ActionKind.EXPRESSION -> target.driver.setExpression(value)
            ActionKind.GESTURE -> target.driver.setGesture(value)
        }
    }

    fun onChunk(p: AvatarChunkS2C) {
        if (p.hash !in requested) return
        val asm = downloads.getOrPut(p.hash) {
            runCatching { ChunkAssembler(p.hash, p.totalBytes, maxBytes = MAX_DOWNLOAD_BYTES) }.getOrNull() ?: return
        }
        when (val r = asm.accept(p.index, p.total, p.data)) {
            is ChunkAssembler.Result.Progress -> Unit
            is ChunkAssembler.Result.Rejected -> {
                downloads.remove(p.hash); requested.remove(p.hash)
                KeshinMod.LOGGER.warn("アバター {} の受信を破棄しました: {}", p.hash, r.reason)
            }
            is ChunkAssembler.Result.Complete -> {
                downloads.remove(p.hash); requested.remove(p.hash)
                loader.execute { cache.write(r.bytes) }
                // ハッシュから、どのアバターの本体かを探す
                val a = wanted.values.firstOrNull { it.manifest.fileHashHex == p.hash } ?: return
                loadBytes(a.avatarId, r.bytes)
            }
        }
    }

    private fun loadFromCache(fileHash: String, avatarId: String) {
        loader.execute {
            val bytes = cache.read(fileHash) ?: return@execute
            loadBytes(avatarId, bytes)
        }
    }

    /** ほかの人のアバターを読む。サーバーの決まり（規約の申告と上限）に合わなければ表示しない */
    private fun loadBytes(avatarId: String, bytes: ByteArray) {
        val mc = Minecraft.getInstance()
        val r = rules
        loader.execute {
            val avatar = try {
                KeshinReader.read(bytes, r.limits())
            } catch (e: KeshinFormatException) {
                KeshinMod.LOGGER.warn("受け取ったアバター {} を読めません: {}", avatarId, e.message)
                mc.execute { rejected += avatarId }
                return@execute
            }
            if (r.requireLicenseConfirmed && !avatar.meta.licenseConfirmed) {
                KeshinMod.LOGGER.info("アバター {} は利用規約の確認が申告されていないので表示しません", avatarId)
                mc.execute { rejected += avatarId }
                return@execute
            }
            mc.execute {
                for ((id, a) in wanted) {
                    if (a.avatarId != avatarId) continue
                    if (loaded[id]?.hash == avatarId) continue
                    val la = LoadedAvatar(avatarId, avatar)
                    pendingParams.remove(id)?.forEach { (i, v) -> la.driver.gimmicks.setParam(i, v) }
                    pendingExpression[id]?.let { (kind, value) -> applyAction(la, kind, value) }
                    pendingEyeHeight[id]?.let { applyEyeHeight(la, it) }
                    pendingConverted[id]?.let { la.useConverted = it }
                    replace(id, la)
                }
            }
        }
    }

    private fun replace(id: UUID, avatar: LoadedAvatar) {
        loaded.put(id, avatar)?.let { old -> if (old !== avatar) old.close() }
        SpringGrabs.onLoaded(id, avatar)
    }

    fun toast(key: String, vararg args: Any) {
        val message = Component.translatable(key, *args)
        lastMessage = message
        lastMessageAt = System.currentTimeMillis()
        // 26.2 でアクションバーは gui.hud へ移った（Hud#setOverlayMessage。偽なら色を変えずに出す）
        Minecraft.getInstance().gui.hud.setOverlayMessage(message, false)
    }
}

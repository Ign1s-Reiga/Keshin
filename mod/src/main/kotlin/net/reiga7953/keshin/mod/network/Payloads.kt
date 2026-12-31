package net.reiga7953.keshin.mod.network

import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.net.ChunkSplitter
import net.reiga7953.keshin.p2p.AvatarManifest
import net.reiga7953.keshin.pen.PenBoard
import net.reiga7953.keshin.pen.PenRules
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import java.util.UUID

/*
 * アバター配布の流れ（設計書「マルチプレイ同期」）。本体は P2P で配り、サーバーは仲介だけを扱う。
 *
 * 入ったとき: サーバー ─▶ 全員 AvatarRulesS2C（規約の申告を求めるか、上限）
 *
 *   持ち主                                サーバー                              見る人
 *   AvatarPublishC2S(目録)            ─▶ 目録を確かめる
 *                                         AvatarAnnounceS2C(player, 識別子, 目録) ─▶ 追跡している人へ
 *                                                                              キャッシュになければ P2P で集める
 *   PeerOfferS2C ◀────────────────────── 中継 ◀── PeerOfferC2S(相手, 候補と公開鍵)
 *   PeerAnswerC2S(許可するか, 候補と公開鍵) ─▶ 中継 ──▶ PeerAnswerS2C
 *   ◀════════════════ UDP（暗号化）で断片を配る ════════════════▶
 *
 * サーバー設定で本体の中継が有効なときだけ:
 *                                     ◀─ AvatarUploadRequestS2C(本体)
 *   AvatarChunkC2S × n                ─▶ 検証・保存
 *                                          10 秒たっても P2P で受け取れなければ
 *                                     ◀─ AvatarDownloadRequestC2S(本体)
 *                                         AvatarChunkS2C × n（tick ごとの上限つき）─▶
 *
 * 識別子は目録の SHA-256、本体のハッシュはファイルの SHA-256。どちらも小文字 16 進 64 文字。
 * 識別子が空なら「アバターなし（バニラのスキン）」。
 */

private const val HASH_LEN = 64
private const val MAX_CHUNK = ChunkSplitter.DEFAULT_CHUNK_BYTES

private inline fun <T : CustomPacketPayload> codec(
    crossinline write: (FriendlyByteBuf, T) -> Unit,
    crossinline read: (FriendlyByteBuf) -> T,
): StreamCodec<FriendlyByteBuf, T> = StreamCodec.of({ buf, value -> write(buf, value) }, { buf -> read(buf) })

/** 目録の大きさの上限。クライアント → サーバーのパケットは 32 KiB 未満なので、目録はそれに収まるよう断片の大きさを選ぶ */
const val MAX_MANIFEST_BYTES = AvatarManifest.MAX_ENCODED_BYTES

/**
 * 自分のアバターを選んだ（または外した）。本体は送らず、目録だけを送る。
 * [manifest] が空なら外した。
 */
class AvatarPublishC2S(val manifest: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarPublishC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarPublishC2S>(KeshinMod.id("avatar_publish"))
        val CODEC = codec<AvatarPublishC2S>(
            { b, p -> b.writeByteArray(p.manifest) },
            { b -> AvatarPublishC2S(b.readByteArray(MAX_MANIFEST_BYTES)) },
        )
    }
}

/** サーバーが本体を持っていないので、送ってほしい（中継が有効なときだけ）。 */
data class AvatarUploadRequestS2C(val hash: String) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarUploadRequestS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarUploadRequestS2C>(KeshinMod.id("avatar_upload_request"))
        val CODEC = codec<AvatarUploadRequestS2C>({ b, p -> b.writeUtf(p.hash, HASH_LEN) }, { b -> AvatarUploadRequestS2C(b.readUtf(HASH_LEN)) })
    }
}

/** アバターの 1 片（クライアント → サーバー）。32 KiB 未満に収める。 */
class AvatarChunkC2S(val hash: String, val totalBytes: Int, val index: Int, val total: Int, val data: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarChunkC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarChunkC2S>(KeshinMod.id("avatar_chunk_up"))
        val CODEC = codec<AvatarChunkC2S>(
            { b, p -> b.writeUtf(p.hash, HASH_LEN); b.writeVarInt(p.totalBytes); b.writeVarInt(p.index); b.writeVarInt(p.total); b.writeByteArray(p.data) },
            { b -> AvatarChunkC2S(b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readByteArray(MAX_CHUNK)) },
        )
    }
}

/**
 * あるプレイヤーのアバターが変わった。[avatarId] が空ならバニラのスキンに戻す。
 * [relayFull] が true なら、P2P でつながらないときにサーバーから本体も受け取れる。
 */
class AvatarAnnounceS2C(
    val player: UUID, val avatarId: String, val manifest: ByteArray, val relayFull: Boolean,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarAnnounceS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarAnnounceS2C>(KeshinMod.id("avatar_announce"))
        val CODEC = codec<AvatarAnnounceS2C>(
            { b, p -> b.writeUUID(p.player); b.writeUtf(p.avatarId, HASH_LEN); b.writeByteArray(p.manifest); b.writeBoolean(p.relayFull) },
            { b -> AvatarAnnounceS2C(b.readUUID(), b.readUtf(HASH_LEN), b.readByteArray(MAX_MANIFEST_BYTES), b.readBoolean()) },
        )

        fun none(player: UUID) = AvatarAnnounceS2C(player, "", ByteArray(0), false)
    }
}

/** 本体を送ってほしい（中継が有効なときだけ）。ハッシュはファイルの SHA-256。 */
data class AvatarDownloadRequestC2S(val hash: String) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarDownloadRequestC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarDownloadRequestC2S>(KeshinMod.id("avatar_download_request"))
        val CODEC = codec<AvatarDownloadRequestC2S>({ b, p -> b.writeUtf(p.hash, HASH_LEN) }, { b -> AvatarDownloadRequestC2S(b.readUtf(HASH_LEN)) })
    }
}

/** アバターの 1 片（サーバー → クライアント）。 */
class AvatarChunkS2C(val hash: String, val totalBytes: Int, val index: Int, val total: Int, val data: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarChunkS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarChunkS2C>(KeshinMod.id("avatar_chunk_down"))
        val CODEC = codec<AvatarChunkS2C>(
            { b, p -> b.writeUtf(p.hash, HASH_LEN); b.writeVarInt(p.totalBytes); b.writeVarInt(p.index); b.writeVarInt(p.total); b.writeByteArray(p.data) },
            { b -> AvatarChunkS2C(b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readByteArray(MAX_CHUNK)) },
        )
    }
}

/**
 * サーバーの決まり。入ったときに送る。サーバーは中継のとき以外は本体の中身を見ないので、
 * ほかの人のアバターを読むクライアントがこれを守る。
 */
data class AvatarRulesS2C(
    /** 「利用規約を確認した」と申告されたアバターだけを表示する */
    val requireLicenseConfirmed: Boolean,
    val maxAvatarBytes: Int,
    val maxTriangles: Int,
    val maxMeshes: Int,
    val maxMaterials: Int,
    val maxTextures: Int,
    val maxTextureMemoryMiB: Int,
    /** 揺れもの（PhysBone 1 つが 1 つ）の数 */
    val maxSpringChains: Int,
    val maxColliders: Int,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarRulesS2C> = TYPE

    /** 読み込みの上限。届いた値はサーバー設定で選べる範囲に収める（壊れた値やおかしなサーバー対策） */
    fun limits(): KeshinLimits = KeshinLimits.DEFAULT.copy(
        maxFileBytes = maxAvatarBytes.coerceIn(AVATAR_KIB_RANGE.first * 1024, AVATAR_KIB_RANGE.last * 1024),
        maxTriangles = maxTriangles.coerceIn(TRIANGLE_RANGE.first, TRIANGLE_RANGE.last),
        maxMeshes = maxMeshes.coerceIn(16, 4096),
        maxMaterials = maxMaterials.coerceIn(16, 4096),
        maxTextures = maxTextures.coerceIn(8, 4096),
        maxTextureMemoryBytes = maxTextureMemoryMiB.coerceIn(TEXTURE_MIB_RANGE.first, TEXTURE_MIB_RANGE.last) * 1024L * 1024L,
        maxSpringChains = maxSpringChains.coerceIn(SPRING_RANGE.first, SPRING_RANGE.last),
        maxColliders = maxColliders.coerceIn(SPRING_RANGE.first, SPRING_RANGE.last),
    )

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarRulesS2C>(KeshinMod.id("avatar_rules"))

        /** 揺れものとコライダーの数の上限に選べる範囲 */
        val SPRING_RANGE = 4..1024

        /** アバターの大きさ（KiB）の上限に選べる範囲。上は P2P の目録に書ける大きさ（AvatarManifest.MAX_FILE） */
        val AVATAR_KIB_RANGE = 64..(AvatarManifest.MAX_FILE / 1024).toInt()

        /** ポリゴン数の上限に選べる範囲 */
        val TRIANGLE_RANGE = 1_000..2_000_000

        /** テクスチャのメモリ（MiB）の上限に選べる範囲 */
        val TEXTURE_MIB_RANGE = 16..4096

        val CODEC = codec<AvatarRulesS2C>(
            { b, p ->
                b.writeBoolean(p.requireLicenseConfirmed); b.writeVarInt(p.maxAvatarBytes); b.writeVarInt(p.maxTriangles)
                b.writeVarInt(p.maxMeshes); b.writeVarInt(p.maxMaterials); b.writeVarInt(p.maxTextures); b.writeVarInt(p.maxTextureMemoryMiB)
                b.writeVarInt(p.maxSpringChains); b.writeVarInt(p.maxColliders)
            },
            { b ->
                AvatarRulesS2C(
                    b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    b.readVarInt(), b.readVarInt(),
                )
            },
        )

        /** サーバーから届く前に使う決まり。申告は求める側に倒す */
        val DEFAULT = KeshinLimits.DEFAULT.let {
            AvatarRulesS2C(
                requireLicenseConfirmed = true,
                maxAvatarBytes = it.maxFileBytes,
                maxTriangles = it.maxTriangles,
                maxMeshes = it.maxMeshes,
                maxMaterials = it.maxMaterials,
                maxTextures = it.maxTextures,
                maxTextureMemoryMiB = (it.maxTextureMemoryBytes / (1024 * 1024)).toInt(),
                maxSpringChains = it.maxSpringChains,
                maxColliders = it.maxColliders,
            )
        }
    }
}

/** 身長を変えたい（m）。サーバーが上限・下限で丸めて scale 属性に入れる。 */
data class HeightRequestC2S(val meters: Float) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<HeightRequestC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<HeightRequestC2S>(KeshinMod.id("height_request"))
        val CODEC = codec<HeightRequestC2S>({ b, p -> b.writeFloat(p.meters) }, { b -> HeightRequestC2S(b.readFloat()) })
    }
}

// ---------------------------------------------------------------------- ギミックとエモーション

/** 1 回に送るパラメーターの数の上限 */
private const val MAX_PARAMS = 256

private fun FriendlyByteBuf.writeParams(indices: IntArray, values: FloatArray) {
    writeVarInt(indices.size)
    for (i in indices.indices) { writeVarInt(indices[i]); writeFloat(values[i]) }
}

private fun FriendlyByteBuf.readParams(): Pair<IntArray, FloatArray> {
    val n = readVarInt()
    require(n in 0..MAX_PARAMS) { "too many params: $n" }
    val idx = IntArray(n); val v = FloatArray(n)
    for (i in 0 until n) { idx[i] = readVarInt(); v[i] = readFloat() }
    return idx to v
}

/** 自分のアバターの、同期するパラメーターが変わった（ギミックのオン・オフなど）。 */
class AvatarParamsC2S(val hash: String, val indices: IntArray, val values: FloatArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarParamsC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarParamsC2S>(KeshinMod.id("avatar_params_up"))
        val CODEC = codec<AvatarParamsC2S>(
            { b, p -> b.writeUtf(p.hash, HASH_LEN); b.writeParams(p.indices, p.values) },
            { b -> val h = b.readUtf(HASH_LEN); val (i, v) = b.readParams(); AvatarParamsC2S(h, i, v) },
        )
    }
}

/** あるプレイヤーのアバターのパラメーター。 */
class AvatarParamsS2C(val player: UUID, val hash: String, val indices: IntArray, val values: FloatArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarParamsS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarParamsS2C>(KeshinMod.id("avatar_params_down"))
        val CODEC = codec<AvatarParamsS2C>(
            { b, p -> b.writeUUID(p.player); b.writeUtf(p.hash, HASH_LEN); b.writeParams(p.indices, p.values) },
            { b -> val id = b.readUUID(); val h = b.readUtf(HASH_LEN); val (i, v) = b.readParams(); AvatarParamsS2C(id, h, i, v) },
        )
    }
}

/** エモーションの種類 */
object ActionKind {
    /** 体のエモート。値は BodyEmote の id（0 で止める） */
    const val EMOTE = 0

    /** アバターの表情。値は expressions の番号（-1 で元に戻す） */
    const val EXPRESSION = 1

    /** 表情のないアバター向けのハンドジェスチャー。値は 0..7 */
    const val GESTURE = 2

    /** 目の高さ（アバターのモデルの中でのメートル）。値は 1/10000 m 単位の整数で、[EYE_HEIGHT_RANGE] の中 */
    const val EYE_HEIGHT = 3

    /** 0.05〜20 m（manifest.json の基準身長と同じ範囲） */
    val EYE_HEIGHT_RANGE = 500..200_000

    fun encodeEyeHeight(meters: Float): Int = Math.round(meters * 10_000f).coerceIn(EYE_HEIGHT_RANGE)

    fun decodeEyeHeight(value: Int): Float = value / 10_000f

    /** どちらのシェーダーで描くか。値は [SHADER_MOD] か [SHADER_CONVERTED]（設計書「変換シェーダーの本番の作り」の手順 5） */
    const val SHADER = 4

    /** Mod 独自のシェーダー */
    const val SHADER_MOD = 0

    /** 変換シェーダー（書き出しのときにアバターのマテリアルのシェーダーを変換したもの）。届いていなければこちら */
    const val SHADER_CONVERTED = 1

    /** スタンプ（設計書「スタンプ」）。値はスタンプの番号（0..[STAMP_COUNT] − 1）。アバターを着ていなくても出せる。覚えておかず、そのとき近くにいる人へだけ配る */
    const val STAMP = 5

    /** スタンプの種類の数（スマイル・ハート・いいね・キラキラ・お祝い・はてな・Zzz・涙） */
    const val STAMP_COUNT = 8

    /** 同じ人のスタンプを配る間隔の下限（ミリ秒）。連打で回線を埋めないため */
    const val STAMP_INTERVAL_MS = 300L
}

/** 自分がエモートや表情を出した。 */
data class AvatarActionC2S(val kind: Int, val value: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarActionC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarActionC2S>(KeshinMod.id("avatar_action_up"))
        val CODEC = codec<AvatarActionC2S>({ b, p -> b.writeVarInt(p.kind); b.writeVarInt(p.value) }, { b -> AvatarActionC2S(b.readVarInt(), b.readVarInt()) })
    }
}

/** あるプレイヤーがエモートや表情を出した。 */
data class AvatarActionS2C(val player: UUID, val kind: Int, val value: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AvatarActionS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<AvatarActionS2C>(KeshinMod.id("avatar_action_down"))
        val CODEC = codec<AvatarActionS2C>({ b, p -> b.writeUUID(p.player); b.writeVarInt(p.kind); b.writeVarInt(p.value) }, { b -> AvatarActionS2C(b.readUUID(), b.readVarInt(), b.readVarInt()) })
    }
}

// ---------------------------------------------------------------------- 揺れものを掴む

/**
 * 揺れものの掴み方（設計書「揺れものの掴む・伸び縮み・ポーズ」）。目標はアバターの持ち主のモデル空間の位置。
 * 掴む人のクライアントが自分で動かし、サーバーが持ち主を見ている人（持ち主も）へ配る。掴めるかどうかの許可は、受け取ったクライアントが確かめる
 */
object GrabAction {
    /** 掴み始める（[SpringGrabC2S.point] の点を [SpringGrabC2S.target] へ） */
    const val GRAB = 0

    /** 目標を動かす */
    const val MOVE = 1

    /** ポーズせずに離す（ポーズも解ける） */
    const val RELEASE = 2

    /** ポーズして離す。形は [SpringGrabC2S.pose] */
    const val POSE = 3

    /** ほかの人が先に掴んでいたので掴めなかった（サーバーから掴もうとした人へだけ） */
    const val DENY = 4

    val RANGE = GRAB..DENY
}

/** ポーズの形の数の上限（点ごとに向き 3 つと長さの比 1 つ。PhysBone の 1 つの鎖の点は 256 まで） */
const val MAX_POSE_FLOATS = 256 * 4

private fun FriendlyByteBuf.writePose(pose: FloatArray) {
    writeVarInt(pose.size)
    for (f in pose) writeFloat(f)
}

private fun FriendlyByteBuf.readPose(): FloatArray {
    val n = readVarInt()
    require(n in 0..MAX_POSE_FLOATS && n % 4 == 0) { "bad pose: $n" }
    return FloatArray(n) { readFloat() }
}

/** [owner] のアバター（識別子 [hash]）の揺れもの [spring]（springs.json の番号）を掴む・動かす・離す */
class SpringGrabC2S(
    val owner: UUID, val hash: String, val spring: Int, val action: Int, val point: Int,
    val x: Float, val y: Float, val z: Float, val pose: FloatArray,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SpringGrabC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<SpringGrabC2S>(KeshinMod.id("spring_grab_up"))
        val CODEC = codec<SpringGrabC2S>(
            { b, p ->
                b.writeUUID(p.owner); b.writeUtf(p.hash, HASH_LEN); b.writeVarInt(p.spring); b.writeVarInt(p.action); b.writeVarInt(p.point)
                b.writeFloat(p.x); b.writeFloat(p.y); b.writeFloat(p.z); b.writePose(p.pose)
            },
            { b -> SpringGrabC2S(b.readUUID(), b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readFloat(), b.readPose()) },
        )
    }
}

/** [grabber] が [owner] のアバターの揺れものを掴んだ・動かした・離した。ポーズは、あとから見えるようになった人にも送る */
class SpringGrabS2C(
    val owner: UUID, val grabber: UUID, val hash: String, val spring: Int, val action: Int, val point: Int,
    val x: Float, val y: Float, val z: Float, val pose: FloatArray,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SpringGrabS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<SpringGrabS2C>(KeshinMod.id("spring_grab_down"))
        val CODEC = codec<SpringGrabS2C>(
            { b, p ->
                b.writeUUID(p.owner); b.writeUUID(p.grabber); b.writeUtf(p.hash, HASH_LEN); b.writeVarInt(p.spring); b.writeVarInt(p.action); b.writeVarInt(p.point)
                b.writeFloat(p.x); b.writeFloat(p.y); b.writeFloat(p.z); b.writePose(p.pose)
            },
            { b -> SpringGrabS2C(b.readUUID(), b.readUUID(), b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readFloat(), b.readPose()) },
        )
    }
}

// ---------------------------------------------------------------------- 落ちているアイテムを掴む

/**
 * 落ちているアイテムの掴み方（設計書「物理アイテム掴み」）。アイテムを動かすのはサーバーで、掴む人のクライアントは目標を送るだけ。
 * ほかの人には、バニラのアイテムの位置と速さの同期でそのまま見える
 */
object ItemGrabAction {
    /** 掴み始める。x y z は世界の目標 */
    const val START = 0

    /** 目標を動かす。x y z は世界の目標 */
    const val MOVE = 1

    /** 離す。x y z は投げる速さ（1 tick に進む m。遅ければその場で落とす） */
    const val RELEASE = 2

    /** 自分の体へ寄せて拾う（x y z は使わない） */
    const val PULL = 3

    val RANGE = START..PULL
}

/** サーバーから掴んだ人へ、掴めなかった・掴み終わったことを知らせる */
object ItemGrabResult {
    /** ほかの人が先に掴んでいた */
    const val TAKEN = 0

    /** 掴めないアイテムか、離れすぎ・見えない・このサーバーでは使えない */
    const val DENIED = 1

    /** アイテムがなくなった（ほかの人が拾った・ほかのアイテムとまとまった・消えた） */
    const val GONE = 2

    /** 自分が拾った */
    const val PICKED_UP = 3

    /** 離れすぎたので離した */
    const val TOO_FAR = 4

    /** 拾おうとしたが拾えなかった（持ち物がいっぱいなど）ので離した */
    const val NOT_PICKED_UP = 5

    /** それ以外の理由（ディメンションを移った・スペクテイターになった・使えなくなった）で離した */
    const val ENDED = 6
}

/** 落ちているアイテム（エンティティの番号 [entity]）を掴む・動かす・離す・拾う（[ItemGrabAction]） */
class ItemGrabC2S(val entity: Int, val action: Int, val x: Double, val y: Double, val z: Double) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<ItemGrabC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ItemGrabC2S>(KeshinMod.id("item_grab"))
        val CODEC = codec<ItemGrabC2S>(
            { b, p -> b.writeVarInt(p.entity); b.writeVarInt(p.action); b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z) },
            { b -> ItemGrabC2S(b.readVarInt(), b.readVarInt(), b.readDouble(), b.readDouble(), b.readDouble()) },
        )
    }
}

/** 掴んだ（掴もうとした）アイテム [entity] についての知らせ（[ItemGrabResult]） */
class ItemGrabS2C(val entity: Int, val result: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<ItemGrabS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ItemGrabS2C>(KeshinMod.id("item_grab_result"))
        val CODEC = codec<ItemGrabS2C>({ b, p -> b.writeVarInt(p.entity); b.writeVarInt(p.result) }, { b -> ItemGrabS2C(b.readVarInt(), b.readVarInt()) })
    }
}

/** アイテムを掴めるサーバーか。入ったときに送る。届かなければ（Keshin の入っていないサーバー）掴まない */
data class ItemGrabRulesS2C(val enabled: Boolean) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<ItemGrabRulesS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<ItemGrabRulesS2C>(KeshinMod.id("item_grab_rules"))
        val CODEC = codec<ItemGrabRulesS2C>({ b, p -> b.writeBoolean(p.enabled) }, { b -> ItemGrabRulesS2C(b.readBoolean()) })
    }
}

// ---------------------------------------------------------------------- P2P の仲介

/** P2P の申し込みや返事の中身（候補と公開鍵）の上限 */
private const val MAX_OFFER = 256

/** 自分が P2P を使うかどうか。使わない人には申し込みを中継しない。 */
data class P2pStateC2S(val enabled: Boolean) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<P2pStateC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<P2pStateC2S>(KeshinMod.id("p2p_state"))
        val CODEC = codec<P2pStateC2S>({ b, p -> b.writeBoolean(p.enabled) }, { b -> P2pStateC2S(b.readBoolean()) })
    }
}

/** サーバーの UDP 受付（外向きのアドレスを調べる口）のポート。0 なら無い。 */
data class P2pInfoS2C(val udpPort: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<P2pInfoS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<P2pInfoS2C>(KeshinMod.id("p2p_info"))
        val CODEC = codec<P2pInfoS2C>({ b, p -> b.writeVarInt(p.udpPort) }, { b -> P2pInfoS2C(b.readVarInt()) })
    }
}

/** [target] に接続を申し込む。[offer] は PeerOffer（候補と公開鍵） */
class PeerOfferC2S(val target: UUID, val offer: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PeerOfferC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PeerOfferC2S>(KeshinMod.id("peer_offer_up"))
        val CODEC = codec<PeerOfferC2S>({ b, p -> b.writeUUID(p.target); b.writeByteArray(p.offer) }, { b -> PeerOfferC2S(b.readUUID(), b.readByteArray(MAX_OFFER)) })
    }
}

class PeerOfferS2C(val from: UUID, val offer: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PeerOfferS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PeerOfferS2C>(KeshinMod.id("peer_offer_down"))
        val CODEC = codec<PeerOfferS2C>({ b, p -> b.writeUUID(p.from); b.writeByteArray(p.offer) }, { b -> PeerOfferS2C(b.readUUID(), b.readByteArray(MAX_OFFER)) })
    }
}

/** 申し込みへの返事。断るときは [offer] を空にする（自分の IP アドレスを渡さない） */
class PeerAnswerC2S(val target: UUID, val accept: Boolean, val offer: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PeerAnswerC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PeerAnswerC2S>(KeshinMod.id("peer_answer_up"))
        val CODEC = codec<PeerAnswerC2S>(
            { b, p -> b.writeUUID(p.target); b.writeBoolean(p.accept); b.writeByteArray(p.offer) },
            { b -> PeerAnswerC2S(b.readUUID(), b.readBoolean(), b.readByteArray(MAX_OFFER)) },
        )
    }
}

class PeerAnswerS2C(val from: UUID, val accept: Boolean, val offer: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PeerAnswerS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PeerAnswerS2C>(KeshinMod.id("peer_answer_down"))
        val CODEC = codec<PeerAnswerS2C>(
            { b, p -> b.writeUUID(p.from); b.writeBoolean(p.accept); b.writeByteArray(p.offer) },
            { b -> PeerAnswerS2C(b.readUUID(), b.readBoolean(), b.readByteArray(MAX_OFFER)) },
        )
    }
}

// ---------------------------------------------------------------------- ステッカー

/*
 * ステッカーの流れ（設計書「ステッカー」）。絵はサーバーが AVIF に変えて配る。
 *
 *   置く人                                   サーバー                                同じディメンションの人
 *   StickerPlaceC2S(元のハッシュ, 置き方)  ─▶ 変換済みならすぐ置く
 *   StickerNeedS2C(元のハッシュ) ◀──────── まだなら、元のファイルを求める（置き方は覚えておく）
 *   StickerUploadC2S × n                 ─▶ 組み立てて SHA-256 を照らし、別スレッドで AVIF に変える
 *   StickerReadyS2C(元, AVIF, 理由) ◀───── 変えられた（覚えておいた置き方で置く）か、断った
 *                                           StickerAddS2C(ステッカー)                ─▶ 置かれた（置いた人にも）
 *                                      ◀─ StickerFetchC2S(AVIF のハッシュ)           絵を持っていなければ
 *                                           StickerDataS2C × n（tick ごとの上限つき）─▶
 *   StickerClearC2S                      ─▶ 自分のステッカーを消す
 *                                           StickerRemoveS2C(番号)                   ─▶
 *
 * 入ったときは StickerRulesS2C（使えるか、上限）を送る。入ったとき・ディメンションを移ったとき・生き返ったときは、
 * そのディメンションのステッカーを StickerAddS2C でまとめて送る。ハッシュはどれも SHA-256 の小文字 16 進 64 文字
 */

/** 1 回に送るステッカーの数の上限 */
const val MAX_STICKERS_PER_PACKET = 256

/** ステッカーを断った理由の長さの上限 */
private const val MAX_REASON = 64

/**
 * ステッカーの置き方。[x]〜[z] は真ん中の位置、[nx]〜[nz] は表の向き、[ux]〜[uz] は絵の上の向き（どちらも単位ベクトル）。
 * [surface] なら面に貼り（表だけ描く）、でなければ浮かせる（両面描く）
 */
data class StickerPlacement(
    val x: Double, val y: Double, val z: Double,
    val nx: Float, val ny: Float, val nz: Float,
    val ux: Float, val uy: Float, val uz: Float,
    val surface: Boolean,
) {
    fun write(b: FriendlyByteBuf) {
        b.writeDouble(x); b.writeDouble(y); b.writeDouble(z)
        b.writeFloat(nx); b.writeFloat(ny); b.writeFloat(nz)
        b.writeFloat(ux); b.writeFloat(uy); b.writeFloat(uz)
        b.writeBoolean(surface)
    }

    companion object {
        fun read(b: FriendlyByteBuf) = StickerPlacement(
            b.readDouble(), b.readDouble(), b.readDouble(),
            b.readFloat(), b.readFloat(), b.readFloat(),
            b.readFloat(), b.readFloat(), b.readFloat(),
            b.readBoolean(),
        )
    }
}

/** 置かれた 1 枚。[dimension] はディメンションの名前（minecraft:overworld など）、[avif] は絵の AVIF のハッシュ、[width]・[height] は絵の大きさ（px） */
data class StickerEntry(val id: Int, val owner: UUID, val dimension: String, val avif: String, val width: Int, val height: Int, val placement: StickerPlacement)

/** サーバーがステッカーを受け付けるか（入ったときに送る）。[maxUploadBytes] は元のファイルの大きさの上限 */
data class StickerRulesS2C(val enabled: Boolean, val maxUploadBytes: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerRulesS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerRulesS2C>(KeshinMod.id("sticker_rules"))
        val CODEC = codec<StickerRulesS2C>({ b, p -> b.writeBoolean(p.enabled); b.writeVarInt(p.maxUploadBytes) }, { b -> StickerRulesS2C(b.readBoolean(), b.readVarInt()) })
    }
}

/** 元のファイル（ハッシュ [source]）のステッカーを置く */
data class StickerPlaceC2S(val source: String, val placement: StickerPlacement) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerPlaceC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerPlaceC2S>(KeshinMod.id("sticker_place"))
        val CODEC = codec<StickerPlaceC2S>({ b, p -> b.writeUtf(p.source, HASH_LEN); p.placement.write(b) }, { b -> StickerPlaceC2S(b.readUtf(HASH_LEN), StickerPlacement.read(b)) })
    }
}

/** サーバーがその元のファイルをまだ持っていないので、送ってほしい */
data class StickerNeedS2C(val source: String) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerNeedS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerNeedS2C>(KeshinMod.id("sticker_need"))
        val CODEC = codec<StickerNeedS2C>({ b, p -> b.writeUtf(p.source, HASH_LEN) }, { b -> StickerNeedS2C(b.readUtf(HASH_LEN)) })
    }
}

/** 元のファイルの 1 片（クライアント → サーバー）。32 KiB 未満に収める */
class StickerUploadC2S(val source: String, val totalBytes: Int, val index: Int, val total: Int, val data: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerUploadC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerUploadC2S>(KeshinMod.id("sticker_upload"))
        val CODEC = codec<StickerUploadC2S>(
            { b, p -> b.writeUtf(p.source, HASH_LEN); b.writeVarInt(p.totalBytes); b.writeVarInt(p.index); b.writeVarInt(p.total); b.writeByteArray(p.data) },
            { b -> StickerUploadC2S(b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readByteArray(MAX_CHUNK)) },
        )
    }
}

/** 元のファイル [source] を AVIF（ハッシュ [avif]）に変えて置いた。断ったときは [avif] が空で、[reason] に理由（翻訳のキーの末尾） */
data class StickerReadyS2C(val source: String, val avif: String, val reason: String) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerReadyS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerReadyS2C>(KeshinMod.id("sticker_ready"))
        val CODEC = codec<StickerReadyS2C>(
            { b, p -> b.writeUtf(p.source, HASH_LEN); b.writeUtf(p.avif, HASH_LEN); b.writeUtf(p.reason, MAX_REASON) },
            { b -> StickerReadyS2C(b.readUtf(HASH_LEN), b.readUtf(HASH_LEN), b.readUtf(MAX_REASON)) },
        )
    }
}

/** ステッカーが置かれた */
class StickerAddS2C(val stickers: List<StickerEntry>) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerAddS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerAddS2C>(KeshinMod.id("sticker_add"))
        val CODEC = codec<StickerAddS2C>(
            { b, p ->
                b.writeVarInt(p.stickers.size)
                for (s in p.stickers) {
                    b.writeVarInt(s.id); b.writeUUID(s.owner); b.writeUtf(s.dimension, 256); b.writeUtf(s.avif, HASH_LEN)
                    b.writeVarInt(s.width); b.writeVarInt(s.height); s.placement.write(b)
                }
            },
            { b ->
                val n = b.readVarInt()
                require(n in 0..MAX_STICKERS_PER_PACKET) { "too many stickers: $n" }
                StickerAddS2C(List(n) { StickerEntry(b.readVarInt(), b.readUUID(), b.readUtf(256), b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), StickerPlacement.read(b)) })
            },
        )
    }
}

/** ステッカーが消えた */
class StickerRemoveS2C(val ids: IntArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerRemoveS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerRemoveS2C>(KeshinMod.id("sticker_remove"))
        val CODEC = codec<StickerRemoveS2C>(
            { b, p -> b.writeVarInt(p.ids.size); for (id in p.ids) b.writeVarInt(id) },
            { b ->
                val n = b.readVarInt()
                require(n in 0..MAX_STICKERS_PER_PACKET) { "too many stickers: $n" }
                StickerRemoveS2C(IntArray(n) { b.readVarInt() })
            },
        )
    }
}

/** 自分のステッカーをすべて消す */
class StickerClearC2S : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerClearC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerClearC2S>(KeshinMod.id("sticker_clear"))
        val CODEC = codec<StickerClearC2S>({ _, _ -> }, { _ -> StickerClearC2S() })
    }
}

/** 絵（AVIF のハッシュ [avif]）を送ってほしい */
data class StickerFetchC2S(val avif: String) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerFetchC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerFetchC2S>(KeshinMod.id("sticker_fetch"))
        val CODEC = codec<StickerFetchC2S>({ b, p -> b.writeUtf(p.avif, HASH_LEN) }, { b -> StickerFetchC2S(b.readUtf(HASH_LEN)) })
    }
}

/** 絵の AVIF の 1 片（サーバー → クライアント） */
class StickerDataS2C(val avif: String, val totalBytes: Int, val index: Int, val total: Int, val data: ByteArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<StickerDataS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<StickerDataS2C>(KeshinMod.id("sticker_data"))
        val CODEC = codec<StickerDataS2C>(
            { b, p -> b.writeUtf(p.avif, HASH_LEN); b.writeVarInt(p.totalBytes); b.writeVarInt(p.index); b.writeVarInt(p.total); b.writeByteArray(p.data) },
            { b -> StickerDataS2C(b.readUtf(HASH_LEN), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readByteArray(MAX_CHUNK)) },
        )
    }
}

// ---------------------------------------------------------------------- ペン

/*
 * ペンの流れ（設計書「追加アイテムとレシピ」）。点はクライアントが打ち、サーバーが確かめて同じディメンションの人へ配る。
 *
 *   描く人                              サーバー                                   同じディメンションの人
 *   PenDrawC2S(番号, 始めか, 点)     ─▶ 始めなら、持っているペンの色と体の大きさに合わせた太さで線を始める。点を足す
 *                                      PenPointsS2C(描いた人, 番号, 色, 太さ, 最初の点, 何番の点から, 点) ─▶（描いた人には送らない）
 *   PenEraseC2S(消しゴムの点)        ─▶ 触れた線を消す
 *                                      PenRemoveS2C(線)                            ─▶（描いた人にも）
 *
 * 入ったときは PenRulesS2C（使えるか）を送る。入ったとき・ディメンションを移ったとき・生き返ったときは、
 * そのディメンションの線を PenPointsS2C でまとめて送る（自分の線も）。
 * 受けられない点が来たら、その線を消して PenRemoveS2C を送る。上限で点の一部しか足せなかったときは、描いた人へ線をまるごと送り直す
 */

/** 1 回に送る、消えた線の数の上限 */
const val MAX_PEN_REMOVALS_PER_PACKET = 512

private const val MAX_DIMENSION_NAME = 256

private fun FriendlyByteBuf.readPoints(max: Int): DoubleArray {
    val n = readVarInt()
    require(n in 0..max) { "too many points: $n" }
    return DoubleArray(n * 3) { readDouble() }
}

private fun FriendlyByteBuf.writePoints(points: DoubleArray) {
    writeVarInt(points.size / 3)
    for (i in 0 until points.size / 3 * 3) writeDouble(points[i])
}

/** サーバーがペンを受け付けるか（入ったときに送る） */
data class PenRulesS2C(val enabled: Boolean) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PenRulesS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PenRulesS2C>(KeshinMod.id("pen_rules"))
        val CODEC = codec<PenRulesS2C>({ b, p -> b.writeBoolean(p.enabled) }, { b -> PenRulesS2C(b.readBoolean()) })
    }
}

/** 自分の [stroke] 番の線に点（ワールドの位置を x・y・z の順）を足す。[start] なら線の始まり（最初の点を含む） */
class PenDrawC2S(val stroke: Int, val start: Boolean, val points: DoubleArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PenDrawC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PenDrawC2S>(KeshinMod.id("pen_draw"))
        val CODEC = codec<PenDrawC2S>(
            { b, p -> b.writeVarInt(p.stroke); b.writeBoolean(p.start); b.writePoints(p.points) },
            { b -> PenDrawC2S(b.readVarInt(), b.readBoolean(), b.readPoints(PenRules.MAX_POINTS_PER_PACKET)) },
        )
    }
}

/** 消しゴムで触れた点（ワールドの位置を x・y・z の順） */
class PenEraseC2S(val points: DoubleArray) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PenEraseC2S> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PenEraseC2S>(KeshinMod.id("pen_erase"))
        val CODEC = codec<PenEraseC2S>({ b, p -> b.writePoints(p.points) }, { b -> PenEraseC2S(b.readPoints(PenRules.MAX_ERASER_POINTS_PER_PACKET)) })
    }
}

/**
 * [owner] の [stroke] 番の線の点。[from] 番からの点を、最初の点 [x]〜[z] からのずれ（x・y・z の順）で持つ。
 * [from] が 0 なら線をまるごと送り直したもの。[color] は RGB、[width] は太さ（m）
 */
class PenPointsS2C(
    val owner: UUID,
    val stroke: Int,
    val dimension: String,
    val color: Int,
    val width: Float,
    val x: Double, val y: Double, val z: Double,
    val from: Int,
    val offsets: FloatArray,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PenPointsS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PenPointsS2C>(KeshinMod.id("pen_points"))
        val CODEC = codec<PenPointsS2C>(
            { b, p ->
                b.writeUUID(p.owner); b.writeVarInt(p.stroke); b.writeUtf(p.dimension, MAX_DIMENSION_NAME); b.writeInt(p.color); b.writeFloat(p.width)
                b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z)
                b.writeVarInt(p.from); b.writeVarInt(p.offsets.size / 3)
                for (i in 0 until p.offsets.size / 3 * 3) b.writeFloat(p.offsets[i])
            },
            { b ->
                val owner = b.readUUID(); val stroke = b.readVarInt(); val dimension = b.readUtf(MAX_DIMENSION_NAME); val color = b.readInt(); val width = b.readFloat()
                val x = b.readDouble(); val y = b.readDouble(); val z = b.readDouble()
                val from = b.readVarInt()
                val n = b.readVarInt()
                require(from in 0..PenRules.MAX_POINTS_PER_STROKE && n in 0..PenRules.MAX_POINTS_PER_STROKE - from) { "bad pen points: $from + $n" }
                PenPointsS2C(owner, stroke, dimension, color, width, x, y, z, from, FloatArray(n * 3) { b.readFloat() })
            },
        )
    }
}

/** 線が消えた */
class PenRemoveS2C(val strokes: List<PenBoard.Key>) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<PenRemoveS2C> = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<PenRemoveS2C>(KeshinMod.id("pen_remove"))
        val CODEC = codec<PenRemoveS2C>(
            { b, p -> b.writeVarInt(p.strokes.size); for (k in p.strokes) { b.writeUUID(k.owner); b.writeVarInt(k.id) } },
            { b ->
                val n = b.readVarInt()
                require(n in 0..MAX_PEN_REMOVALS_PER_PACKET) { "too many pen strokes: $n" }
                PenRemoveS2C(List(n) { PenBoard.Key(b.readUUID(), b.readVarInt()) })
            },
        )
    }
}

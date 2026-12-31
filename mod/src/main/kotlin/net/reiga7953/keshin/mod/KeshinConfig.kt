package net.reiga7953.keshin.mod

import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.mod.network.AvatarRulesS2C
import net.neoforged.neoforge.common.ModConfigSpec

/** サーバー設定（`config/keshin-server.toml`。ワールドの `serverconfig/` に同じ名前で置くと、そのワールドだけ上書きできる）。 */
object KeshinConfig {
    private val BUILDER = ModConfigSpec.Builder()

    val ALLOW_UPLOADS: ModConfigSpec.BooleanValue = BUILDER
        .comment("プレイヤーがアバターを公開して、ほかのプレイヤーに見せることを許可する")
        .define("allowUploads", true)

    val REQUIRE_LICENSE_CONFIRMED: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "変換時に「利用規約を確認した」と申告されたアバターだけを表示させる。",
            "サーバーは本体の中身を見ないので、入ったときにクライアントへ知らせ、受け取った側が確かめる",
        )
        .define("requireLicenseConfirmed", true)

    val MIN_HEIGHT: ModConfigSpec.DoubleValue = BUILDER
        .comment("身長の下限（m）")
        .defineInRange("minHeight", 0.4, 0.1, 10.0)

    val MAX_HEIGHT: ModConfigSpec.DoubleValue = BUILDER
        .comment("身長の上限（m）")
        .defineInRange("maxHeight", 5.0, 0.1, 10.0)

    // ------------------------------------------------------------------ 上限
    init { BUILDER.push("limits") }

    val MAX_AVATAR_KIB: ModConfigSpec.IntValue = BUILDER
        .comment("1 アバターの最大サイズ（KiB）。本体は P2P で配るので、サーバーの回線には関係しない")
        .defineInRange("maxAvatarKiB", 100 * 1024, AvatarRulesS2C.AVATAR_KIB_RANGE.first, AvatarRulesS2C.AVATAR_KIB_RANGE.last)

    val MAX_TRIANGLES: ModConfigSpec.IntValue = BUILDER
        .comment("1 アバターの最大ポリゴン数（ギミックで出す衣装も含む）")
        .defineInRange("maxTriangles", 70_000, AvatarRulesS2C.TRIANGLE_RANGE.first, AvatarRulesS2C.TRIANGLE_RANGE.last)

    val MAX_MESHES: ModConfigSpec.IntValue = BUILDER
        .comment("メッシュ（物体 × マテリアル枠）の数の上限")
        .defineInRange("maxMeshes", 512, 16, 4096)

    val MAX_MATERIALS: ModConfigSpec.IntValue = BUILDER
        .comment("マテリアルの数の上限（差し替え用も含む）")
        .defineInRange("maxMaterials", 512, 16, 4096)

    val MAX_TEXTURES: ModConfigSpec.IntValue = BUILDER
        .comment("テクスチャの枚数の上限")
        .defineInRange("maxTextures", 512, 8, 4096)

    val MAX_TEXTURE_MEMORY_MIB: ModConfigSpec.IntValue = BUILDER
        .comment("テクスチャを展開したときのメモリの合計の上限（MiB。ギミックで出す衣装の分も含む。クライアントは見えている物の分だけ展開する）")
        .defineInRange("maxTextureMemoryMiB", 256, AvatarRulesS2C.TEXTURE_MIB_RANGE.first, AvatarRulesS2C.TEXTURE_MIB_RANGE.last)

    val MAX_SPRING_CHAINS: ModConfigSpec.IntValue = BUILDER
        .comment("揺れもの（VRChat の PhysBone 1 つが 1 つ）の数の上限。毎フレーム計算するので、増やすと重くなる")
        .defineInRange("maxSpringChains", KeshinLimits.DEFAULT.maxSpringChains, AvatarRulesS2C.SPRING_RANGE.first, AvatarRulesS2C.SPRING_RANGE.last)

    val MAX_COLLIDERS: ModConfigSpec.IntValue = BUILDER
        .comment("揺れもののコライダーの数の上限")
        .defineInRange("maxColliders", KeshinLimits.DEFAULT.maxColliders, AvatarRulesS2C.SPRING_RANGE.first, AvatarRulesS2C.SPRING_RANGE.last)

    init { BUILDER.pop() }

    // ------------------------------------------------------------------ 配布
    init { BUILDER.push("distribution") }

    val RELAY_FULL: ModConfigSpec.BooleanValue = BUILDER
        .comment("P2P でつながらない相手へ、サーバーが本体も中継する。サーバーの上り回線を多く使う")
        .define("relayFull", false)

    val SEND_KIB_PER_TICK: ModConfigSpec.IntValue = BUILDER
        .comment("1 プレイヤーへ 1 tick に中継するデータの上限（KiB）。本体の中継に使う")
        .defineInRange("relayKiBPerTickPerPlayer", 64, 8, 1024)

    val UDP_PORT: ModConfigSpec.IntValue = BUILDER
        .comment("外向きのアドレスを調べる UDP の受付のポート。0 なら開かない（クライアントは公開 STUN サーバーを使う）")
        .defineInRange("udpPort", 0, 0, 65535)

    val STORE_MIB: ModConfigSpec.IntValue = BUILDER
        .comment("サーバーに保存する中継用の本体の合計上限（MiB）。超えたら古いものから消す")
        .defineInRange("storeMiB", 1024, 16, 65536)

    init { BUILDER.pop() }

    // ------------------------------------------------------------------ ステッカー
    init { BUILDER.push("stickers") }

    val STICKERS_ENABLED: ModConfigSpec.BooleanValue = BUILDER
        .comment("プレイヤーがワールドにステッカー（自分で用意した PNG・JPEG・GIF）を置けるようにする。絵はサーバーが AVIF に変えて配る")
        .define("allowStickers", true)

    val STICKERS_PER_PLAYER: ModConfigSpec.IntValue = BUILDER
        .comment("1 人が同時に置けるステッカーの数。超えて置くと、その人の一番古いものが消える")
        .defineInRange("maxPerPlayer", 5, 1, 50)

    val STICKER_UPLOAD_KIB: ModConfigSpec.IntValue = BUILDER
        .comment("送られてくる元のファイルの大きさの上限（KiB）")
        .defineInRange("maxUploadKiB", 4096, 64, 16384)

    val STICKER_AVIF_KIB: ModConfigSpec.IntValue = BUILDER
        .comment("変えた AVIF の大きさの上限（KiB）。超えたら品質を下げてもう一度、それでも超えたら断る")
        .defineInRange("maxAvifKiB", 1024, 64, 8192)

    val AVIFENC_PATH: ModConfigSpec.ConfigValue<String> = BUILDER
        .comment(
            "AVIF に変える avifenc（libavif）の場所。空なら、ゲームのフォルダの keshin/bin/libavif-1.4.2/ にあるものを使い、",
            "無ければ（downloadAvifenc がオンなら）初めて変えるときに GitHub の libavif のリリースから取ってくる",
        )
        .define("avifencPath", "")

    val DOWNLOAD_AVIFENC: ModConfigSpec.BooleanValue = BUILDER
        .comment("avifenc が無いとき、GitHub の libavif v1.4.2 の公式リリースから取ってくる（中身は決め打ちの SHA-256 と照らす）")
        .define("downloadAvifenc", true)

    init { BUILDER.pop() }

    // ------------------------------------------------------------------ ペン
    init { BUILDER.push("pen") }

    val PEN_ENABLED: ModConfigSpec.BooleanValue = BUILDER
        .comment("ペンで空中に線を描けるようにする。線は同じディメンションの人に見える")
        .define("allowPen", true)

    val PEN_LIFETIME_SECONDS: ModConfigSpec.IntValue = BUILDER
        .comment("線が消えるまでの時間（秒。最後に点を足してから数える）。0 なら、描いた人が抜けるか消すまで残す")
        .defineInRange("penLifetimeSeconds", 600, 0, 86_400)

    val PEN_MAX_POINTS: ModConfigSpec.IntValue = BUILDER
        .comment("1 人が同時に持てる線の点の数。超えて描くと、その人の古い線から消える（点はおよそ 1 cm ごとに打つ）")
        .defineInRange("penMaxPoints", 20_000, 1_000, 200_000)

    val PEN_ERASE_OTHERS: ModConfigSpec.BooleanValue = BUILDER
        .comment("消しゴムで、ほかの人が描いた線も消せるようにする。オフなら自分の線だけを消せる")
        .define("penEraseOthers", true)

    init { BUILDER.pop() }

    // ------------------------------------------------------------------ アイテムを掴む
    init { BUILDER.push("itemGrab") }

    val ITEM_GRAB_ENABLED: ModConfigSpec.BooleanValue = BUILDER
        .comment("落ちているアイテムを、揺れものと同じキー（G）で掴んで動かす・投げる・拾うことを許す")
        .define("allowItemGrab", true)

    init { BUILDER.pop() }

    val SPEC: ModConfigSpec = BUILDER.build()

    /** 入ったときにクライアントへ知らせる決まり（規約の申告と上限） */
    fun rules(): AvatarRulesS2C = AvatarRulesS2C(
        requireLicenseConfirmed = REQUIRE_LICENSE_CONFIRMED.get(),
        maxAvatarBytes = MAX_AVATAR_KIB.get() * 1024,
        maxTriangles = MAX_TRIANGLES.get(),
        maxMeshes = MAX_MESHES.get(),
        maxMaterials = MAX_MATERIALS.get(),
        maxTextures = MAX_TEXTURES.get(),
        maxTextureMemoryMiB = MAX_TEXTURE_MEMORY_MIB.get(),
        maxSpringChains = MAX_SPRING_CHAINS.get(),
        maxColliders = MAX_COLLIDERS.get(),
    )

    /** サーバーが中継する本体を読むときの上限。クライアントに知らせるものと同じにする */
    fun limits(): KeshinLimits = rules().limits()
}

package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.p2p.P2pSettings
import net.neoforged.neoforge.common.ModConfigSpec
import java.util.UUID

/**
 * クライアント設定（config/keshin-client.toml）。ゲーム内の Mod 一覧の「設定」からも変えられる。
 *
 * P2P は最初から有効で、使いたくない人だけ切る（オプトアウト）。
 * ホワイトリストをオンにすると、一覧にある UUID の人とだけつなぐ（自分の IP アドレスはその人にしか渡らない）。
 */
object KeshinClientConfig {
    private val BUILDER = ModConfigSpec.Builder()

    init { BUILDER.push("p2p") }

    val P2P_ENABLED: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "ほかのプレイヤーと直接つないでアバターを受け渡しする（P2P）。",
            "オフにすると誰ともつながない。ほかの人のアバターは、サーバーが本体を中継していればそれを受け取り、",
            "いなければバニラのスキンで表示する。",
        )
        .define("enabled", true)

    val WHITELIST_ENABLED: ModConfigSpec.BooleanValue = BUILDER
        .comment("オンにすると、下の一覧にある UUID のプレイヤーとだけつなぐ")
        .define("whitelistEnabled", false)

    val WHITELIST: ModConfigSpec.ConfigValue<List<String>> = BUILDER
        .comment("つないでよいプレイヤーの UUID（例: 069a79f4-44e9-4726-a5be-fca90e38aaf5）")
        .defineListAllowEmpty("whitelist", emptyList<String>(), { "" }) { it is String && runCatching { UUID.fromString(it) }.isSuccess }

    val MAX_PEERS: ModConfigSpec.IntValue = BUILDER
        .comment("同時につなぐ人数の上限")
        .defineInRange("maxPeers", 8, 1, 64)

    val UPLOAD_KIB_PER_SEC: ModConfigSpec.IntValue = BUILDER
        .comment("ほかのプレイヤーへ配る量の上限（KB/秒）")
        .defineInRange("uploadKiBPerSec", 1024, 16, 65536)

    val STUN_SERVERS: ModConfigSpec.ConfigValue<List<String>> = BUILDER
        .comment("外向きのアドレスを調べる公開 STUN サーバー（ホスト名:ポート）。空にすると使わない")
        .defineListAllowEmpty("stunServers", listOf("stun.cloudflare.com:3478"), { "" }) { it is String && it.contains(':') }

    init { BUILDER.pop() }

    init { BUILDER.push("display") }

    val MAX_TEXTURE_SIZE: ModConfigSpec.IntValue = BUILDER
        .comment(
            "ほかの人のアバターを表示するとき、1 辺がこれより大きいテクスチャを縮小する（px）。",
            "自分のアバターには掛けない。受け取ったファイルは元のまま残す。メモリが足りないときに下げる。",
        )
        .defineInRange("maxTextureSize", 2048, 64, 2048)

    val FXAA: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "画面の縁のギザギザを、描き終えた画面に掛ける後処理（FXAA）でなめらかにする。",
            "アバターだけでなく画面全体に効くので、ブロックのドット絵の色の境目も少しぼやける。",
            "ActionMenu の「設定」からも切り替えられる。",
        )
        .define("fxaa", true)

    val CONVERTED_FOR_OTHERS: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "ほかの人のアバターを、持ち主が選んでいれば変換シェーダー（書き出しのときにアバターのシェーダーを変換したもの）で描く。",
            "オフにすると、ほかの人のアバターはいつも Mod 独自のシェーダーで描く。変換シェーダーはパイプラインとテクスチャが増えるぶん重い。",
            "ActionMenu の「設定」からも切り替えられる。",
        )
        .define("convertedShadersForOthers", false)

    val HQ_MIRROR: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "鏡（壁ミラーとパーソナルミラー）に、プレイヤーだけでなく空と地形も映す（HQ）。",
            "鏡が見えている間はワールドをもう 1 回描くので重くなる。オフにすると、鏡の前のプレイヤーだけを単色の背景に映す（LQ）。",
            "ActionMenu の「ミラー」と「設定」からも切り替えられる。",
        )
        .define("hqMirror", true)

    init { BUILDER.pop() }

    init { BUILDER.push("sound") }

    val AVATAR_SOUND_VOLUME: ModConfigSpec.IntValue = BUILDER
        .comment(
            "アバターの音（VRChat のアバターの AudioSource を書き出したもの）の大きさ（%）。0 にすると鳴らさない。",
            "Minecraft の音量の「プレイヤー」も掛かる。",
        )
        .defineInRange("avatarSoundVolume", 100, 0, 100)

    val MAX_AVATAR_SOUNDS: ModConfigSpec.IntValue = BUILDER
        .comment(
            "同時に鳴らすアバターの音の数の上限。超えるときは大きく聞こえるものから鳴らす。",
            "Minecraft が流しながら鳴らせる音は 8 つまでで、音楽やジュークボックスも同じ枠を使う。",
        )
        .defineInRange("maxAvatarSounds", 4, 0, 6)

    init { BUILDER.pop() }

    init { BUILDER.push("particles") }

    val MAX_AVATAR_PARTICLES: ModConfigSpec.IntValue = BUILDER
        .comment(
            "アバター 1 体が同時に出しておくパーティクル（VRChat のアバターの ParticleSystem を書き出したもの）の粒の数の上限。0 にすると出さない。",
            "超える分の粒は出さない。多いほど重くなる。",
        )
        .defineInRange("maxAvatarParticles", 2000, 0, 20000)

    init { BUILDER.pop() }

    init { BUILDER.push("debug") }

    val TEST_NPC: ModConfigSpec.BooleanValue = BUILDER
        .comment(
            "ActionMenu に「試し用の NPC」を出す。avatars フォルダのアバターを着せた NPC を自分の画面にだけ出し、ひとりで揺れものを掴む・手が当たるといった動きを試すためのもの。",
            "開発の環境では、この設定に関係なく出す。",
        )
        .define("testNpc", false)

    init { BUILDER.pop() }

    val SPEC: ModConfigSpec = BUILDER.build()

    /** 今の設定。設定を読めないとき（読み込み前など）は初期値 */
    fun settings(): P2pSettings = runCatching {
        P2pSettings(
            enabled = P2P_ENABLED.get(),
            whitelistEnabled = WHITELIST_ENABLED.get(),
            whitelist = WHITELIST.get().mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet(),
            maxPeers = MAX_PEERS.get(),
            uploadKiBps = UPLOAD_KIB_PER_SEC.get(),
            stunServers = STUN_SERVERS.get(),
        )
    }.getOrDefault(P2pSettings())

    /** ほかの人のアバターのテクスチャの上限（px）。設定を読めないときは初期値 */
    fun maxTextureSize(): Int = runCatching { MAX_TEXTURE_SIZE.get() }.getOrDefault(2048)

    /** 画面に FXAA を掛けるか。設定を読めないときは初期値 */
    fun fxaa(): Boolean = runCatching { FXAA.get() }.getOrDefault(true)

    /** ほかの人のアバターを変換シェーダーで描いてよいか。設定を読めないときは初期値 */
    fun convertedForOthers(): Boolean = runCatching { CONVERTED_FOR_OTHERS.get() }.getOrDefault(false)

    /** アバターの音の大きさ（0～1）。設定を読めないときは初期値 */
    fun avatarSoundVolume(): Float = runCatching { AVATAR_SOUND_VOLUME.get() / 100f }.getOrDefault(1f)

    /** 同時に鳴らすアバターの音の数の上限。設定を読めないときは初期値 */
    fun maxAvatarSounds(): Int = runCatching { MAX_AVATAR_SOUNDS.get() }.getOrDefault(4)

    /** アバター 1 体の粒の数の上限。設定を読めないときは初期値 */
    fun maxAvatarParticles(): Int = runCatching { MAX_AVATAR_PARTICLES.get() }.getOrDefault(2000)

    /** ActionMenu に試し用の NPC を出すか。設定を読めないときは初期値 */
    fun testNpc(): Boolean = runCatching { TEST_NPC.get() }.getOrDefault(false)
}

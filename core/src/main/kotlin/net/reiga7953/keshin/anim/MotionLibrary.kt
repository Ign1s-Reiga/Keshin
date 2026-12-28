package net.reiga7953.keshin.anim

import net.reiga7953.keshin.format.MotionReader
import net.reiga7953.keshin.model.AvatarMotions

/** バニラの脚の振り（limbSwing）が 1 tick に [perTick] 進むときの、脚の振りの周期の速さ（1 秒あたり） */
private fun vanillaCycles(perTick: Float): Float = (perTick * 20.0 * 0.6662 / (2 * Math.PI)).toFloat()

/** プレイヤーの状態ごとに使うモーション（設計書「モーション」の「状態とモーション」） */
enum class MotionSlot(
    /** 同梱するファイルの名前。同梱しないものは null */
    val file: String?,
    /** motions.json での状態の名前。アバターが持てない状態（寝る）は null */
    val key: String?,
    /**
     * 足の運びの時計で進める（cycle の）状態だけ: その状態のふつうの速さでの、バニラの脚の振りの周期の速さ（1 秒あたり）。
     * 歩きは limbSwing が 1 tick に 0.86、ダッシュは 1、しゃがみ歩きは 0.26 進む
     */
    val cyclesPerSecond: Float = 0f,
) {
    IDLE("idle", "idle"),
    WALK("walk", "walk", vanillaCycles(0.86f)),
    RUN("run", "run", vanillaCycles(1f)),
    CROUCH_IDLE("crouch-idle", "crouchIdle"),
    CROUCH_WALK("crouch-walk", "crouchWalk", vanillaCycles(0.26f)),
    JUMP("jump", "jump"),
    FALL("fall", "fall"),
    SIT("sit", "sit"),
    FLY(null, "fly"),

    /** ベッドで寝る。VRChat には無い状態なので、いつも同梱のものを使う */
    SLEEP("sleep", null),

    /** 生き物（馬・ブタ・ラクダなど）にまたがって乗る。VRChat には無い状態なので、いつも同梱のものを使う。馬の幅に合わせた形 */
    RIDE("ride", null),

    /** [RIDE] の、幅の広い動物（ストライダー）に合わせた形。乗っている動物の胴の幅で [RIDE] と混ぜる */
    RIDE_WIDE("ride-wide", null),

    /**
     * 水の中のダッシュ泳ぎ（平泳ぎ）。VRChat には無い状態なので、いつも同梱のものを使う。体を水平にするのは Mod（バニラと同じ置き方）。
     * ダッシュ泳ぎでは脚の振りが 1 tick にほぼ 1 進む。モーションはバニラの泳ぐ腕と同じく、脚の振り 26 で 1 かきする（その速さを cadence に書く）
     */
    SWIM("swim", null, vanillaCycles(1f)),

    /** 水の中で、ダッシュ泳ぎでも水底に立ってもいないときの立ち泳ぎ（水をかいて進むように動く）。VRChat には無い状態なので、いつも同梱のものを使う */
    TREAD("tread", null),

    /**
     * はしご・つたを上り下りする。VRChat には無い状態なので、いつも同梱のものを使う。
     * 上り下りでは脚の振りが進まないので、上下に動いた距離で 1 周を進める（[MotionPlayer] の CLIMB_CYCLE）。ここには cycle の印として、上る速さ（約 2.35 ブロック/秒）での 1 秒の周の数を書く
     */
    CLIMB("climb", null, 2.35f / 1.2f),

    /**
     * 水の外で這う（ほふく前進）。VRChat には無い状態なので、いつも同梱のものを使う。体を腹ばいに寝かせて床に着けるのは Mod（バニラと同じ置き方）。
     * 這うと脚の振りは 1 tick に約 0.26 進む（しゃがみ歩きと同じ速さ）。モーションは 0.9 ブロックで 1 周する（その速さを cadence に書く）
     */
    CRAWL("crawl", null, vanillaCycles(0.26f)),

    /**
     * エリトラで滑空する（腕を体に沿わせて後ろへ流し、脚をそろえて伸ばす）。VRChat には無い状態なので、いつも同梱のものを使う。体を飛ぶ向きへ倒すのは Mod（バニラと同じ置き方）。
     * [GLIDE_WIDE]・[GLIDE_LEFT]・[GLIDE_RIGHT] と、腕の広げ方で混ぜる（[MotionPlayer]）
     */
    GLIDE("glide", null),

    /** [GLIDE] の、両腕を翼のように横へ広げた形 */
    GLIDE_WIDE("glide-wide", null),

    /** [GLIDE] の、左腕だけを広げた形 */
    GLIDE_LEFT("glide-left", null),

    /** [GLIDE] の、右腕だけを広げた形 */
    GLIDE_RIGHT("glide-right", null),

    /**
     * 激流で回る（右手のトライデントを頭の上へ突き出し、左腕を体に沿わせ、脚をそろえて伸ばす）。VRChat には無い状態なので、いつも同梱のものを使う。
     * 体を視線の向きへ倒して回すのは Mod（バニラと同じ置き方）
     */
    RIPTIDE_RIGHT("riptide-right", null),

    /** [RIPTIDE_RIGHT] の左右を入れ替えたもの（左手でトライデントを持つ） */
    RIPTIDE_LEFT("riptide-left", null),

    /**
     * しゃがんで止まったまま右手の弓を引く片膝立ち（左の膝をつき、右の足を前へ出してすねを立てる）。VRChat には無い状態なので、いつも同梱のものを使う。
     * 腰を右手の側が前へ出るよう 60° 回して横向きにし、頭は前へ向けたまま。弓を放したあとも少しのあいだ使う（[MotionPlayer] の KNEEL_HOLD）
     */
    CROUCH_BOW_RIGHT("crouch-bow-right", null),

    /** [CROUCH_BOW_RIGHT] の左右を入れ替えたもの（左手で弓を持つ） */
    CROUCH_BOW_LEFT("crouch-bow-left", null),
}

/**
 * 状態ごとのモーション。同梱のもの（[builtIn]）は core の resources の `keshin/motions/` に置き、
 * tools/motions/make_motions.py で作る（手で直さない）。fly は同梱しないので、アバターが持っていなければ null。
 */
class MotionLibrary(private val tracks: List<MotionTrack?>) {
    init {
        require(tracks.size == MotionSlot.entries.size) { "モーションの数が状態の数と違います" }
        for (s in MotionSlot.entries) {
            val t = tracks[s.ordinal] ?: continue
            require(t.cycle == (s.cyclesPerSecond > 0f)) { "$s のモーションの cycle が状態と合いません" }
        }
    }

    /** 無ければ null（同梱しない状態で、アバターも持っていないもの） */
    operator fun get(slot: MotionSlot): MotionTrack? = tracks[slot.ordinal]

    /**
     * アバター自身のモーション [motions] がある状態はそれを、無い状態はこのライブラリのものを使う。
     * アバターの cycle のモーションは、このライブラリの同じ状態のモーションと同じ歩調（cadence）で流す
     */
    fun withAvatar(motions: AvatarMotions, rig: HumanoidRig): MotionLibrary {
        if (motions.motions.isEmpty()) return this
        return MotionLibrary(MotionSlot.entries.map { s -> s.key?.let { motions[it] }?.let { AvatarMotionTrack.of(it, motions.fps, s, rig, tracks[s.ordinal]?.cadence) } ?: tracks[s.ordinal] })
    }

    companion object {
        const val DIR = "keshin/motions/"

        /** 同梱のモーション。最初に使うときに読む */
        val builtIn: MotionLibrary by lazy { load() }

        fun load(): MotionLibrary = MotionLibrary(
            MotionSlot.entries.map { slot ->
                slot.file?.let { file ->
                    val path = "$DIR$file.json"
                    val bytes = MotionLibrary::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes() }
                        ?: throw IllegalStateException("$path が見つかりません")
                    val motion = MotionReader.read(bytes, path)
                    check(motion.name == file) { "$path の name が $file ではありません（${motion.name}）" }
                    BodyMotionTrack(motion)
                }
            },
        )
    }
}

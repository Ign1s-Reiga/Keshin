package net.reiga7953.keshin.avatar

import net.reiga7953.keshin.anim.BodyEmote
import net.reiga7953.keshin.anim.EmotePlayer
import net.reiga7953.keshin.anim.HandShapes
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.anim.ItemAnchors
import net.reiga7953.keshin.anim.LyingPoses
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.anim.MotionLibrary
import net.reiga7953.keshin.anim.MotionPlayer
import net.reiga7953.keshin.anim.MotionSlot
import net.reiga7953.keshin.constraint.ConstraintSolver
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.BodyParts
import net.reiga7953.keshin.skin.SkinnedAvatar
import net.reiga7953.keshin.spring.Placement
import net.reiga7953.keshin.spring.SpringSimulator
import net.reiga7953.keshin.spring.VrmSpringSimulator

/**
 * VRChat が自動で入れるパラメーターのうち、こちらで用意できるもの。
 * アバターの FX レイヤーがこれを見て動く（座っている間だけ表情を変える、など）。
 */
data class BuiltinInput(
    val isLocal: Boolean = false,
    val grounded: Boolean = true,
    val seated: Boolean = false,
    val afk: Boolean = false,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val velocityZ: Float = 0f,
)

/**
 * 1 体のアバターの毎フレームの処理をまとめる。
 *
 * 1. 体のモーション（状態に合わせて同梱のモーションを混ぜ、頭の向きと腕振りを重ねる。ベッドで寝ているときは右を下にした横向き）。しゃがんでいて寝姿勢があれば、体全体を寝姿勢にする
 * 2. 体のエモート（手を振るなど）で一部のボーンを上書き
 * 3. 手の形（ジェスチャーと持ち物に合わせて指の骨を上書き。手の形を持つアバターだけ）
 * 4. ギミック（FX レイヤー）の評価。ノードの表示・シェイプキー・マテリアル・ノードの姿勢を決め、音を鳴らすかを決める（[sounds]）
 * 5. コンストレイント（1 回目。部品が無効なものと、部品を持つノードかその祖先が隠れているものは解かない。weight と source の重みはギミックの値）
 * 6. 揺れもの（ここまでの姿勢を元の姿勢として動かす。部品が無効か、部品を持つ物体が隠れているものは止める）
 *    PhysBone のパラメーター（`<parameter>_IsGrabbed` など）は揺れものを動かしたあとに書くので、ギミックには次のフレームに出る（VRChat と同じ）。
 *    どのクライアントでも揺れものから計算するので、同期するパラメーターでも送らない
 * 7. コンストレイント（2 回目。揺れものの結果を追う）
 * 8. 頂点の変形
 * 9. パーティクル（変形した姿勢の物体から粒を出して動かす。[particles]）
 */
class AvatarDriver(val avatar: Avatar) {
    val skinned = SkinnedAvatar(avatar)
    val rig = HumanoidRig(avatar, skinned.skinner)
    private val library = MotionLibrary.builtIn.withAvatar(avatar.motions, rig)

    /** 持ち物を付ける場所。[update] の後の姿勢で読む。物を使う腕の形（[MotionPlayer]）も、持ち物の向きと位置を手に合わせるのに使う */
    val anchors = ItemAnchors(avatar, rig)
    val motions = MotionPlayer(skinned.skinner, rig, library, anchors)
    val emotes = EmotePlayer(rig)
    val hands = HandShapes(avatar, rig, library[MotionSlot.IDLE])
    val poses = LyingPoses(avatar)
    val gimmicks = GimmickRuntime(avatar)

    /** 音を鳴らすか。ギミックを進めるたびに決め直す */
    val sounds = SoundPlayback(avatar)

    /** パーティクル。姿勢を作るたびに進める */
    val particles = ParticlePlayback(avatar)

    /** 揺れものごとの PhysBone のパラメーター（[SPRING_SUFFIXES] の順）のギミックの番号。名前の頭が無いか、どれもギミックに無ければ null */
    private val springParams: Array<IntArray?> = Array(avatar.springs.springs.size) { i ->
        avatar.springs.springs[i].parameter?.let { p -> SPRING_SUFFIXES.map { gimmicks.paramIndexOf(p + it) }.toIntArray() }?.takeIf { ix -> ix.any { it >= 0 } }
    }

    /** メッシュを動かさない揺れものは、PhysBone のパラメーターでギミックを動かすものだけ掴める。コライダーの有効と allowCollision はギミックで切り替える */
    val springs = SpringSimulator(avatar, skinned.skinner) { i -> springParams[i] != null }.also {
        it.colliderEnabled = gimmicks::colliderEnabled
        it.allowCollision = gimmicks::springCollision
    }

    /** VRM のスプリングボーン。PhysBone の揺れものの後に動かす */
    val vrmSprings = VrmSpringSimulator(avatar, skinned.skinner)

    /** 揺れものの動かすノードに付いて動くコンストレイントは、揺れものの後だけで解く */
    val constraints = ConstraintSolver(avatar, skinned.skinner).also { it.dependOnSprings { n -> springs.moves(n) || vrmSprings.moves(n) } }

    /** 揺れもの（springs.json の番号）を動かすか。部品が有効で、部品を持つノードとその祖先が表示中のとき */
    private val springActive: (Int) -> Boolean = { i -> gimmicks.springEnabled(i) && gimmicks.nodeShown(avatar.springs.springs[i].owner) }

    /** コンストレイント（constraints.json の番号）を解くか。部品が有効で、部品を持つノードとその祖先が表示中のとき */
    private val constraintActive: (Int) -> Boolean = { i -> gimmicks.constraintEnabled(i) && gimmicks.nodeShown(avatar.constraints.list[i].owner) }

    /** 今の表情（gimmick.expressions の番号）。-1 は通常 */
    var expression = -1
        private set

    fun setExpression(index: Int) {
        val e = avatar.gimmick.expressions.getOrNull(index)
        expression = if (e == null) -1 else index
        val gesture = e?.gesture ?: 0
        setHands(gesture)
        gimmicks.expressionClip = e?.clip ?: -1
    }

    /** 表情の一覧がないアバター向け: ハンドジェスチャー（0..7）を直接出す */
    fun setGesture(gesture: Int) {
        expression = -1
        gimmicks.expressionClip = -1
        setHands(gesture)
    }

    /** 両手を同じジェスチャーにする。ギミックのパラメーターと手の形の両方に入れる（重みは出していれば 1） */
    private fun setHands(gesture: Int) {
        val g = gesture.coerceIn(0, 7)
        gimmicks.setParam(GESTURE_LEFT, g.toFloat())
        gimmicks.setParam(GESTURE_RIGHT, g.toFloat())
        gimmicks.setParam(GESTURE_LEFT_WEIGHT, if (g != 0) 1f else 0f)
        gimmicks.setParam(GESTURE_RIGHT_WEIGHT, if (g != 0) 1f else 0f)
        hands.set(g, g)
    }

    /** 今出しているジェスチャー（0..7）。アバターが GestureLeft のパラメーターを持っていなくても分かるよう、手の形の側で覚えている */
    val gesture: Int get() = hands.leftGesture

    fun playEmote(id: Int) {
        BodyEmote.byId(id)?.let { emotes.play(it) }
    }

    /** VRChat が自動で入れるパラメーターを入れる */
    private fun setBuiltins(builtins: BuiltinInput) {
        val g = gimmicks
        g.setParam(IS_LOCAL, if (builtins.isLocal) 1f else 0f)
        g.setParam(GROUNDED, if (builtins.grounded) 1f else 0f)
        g.setParam(SEATED, if (builtins.seated) 1f else 0f)
        g.setParam(AFK, if (builtins.afk) 1f else 0f)
        g.setParam(VELOCITY_X, builtins.velocityX)
        g.setParam(VELOCITY_Y, builtins.velocityY)
        g.setParam(VELOCITY_Z, builtins.velocityZ)
        g.setParam(UPRIGHT, 1f)
    }

    /**
     * 姿勢は作らずに、ギミックと音だけを進める。描かれていない（画面の外にいる）アバターの音が、ギミックに合わせて鳴ったり止まったりするように、
     * 鳴らす側（Mod）が描いていないあいだ呼ぶ。パーティクルは、表示が切り替わったかだけを見て、粒は進めない
     */
    fun updateGimmicks(builtins: BuiltinInput, dt: Float) {
        setBuiltins(builtins)
        gimmicks.update(dt)
        sounds.update(gimmicks)
        particles.updateActivity(gimmicks)
    }

    /**
     * [placement] はアバターの世界での置き場所。揺れものが、アバターが動いた分だけ遅れてついてくるのと、
     * Freeze To World のコンストレイントが世界の同じところにとどまるのに使う
     */
    fun update(motion: MotionInput, builtins: BuiltinInput, dt: Float, placement: Placement = Placement.ORIGIN) {
        val g = gimmicks
        setBuiltins(builtins)
        g.update(dt)
        sounds.update(g)

        motions.update(motion, dt)
        poses.select(motion.crouching, g.params)
        poses.apply(skinned.skinner)
        emotes.update(dt)
        emotes.apply()
        hands.setHolding(motion.holdingLeft, motion.holdingRight)
        hands.apply(skinned.skinner)
        g.applyBones(skinned.skinner)

        val physBones = !springs.isEmpty
        val vrm = !vrmSprings.isEmpty
        val physics = physBones || vrm
        val constrained = !constraints.isEmpty
        if (physics || constrained) skinned.skinner.update()
        if (constrained) {
            g.constraintWeights(constraints.weights, constraints.sourceWeights)
            constraints.solveBeforeSprings(dt, placement, constraintActive)
        }
        if (physBones) {
            springs.update(placement, dt, springActive)
            springs.forEachParameter { i, grabbed, posed, angle, stretch, squish ->
                val ix = springParams[i] ?: return@forEachParameter
                g.setParam(ix[0], if (grabbed) 1f else 0f, local = true)
                g.setParam(ix[1], if (posed) 1f else 0f, local = true)
                g.setParam(ix[2], angle, local = true)
                g.setParam(ix[3], stretch, local = true)
                g.setParam(ix[4], squish, local = true)
            }
        }
        if (vrm) {
            // PhysBone の揺れものが書いた骨を、VRM の揺れものの根元と center の姿勢に入れる
            if (physBones) skinned.skinner.update()
            vrmSprings.update(placement, dt)
        }
        if (physics && constrained) {
            skinned.skinner.update()
            constraints.solveAfterSprings(constraintActive)
        }

        g.morphWeights(skinned.morphWeights)
        for (i in avatar.meshes.indices) skinned.meshVisible[i] = g.meshVisible(i)
        skinned.skinAll()
        particles.update(g, skinned.skinner, placement, dt)
    }

    /** プリミティブ（通し番号）を描くときのマテリアル（ギミックで差し替えられていればそちら） */
    fun materialOf(primitive: Int): Int = gimmicks.primitiveMaterial(primitive)

    /** 頂点ごとの体の部位。横になった体の高さを測るときに初めて作る */
    val bodyParts: BodyParts by lazy(LazyThreadSafetyMode.NONE) { BodyParts(avatar) }

    /**
     * 変形した頂点のうち、胴と頭・腕と脚の付け根（[BodyParts.trunk]。髪やスカートなど揺れもので動くところを除く）の、(dx, dy, dz) との内積のいちばん小さい値（モデルの空間）。
     * 横になった体をベッドの上の面に着けるのに使い、[update] で頂点を変形したあとに呼ぶ。測る頂点が無ければ NaN
     */
    fun lowestTrunk(dx: Float, dy: Float, dz: Float): Float = skinned.lowest(bodyParts.trunk, dx, dy, dz)

    /**
     * 変形した頂点のうち、腰（[BodyParts.seat]。尻と股）の、(dx, dy, dz) との内積のいちばん小さい値（モデルの空間）。
     * 乗り物に座ったり動物にまたがったりした体を乗る点に合わせるのに使い、[update] で頂点を変形したあとに呼ぶ。測る頂点が無ければ NaN
     */
    fun lowestSeat(dx: Float, dy: Float, dz: Float): Float = skinned.lowest(bodyParts.seat, dx, dy, dz)

    /**
     * 変形した頂点のうち、部位を持つすべての頂点（[BodyParts.body]。揺れもので動くところを除く）の、(dx, dy, dz) との内積のいちばん小さい値（モデルの空間）。
     * 腹ばいで這う体を床に着けるのに使い（床に着くのは胸か、肘と前腕か、膝）、[update] で頂点を変形したあとに呼ぶ。測る頂点が無ければ NaN
     */
    fun lowestBody(dx: Float, dy: Float, dz: Float): Float = skinned.lowest(bodyParts.body, dx, dy, dz)

    companion object {
        const val IS_LOCAL = "IsLocal"
        const val GROUNDED = "Grounded"
        const val SEATED = "Seated"
        const val AFK = "AFK"
        const val VELOCITY_X = "VelocityX"
        const val VELOCITY_Y = "VelocityY"
        const val VELOCITY_Z = "VelocityZ"
        const val UPRIGHT = "Upright"
        const val GESTURE_LEFT = "GestureLeft"
        const val GESTURE_RIGHT = "GestureRight"
        const val GESTURE_LEFT_WEIGHT = "GestureLeftWeight"
        const val GESTURE_RIGHT_WEIGHT = "GestureRightWeight"

        /** PhysBone のパラメーターの名前の後ろ（頭は揺れものの parameter） */
        val SPRING_SUFFIXES = listOf("_IsGrabbed", "_IsPosed", "_Angle", "_Stretch", "_Squish")

        /** VRChat が用意するパラメーター（アバター側で作る必要がない） */
        val BUILTIN_NAMES = setOf(
            IS_LOCAL, GROUNDED, SEATED, AFK, VELOCITY_X, VELOCITY_Y, VELOCITY_Z, UPRIGHT,
            GESTURE_LEFT, GESTURE_RIGHT, GESTURE_LEFT_WEIGHT, GESTURE_RIGHT_WEIGHT,
            "Viseme", "Voice", "VRMode", "TrackingType", "MuteSelf", "InStation", "Earmuffs",
            "IsOnFriendsList", "AngularY", "VelocityMagnitude", "ScaleModified", "ScaleFactor", "ScaleFactorInverse", "EyeHeightAsMeters", "EyeHeightAsPercent",
        )

        /** ハンドジェスチャーの番号と、表情メニューに出す名前の翻訳キー */
        val GESTURE_KEYS = listOf(
            "", "gesture.keshin.fist", "gesture.keshin.open", "gesture.keshin.point",
            "gesture.keshin.victory", "gesture.keshin.rocknroll", "gesture.keshin.gun", "gesture.keshin.thumbsup",
        )
    }
}

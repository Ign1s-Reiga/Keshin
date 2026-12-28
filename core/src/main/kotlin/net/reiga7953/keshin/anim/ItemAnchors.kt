package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner

/**
 * 持ち物を付ける場所（モデル空間。+X がアバターの左、+Y が上、+Z が前）。
 *
 * バニラの ItemInHandLayer は、腕の先の前の面（腕を下ろしたとき前を向く面）の真ん中を原点にして、
 * 腕を下ろしたとき「x: 右、y: 前、z: 上」になる軸で持ち物を置く（左右の腕で同じ向き）。ここではそれと同じ意味の座標をアバターの手に作る。
 *
 * - 軸は、指の向き d（手首から中指の付け根へ）と、親指の向き f（小指の付け根から人差し指の付け根へ。d に直交させる）から、
 *   x = d × f、y = f、z = −d とする。腕を下ろして手のひらを体に向けると d が下、f が前になり、バニラの軸と一致する
 * - 原点は、中指の付け根から f の向きへ手の幅（人差し指と小指の付け根の間）の半分だけ出た所。バニラの腕の先の前の面に当たる
 * - 初期姿勢の骨の位置から、手の骨のローカルの原点と軸を一度だけ求め、毎フレーム手の骨の今の姿勢（[Skinner.globals]）で動かす
 * - 指の骨が無いときは、d を前腕の向き、f をモデルの前（初期姿勢の手のひらは下か内を向き、親指は前を向く）とし、
 *   中指の付け根の代わりに手首から前腕の長さの [HAND_LENGTH] 倍の所、手の幅の代わりに前腕の長さの [HAND_WIDTH] 倍を使う
 *
 * 背中（[back]）は、バニラの WingsLayer がエリトラを付ける所に当たる。バニラは体の上の端の背中の面の真ん中を原点にして、
 * バニラのモデルの軸（x: 左、y: 下、z: 後ろ）で翼を置く。ここでは、腕の付け根（Upper Arm）の高さの背中の面の真ん中を、
 * 胸の骨（Upper Chest、無ければ Chest、Spine）の回り方で回した軸と一緒に返す。バニラでは腕の付け根は体の上の端の 2 ピクセル下なので、
 * 描く側がその分を戻す。背中の面の奥行きは、今見えているメッシュのうち胴の骨に付いた頂点の、初期姿勢での位置から測る（[back] の説明）
 *
 * 柄のある持ち物は、柄が拳の穴を通るように、持ち物の座標の原点をずらす（[handleShift]。拳の穴の真ん中は [fist]）
 */
class ItemAnchors(private val avatar: Avatar, rig: HumanoidRig) {
    /**
     * 手の骨のノードと、そのローカルの原点と軸。拳の穴の真ん中（[fist]）に使う、前腕・中指の付け根・中の関節・先の関節のノード（無ければ -1）と、
     * 初期姿勢の前腕の長さ
     */
    private class Hand(
        val node: Int, val origin: Vec3, val x: Vec3, val y: Vec3, val z: Vec3,
        val elbow: Int, val middle: Int, val intermediate: Int, val distal: Int, val forearm: Float,
        val tpose: Rest?,
    )

    /**
     * T ポーズ（[HumanoidRig.tposeRotation]）での手の持ち物の座標。[frame] は軸 x・y・z をモデル空間のその向きへ向ける回転、
     * [offset] は手の骨の付け根から原点へのずれ（モデル空間）。手の骨を T ポーズからモデル空間で q だけ回すと、軸は q × [frame]、ずれは q で回したものになる
     */
    class Rest(val frame: Quat, val offset: Vec3)

    private val right: Hand? = hand(rig, rightHand = true)
    private val left: Hand? = hand(rig, rightHand = false)

    /** 背中に使う胸の骨のノードと、その初期姿勢のモデル空間の行列。骨が無ければ -1 */
    private val chestNode: Int
    private val chestRest: Mat4?

    /** 背中の原点の、左右と高さ（初期姿勢のモデル空間）と、奥行きを測る範囲（左右の幅の半分と、高さの下の端） */
    private val backX: Float
    private val backY: Float
    private val backHalfWidth: Float
    private val backBottom: Float

    /** 頂点が見つからないときの背中の奥行き（初期姿勢のモデル空間の z） */
    private val backFallbackZ: Float

    /** メッシュごとの、胴の骨に付いた頂点の初期姿勢での位置（xyz の並び）。スキンの無いメッシュは空 */
    private val torsoVertices: List<FloatArray>

    /** 背中の原点を最後に決めたときのメッシュの見え方と、その原点（胸の骨のローカル） */
    private var backVisible: BooleanArray? = null
    private var backLocal: Vec3? = null

    init {
        val chestBone = listOf(HumanBone.UPPER_CHEST, HumanBone.CHEST, HumanBone.SPINE).firstOrNull { avatar.humanoid[it] >= 0 && rig.restMatrix(it) != null }
        chestNode = chestBone?.let { avatar.humanoid[it] } ?: -1
        chestRest = chestBone?.let { rig.restMatrix(it) }
        val leftArm = rig.restPosition(HumanBone.LEFT_UPPER_ARM)
        val rightArm = rig.restPosition(HumanBone.RIGHT_UPPER_ARM)
        val hips = rig.restPosition(HumanBone.HIPS)
        val chestPos = chestRest?.translation() ?: Vec3.ZERO
        if (leftArm != null && rightArm != null) {
            backX = (leftArm.x + rightArm.x) / 2
            backY = (leftArm.y + rightArm.y) / 2
            backHalfWidth = kotlin.math.abs(leftArm.x - rightArm.x) / 2
        } else {
            backX = chestPos.x
            backY = chestPos.y
            backHalfWidth = 0.15f
        }
        backBottom = backY - (backY - (hips?.y ?: (backY - 0.4f))) * 0.5f
        backFallbackZ = chestPos.z - backHalfWidth * 0.5f
        torsoVertices = torsoVertices(rig)
    }

    /**
     * [skinner] の今の姿勢（update 済みの globals）での手の持ち物の座標。
     * [out] に原点の xyz と、軸 x・y・z の xyz を順に 12 個入れる。手の骨が無ければ false
     */
    fun hand(skinner: Skinner, rightHand: Boolean, out: FloatArray): Boolean {
        val h = (if (rightHand) right else left) ?: return false
        val g = skinner.globals[h.node]
        val r = g.rotation()
        put(out, 0, g.transformPoint(h.origin))
        put(out, 3, r.rotate(h.x))
        put(out, 6, r.rotate(h.y))
        put(out, 9, r.rotate(h.z))
        return true
    }

    private fun put(out: FloatArray, at: Int, v: Vec3) {
        out[at] = v.x; out[at + 1] = v.y; out[at + 2] = v.z
    }

    /** T ポーズでの手の持ち物の座標（[Rest]）。物を使う腕の形（[ItemUsePose]）で、持ち物の向きと位置から手の骨の回転と手首の位置を決めるのに使う。手の骨が無ければ null */
    fun tposeHand(rightHand: Boolean): Rest? = ((if (rightHand) right else left) ?: return null).tpose

    /**
     * [skinner] の今の姿勢（update 済みの globals）での、拳の穴の真ん中（モデル空間。[fistCenter]）。指が曲がっていれば拳の中、伸びていれば指の上になる。
     * 中指の付け根が無ければ、手首から前腕の向きに前腕の長さの [HAND_LENGTH] 倍の所。手の骨が無ければ null
     */
    fun fist(skinner: Skinner, rightHand: Boolean): Vec3? {
        val h = (if (rightHand) right else left) ?: return null
        fun at(node: Int) = if (node >= 0) skinner.globals[node].translation() else null
        val hand = skinner.globals[h.node].translation()
        val elbow = at(h.elbow)
        val forearm = if (elbow != null && (hand - elbow).length() > EPS) (hand - elbow).normalized() else skinner.globals[h.node].rotation().rotate(-h.z)
        return fistCenter(hand, at(h.middle), at(h.intermediate), at(h.distal), forearm, h.forearm)
    }

    /**
     * 柄のある持ち物の柄を拳の穴に通すための、持ち物の座標の原点のずらし（モデル空間）。[sprite] は持ち物の絵の空間（item/generated の形。絵が x・y とも 0〜1 の正方形で、
     * 厚みの真ん中が z = 0.5。柄の端が左下で頭が右上）から、ずらす前のモデル空間への変換。絵の ([grip], [grip]) の厚みの真ん中を拳の穴の真ん中（[fist]）に重ねる。
     * 持ち物の向きは変えない。手の骨が無ければ null
     */
    fun handleShift(skinner: Skinner, rightHand: Boolean, sprite: Mat4, grip: Float): Vec3? {
        val center = fist(skinner, rightHand) ?: return null
        return center - sprite.transformPoint(Vec3(grip, grip, 0.5f))
    }

    /**
     * 柄の長い持ち物を決めた向きへ突き出す持ち直し（激流で回るときのトライデント）。持ち物の [grip] の点を拳の穴の真ん中（[fist]）へ移し、
     * [grip] から [tip] への向きを [along]（モデル空間。激流では体の芯の向き [bodyAxis]）へ倒す。倒し方は、その 2 つの向きを重ねるいちばん小さい回転。
     * [grip]・[tip] と返す変換は、手の座標（[hand]）を [scale] 倍した空間のもの（描く側は、その空間で持ち物の置き方より先にこれを掛ける）。手の骨が無ければ null
     */
    fun thrust(skinner: Skinner, rightHand: Boolean, scale: Float, grip: Vec3, tip: Vec3, along: Vec3): Mat4? {
        val h = (if (rightHand) right else left) ?: return null
        val center = fist(skinner, rightHand) ?: return null
        val g = skinner.globals[h.node]
        val r = g.rotation()
        val x = r.rotate(h.x)
        val y = r.rotate(h.y)
        val z = r.rotate(h.z)
        val d = center - g.transformPoint(h.origin)
        val target = Vec3(d.dot(x), d.dot(y), d.dot(z)) * (1f / scale)
        val turn = Quat.fromTo((tip - grip).normalized(), Vec3(along.dot(x), along.dot(y), along.dot(z)))
        return Mat4.fromTRS(target - turn.rotate(grip), turn, Vec3(1f, 1f, 1f))
    }

    /** [skinner] の今の姿勢での体の芯の向き（腰の骨から頭の骨へ。頭が無ければ首・胸。モデル空間、長さ 1）。骨が無ければ null */
    fun bodyAxis(skinner: Skinner): Vec3? {
        val hips = avatar.humanoid[HumanBone.HIPS].takeIf { it >= 0 } ?: return null
        val top = listOf(HumanBone.HEAD, HumanBone.NECK, HumanBone.UPPER_CHEST, HumanBone.CHEST).firstNotNullOfOrNull { b -> avatar.humanoid[b].takeIf { it >= 0 } } ?: return null
        val d = skinner.globals[top].translation() - skinner.globals[hips].translation()
        return if (d.length() < EPS) null else d.normalized()
    }

    /**
     * [skinner] の今の姿勢（update 済みの globals）での、エリトラを付ける背中の座標。[out] に原点の xyz と、
     * バニラのモデルの軸（x: 左、y: 下、z: 後ろ）を胸の骨の回り方で回したものを順に 12 個入れる。胸の骨が無ければ false。
     *
     * 原点の奥行きは、[visible]（メッシュの番号ごとの見え方）で見えているメッシュのうち、いちばん強く付いた骨が胴（Spine・Chest・Upper Chest・肩）の頂点で、
     * 腕の付け根の間の幅にあり、腕の付け根の高さから胴の上半分の高さまでにあるものの、初期姿勢でいちばん後ろの位置。
     * 見え方が変わったときだけ測り直す
     */
    fun back(skinner: Skinner, visible: BooleanArray, out: FloatArray): Boolean {
        val rest = chestRest ?: return false
        if (chestNode < 0) return false
        val local = backVisible?.takeIf { it.contentEquals(visible) }?.let { backLocal } ?: run {
            var z = Float.POSITIVE_INFINITY
            for ((m, verts) in torsoVertices.withIndex()) {
                if (!visible.getOrElse(m) { true }) continue
                var o = 0
                while (o < verts.size) {
                    val x = verts[o]; val y = verts[o + 1]
                    if (kotlin.math.abs(x - backX) <= backHalfWidth && y <= backY && y >= backBottom && verts[o + 2] < z) z = verts[o + 2]
                    o += 3
                }
            }
            if (z == Float.POSITIVE_INFINITY) z = backFallbackZ
            rest.inverse().transformPoint(Vec3(backX, backY, z)).also {
                backVisible = visible.copyOf()
                backLocal = it
            }
        }
        val g = skinner.globals[chestNode]
        val turn: Quat = (g.rotation() * rest.rotation().conjugate()).normalized()
        put(out, 0, g.transformPoint(local))
        put(out, 3, turn.rotate(Vec3(1f, 0f, 0f)))
        put(out, 6, turn.rotate(Vec3(0f, -1f, 0f)))
        put(out, 9, turn.rotate(Vec3(0f, 0f, -1f)))
        return true
    }

    /** メッシュごとに、いちばん強く付いた骨が胴の骨の頂点を、初期姿勢へ変形した位置 */
    private fun torsoVertices(rig: HumanoidRig): List<FloatArray> {
        val torso = HashSet<Int>()
        for (b in listOf(HumanBone.SPINE, HumanBone.CHEST, HumanBone.UPPER_CHEST, HumanBone.LEFT_SHOULDER, HumanBone.RIGHT_SHOULDER)) {
            avatar.humanoid[b].takeIf { it >= 0 }?.let { torso += it }
        }
        if (torso.isEmpty()) return avatar.meshes.map { FloatArray(0) }
        // 初期姿勢のノードのモデル空間の行列
        val nodes = avatar.nodes
        val globals = arrayOfNulls<Mat4>(nodes.size)
        for (i in avatar.nodeOrder) {
            val p = nodes[i].parent
            globals[i] = if (p < 0) nodes[i].rest.toMatrix() else globals[p]!! * nodes[i].rest.toMatrix()
        }
        return avatar.meshes.map { mesh ->
            val skin = avatar.skins.getOrNull(mesh.skin) ?: return@map FloatArray(0)
            val joints = Array(skin.joints.size) { j -> globals[skin.joints[j]]!! * skin.inverseBind[j] }
            val out = ArrayList<Float>()
            val blended = FloatArray(16)
            for (prim in mesh.primitives) {
                val js = prim.joints ?: continue
                val ws = prim.weights ?: continue
                for (v in 0 until prim.vertexCount) {
                    var best = -1
                    var bestW = 0f
                    for (k in 0 until 4) if (ws[v * 4 + k] > bestW) { bestW = ws[v * 4 + k]; best = js[v * 4 + k] }
                    if (best < 0 || skin.joints[best] !in torso) continue
                    java.util.Arrays.fill(blended, 0f)
                    for (k in 0 until 4) {
                        val w = ws[v * 4 + k]
                        if (w == 0f) continue
                        val jm = joints[js[v * 4 + k]].m
                        for (e in 0 until 16) blended[e] += jm[e] * w
                    }
                    val p = prim.positions
                    val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
                    out += blended[0] * x + blended[4] * y + blended[8] * z + blended[12]
                    out += blended[1] * x + blended[5] * y + blended[9] * z + blended[13]
                    out += blended[2] * x + blended[6] * y + blended[10] * z + blended[14]
                }
            }
            out.toFloatArray()
        }
    }

    private fun hand(rig: HumanoidRig, rightHand: Boolean): Hand? {
        val handBone = if (rightHand) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND
        val node = avatar.humanoid[handBone].takeIf { it >= 0 } ?: return null
        val rest = rig.restMatrix(handBone) ?: return null
        val wrist = rig.restPosition(handBone) ?: return null
        fun pos(b: HumanBone) = rig.restPosition(b)
        val elbow = pos(if (rightHand) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM)
        val forearm = if (elbow == null) 0f else (wrist - elbow).length()
        val index = pos(if (rightHand) HumanBone.RIGHT_INDEX_PROXIMAL else HumanBone.LEFT_INDEX_PROXIMAL)
        val middle = pos(if (rightHand) HumanBone.RIGHT_MIDDLE_PROXIMAL else HumanBone.LEFT_MIDDLE_PROXIMAL)
        val ring = pos(if (rightHand) HumanBone.RIGHT_RING_PROXIMAL else HumanBone.LEFT_RING_PROXIMAL)
        val little = pos(if (rightHand) HumanBone.RIGHT_LITTLE_PROXIMAL else HumanBone.LEFT_LITTLE_PROXIMAL)

        // 指の付け根（中指が無ければ薬指・人差し指）。指が無ければ前腕を伸ばした所
        val knuckle = middle ?: ring ?: index
        val base: Vec3
        val d: Vec3
        if (knuckle != null && (knuckle - wrist).length() > EPS) {
            base = knuckle
            d = (knuckle - wrist).normalized()
        } else {
            if (elbow == null || forearm < EPS) return null
            d = (wrist - elbow).normalized()
            base = wrist + d * (forearm * HAND_LENGTH)
        }
        val width = if (index != null && little != null) (index - little).length() else forearm * HAND_WIDTH
        val across = if (index != null && little != null) index - little else FORWARD
        val f = orthogonal(across, d) ?: orthogonal(FORWARD, d) ?: orthogonal(UP, d) ?: return null
        val origin = base + f * (width * 0.5f)

        val inverse = rest.inverse()
        val restRot = rest.rotation().conjugate()
        // 初期姿勢から T ポーズへ、手の骨がモデル空間でどれだけ回ったか
        val tpose = rig.tposeRotation(handBone)?.let { t ->
            val turn = (t * rest.rotation().conjugate()).normalized()
            Rest(basis(turn.rotate(d.cross(f)), turn.rotate(f), turn.rotate(-d)), turn.rotate(origin - wrist))
        }
        fun nodeOf(b: HumanBone) = avatar.humanoid[b]
        return Hand(
            node, inverse.transformPoint(origin), restRot.rotate(d.cross(f)), restRot.rotate(f), restRot.rotate(-d),
            nodeOf(if (rightHand) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM),
            nodeOf(if (rightHand) HumanBone.RIGHT_MIDDLE_PROXIMAL else HumanBone.LEFT_MIDDLE_PROXIMAL),
            nodeOf(if (rightHand) HumanBone.RIGHT_MIDDLE_INTERMEDIATE else HumanBone.LEFT_MIDDLE_INTERMEDIATE),
            nodeOf(if (rightHand) HumanBone.RIGHT_MIDDLE_DISTAL else HumanBone.LEFT_MIDDLE_DISTAL),
            forearm, tpose,
        )
    }

    /** [v] から [d] の向きの成分を除いて長さ 1 にしたもの。ほぼ平行なら null */
    private fun orthogonal(v: Vec3, d: Vec3): Vec3? {
        val p = v - d * v.dot(d)
        return if (p.length() < EPS) null else p.normalized()
    }

    companion object {
        /** 指の骨が無いときの、手首から指の付け根までの長さ（前腕の長さに対する割合） */
        const val HAND_LENGTH = 0.4f

        /** 指の骨が無いときの、手の幅（前腕の長さに対する割合） */
        const val HAND_WIDTH = 0.22f

        /**
         * 拳の穴の真ん中。中指の付け根 [middle]・中の関節 [intermediate]・先の関節 [distal] と、手首 [hand] と中指の付け根の真ん中（手のひら）の平均（中・先の関節が無ければ手前の関節で代える）。
         * 中指の付け根が無ければ、手首から前腕の向き [forearm]（長さ 1）に前腕の長さ [forearmLength] の [HAND_LENGTH] 倍の所。一人称の腕（[FirstPersonArm]）と三人称の持ち物で使う
         */
        fun fistCenter(hand: Vec3, middle: Vec3?, intermediate: Vec3?, distal: Vec3?, forearm: Vec3, forearmLength: Float): Vec3 {
            if (middle == null) return hand + forearm * (forearmLength * HAND_LENGTH)
            val mi = intermediate ?: middle
            val md = distal ?: mi
            return (middle + mi + md + (hand + middle) * 0.5f) * 0.25f
        }

        private const val EPS = 1e-5f
        private val FORWARD = Vec3(0f, 0f, 1f)
        private val UP = Vec3(0f, 1f, 0f)

        /** 軸 X・Y・Z をそれぞれ [x]・[y]・[z]（正規直交で右手系）へ向ける回転 */
        fun basis(x: Vec3, y: Vec3, z: Vec3): Quat = Mat4(floatArrayOf(x.x, x.y, x.z, 0f, y.x, y.y, y.z, 0f, z.x, z.y, z.z, 0f, 0f, 0f, 0f, 1f)).rotation()
    }
}

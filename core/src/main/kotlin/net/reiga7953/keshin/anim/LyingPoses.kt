package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMotion
import net.reiga7953.keshin.model.PoseItem
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.floor

/**
 * 寝姿勢（gimmick.json の poses と motions.json の `pose.1`〜`255`、設計書「ギミックの作り方」）。
 *
 * - しゃがんでいる間、poses のパラメーターの値に寝姿勢があれば、体全体（Humanoid の骨の回転と hips の骨の位置）をそれにする（VRChat の伏せの代わり）
 * - 寝姿勢に入る・出る・替わるときは、そのときの姿勢から [FADE] 秒で寄せる（SELESTIA のごろ寝の遷移と同じ長さ）
 * - 再生位置をパラメーターで決める寝姿勢は、その値（0〜1）でフレームの間を補間する
 * - 寝姿勢はこのアバターに当てて取り出したローカルの姿勢なので、そのまま置く。Humanoid でないノードは変えない
 * - カメラのために、寝姿勢の目の高さ（モデル空間。目の骨が両方あればその真ん中、なければ頭の骨）を出す（[cameraEye]）
 * - 寄せる時間は [clock]（ナノ秒）で測る。一人称のときは三人称の姿勢を計算しないので、フレームの経過時間ではなく時刻で決める
 */
class LyingPoses(private val avatar: Avatar, private val clock: () -> Long = System::nanoTime) {
    private inner class Pose(val item: PoseItem, val motion: AvatarMotion) {
        val frames = motion.frames

        /** 再生位置 [t]（0〜1）での、骨 [bone]（[HumanBone] の番号）のローカルの回転。書かれていなければ null */
        fun rotation(bone: Int, t: Float): Quat? {
            val v = motion.rotations[bone] ?: return null
            if (v.size == 4) return Quat(v[0], v[1], v[2], v[3]).normalized()
            val (i, j, s) = frame(t)
            val a = Quat(v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]).normalized()
            if (s <= 0f || i == j) return a
            return Quat.slerp(a, Quat(v[j * 4], v[j * 4 + 1], v[j * 4 + 2], v[j * 4 + 3]).normalized(), s)
        }

        /** 再生位置 [t] での hips の骨のローカルの位置。書かれていなければ null */
        fun hips(t: Float): Vec3? {
            val v = motion.hips ?: return null
            if (v.size == 3) return Vec3(v[0], v[1], v[2])
            val (i, j, s) = frame(t)
            return Vec3(v[i * 3] + (v[j * 3] - v[i * 3]) * s, v[i * 3 + 1] + (v[j * 3 + 1] - v[i * 3 + 1]) * s, v[i * 3 + 2] + (v[j * 3 + 2] - v[i * 3 + 2]) * s)
        }

        private fun frame(t: Float): Triple<Int, Int, Float> {
            val f = t.coerceIn(0f, 1f) * (frames - 1)
            val i = minOf(floor(f).toInt(), frames - 1)
            return Triple(i, minOf(i + 1, frames - 1), f - i)
        }

        /** フレームごとの目の高さ（モデル空間）。初めてカメラに使うときに計算する */
        val eyes: FloatArray by lazy { FloatArray(frames) { f -> eyeHeightAt(this, if (frames == 1) 0f else f / (frames - 1f)) } }

        fun eye(t: Float): Float {
            if (frames == 1) return eyes[0]
            val (i, j, s) = frame(t)
            return eyes[i] + (eyes[j] - eyes[i]) * s
        }
    }

    private val poses = avatar.gimmick.poses
    private val byValue: Map<Int, Pose> = poses?.items.orEmpty().mapNotNull { item -> avatar.motions[item.motion]?.let { item.value to Pose(item, it) } }.toMap()

    /** 寝姿勢が書く Humanoid の骨（[HumanBone] の番号）と、そのノード */
    private val bones: IntArray = HumanBone.entries.filter { b -> avatar.humanoid[b] >= 0 && byValue.values.any { it.motion.rotations[b.ordinal] != null } }.map { it.ordinal }.toIntArray()
    private val nodes = IntArray(bones.size) { avatar.humanoid[HumanBone.entries[bones[it]]] }
    private val hipsNode = avatar.humanoid[HumanBone.HIPS]

    private var current: Pose? = null
    private var time = 0f
    private var changedAt = Long.MIN_VALUE

    /** 寄せ始めの姿勢（最後に [apply] で置いたもの）と、最後に置いた姿勢 */
    private val fromRot = arrayOfNulls<Quat>(bones.size)
    private var fromHips: Vec3? = null
    private val appliedRot = arrayOfNulls<Quat>(bones.size)
    private var appliedHips: Vec3? = null

    /** カメラの目の高さの寄せ始め（null は立っているときの高さ）と、最後に出した高さ */
    private var fromEye: Float? = null
    private var lastEye: Float? = null

    /** 寝姿勢を 1 つも持たない */
    val isEmpty: Boolean get() = byValue.isEmpty()

    /** 今の寝姿勢の値。寝ていなければ 0 */
    val value: Int get() = current?.item?.value ?: 0

    /** しゃがんでいるか [crouching] とギミックのパラメーター [params] から、当てる寝姿勢を決める。変わったら、今の姿勢から [FADE] 秒で寄せる */
    fun select(crouching: Boolean, params: FloatArray) {
        val p = poses ?: return
        if (isEmpty) return
        val next = if (crouching) byValue[params.getOrElse(p.parameter) { 0f }.toInt()] else null
        val tp = next?.item?.timeParam ?: -1
        time = if (tp >= 0) params.getOrElse(tp) { 0f }.coerceIn(0f, 1f) else 0f
        if (next === current) return
        appliedRot.copyInto(fromRot)
        fromHips = appliedHips
        fromEye = lastEye
        current = next
        changedAt = clock()
    }

    private fun weight(now: Long): Float {
        if (changedAt == Long.MIN_VALUE) return 1f
        return ((now - changedAt).toFloat() / FADE_NANOS).coerceIn(0f, 1f)
    }

    /** 三人称の姿勢: 体のモーションで置いた [skinner] の Humanoid の骨を、寝姿勢へ寄せる */
    fun apply(skinner: Skinner) {
        if (isEmpty) return
        val w = weight(clock())
        val pose = current
        for (k in bones.indices) {
            val node = nodes[k]
            val cur = skinner.pose[node]
            val target = pose?.rotation(bones[k], time) ?: cur.r
            val from = fromRot[k]
            val r = if (from == null || w >= 1f) target else Quat.slerp(from, target, w)
            if (r !== cur.r) skinner.pose[node] = Transform(cur.t, r, cur.s)
            appliedRot[k] = r
        }
        if (hipsNode >= 0) {
            val cur = skinner.pose[hipsNode]
            val target = pose?.hips(time) ?: cur.t
            val from = fromHips
            val t = if (from == null || w >= 1f) target else from + (target - from) * w
            if (t !== cur.t) skinner.pose[hipsNode] = Transform(t, skinner.pose[hipsNode].r, cur.s)
            appliedHips = t
        }
    }

    /**
     * カメラに使う目の高さ（モデル空間の m）。[standing] は立っているとき（寝ていないとき）の目の高さで、寝姿勢との間を同じ時間で寄せる。
     * 寝ていなくて寄せ終わっていれば [standing] のまま
     */
    fun cameraEye(standing: Float): Float {
        val w = weight(clock())
        val target = current?.eye(time) ?: standing
        val from = fromEye ?: standing
        val eye = if (w >= 1f) target else from + (target - from) * w
        lastEye = eye
        return eye
    }

    /** 寝姿勢 [pose] を再生位置 [t] で置いたときの目の高さ。根から目（なければ頭）の骨までのノードだけを計算する */
    private fun eyeHeightAt(pose: Pose, t: Float): Float {
        val left = avatar.humanoid[HumanBone.LEFT_EYE]
        val right = avatar.humanoid[HumanBone.RIGHT_EYE]
        val targets = if (left >= 0 && right >= 0) intArrayOf(left, right) else intArrayOf(avatar.humanoid[HumanBone.HEAD]).filter { it >= 0 }.toIntArray()
        if (targets.isEmpty()) return 0f
        val boneOf = IntArray(avatar.nodes.size) { -1 }
        for (b in HumanBone.entries) avatar.humanoid[b].let { if (it >= 0) boneOf[it] = b.ordinal }
        var sum = 0f
        for (n in targets) {
            val chain = ArrayList<Int>()
            var x = n
            while (x >= 0) {
                chain += x
                x = avatar.nodes[x].parent
            }
            var m = Mat4.identity()
            for (i in chain.indices.reversed()) {
                val node = chain[i]
                val rest = avatar.nodes[node].rest
                val bone = boneOf[node]
                val r = if (bone >= 0) pose.rotation(bone, t) ?: rest.r else rest.r
                val p = if (node == hipsNode) pose.hips(t) ?: rest.t else rest.t
                m = m * Transform(p, r, rest.s).toMatrix()
            }
            sum += m.translation().y
        }
        return sum / targets.size
    }

    companion object {
        /** 寝姿勢に入る・出る・替わる時間（秒） */
        const val FADE = 0.25f
        private const val FADE_NANOS = FADE * 1e9f
    }
}

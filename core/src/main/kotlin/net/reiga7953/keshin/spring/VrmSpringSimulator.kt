package net.reiga7953.keshin.spring

import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.VrmColliderShape
import net.reiga7953.keshin.model.VrmSpring
import net.reiga7953.keshin.skin.Skinner
import java.util.BitSet
import kotlin.math.max

/**
 * VRM のスプリングボーン（springs.json の vrmSprings）を動かす。VRM 1.0 の仕様（VRMC_springBone）の計算と UniVRM の作り方をそのまま写したもの
 * （設計書「VRM の揺れもの（スプリングボーン）の計算」）。
 *
 * - 骨（関節から次の関節まで。最後の関節に tail があれば、そこまでの仮の骨）ごとに、骨の先の点を 1 つ持つ。
 *   刻みごとに、慣性（今の点と前の点の差 × (1 − dragForce)）、元の向きへ戻す力（stiffness）、重力（gravityDir × gravityPower）を足して骨の長さに戻し、
 *   コライダー（球・カプセル。関節の hitRadius の厚みを足す）に入っていれば外へ押し出して、もう一度長さに戻す
 * - 元の向きは、親の今の回転 × 関節の初期姿勢の局所の回転で骨の向きを回したもの。骨は、元の向きから点へ向くように回す（局所の位置と拡大率は今の姿勢のまま）
 * - 鎖の中は根元から順に、鎖どうしは階層の順（親の鎖が先）に計算する。前の骨を回した結果が、次の骨の根元と元の向きになる
 * - VRM は毎フレームの経過時間で 1 回ずつ進めるが、Keshin は [SpringSimulator] と同じく 60 Hz の固定の刻みで進める
 * - 計算はモデル空間で行う。center の無い鎖の点は世界に止まっているものとして、アバターが世界の中で動いた分を逆に動かす（これが慣性になる）。
 *   center のある鎖の点はそのノードの空間で持つので、center と一緒に動いた分は慣性にならない
 * - 重力の向きは世界の向き。stiffness と重力は世界の長さなので、アバターの拡大率で割ってモデル空間にする。骨の長さと半径はノードの拡大率に合わせる
 * - VRM の決まりと違うのは 1 つだけ: アバターが世界の中で進む動きは、[headwind] の割合だけ世界に止めた点として慣性にし、残りは点ごとアバターと一緒に動かして、
 *   進む速さの変わり目（歩き出す・止まる・跳ぶ）だけを慣性として点の速さに足す（[SpringSimulator] と同じ）。同じ速さで歩くあいだは前から風を受けたようになびかない
 */
class VrmSpringSimulator(private val avatar: Avatar, private val skinner: Skinner) {
    private val chains: List<Chain>
    private val movedNodes = BitSet()
    private var placement: Placement? = null
    private var accumulator = 0f

    /** アバターが世界の中で進む動きのうち、点を世界に止めて慣性にする割合。1 なら VRM の決まりどおり */
    var headwind: Float = SpringSimulator.HEADWIND

    /** 前のフレームの、1 刻みにアバターが進む距離（モデル空間）。置き直したあとは null */
    private var lastStep: Vec3? = null

    /** 進む速さの変わり目のうち、まだ刻みで点の速さに足していない分（モデル空間） */
    private var kick = Vec3.ZERO

    /** この刻みに動かした骨のモデル空間の姿勢。次の骨の根元と、下の鎖・コライダーの位置に使う */
    private val moved = HashMap<Int, Mat4>()

    init {
        val springs = avatar.springs.vrmSprings
        if (springs.isEmpty()) {
            chains = emptyList()
        } else {
            val rest = arrayOfNulls<Mat4>(avatar.nodes.size)
            for (n in avatar.nodeOrder) {
                val p = avatar.nodes[n].parent
                val local = avatar.nodes[n].rest.toMatrix()
                rest[n] = if (p < 0) local else rest[p]!! * local
            }
            val order = IntArray(avatar.nodes.size)
            avatar.nodeOrder.forEachIndexed { i, n -> order[n] = i }
            // 並べ替えは安定なので、同じ順のものは springs.json の順のまま
            chains = springs.map { Chain(it, rest) }.filter { it.size > 0 }.sortedBy { order[it.firstNode] }
            for (c in chains) for (n in c.node) movedNodes.set(n)
        }
    }

    val isEmpty: Boolean get() = chains.isEmpty()

    /** 動く鎖の数（回る骨が 1 本でもある鎖） */
    val count: Int get() = chains.size

    /** 骨の姿勢を書くノードか */
    fun moves(node: Int): Boolean = movedNodes.get(node)

    /** 次の [update] で、すべての点を今の姿勢の元の向きに置き直す */
    fun reset() {
        placement = null
        accumulator = 0f
    }

    /**
     * 1 フレーム進める。[Skinner.pose] はアニメーションを当てたあと、[Skinner.globals] はその姿勢で計算したあとに呼ぶ。
     * 骨の pose を書き換えるので、呼んだあとで globals を計算し直すこと。
     * 前のフレームから [SpringSimulator.TELEPORT] より遠くへ動いたとき（瞬間移動）と、拡大率が半分未満・2 倍より大きく変わったときは、点を置き直す
     */
    fun update(where: Placement, dt: Float) {
        if (chains.isEmpty()) return
        val last = placement
        placement = where
        var free: Mat4? = null
        var travel = Vec3.ZERO
        if (last != null) {
            val dx = (last.x - where.x).toFloat()
            val dy = (last.y - where.y).toFloat()
            val dz = (last.z - where.z).toFloat()
            val ratio = where.scale / last.scale
            if (dx * dx + dy * dy + dz * dz <= TELEPORT * TELEPORT && ratio in 0.5f..2f) {
                // 前のフレームのモデル空間の点を、世界に止めたまま今のモデル空間へ
                val back = Mat4.fromTRS(Vec3.ZERO, where.rotation.conjugate(), uniform(1f / where.scale))
                free = back * Mat4.fromTRS(Vec3(dx, dy, dz) * headwind, last.rotation, uniform(last.scale))
                // このフレームにアバターが進んだ距離（今のモデル空間）
                travel = where.rotation.conjugate().rotate(Vec3(-dx, -dy, -dz)) * (1f / where.scale)
            }
        }
        if (free == null) {
            accumulator = 0f
            lastStep = null
            kick = Vec3.ZERO
            pass(simulate = false, init = true, write = true)
            return
        }
        // 世界に止めなかった分の進む動きは、1 刻みに進む距離が前のフレームから変わった分だけを慣性にする
        if (dt > 0f) {
            val step = travel * (STEP / dt)
            lastStep?.let { kick += (it - step) * (1f - headwind) }
            lastStep = step
        }
        for (c in chains) c.carry(free)
        accumulator += max(dt, 0f)
        var steps = (accumulator / STEP).toInt()
        accumulator -= steps * STEP
        if (steps > MAX_STEPS) {
            steps = MAX_STEPS
            accumulator = 0f
        }
        // 重力の向き（世界）をモデル空間へ。力は世界の長さなので拡大率で割る
        val toModel = where.rotation.conjugate()
        val force = STEP / max(where.scale, 1e-6f)
        for (c in chains) c.prepare(toModel, force, kick)
        if (steps == 0) {
            // 刻みが来ないフレームも、骨はアニメーションの姿勢に戻っているので、今の点へ向け直す
            pass(simulate = false, init = false, write = true)
            return
        }
        for (s in 0 until steps) pass(simulate = true, init = false, write = s == steps - 1)
        kick = Vec3.ZERO
    }

    /**
     * すべての鎖を 1 回計算する。[simulate] が偽なら点を動かさずに骨を向けるだけ、[init] なら点を元の向きに置き直す。
     * [write] なら骨の姿勢を [Skinner.pose] に書く（刻みの途中は、次の刻みの根元に使う姿勢だけを持つ）
     */
    private fun pass(simulate: Boolean, init: Boolean, write: Boolean) {
        moved.clear()
        for (c in chains) c.pass(simulate, init, write)
    }

    /** 揺れものを反映したモデル空間の姿勢（この刻みでまだ計算していない骨と、その下のノードはアニメーションのまま） */
    private fun worldOf(node: Int): Mat4 {
        moved[node]?.let { return it }
        val p = avatar.nodes[node].parent
        if (p < 0 || !hasMovedAncestor(p)) return skinner.globals[node]
        return worldOf(p) * skinner.pose[node].toMatrix()
    }

    private fun hasMovedAncestor(node: Int): Boolean {
        var n = node
        while (n >= 0) {
            if (moved.containsKey(n)) return true
            n = avatar.nodes[n].parent
        }
        return false
    }

    /** VRM の鎖 1 つ。骨 k は関節 [node]\[k] から、次の関節（最後なら tail の仮の先）まで */
    private inner class Chain(spring: VrmSpring, rest: Array<Mat4?>) {
        val firstNode = spring.joints[0].node
        private val center = spring.center
        private val colliders = spring.colliders
        val node: IntArray
        val size: Int

        /** 骨の先の、根元の関節の局所の位置（初期姿勢で測ったもの）と、その向き */
        private val child: Array<Vec3>
        private val axis: Array<Vec3>

        /** 関節の初期姿勢の局所の回転 */
        private val initRot: Array<Quat>
        private val hitRadius: FloatArray
        private val stiffness: FloatArray
        private val gravityPower: FloatArray
        private val drag: FloatArray
        private val gravityDir: Array<Vec3>

        /** 重力の向き（モデル空間）と、刻みあたりの力の倍率（[prepare] で決める） */
        private val gravity: Array<Vec3>
        private var force = 0f

        /** 次の刻みで点の速さに足す、進む速さの変わり目。center のある鎖は進む動きを受けないので 0 */
        private var kick = Vec3.ZERO

        /** 骨の先の今の点と前の点。center があればそのノードの空間、無ければモデル空間 */
        private val tail: Array<Vec3>
        private val prev: Array<Vec3>

        private val colA = Array(colliders.size) { Vec3.ZERO }
        private val colB = Array(colliders.size) { Vec3.ZERO }
        private val colR = FloatArray(colliders.size)

        init {
            val joints = spring.joints
            val bones = ArrayList<Int>()
            val children = ArrayList<Vec3>()
            for (k in joints.indices) {
                val n = joints[k].node
                val next = joints.getOrNull(k + 1)?.node
                val local = if (next != null) rest[n]!!.inverse().transformPoint(rest[next]!!.translation()) else joints[k].tail
                // 長さの無い骨は向きが決まらないので回さない
                if (local == null || local.length() < MIN_LENGTH) continue
                bones += k
                children += local
            }
            size = bones.size
            node = IntArray(size) { joints[bones[it]].node }
            child = children.toTypedArray()
            axis = Array(size) { child[it].normalized() }
            initRot = Array(size) { avatar.nodes[node[it]].rest.r }
            hitRadius = FloatArray(size) { joints[bones[it]].hitRadius }
            stiffness = FloatArray(size) { joints[bones[it]].stiffness }
            gravityPower = FloatArray(size) { joints[bones[it]].gravityPower }
            drag = FloatArray(size) { joints[bones[it]].dragForce }
            gravityDir = Array(size) { joints[bones[it]].gravityDir }
            gravity = Array(size) { Vec3.ZERO }
            tail = Array(size) { Vec3.ZERO }
            prev = Array(size) { Vec3.ZERO }
        }

        /** center の無い鎖の点を、世界に止めたまま今のモデル空間へ移す */
        fun carry(free: Mat4) {
            if (center >= 0) return
            for (k in 0 until size) {
                tail[k] = free.transformPoint(tail[k])
                prev[k] = free.transformPoint(prev[k])
            }
        }

        fun prepare(toModel: Quat, force: Float, kick: Vec3) {
            for (k in 0 until size) gravity[k] = toModel.rotate(gravityDir[k]).normalized()
            this.force = force
            this.kick = if (center >= 0) Vec3.ZERO else kick
        }

        fun pass(simulate: Boolean, init: Boolean, write: Boolean) {
            val space = if (center >= 0) worldOf(center) else null
            val inverse = space?.inverse()
            if (simulate) shapes()
            for (k in 0 until size) {
                val n = node[k]
                val p = avatar.nodes[n].parent
                val parentWorld = if (p < 0) Mat4.identity() else worldOf(p)
                val parentRot = parentWorld.rotation()
                val pose = skinner.pose[n]
                val restRot = (parentRot * initRot[k]).normalized()
                val headWorld = parentWorld * Mat4.fromTRS(pose.t, initRot[k], pose.s)
                val head = headWorld.translation()
                val length = (headWorld.transformPoint(child[k]) - head).length()
                val dir = restRot.rotate(axis[k])
                val next: Vec3
                if (init) {
                    next = head + dir * length
                    tail[k] = inverse?.transformPoint(next) ?: next
                    prev[k] = tail[k]
                } else {
                    val cur = space?.transformPoint(tail[k]) ?: tail[k]
                    if (simulate) {
                        val before = space?.transformPoint(prev[k]) ?: prev[k]
                        val moving = cur + (cur - before + kick) * (1f - drag[k]) + dir * (stiffness[k] * force) + gravity[k] * (gravityPower[k] * force)
                        val s = headWorld.scale()
                        val hit = hitRadius[k] * (s.x + s.y + s.z) / 3f
                        next = collide(head + along(moving - head, dir) * length, head, length, hit, dir)
                        prev[k] = tail[k]
                        tail[k] = inverse?.transformPoint(next) ?: next
                    } else {
                        next = cur
                    }
                }
                val toward = next - head
                val rot = if (toward.length() > EPS) (Quat.fromTo(dir, toward) * restRot).normalized() else restRot
                moved[n] = Mat4.fromTRS(head, rot, headWorld.scale())
                if (write) skinner.pose[n] = Transform(pose.t, (parentRot.conjugate() * rot).normalized(), pose.s)
            }
            // 速さの変わり目は最初の刻みで 1 回だけ足す
            if (simulate) kick = Vec3.ZERO
        }

        /** コライダーのモデル空間の形。球は colA = colB */
        private fun shapes() {
            for ((i, index) in colliders.withIndex()) {
                val c = avatar.springs.vrmColliders[index]
                val m = worldOf(c.node)
                val s = m.scale()
                colA[i] = m.transformPoint(c.offset)
                colB[i] = if (c.shape == VrmColliderShape.CAPSULE) m.transformPoint(c.tail) else colA[i]
                colR[i] = c.radius * (s.x + s.y + s.z) / 3f
            }
        }

        /** 当たったコライダーごとに、表面（半径 + [hit]）まで押し出して骨の長さに戻す（VRM の決まりどおり、コライダーの順に 1 回ずつ） */
        private fun collide(start: Vec3, head: Vec3, length: Float, hit: Float, dir: Vec3): Vec3 {
            var next = start
            for (i in colliders.indices) {
                val nearest = closest(colA[i], colB[i], next)
                val d = next - nearest
                val dist = d.length()
                val r = colR[i] + hit
                if (dist >= r || dist < EPS) continue
                next += d * ((r - dist) / dist)
                next = head + along(next - head, dir) * length
            }
            return next
        }
    }

    companion object {
        /** 計算の刻み（秒）。[SpringSimulator] と同じ */
        const val STEP = SpringSimulator.STEP

        /** 1 フレームに進める刻みの最大の数。それより遅れた分は捨てる */
        const val MAX_STEPS = SpringSimulator.MAX_STEPS

        /** 瞬間移動とみなす、1 フレームの移動（m） */
        const val TELEPORT = SpringSimulator.TELEPORT

        const val MIN_LENGTH = SpringSimulator.MIN_LENGTH
        private const val EPS = 1e-7f

        private fun uniform(s: Float) = Vec3(s, s, s)

        /** [v] の向き。長さが無ければ [fallback] */
        private fun along(v: Vec3, fallback: Vec3): Vec3 = if (v.length() > EPS) v.normalized() else fallback

        /** 線分 a〜b の上で [p] にいちばん近い点 */
        private fun closest(a: Vec3, b: Vec3, p: Vec3): Vec3 {
            val ab = b - a
            val len2 = ab.dot(ab)
            if (len2 < EPS) return a
            val t = ((p - a).dot(ab) / len2).coerceIn(0f, 1f)
            return a + ab * t
        }
    }
}

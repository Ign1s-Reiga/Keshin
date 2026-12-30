package net.reiga7953.keshin.constraint

import net.reiga7953.keshin.gimmick.UnitySpace
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.Constraint
import net.reiga7953.keshin.model.ConstraintType
import net.reiga7953.keshin.model.WorldUp
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.spring.Placement
import kotlin.math.exp

/**
 * コンストレイント（constraints.json）を解く。Unity も VRChat も式を公開していないので、
 * 設計書「コンストレイントの計算」に書いた決まり（Unity と VRChat で測ったもの）で計算する。
 *
 * - 1 フレームに 2 回解く。アニメーションのあと・揺れものの前に [solveBeforeSprings]、揺れもののあとに [solveAfterSprings]
 * - 解いたノードの [Skinner.pose] を書き換え、そのノードから先の [Skinner.globals] を計算し直す（次のコンストレイントが使う）
 * - 解く順番は作るときに 1 度だけ決める（[order]）
 * - 動かすノードの成分のうち、そのフレームにアニメーションが書かなかったもの（rest と同じ物を指している成分）は、
 *   前のフレームの最後の値から始める。Unity でも Transform は前のフレームの値のまま残る
 * - 解くかどうかは、呼ぶたびに渡す active（コンストレイントの番号 → 解くなら真）で決める。
 *   解かないコンストレイントのノードは、最後に解いた姿勢のまま（アニメーションが書いた成分はその値）
 * - なめらかさ（smoothing、秒）があれば、今の姿勢から求めた値へ 1 − exp(−経過秒 ÷ smoothing) の割合だけ寄せる
 *   （位置と拡大率は線形、回転は球面で補間。VRChat で測った決まり）。止めた成分はそのあと今の値に戻す
 * - freezeToWorld のものは、初めて解いたときのノードの世界の姿勢を覚え、その後はずっとそこに置く（隠れて出直しても覚え直さない）。
 *   source・weight・rest は使わず、なめらかさと止めた成分は効く（VRChat で測った決まり）。世界の姿勢は [Placement] で求める
 * - source が自分のノードなら、解く前の今の姿勢を使う（Unity と VRChat で測った決まり。前のフレームの結果へ寄せる仕掛けになる）
 * - weight と source の重みは [weights] と [sourceWeights] の値を使う（ギミックが FX のクリップの値を毎フレーム書く）
 * - source（と上の向きを決めるノード）が揺れものの動かすノードかその下にあるもの、そういうコンストレイントが動かすノードの下にあるものは、
 *   揺れものの後だけで解く（[dependOnSprings]）。揺れものの前は前のフレームの最後の姿勢のままなので、揺れものは 1 フレーム前の結果を見る
 *   （Unity のコンストレイントは PhysBone の後に解かれ、PhysBone は前のフレームに解いた姿勢を見る。Unity で測った決まり）
 */
class ConstraintSolver(private val avatar: Avatar, private val skinner: Skinner) {
    private val list: List<Constraint> = avatar.constraints.list

    /** 解く順の、[list] の中の番号 */
    val order: IntArray

    /** 揺れものの後だけで解くコンストレイント（[list] の中の番号順） */
    private var afterOnly = BooleanArray(list.size)

    /** 動かすノード（親から子への順） */
    private val targets: IntArray

    /** 動かすノードごとの、自分から先のノード（親から子への順）。globals を計算し直すのに使う */
    private val subtrees = HashMap<Int, IntArray>()

    /** 1 回目の前と後の姿勢。2 回目の前に、揺れものが動かさなかったノードを 1 回目の前に戻すのに使う */
    private val before = arrayOfNulls<Transform>(avatar.nodes.size)
    private val after = arrayOfNulls<Transform>(avatar.nodes.size)

    /** 動かすノードの、前のフレームの最後の姿勢 */
    private val last = arrayOfNulls<Transform>(avatar.nodes.size)

    /** このフレームの経過秒 */
    private var dt = 0f

    /** 解いているコンストレイントの、今の値から求めた値へ寄せる割合（なめらかさが無ければ 1） */
    private var blend = 1f

    /** コンストレイントごとの weight。ギミック（FX のクリップ）が動かす。最初は constraints.json の値 */
    val weights = FloatArray(list.size) { list[it].weight }

    /** コンストレイントごとの、source の番号順の重み。ギミックが動かす。最初は constraints.json の値 */
    val sourceWeights = Array(list.size) { i -> FloatArray(list[i].sources.size) { list[i].sources[it].weight } }

    /** 解いているコンストレイントの weight と source の重み */
    private var weight = 1f
    private var sw = FloatArray(0)

    /** このフレームのアバターの世界での置き場所 */
    private var placement = Placement.ORIGIN

    /** freezeToWorld のコンストレイント（番号は [list] の中の番号）が覚えた、動かすノードの世界の姿勢 */
    private val frozen = arrayOfNulls<WorldPose>(list.size)

    /** 世界の姿勢。位置は大きな座標でも精度が落ちないよう Double で持つ */
    private class WorldPose(val x: Double, val y: Double, val z: Double, val rotation: Quat, val scale: Vec3)

    init {
        val rank = IntArray(avatar.nodes.size)
        avatar.nodeOrder.forEachIndexed { i, n -> rank[n] = i }
        targets = list.map { it.node }.distinct().sortedBy { rank[it] }.toIntArray()
        val children = Array(avatar.nodes.size) { ArrayList<Int>() }
        for (n in avatar.nodeOrder) avatar.nodes[n].parent.let { if (it >= 0) children[it] += n }
        for (t in targets) {
            val out = ArrayList<Int>()
            val stack = ArrayDeque(listOf(t))
            while (stack.isNotEmpty()) {
                val n = stack.removeLast()
                out += n
                for (c in children[n].asReversed()) stack.addLast(c)
            }
            subtrees[t] = out.toIntArray()
        }
        order = solveOrder(rank)
    }

    /**
     * [springNode]（揺れものが動かすノードなら真）から、揺れものの後だけで解くコンストレイントを決める。作ったあと、解く前に 1 度だけ呼ぶ
     */
    fun dependOnSprings(springNode: (Int) -> Boolean) {
        val moved = BooleanArray(avatar.nodes.size) { springNode(it) }
        fun depends(node: Int): Boolean {
            var n = node
            while (n >= 0) {
                if (moved[n]) return true
                n = avatar.nodes[n].parent
            }
            return false
        }
        val out = BooleanArray(list.size)
        for (i in order) {
            val c = list[i]
            if (c.sources.any { depends(it.node) } || (c.upNode >= 0 && depends(c.upNode))) {
                out[i] = true
                moved[c.node] = true
            }
        }
        afterOnly = out
    }

    val isEmpty: Boolean get() = list.isEmpty()

    /**
     * 1 回目。[Skinner.pose] はアニメーションを当てたあと、[Skinner.globals] はその姿勢で計算したあとに呼ぶ。
     * [dt] は前のフレームからの秒（なめらかさに使う）、[placement] はアバターの世界での置き場所（freezeToWorld に使う）
     */
    fun solveBeforeSprings(dt: Float = 0f, placement: Placement = Placement.ORIGIN, active: (Int) -> Boolean = ALL_ACTIVE) {
        if (list.isEmpty()) return
        this.dt = dt
        this.placement = placement
        for (n in targets) {
            val held = held(n)
            if (held !== skinner.pose[n]) {
                skinner.pose[n] = held
                refresh(n)
            }
            before[n] = held
        }
        solve(active, beforeSprings = true)
        for (n in targets) {
            after[n] = skinner.pose[n]
            last[n] = skinner.pose[n]
        }
    }

    /**
     * 2 回目。揺れもののあと、[Skinner.globals] を計算し直してから呼ぶ。
     * 揺れものが動かさなかったノードは 1 回目の前の姿勢に戻してから解く（weight や止めた成分が 2 回効かないように）
     */
    fun solveAfterSprings(active: (Int) -> Boolean = ALL_ACTIVE) {
        if (list.isEmpty()) return
        for (n in targets) {
            val b = before[n] ?: continue
            if (skinner.pose[n] === after[n] && b !== after[n]) {
                skinner.pose[n] = b
                refresh(n)
            }
        }
        solve(active)
        for (n in targets) last[n] = skinner.pose[n]
    }

    /** [n] の今の姿勢のうち、アニメーションがこのフレームに書かなかった成分（rest と同じ物を指す成分）を、前のフレームの最後の値にしたもの */
    private fun held(n: Int): Transform {
        val cur = skinner.pose[n]
        val prev = last[n] ?: return cur
        val rest = avatar.nodes[n].rest
        val t = if (cur.t === rest.t) prev.t else cur.t
        val r = if (cur.r === rest.r) prev.r else cur.r
        val s = if (cur.s === rest.s) prev.s else cur.s
        return if (t === cur.t && r === cur.r && s === cur.s) cur else Transform(t, r, s)
    }

    private fun solve(active: (Int) -> Boolean, beforeSprings: Boolean = false) {
        for (i in order) {
            if (!active(i) || (beforeSprings && afterOnly[i])) continue
            val c = list[i]
            val pose = skinner.pose[c.node]
            blend = if (c.smoothing > 0f) 1f - exp(-dt / c.smoothing) else 1f
            weight = weights[i]
            sw = sourceWeights[i]
            val solved = if (c.freezeToWorld) freeze(i, c, pose) else when (c.type) {
                ConstraintType.POSITION -> position(c, pose)
                ConstraintType.ROTATION -> rotation(c, pose)
                ConstraintType.SCALE -> scale(c, pose)
                ConstraintType.PARENT -> parent(c, pose)
                ConstraintType.AIM, ConstraintType.LOOK_AT -> aim(c, pose)
                ConstraintType.VRM_ROLL -> vrmRoll(c, pose)
                ConstraintType.VRM_AIM -> vrmAim(c, pose)
                ConstraintType.VRM_ROTATION -> vrmRotation(c, pose)
            }
            if (solved !== pose) {
                skinner.pose[c.node] = solved
                refresh(c.node)
            }
        }
    }

    /** [node] から先のモデル空間の姿勢を計算し直す */
    private fun refresh(node: Int) {
        for (n in subtrees[node] ?: intArrayOf(node)) {
            val p = avatar.nodes[n].parent
            val local = skinner.pose[n].toMatrix()
            skinner.globals[n] = if (p < 0) local else skinner.globals[p] * local
        }
    }

    // ------------------------------------------------------------ 種類ごとの計算
    //
    // localSpace（VRChat の Solve In Local Space）では、source・上のノード・自分の局所の値（親の局所空間の値）を
    // 世界の値の代わりに使い、求めた値をそのまま自分の局所の値にする。ただし aim の nodeRotation の上の向きは、
    // 上のノードの世界の向きを使う（VRChat で測った決まり）

    /** freezeToWorld。覚えた世界の姿勢を、このフレームの置き場所と親から局所の値に直す */
    private fun freeze(i: Int, c: Constraint, pose: Transform): Transform {
        val g = skinner.globals[c.node]
        val where = placement
        val world = frozen[i] ?: run {
            val p = where.rotation.rotate(g.translation() * where.scale)
            WorldPose(where.x + p.x, where.y + p.y, where.z + p.z, (where.rotation * g.rotation()).normalized(), g.scale() * where.scale)
        }.also { frozen[i] = it }
        val back = where.rotation.conjugate()
        val model = back.rotate(Vec3((world.x - where.x).toFloat(), (world.y - where.y).toFloat(), (world.z - where.z).toFloat())) * (1f / where.scale)
        val t = toLocal(c.node, model)
        val r = (parentRotation(c.node).conjugate() * (back * world.rotation)).normalized()
        val parent = parentWorld(c.node).scale()
        fun div(w: Float, p: Float, cur: Float) = if (p < EPS) cur else w / where.scale / p
        val s = Vec3(div(world.scale.x, parent.x, pose.s.x), div(world.scale.y, parent.y, pose.s.y), div(world.scale.z, parent.z, pose.s.z))
        return when (c.type) {
            ConstraintType.POSITION -> Transform(finish(pose.t, t, c.positionAxes), pose.r, pose.s)
            ConstraintType.ROTATION, ConstraintType.AIM, ConstraintType.VRM_ROLL, ConstraintType.VRM_AIM, ConstraintType.VRM_ROTATION -> Transform(pose.t, finish(pose.r, r, c.rotationAxes), pose.s)
            ConstraintType.LOOK_AT -> Transform(pose.t, finish(pose.r, r, ALL), pose.s)
            ConstraintType.SCALE -> Transform(pose.t, pose.r, finish(pose.s, s, c.scaleAxes))
            ConstraintType.PARENT -> Transform(finish(pose.t, t, c.positionAxes), finish(pose.r, r, c.rotationAxes), pose.s)
        }
    }

    private fun position(c: Constraint, pose: Transform): Transform {
        val target = when {
            weightless(c) -> c.restPosition
            c.localSpace -> averagePosition(c) + c.positionOffset
            else -> toLocal(c.node, averagePosition(c)) + c.positionOffset
        }
        return Transform(finish(pose.t, mix(c.restPosition, target, weight), c.positionAxes), pose.r, pose.s)
    }

    private fun rotation(c: Constraint, pose: Transform): Transform {
        val average = averageRotation(c.sources.map { turn(it.node, c.localSpace) })
        val target = when {
            average == null -> c.restRotation
            c.localSpace -> (average * c.rotationOffset).normalized()
            else -> (parentRotation(c.node).conjugate() * (average * c.rotationOffset)).normalized()
        }
        return Transform(pose.t, finish(pose.r, mix(c.restRotation, target, weight), c.rotationAxes), pose.s)
    }

    private fun scale(c: Constraint, pose: Transform): Transform {
        val target = if (weightless(c)) {
            c.restScale
        } else if (c.localSpace) {
            var sum = Vec3.ZERO
            for ((k, s) in c.sources.withIndex()) sum += skinner.pose[s.node].s * sw[k]
            val local = sum * (1f / weightSum())
            Vec3(local.x * c.scaleOffset.x, local.y * c.scaleOffset.y, local.z * c.scaleOffset.z)
        } else {
            var sum = Vec3.ZERO
            for ((k, s) in c.sources.withIndex()) sum += skinner.globals[s.node].scale() * sw[k]
            val world = sum * (1f / weightSum())
            val parent = parentWorld(c.node).scale()
            fun div(w: Float, o: Float, p: Float, cur: Float) = if (p < EPS) cur else w * o / p
            Vec3(div(world.x, c.scaleOffset.x, parent.x, pose.s.x), div(world.y, c.scaleOffset.y, parent.y, pose.s.y), div(world.z, c.scaleOffset.z, parent.z, pose.s.z))
        }
        return Transform(pose.t, pose.r, finish(pose.s, mix(c.restScale, target, weight), c.scaleAxes))
    }

    private fun parent(c: Constraint, pose: Transform): Transform {
        // source ごとに、位置は「source の位置 + source の向き × 位置のずれ」、向きは「source の向き × 回転のずれ」。
        // ずれに source の拡大は掛けない（Unity と VRChat で測った決まり）
        val turns = c.sources.map { s -> turn(s.node, c.localSpace) }
        val t = if (weightless(c)) {
            c.restPosition
        } else {
            var sum = Vec3.ZERO
            for ((k, s) in c.sources.withIndex()) sum += (point(s.node, c.localSpace) + turns[k].rotate(s.position)) * sw[k]
            val average = sum * (1f / weightSum())
            if (c.localSpace) average else toLocal(c.node, average)
        }
        val average = averageRotation(c.sources.mapIndexed { k, s -> turns[k] * s.rotation })
        val r = when {
            average == null -> c.restRotation
            c.localSpace -> average.normalized()
            else -> (parentRotation(c.node).conjugate() * average).normalized()
        }
        return Transform(
            finish(pose.t, mix(c.restPosition, t, weight), c.positionAxes),
            finish(pose.r, mix(c.restRotation, r, weight), c.rotationAxes),
            pose.s,
        )
    }

    /** aim と lookAt。向きが決まらないときは回転を変えない */
    private fun aim(c: Constraint, pose: Transform): Transform {
        val target = if (weightless(c)) {
            c.restRotation
        } else {
            val self = point(c.node, c.localSpace)
            val forward = averagePosition(c) - self
            val world = if (c.type == ConstraintType.LOOK_AT) {
                val up = if (c.upNode >= 0) point(c.upNode, c.localSpace) - self else Vec3.UP
                val look = lookRotation(forward, up) ?: return pose
                look * Quat.axisAngle(Z, Math.toRadians(c.roll.toDouble()).toFloat())
            } else {
                val up = when (c.worldUp) {
                    WorldUp.SCENE -> Vec3.UP
                    WorldUp.VECTOR -> c.worldUpVector
                    WorldUp.NODE -> point(c.upNode, c.localSpace) - self
                    WorldUp.NODE_ROTATION -> skinner.globals[c.upNode].rotation().rotate(c.worldUpVector)
                    WorldUp.NONE -> null
                }
                val own = lookRotation(c.aimAxis, c.upAxis)
                if (up == null || own == null) {
                    if (forward.length() < EPS) return pose
                    Quat.fromTo(c.aimAxis.normalized(), forward.normalized())
                } else {
                    (lookRotation(forward, up) ?: return pose) * own.conjugate()
                }
            }
            if (c.localSpace) (world * c.rotationOffset).normalized() else (parentRotation(c.node).conjugate() * (world * c.rotationOffset)).normalized()
        }
        val axes = if (c.type == ConstraintType.LOOK_AT) ALL else c.rotationAxes
        return Transform(pose.t, finish(pose.r, mix(c.restRotation, target, weight), axes), pose.s)
    }

    // ------------------------------------------------------------ 共通

    /** なめらかさの分だけ今の値から寄せ、止めた成分を今の値に戻す */
    private fun finish(current: Vec3, target: Vec3, axes: BooleanArray): Vec3 =
        pick(current, if (blend >= 1f) target else current + (target - current) * blend, axes)

    private fun finish(current: Quat, target: Quat, axes: BooleanArray): Quat =
        pickRotation(current, if (blend >= 1f) target else Quat.slerp(current, target, blend), axes)

    // ------------------------------------------------------------ VRM（VRMC_node_constraint）
    //
    // VRM の仕様の式（非規範の擬似コード）のまま解く。srcQuat・dstQuat は親の局所空間の回転、rest はノードの初期姿勢の回転。
    // 求めた回転は「自分の初期姿勢から求めた回転へ weight の割合だけ球面補間」したもの。位置と拡大率は変えない

    /** roll: source の初期姿勢からの回転を自分の空間に写し、軸の周りのねじれだけを取り出す */
    private fun vrmRoll(c: Constraint, pose: Transform): Transform {
        val src = c.sources[0].node
        val srcRest = avatar.nodes[src].rest.r
        val dstRest = avatar.nodes[c.node].rest.r
        val deltaSrc = srcRest.conjugate() * skinner.pose[src].r
        val deltaInParent = srcRest * deltaSrc * srcRest.conjugate()
        val deltaInDst = dstRest.conjugate() * deltaInParent * dstRest
        val to = deltaInDst.rotate(c.vrmAxis)
        val fromTo = Quat.fromTo(c.vrmAxis, to)
        return vrmResult(pose, dstRest, dstRest * fromTo.conjugate() * deltaInDst)
    }

    /** aim: 自分の初期姿勢の軸を、自分から source への向きへ回すいちばん小さい回転（モデル空間で求めて親の空間に戻す） */
    private fun vrmAim(c: Constraint, pose: Transform): Transform {
        val dstRest = avatar.nodes[c.node].rest.r
        val parent = parentRotation(c.node)
        val from = (parent * dstRest).rotate(c.vrmAxis)
        val toward = skinner.globals[c.sources[0].node].translation() - skinner.globals[c.node].translation()
        if (toward.length() < EPS) return vrmResult(pose, dstRest, dstRest)
        val fromTo = Quat.fromTo(from, toward.normalized())
        return vrmResult(pose, dstRest, parent.conjugate() * fromTo * parent * dstRest)
    }

    /** rotation: source の初期姿勢からの回転を、自分の初期姿勢に掛ける（Blender の Local-Local の Copy Rotation） */
    private fun vrmRotation(c: Constraint, pose: Transform): Transform {
        val src = c.sources[0].node
        val dstRest = avatar.nodes[c.node].rest.r
        return vrmResult(pose, dstRest, dstRest * (avatar.nodes[src].rest.r.conjugate() * skinner.pose[src].r))
    }

    private fun vrmResult(pose: Transform, rest: Quat, target: Quat): Transform =
        Transform(pose.t, finish(pose.r, mix(rest, target.normalized(), weight).normalized(), ALL), pose.s)

    /** 解いているコンストレイントの source の重みの合計。重みは合計で割って使うので、負や 1 より大きい重みもそのまま足す */
    private fun weightSum(): Float {
        var total = 0.0
        for (w in sw) total += w
        return total.toFloat()
    }

    /** 重みの合計が 0 なら、source の代わりに rest を使う */
    private fun weightless(c: Constraint): Boolean = c.sources.isEmpty() || kotlin.math.abs(weightSum()) <= EPS

    private fun averagePosition(c: Constraint): Vec3 {
        var sum = Vec3.ZERO
        for ((k, s) in c.sources.withIndex()) sum += point(s.node, c.localSpace) * sw[k]
        return sum * (1f / weightSum())
    }

    /** ノードの位置。[local] なら親の局所空間の位置、そうでなければモデル空間の位置 */
    private fun point(node: Int, local: Boolean): Vec3 = if (local) skinner.pose[node].t else skinner.globals[node].translation()

    /** ノードの向き。[local] なら親の局所空間の向き、そうでなければモデル空間の向き */
    private fun turn(node: Int, local: Boolean): Quat = if (local) skinner.pose[node].r else skinner.globals[node].rotation()

    /**
     * source の回転の平均（Unity と VRChat で測った決まり）。重みが正の source だけを順に使う。
     * 最初の 1 つから始め、次の source へ「その重み ÷ 正の重みの合計」の割合だけ、近い側で線形補間して長さを 1 に戻す。
     * 重みが正の source が無ければ null（rest を使う）
     */
    private fun averageRotation(rotations: List<Quat>): Quat? {
        var total = 0f
        for (w in sw) if (w > 0f) total += w
        if (total <= 0f) return null
        var q: Quat? = null
        for ((k, w) in sw.withIndex()) {
            if (w <= 0f) continue
            q = if (q == null) rotations[k] else nlerp(q, rotations[k], w / total)
        }
        return q
    }

    private fun parentWorld(node: Int): Mat4 {
        val p = avatar.nodes[node].parent
        return if (p < 0) Mat4.identity() else skinner.globals[p]
    }

    private fun parentRotation(node: Int): Quat {
        val p = avatar.nodes[node].parent
        return if (p < 0) Quat.IDENTITY else skinner.globals[p].rotation()
    }

    /** モデル空間の位置を、親の局所空間に直す */
    private fun toLocal(node: Int, world: Vec3): Vec3 {
        val p = avatar.nodes[node].parent
        return if (p < 0) world else skinner.globals[p].inverse().transformPoint(world)
    }

    /** 解く順番（設計書「コンストレイントの計算」の「順番」）。輪になったら、ノードが親に近い順・ファイルの順で先に解く */
    private fun solveOrder(rank: IntArray): IntArray {
        val n = list.size
        // C の入力（source・upNode・ノードの親）の、自分と祖先
        val inputs = list.map { c ->
            val set = HashSet<Int>()
            fun up(start: Int) {
                var x = start
                while (x >= 0 && set.add(x)) x = avatar.nodes[x].parent
            }
            for (s in c.sources) up(s.node)
            if (c.upNode >= 0) up(c.upNode)
            up(avatar.nodes[c.node].parent)
            set
        }
        val after = Array(n) { ArrayList<Int>() }
        val waiting = IntArray(n)
        for (c in 0 until n) for (d in 0 until n) {
            if (c == d) continue
            val dn = list[d].node
            if (dn in inputs[c] || (dn == list[c].node && d < c)) {
                after[d] += c
                waiting[c]++
            }
        }
        val key = compareBy<Int>({ rank[list[it].node] }, { it })
        val done = BooleanArray(n)
        val out = IntArray(n)
        for (k in 0 until n) {
            val ready = (0 until n).filter { !done[it] && waiting[it] == 0 }
            val next = (ready.ifEmpty { (0 until n).filter { !done[it] } }).minWith(key)
            done[next] = true
            out[k] = next
            for (c in after[next]) waiting[c]--
        }
        return out
    }

    companion object {
        private const val EPS = 1e-6f
        private val Z = Vec3(0f, 0f, 1f)
        private val ALL = booleanArrayOf(true, true, true)

        /** すべてのコンストレイントを解く */
        val ALL_ACTIVE: (Int) -> Boolean = { true }

        /** 止めた成分は今の値のまま */
        private fun pick(current: Vec3, target: Vec3, axes: BooleanArray): Vec3 =
            Vec3(if (axes[0]) target.x else current.x, if (axes[1]) target.y else current.y, if (axes[2]) target.z else current.z)

        /** 局所のオイラー角（Z→X→Y の順）で、止めた成分を今の値のままにする */
        private fun pickRotation(current: Quat, target: Quat, axes: BooleanArray): Quat {
            if (axes[0] && axes[1] && axes[2]) return target
            val c = UnitySpace.quatToEuler(current)
            val t = UnitySpace.quatToEuler(target)
            return UnitySpace.eulerToQuat(if (axes[0]) t[0] else c[0], if (axes[1]) t[1] else c[1], if (axes[2]) t[2] else c[2])
        }

        /** weight が 1 未満なら、rest から求めた値へ weight の割合だけ寄せる（Unity と同じ。今の姿勢からではない） */
        private fun mix(rest: Vec3, solved: Vec3, weight: Float): Vec3 = if (weight >= 1f) solved else rest + (solved - rest) * weight

        private fun mix(rest: Quat, solved: Quat, weight: Float): Quat = if (weight >= 1f) solved else Quat.slerp(rest, solved, weight)

        /** 近い側で線形補間して長さを 1 に戻す */
        private fun nlerp(a: Quat, b: Quat, t: Float): Quat {
            val sign = if (a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w < 0f) -1f else 1f
            return Quat(
                a.x + (b.x * sign - a.x) * t, a.y + (b.y * sign - a.y) * t,
                a.z + (b.z * sign - a.z) * t, a.w + (b.w * sign - a.w) * t,
            ).normalized()
        }

        /**
         * z が [forward]、y が [up] に近い向きの回転（Unity の LookRotation と同じ形。x = up × z、y = z × x）。
         * 長さが 0 か、2 つが平行なら null
         */
        fun lookRotation(forward: Vec3, up: Vec3): Quat? {
            if (forward.length() < EPS) return null
            val z = forward.normalized()
            val x0 = up.cross(z)
            if (x0.length() < EPS * 10f) return null
            val x = x0.normalized()
            val y = z.cross(x)
            val m = Mat4.identity()
            m.m[0] = x.x; m.m[1] = x.y; m.m[2] = x.z
            m.m[4] = y.x; m.m[5] = y.y; m.m[6] = y.z
            m.m[8] = z.x; m.m[9] = z.y; m.m[10] = z.z
            return m.rotation()
        }
    }
}

package net.reiga7953.keshin.spring

import net.reiga7953.keshin.gimmick.Curves
import net.reiga7953.keshin.gimmick.UnitySpace
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ColliderShape
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.LimitType
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.skin.Skinner
import java.util.BitSet
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** アバターの世界での置き場所。位置は大きな座標でも精度が落ちないよう Double で持つ */
class Placement(val x: Double, val y: Double, val z: Double, val rotation: Quat, val scale: Float) {
    companion object {
        /** 世界の中で動かないもの（プレビューなど） */
        val ORIGIN = Placement(0.0, 0.0, 0.0, Quat.IDENTITY, 1f)
    }
}

/**
 * [SpringSimulator.pick] で見つけた、掴める骨。[spring] は springs.json の番号、[point] は鎖の中の点（骨の先）の番号。
 * [at] は光線の上で骨にいちばん近い点、[offset] は骨の先の点との差（snapToHand なら 0）、[distance] は光線と骨の距離。どれもモデル空間
 */
class SpringPick(val spring: Int, val point: Int, val at: Vec3, val offset: Vec3, val distance: Float)

/**
 * ポーズした鎖の形。点ごとに、親の骨の元の姿勢から見た骨の向き（[directions]）と、骨の長さ ÷ 元の長さ（[ratios]）。
 * 0 番（根元）は使わない
 */
class SpringPose(val directions: Array<Vec3>, val ratios: FloatArray)

/** 手と指・global のコライダーの形。a から b までの線分に [radius] の厚みを付けたもの（球なら a = b） */
class SpringCapsule(val a: Vec3, val b: Vec3, val radius: Float)

/**
 * 揺れもの（springs.json）を動かす。VRChat の PhysBone の公開されている説明をもとにした、Keshin 独自の計算
 * （設計書「揺れものの計算」）。
 *
 * - 骨の位置を点として、60 Hz の固定の刻みで進める。点は「元の姿勢の向き」へ pull で引かれ、前の動きを spring（momentum）の割合で残す
 * - 計算はモデル空間で行う。アバターが世界の中で動いた分は、[Placement] の差から点を逆に動かして慣性にし、immobile の割合だけ打ち消す
 * - アバターが世界の中で進む動きは、[headwind] の割合だけ世界に止めた点として慣性にし、残りは点ごとアバターと一緒に動かす。
 *   一緒に動かした分は、進む速さが変わったとき（歩き出す・止まる・跳ぶ）だけ、その変わり目を慣性として点の速さに足す。
 *   同じ速さで歩くあいだは前から風を受けたようになびかない（元の計算は抵抗を世界に対する速さに掛けるので、歩く速さに比例した向かい風になる）。
 *   headwind が 1 なら元の計算。回る動きはいつも世界に止めた点として扱う
 * - 1 フレームの終わりに、点へ向くように骨の回転を決めて [Skinner.pose] に書く（骨の長さは変えない）
 *
 * 根元が別の揺れものの中にあるときは、外側を先に計算し、その結果の上に内側を載せる。
 * 外側の鎖は、内側の根元から先を含まない（PhysBone の ignoreOtherPhysBones と同じ）。
 * 内側が止まっていても、外側の鎖の切り方は変えない。
 *
 * 揺れものは [update] の active で止められる（部品が無効なときや、部品を持つ物体が隠れているとき）。
 * 止まった鎖は骨を書かないので、骨はアニメーションの姿勢のままになる。動き出すときは点を今の姿勢に置き直す。
 * 同じ根元の揺れものがいくつかあれば、動かせるもののうち最初の 1 つだけを動かす。
 * コライダーの有効・無効と揺れものの allowCollision は、ギミックが切り替えたものを [colliderEnabled]・[allowCollision] で受け取り、次の [update] から使う。
 *
 * 伸び縮み（maxStretch・maxSquish・stretchMotion）は、VRChat を Unity で動かして測った決まり（設計書「揺れものの掴む・伸び縮み・ポーズ」）。
 * 骨の長さは元の長さとの比で持ち、骨を書くときに局所の位置をその比だけ伸ばす。
 *
 * 掴む・ポーズも同じく測った決まり。掴んだ骨までの鎖は、長さを目標までの距離に合わせて（最小と最大に収めて）FABRIK で置き、
 * grabMovement の割合だけその位置へ寄せる（1 未満のときの動きは測れなかったので Keshin の決め方）。
 * ポーズすると、そのときの骨の向きと長さが元の姿勢の代わりになり、重力が効かなくなる。
 *
 * 掴む骨を選ぶとき（[pick]・[gap]）は、見えるメッシュを動かす骨だけに絞れる。骨（親の点から点 k まで）が動かすメッシュは、
 * 点 k のノードとその下のノード、親の点のノードの、どれかに頂点の重みがあるメッシュと、そのノードに付いたスキンの無いメッシュ
 * （Keshin の決め方。部品を持つ物体が見えていても、骨が動かすメッシュが隠れている揺れものは掴めない）。
 * 鎖のどの骨もメッシュを動かさない揺れものは、[drivesGimmick] が真のとき（PhysBone のパラメーターでギミックを動かすもの。マシュマロ PB の胸など）だけ掴める。
 */
class SpringSimulator(private val avatar: Avatar, private val skinner: Skinner, private val drivesGimmick: (Int) -> Boolean = { false }) {
    private val chains: List<Chain>

    /** springs.json の番号の順の鎖（骨が 1 本も無い揺れものは null） */
    private val chainOf: Array<Chain?>
    private var placement: Placement? = null
    private var accumulator = 0f

    /** FABRIK を止める、骨の先と目標の距離（モデル空間） */
    private var margin = FABRIK_MARGIN

    /** このフレームに動かした骨のモデル空間の姿勢。入れ子の揺れものとコライダーの位置に使う */
    private val moved = HashMap<Int, Mat4>()

    /** このフレームに動かした鎖の根元（同じ根元の 2 つ目を動かさないため） */
    private val taken = HashSet<Int>()

    /**
     * ほかのプレイヤーの手と指・global のコライダー（このアバターのモデル空間）。
     * 次の [update] から、allowCollision がほかの人のものを許す揺れものに当たる
     */
    var others: List<SpringCapsule> = emptyList()

    /** アバターが世界の中で進む動きのうち、点を世界に止めて慣性にする割合（[HEADWIND]）。1 なら前から風を受けるように遅れる（元の計算） */
    var headwind: Float = HEADWIND

    /** 前のフレームの、1 刻みにアバターが進む距離（モデル空間）。置き直したあとは null */
    private var lastStep: Vec3? = null

    /** 進む速さの変わり目のうち、まだ刻みで点の速さに足していない分（モデル空間） */
    private var kick = Vec3.ZERO

    /** このアバター自身の手と指・global のコライダー（[update] の初めに、アニメーションを当てた姿勢で作る） */
    private val selfCapsules = ArrayList<SpringCapsule>()

    private val movedNodes = BitSet()

    /** 前の [update] で揺れものが書いた骨の局所の姿勢（コライダーの位置に使う）と、今の [update] で書いているもの */
    private var lastWritten = HashMap<Int, Transform>()
    private var written = HashMap<Int, Transform>()

    /** この [update] で求めたコライダーを付けるノードの行列 */
    private val colliderMemo = HashMap<Int, Mat4>()

    /** コライダー（springs.json の colliders の番号）の部品が有効か（ギミックで切り替える）。次の [update] と [globalCapsules] から使う */
    var colliderEnabled: (Int) -> Boolean = ALL

    /** 揺れもの（springs.json の番号）の allowCollision（ギミックで切り替える）。次の [update] から使う */
    var allowCollision: (Int) -> Permission = { avatar.springs.springs[it].allowCollision }

    /** ノードごとの、そのノードが動かすメッシュ（頂点の重みがあるか、スキンの無いメッシュを持つ）。無ければ null */
    private val ownMeshes: Array<BitSet?> = if (avatar.springs.springs.isEmpty()) emptyArray() else meshesByNode(avatar)

    /** ノードごとの、そのノードとその下のノードが動かすメッシュ。無ければ null */
    private val belowMeshes: Array<BitSet?> = if (avatar.springs.springs.isEmpty()) emptyArray() else below(avatar, ownMeshes)

    init {
        val springs = avatar.springs.springs
        val roots = springs.map { it.root }.toHashSet()
        val order = IntArray(avatar.nodes.size)
        avatar.nodeOrder.forEachIndexed { i, n -> order[n] = i }
        // 並べ替えは安定なので、同じ根元の鎖は springs.json の順のまま
        chains = springs.mapIndexed { i, s -> Chain(i, s, roots) }.filter { it.size > 1 }.sortedBy { order[it.rootNode] }
        chainOf = arrayOfNulls(springs.size)
        for (c in chains) chainOf[c.index] = c
        for (c in chains) for (n in c.pointNodes) if (n >= 0) movedNodes.set(n)
    }

    val isEmpty: Boolean get() = chains.isEmpty()

    /** 揺れもの（点が 2 つ以上の鎖）が骨の姿勢を書くノードか。止まっている鎖のものも真 */
    fun moves(node: Int): Boolean = movedNodes.get(node)

    /** 次の [update] で、すべての点を今の姿勢に置き直す */
    fun reset() {
        placement = null
        accumulator = 0f
        lastWritten.clear()
        written.clear()
    }

    /**
     * 1 フレーム進める。[Skinner.pose] はアニメーションを当てたあと、[Skinner.globals] はその姿勢で計算したあとに呼ぶ。
     * 揺れものの骨の pose を書き換えるので、呼んだあとで globals を計算し直すこと。
     * 前のフレームから [TELEPORT] より遠くへ動いたとき（瞬間移動）は、点を置き直す。
     * [active] は揺れもの（springs.json の番号）を動かすかどうか。
     */
    fun update(where: Placement, dt: Float, active: (Int) -> Boolean = ALL) {
        if (chains.isEmpty()) return
        val last = placement
        placement = where
        margin = FABRIK_MARGIN / max(where.scale, 1e-6f)
        val swap = lastWritten
        lastWritten = written
        written = swap
        written.clear()
        colliderMemo.clear()
        selfCapsules.clear()
        var anyTouchSelf = false
        for (c in chains) {
            c.touch(allowCollision(c.index))
            if (c.touchSelf) anyTouchSelf = true
        }
        if (anyTouchSelf) collectGlobals(selfCapsules, where.scale, lagged = true)
        var free: Mat4? = null
        var turn: Mat4? = null
        var travel = Vec3.ZERO
        if (last != null) {
            val dx = (last.x - where.x).toFloat()
            val dy = (last.y - where.y).toFloat()
            val dz = (last.z - where.z).toFloat()
            val ratio = where.scale / last.scale
            if (dx * dx + dy * dy + dz * dz <= TELEPORT * TELEPORT && ratio in 0.5f..2f) {
                // 前のフレームのモデル空間の点を、今のモデル空間へ。free は世界に止まっている点、turn はアバターの移動にだけ付いてくる点
                val back = Mat4.fromTRS(Vec3.ZERO, where.rotation.conjugate(), uniform(1f / where.scale))
                free = back * Mat4.fromTRS(Vec3(dx, dy, dz) * headwind, last.rotation, uniform(last.scale))
                turn = back * Mat4.fromTRS(Vec3.ZERO, last.rotation, uniform(last.scale))
                // このフレームにアバターが進んだ距離（今のモデル空間）
                travel = where.rotation.conjugate().rotate(Vec3(-dx, -dy, -dz)) * (1f / where.scale)
            }
        }
        // 世界に止めなかった分の進む動きは、1 刻みに進む距離が前のフレームから変わった分だけを慣性にする
        if (free == null) {
            lastStep = null
            kick = Vec3.ZERO
        } else if (dt > 0f) {
            val step = travel * (STEP / dt)
            lastStep?.let { kick += (it - step) * (1f - headwind) }
            lastStep = step
        }
        var steps = 0
        if (free == null) {
            accumulator = 0f
        } else {
            accumulator += max(dt, 0f)
            steps = (accumulator / STEP).toInt()
            accumulator -= steps * STEP
            if (steps > MAX_STEPS) {
                steps = MAX_STEPS
                accumulator = 0f
            }
        }
        val down = where.rotation.conjugate().rotate(DOWN).normalized()
        moved.clear()
        taken.clear()
        for (c in chains) {
            if (!active(c.index) || !taken.add(c.rootNode)) {
                c.sleep()
                continue
            }
            c.update(free, turn, down, steps, kick)
        }
        if (steps > 0) kick = Vec3.ZERO
    }

    /**
     * このアバターの手と指・global のコライダーを、今の姿勢（[Skinner.globals]）のモデル空間で作る。ほかのプレイヤーの揺れものに渡すためのもの。
     * 揺れものが無いアバターでも作れる
     */
    fun globalCapsules(): List<SpringCapsule> = ArrayList<SpringCapsule>().also { collectGlobals(it, placement?.scale ?: 1f) }

    /**
     * 手と指は VRChat のクライアントと同じ作り方（設計書「揺れものの掴む・伸び縮み・ポーズ」）。半径は骨の大きさの最大の倍率を掛けて 3 m まで、手の長さは 6 m まで。
     * global のコライダーは揺れもののコライダーと同じ形（平面は無い）。[scale] はアバターの大きさで、上限を m で見るのに使う。
     * [lagged] なら global のコライダーは [colliderWorld] の位置（このアバターの揺れものを動かすとき）
     */
    private fun collectGlobals(out: MutableList<SpringCapsule>, scale: Float, lagged: Boolean = false) {
        val maxRadius = HAND_MAX_SIZE * 0.5f / max(scale, 1e-6f)
        val maxHeight = HAND_MAX_SIZE / max(scale, 1e-6f)
        val g = skinner.globals
        for (h in avatar.springs.hands) {
            val m = g[h.node]
            val s = m.scale()
            val big = max(abs(s.x), max(abs(s.y), abs(s.z)))
            val r = min(h.radius * big, maxRadius)
            if (h.isFinger) {
                val parent = avatar.nodes[h.node].parent
                if (parent < 0) continue
                val local = avatar.nodes[h.node].rest.t
                val length = local.length()
                val distal = if (length > 1e-7f) local * (max(h.height - length, 0f) / length) else Vec3.ZERO
                out += SpringCapsule(g[parent].translation(), m.transformPoint(distal), r)
            } else {
                val center = m.transformPoint(h.position)
                val axis = (m.rotation() * h.rotation).rotate(Vec3.UP).normalized()
                val half = max(min(h.height * big, maxHeight) / 2f - r, 0f)
                out += SpringCapsule(center - axis * half, center + axis * half, r)
            }
        }
        for ((i, c) in avatar.springs.colliders.withIndex()) {
            if (!c.global || c.shape == ColliderShape.PLANE || !colliderEnabled(i)) continue
            val m = if (lagged) colliderWorld(c.node) else g[c.node]
            val s = m.scale()
            val avg = (s.x + s.y + s.z) / 3f
            val center = m.transformPoint(c.position)
            val axis = (m.rotation() * c.rotation).rotate(Vec3.UP).normalized()
            val r = c.radius * avg
            val half = if (c.shape == ColliderShape.CAPSULE) max(c.height * avg / 2f - r, 0f) else 0f
            out += SpringCapsule(center - axis * half, center + axis * half, r)
        }
    }

    /**
     * 光線（[origin] から [direction] へ [length]）と交わる骨のうち、光線との距離がいちばん短いものを選ぶ（同じなら springs.json の先のもの）。
     * 骨は、両端の点の半径の先細りのカプセル。根元の端の半径が 0 の骨は先の点を中心にした先の点の半径の球で、先の端の半径が 0 の骨と、ほかの人が掴んでいる鎖は選ばない。
     * [allowed] は選んでよい揺れもの（springs.json の番号）。[shown] を渡すと、それが真になるメッシュ（メッシュの番号）を動かす骨だけを選ぶ。
     * どれもモデル空間で、直前の [update] の位置で調べる
     */
    fun pick(origin: Vec3, direction: Vec3, length: Float, allowed: (Int) -> Boolean = ALL, shown: ((Int) -> Boolean)? = null): SpringPick? {
        val dir = direction.normalized()
        if (dir == Vec3.ZERO || length <= 0f) return null
        val end = origin + dir * length
        var best: SpringPick? = null
        for (c in chainOf) {
            if (c == null || !allowed(c.index)) continue
            val hit = c.pick(origin, end, shown) ?: continue
            if (best == null || hit.distance < best.distance) best = hit
        }
        return best
    }

    /**
     * 掴めなかったときの手がかり。光線（[pick] と同じ）から、選んでよい揺れもの（[allowed]・[shown] も [pick] と同じ）の骨の太さの外側までの、いちばん短い距離（モデル空間）。
     * 交わっていれば 0 以下、掴める骨が無ければ無限大
     */
    fun gap(origin: Vec3, direction: Vec3, length: Float, allowed: (Int) -> Boolean = ALL, shown: ((Int) -> Boolean)? = null): Float {
        val dir = direction.normalized()
        if (dir == Vec3.ZERO || length <= 0f) return Float.POSITIVE_INFINITY
        val end = origin + dir * length
        var best = Float.POSITIVE_INFINITY
        for (c in chainOf) if (c != null && allowed(c.index)) best = min(best, c.gap(origin, end, shown))
        return best
    }

    /** [spring] に、今 [pick] で選べる骨があるか（[shown] は [pick] と同じ） */
    fun pickable(spring: Int, shown: ((Int) -> Boolean)? = null): Boolean = chainOf.getOrNull(spring)?.pickable(shown) ?: false

    /** [spring] の骨が動かすメッシュの番号（点ごとのものを合わせたもの。クラスの説明の決め方） */
    fun meshesMovedBy(spring: Int): IntArray = chainOf.getOrNull(spring)?.allMeshes() ?: IntArray(0)

    /**
     * [spring] の点（根元も含む）の、直前の [update] の位置と骨の半径（どちらもモデル空間）。
     * 掴んでいる揺れものを箱で囲むのに使う。動いていない鎖は何も渡さない
     */
    fun forEachPoint(spring: Int, out: (point: Vec3, radius: Float) -> Unit) {
        chainOf.getOrNull(spring)?.forEachPoint(out)
    }

    /** [spring] の点 [point]（骨の先）を掴み、[target]（モデル空間）へ動かし始める。掴めなければ偽 */
    fun grab(spring: Int, point: Int, target: Vec3): Boolean = chainOf.getOrNull(spring)?.grab(point, target) ?: false

    /** 掴んでいる骨の目標を動かす */
    fun moveGrab(spring: Int, target: Vec3) {
        chainOf.getOrNull(spring)?.moveGrab(target)
    }

    /** 離す。[pose] ならそのときの形でポーズして、その形を返す。ポーズせずに離すとポーズも解ける */
    fun release(spring: Int, pose: Boolean): SpringPose? = chainOf.getOrNull(spring)?.release(pose)

    /** ポーズを当てる（ほかの人がポーズした形を受け取ったときなど）。null ならポーズを解く。形の点の数が合わなければ何もしない */
    fun setPose(spring: Int, pose: SpringPose?) {
        chainOf.getOrNull(spring)?.setPose(pose)
    }

    fun isGrabbed(spring: Int): Boolean = chainOf.getOrNull(spring)?.grabbed ?: false

    fun isPosed(spring: Int): Boolean = chainOf.getOrNull(spring)?.posed ?: false

    /**
     * PhysBone のパラメーターの値を渡す（直前の [update] で動かした鎖だけ）。
     * angle は根元から最後の骨（点の並びを深さ優先にしたときの最後）の先への向きと、元の姿勢のその向きのなす角 ÷ 180°、
     * stretch・squish は根元から最後の骨までの長さの合計が、最大・最小にどれだけ近いか（0〜1）
     */
    fun forEachParameter(out: (spring: Int, grabbed: Boolean, posed: Boolean, angle: Float, stretch: Float, squish: Float) -> Unit) {
        for (c in chains) if (c.awake) c.parameters(out)
    }

    /** 揺れものの計算を反映したモデル空間の姿勢（このフレームにまだ計算していない骨はアニメーションのまま） */
    private fun worldOf(node: Int): Mat4 {
        moved[node]?.let { return it }
        val p = avatar.nodes[node].parent
        if (p < 0 || !hasMovedAncestor(p)) return skinner.globals[node]
        return worldOf(p) * skinner.pose[node].toMatrix()
    }

    /**
     * コライダーを付けるノードの、モデル空間の行列。前の [update] で揺れものが書いた骨（とその下のノード）は、そのとき書いた局所の姿勢で組み立てる。
     * VRChat は、ほかの揺れものの骨に付いたコライダーを、その骨の 1 フレーム前の位置で当てる（Unity で測った決まり。階層の順によらない）。
     * 揺れものが書いていないノードは、今の姿勢（[Skinner.globals]）
     */
    private fun colliderWorld(node: Int): Mat4 {
        colliderMemo[node]?.let { return it }
        var n = node
        while (n >= 0 && !lastWritten.containsKey(n)) n = avatar.nodes[n].parent
        val m = if (n < 0) {
            skinner.globals[node]
        } else {
            val p = avatar.nodes[node].parent
            val local = (lastWritten[node] ?: skinner.pose[node]).toMatrix()
            if (p < 0) local else colliderWorld(p) * local
        }
        colliderMemo[node] = m
        return m
    }

    private fun hasMovedAncestor(node: Int): Boolean {
        var n = node
        while (n >= 0) {
            if (moved.containsKey(n)) return true
            n = avatar.nodes[n].parent
        }
        return false
    }

    /** PhysBone 1 つ（[index] は springs.json の番号）。点は根元の骨・揺れる骨・末端の仮の骨で、親を子より先に、深さの順に並ぶ */
    private inner class Chain(val index: Int, val spring: Spring, roots: Set<Int>) {
        val rootNode = spring.root
        private val rootParent = avatar.nodes[rootNode].parent
        private val v11 = spring.version == PhysBoneVersion.V1_1

        /** ノードの番号。末端の仮の骨は -1 */
        private val node: IntArray
        val pointNodes: IntArray get() = node
        private val parent: IntArray

        /** 計算せずに親に付いて動く点（根元に鎖が複数あるときの根元の子と、長さがほとんど無い骨） */
        private val pinned: BooleanArray

        /** 骨の向きを決めるときに向く子（計算する子） */
        private var aim: Array<IntArray>

        /** 長さがほとんど無い骨を [pinned] に入れたか（最初のフレームで、モデル空間の長さを見て決める） */
        private var shaped = false
        val size: Int

        // 鎖の位置ごとの値（曲線を掛けたもの）
        private val pull: FloatArray
        private val keep: FloatArray
        private val stiffness: FloatArray
        private val gravity: FloatArray
        private val falloff: FloatArray
        private val immobile: FloatArray

        /** この [update] の最初の刻みで点の速さに足す、進む速さの変わり目（モデル空間） */
        private var kick = Vec3.ZERO
        private val radius: FloatArray
        private val stretch: FloatArray
        private val squish: FloatArray
        private val motion: FloatArray
        private val maxAngle: FloatArray
        private val maxPitch: FloatArray
        private val maxYaw: FloatArray
        private val limitRotation: Quat
        private val colliders: IntArray = spring.colliders

        // フレームごとに決めるもの
        private val lt: Array<Vec3>
        private val lr: Array<Quat>
        private val ls: Array<Vec3>
        private val animWorld: Array<Mat4>
        private val anim: Array<Vec3>
        private val scaleW: Array<Vec3>
        private val segLen: FloatArray
        private var parentRot = Quat.IDENTITY
        private var radiusScale = 1f

        // 点の状態
        private val pos: Array<Vec3>
        private val prev: Array<Vec3>

        /** 骨（親の点から点 k まで）の今の長さ ÷ 元の長さ */
        private val ratio: FloatArray

        /** 前の刻みの骨の向き（モデル空間。親が回っても回さない）。stiffness で保つ */
        private val held: Array<Vec3>

        /** 自分の・ほかの人の手と指・global のコライダーに当たるか（allowCollision。[touch] で決める） */
        var touchSelf = false
            private set
        private var touchOthers = false

        init {
            touch(spring.allowCollision)
        }

        fun touch(p: Permission) {
            touchSelf = p == Permission.ALL || p == Permission.SELF
            touchOthers = p == Permission.ALL || p == Permission.OTHERS
        }

        /** 深さ優先で並べたときに最後になる点（パラメーターの angle・stretch・squish に使う） */
        private val lastPoint: Int

        /** 点ごとの、その点までの骨が動かすメッシュの番号（クラスの説明の決め方。根元の 0 番は空） */
        private val meshes: Array<IntArray>

        /** 鎖のどの骨もメッシュを動かさない */
        private val bare: Boolean

        /** 掴んでいる点。掴んでいなければ -1 */
        private var grabPoint = -1
        private var grabTarget = Vec3.ZERO

        /** 鎖の長さを決める目標。[LENGTH_LAG] 刻み前のものから順に並べる */
        private val lengthTargets = Array(LENGTH_LAG + 1) { Vec3.ZERO }

        /** 根元から掴んでいる点までの点の番号 */
        private var grabPath = IntArray(0)
        private val onGrabPath: BooleanArray
        private val ikPos: Array<Vec3>

        /** FABRIK で置いた姿勢での、骨（親の点から点まで）の長さと、点の向き（掴んでいる点の手前まで） */
        private val ikLen: FloatArray
        private val ikRot: Array<Quat>
        private val grabMovement = spring.grabMovement.value.coerceIn(0f, 1f)

        var posed = false
            private set
        private val poseDir: Array<Vec3>
        private val poseRatio: FloatArray

        val grabbed: Boolean get() = grabPoint >= 0

        /** 直前の [update] で動かしたか（点の位置が使えるか） */
        val awake: Boolean get() = lastParent != null

        /** 置き直したときの、元の姿勢の向きと重力のなす角（gravityFalloff に使う） */
        private val restAngle: FloatArray
        private var lastParent: Mat4? = null

        // 骨の回転の覚え書き（刻みごとに stamp を進めて捨てる）
        private val rotMemo: Array<Quat>
        private val rotStamp: IntArray
        private var stamp = 0

        // コライダー（フレームごとにモデル空間で）
        private val shapeKind = arrayOfNulls<ColliderShape>(colliders.size)
        private val shapeOn = BooleanArray(colliders.size)
        private val shapeA = Array(colliders.size) { Vec3.ZERO }
        private val shapeB = Array(colliders.size) { Vec3.ZERO }
        private val shapeAxis = Array(colliders.size) { Vec3.UP }
        private val shapeRadius = FloatArray(colliders.size)

        init {
            val ignore = spring.ignore.toHashSet()
            val nodes = ArrayList<Int>()
            val parents = ArrayList<Int>()
            val depths = ArrayList<Int>()
            nodes += rootNode; parents += -1; depths += 0
            var i = 0
            while (i < nodes.size) {
                val n = nodes[i]
                if (n >= 0) {
                    val kids = avatar.nodes[n].children.filter { it !in ignore && it !in roots }
                    for (k in kids) { nodes += k; parents += i; depths += depths[i] + 1 }
                    if (kids.isEmpty() && spring.endpoint != null) { nodes += -1; parents += i; depths += depths[i] + 1 }
                }
                i++
            }
            size = nodes.size
            node = nodes.toIntArray()
            parent = parents.toIntArray()
            val rootKids = (1 until size).filter { parent[it] == 0 }
            val multi = rootKids.size >= 2
            pinned = BooleanArray(size) { k ->
                multi && parent[k] == 0 && when (spring.multiChild) {
                    MultiChild.IGNORE -> true
                    MultiChild.FIRST -> k != rootKids[0]
                    MultiChild.AVERAGE -> false
                }
            }
            aim = Array(size) { k -> (1 until size).filter { parent[it] == k && !pinned[it] }.toIntArray() }

            // 鎖の位置: 根元 0、末端 1。枝ごとに、その先のいちばん長い道で割る
            val height = IntArray(size)
            for (k in size - 1 downTo 1) height[parent[k]] = max(height[parent[k]], height[k] + 1)
            val t = FloatArray(size) { k -> if (depths[k] + height[k] == 0) 0f else depths[k].toFloat() / (depths[k] + height[k]) }
            fun v(value: SpringValue, k: Int) = value.value * (value.curve?.let { Curves.evaluate(it, t[k]) } ?: 1f)
            val advanced = spring.integration == Integration.ADVANCED
            pull = FloatArray(size) { v(spring.pull, it).coerceIn(0f, 1f) }
            // 1.0 の Advanced は、前の刻みからの動きを momentum × (1 － pull) だけ残す（Unity で測った決まり）
            keep = FloatArray(size) {
                val m = v(if (advanced) spring.momentum else spring.spring, it).coerceIn(0f, 1f)
                if (advanced && spring.version == PhysBoneVersion.V1_0) m * (1f - v(spring.pull, it).coerceIn(0f, 1f)) else m
            }
            stiffness = FloatArray(size) { if (advanced) v(spring.stiffness, it).coerceIn(0f, 1f) else 0f }
            gravity = FloatArray(size) { v(spring.gravity, it).coerceIn(-1f, 1f) }
            falloff = FloatArray(size) { v(spring.gravityFalloff, it).coerceIn(0f, 1f) }
            immobile = FloatArray(size) { v(spring.immobile, it).coerceIn(0f, 1f) }
            radius = FloatArray(size) { max(v(spring.radius, it), 0f) }
            stretch = FloatArray(size) { max(v(spring.maxStretch, it), 0f) }
            squish = FloatArray(size) { v(spring.maxSquish, it).coerceIn(0f, 1f) }
            motion = FloatArray(size) { if (v11) v(spring.stretchMotion, it).coerceIn(0f, 1f) else 0f }
            val limit = spring.limit
            maxAngle = FloatArray(size) { if (limit == null) PI_F else radians(v(limit.maxAngle, it)) }
            maxPitch = FloatArray(size) { if (limit == null) PI_F else radians(v(limit.maxPitch, it)) }
            maxYaw = FloatArray(size) { if (limit == null) PI_F else radians(v(limit.maxYaw, it)) }
            limitRotation = limit?.let { UnitySpace.eulerToQuat(it.rotation.x, it.rotation.y, it.rotation.z) } ?: Quat.IDENTITY

            lt = Array(size) { Vec3.ZERO }
            lr = Array(size) { Quat.IDENTITY }
            ls = Array(size) { Vec3.ONE }
            animWorld = Array(size) { Mat4.identity() }
            anim = Array(size) { Vec3.ZERO }
            scaleW = Array(size) { Vec3.ONE }
            segLen = FloatArray(size)
            pos = Array(size) { Vec3.ZERO }
            prev = Array(size) { Vec3.ZERO }
            ratio = FloatArray(size) { 1f }
            held = Array(size) { Vec3.UP }
            var last = 0
            while (true) {
                val kids = (1 until size).filter { parent[it] == last }
                if (kids.isEmpty()) break
                last = kids.last()
            }
            lastPoint = last
            onGrabPath = BooleanArray(size)
            ikPos = Array(size) { Vec3.ZERO }
            ikLen = FloatArray(size)
            ikRot = Array(size) { Quat.IDENTITY }
            poseDir = Array(size) { Vec3.UP }
            poseRatio = FloatArray(size) { 1f }
            restAngle = FloatArray(size)
            rotMemo = Array(size) { Quat.IDENTITY }
            rotStamp = IntArray(size) { -1 }
            meshes = Array(size) { k ->
                if (k == 0) return@Array IntArray(0)
                val bits = BitSet()
                if (node[k] >= 0) belowMeshes[node[k]]?.let { bits.or(it) }
                ownMeshes[node[parent[k]]]?.let { bits.or(it) }
                bits.stream().toArray()
            }
            bare = meshes.all { it.isEmpty() }
        }

        /** このフレームは動かさない。次に動かすときは点を置き直す */
        fun sleep() {
            lastParent = null
            // 止まった揺れものは掴めない（ポーズはそのまま）
            grabPoint = -1
            onGrabPath.fill(false)
        }

        /**
         * 点 k までの骨を選べるか。親に付いて動く点と、先（点 k）の半径が 0 の骨は選ばない（根元側だけ 0 の骨は、点 k の球として選ぶ。[pick]）。
         * [shown] があれば見えるメッシュを動かす骨だけ（鎖がメッシュを 1 つも動かさないなら、ギミックを動かす揺れものだけ）
         */
        private fun selectable(k: Int, shown: ((Int) -> Boolean)?): Boolean {
            if (pinned[k] || radius[k] * radiusScale <= 0f) return false
            if (shown == null) return true
            if (bare) return drivesGimmick(index)
            return meshes[k].any { shown(it) }
        }

        /**
         * 点 k までの骨の、掴むときの形の根元側の端と、その半径。根元の点の半径が 0 なら、点 k を中心にした点 k の半径の球
         * （根元から点 k までの先細りの形にはならない。VRChat を Unity で動かして測った決まり）
         */
        private fun grabStart(k: Int): Pair<Vec3, Float> {
            val r0 = radius[parent[k]] * radiusScale
            return if (r0 > 0f) pos[parent[k]] to r0 else pos[k] to radius[k] * radiusScale
        }

        fun pick(a: Vec3, b: Vec3, shown: ((Int) -> Boolean)?): SpringPick? {
            if (grabbed || !awake) return null
            var best: SpringPick? = null
            for (k in 1 until size) {
                if (!selectable(k, shown)) continue
                val (from, r0) = grabStart(k)
                val r1 = radius[k] * radiusScale
                val (s, t) = closest(a, b, from, pos[k])
                val onRay = a + (b - a) * s
                val onBone = from + (pos[k] - from) * t
                val d = (onRay - onBone).length()
                if (d >= r0 + (r1 - r0) * t) continue
                if (best == null || d < best.distance) best = SpringPick(index, k, onRay, if (spring.snapToHand) Vec3.ZERO else pos[k] - onRay, d)
            }
            return best
        }

        fun gap(a: Vec3, b: Vec3, shown: ((Int) -> Boolean)?): Float {
            if (grabbed || !awake) return Float.POSITIVE_INFINITY
            var best = Float.POSITIVE_INFINITY
            for (k in 1 until size) {
                if (!selectable(k, shown)) continue
                val (from, r0) = grabStart(k)
                val r1 = radius[k] * radiusScale
                val (s, t) = closest(a, b, from, pos[k])
                val d = (a + (b - a) * s - (from + (pos[k] - from) * t)).length() - (r0 + (r1 - r0) * t)
                if (d < best) best = d
            }
            return best
        }

        fun pickable(shown: ((Int) -> Boolean)?): Boolean = !grabbed && awake && (1 until size).any { selectable(it, shown) }

        fun allMeshes(): IntArray = meshes.flatMap { it.asIterable() }.distinct().sorted().toIntArray()

        fun forEachPoint(out: (point: Vec3, radius: Float) -> Unit) {
            if (!awake) return
            for (k in 0 until size) out(pos[k], radius[k] * radiusScale)
        }

        fun grab(point: Int, target: Vec3): Boolean {
            if (grabbed || point !in 1 until size || pinned[point]) return false
            val path = ArrayList<Int>()
            var k = point
            while (k >= 0) {
                path += k
                k = parent[k]
            }
            grabPath = path.reversed().toIntArray()
            onGrabPath.fill(false)
            for (n in grabPath) onGrabPath[n] = true
            // 長さは、掴む前の骨の先の位置から目標へ遅れて付いていく
            lengthTargets.fill(if (awake) pos[point] else target)
            grabPoint = point
            grabTarget = target
            return true
        }

        fun moveGrab(target: Vec3) {
            if (grabbed) grabTarget = target
        }

        fun release(pose: Boolean): SpringPose? {
            if (!grabbed) return null
            grabPoint = -1
            onGrabPath.fill(false)
            if (!pose) {
                posed = false
                return null
            }
            stamp++
            for (k in 1 until size) {
                val d = (pos[k] - pos[parent[k]]).normalized()
                poseDir[k] = if (d == Vec3.ZERO) poseDir[k] else base(parent[k]).conjugate().rotate(d).normalized()
                poseRatio[k] = ratio[k]
            }
            posed = true
            return SpringPose(poseDir.copyOf(), poseRatio.copyOf())
        }

        fun setPose(pose: SpringPose?) {
            if (pose == null) {
                posed = false
                return
            }
            if (pose.directions.size != size || pose.ratios.size != size) return
            for (k in 1 until size) {
                poseDir[k] = pose.directions[k].normalized().takeIf { it != Vec3.ZERO } ?: Vec3.UP
                poseRatio[k] = pose.ratios[k].coerceIn(1f - squish[k], 1f + stretch[k])
            }
            posed = true
        }

        fun parameters(out: (spring: Int, grabbed: Boolean, posed: Boolean, angle: Float, stretch: Float, squish: Float) -> Unit) {
            val now = pos[lastPoint] - pos[0]
            val rest = anim[lastPoint] - anim[0]
            val angle = if (now.length() < 1e-7f || rest.length() < 1e-7f) 0f else angle(now, rest) / PI_F
            var length = 0f
            var restLength = 0f
            var lo = 0f
            var hi = 0f
            var k = lastPoint
            while (k > 0) {
                val l = segLen[k]
                length += l * ratio[k]
                restLength += l
                lo += l * (1f - squish[k])
                hi += l * (1f + stretch[k])
                k = parent[k]
            }
            val stretched = if (length > restLength && hi > restLength) ((length - restLength) / (hi - restLength)).coerceIn(0f, 1f) else 0f
            val squished = if (length < restLength && lo < restLength) ((restLength - length) / (restLength - lo)).coerceIn(0f, 1f) else 0f
            out(index, grabbed, posed, angle.coerceIn(0f, 1f), stretched, squished)
        }

        /** [free] が null なら点を置き直す */
        /** [kick] は進む速さの変わり目（モデル空間）。最初の刻みで、immobile で打ち消した残りを点の速さに足す */
        fun update(free: Mat4?, turn: Mat4?, down: Vec3, steps: Int, kick: Vec3) {
            this.kick = kick
            val parentWorld = if (rootParent < 0) Mat4.identity() else worldOf(rootParent)
            parentRot = parentWorld.rotation()
            prepare(parentWorld)
            if (!shaped) {
                // 長さがほとんど無い骨は向きが決まらないので、計算せずに親に付いて動かす
                for (k in 1 until size) if (segLen[k] < MIN_LENGTH) pinned[k] = true
                aim = Array(size) { k -> (1 until size).filter { parent[it] == k && !pinned[it] }.toIntArray() }
                shaped = true
            }
            val last = lastParent
            if (free == null || turn == null || last == null) {
                for (k in 0 until size) {
                    pos[k] = anim[k]
                    prev[k] = anim[k]
                    ratio[k] = 1f
                    if (k == 0) continue
                    held[k] = (anim[k] - anim[parent[k]]).normalized().takeIf { it != Vec3.ZERO } ?: Vec3.UP
                    restAngle[k] = angle(anim[k] - anim[parent[k]], down)
                }
            } else {
                // 前のフレームからの動き。immobile の割合だけ、根元の親（world なら移動だけ）に付いていく
                val follow = if (spring.immobileType == ImmobileType.ALL_MOTION) parentWorld * last.inverse() else turn
                for (k in 1 until size) {
                    val h = carry(pos[k] + held[k], free, follow, immobile[k]) - carry(pos[k], free, follow, immobile[k])
                    if (h.length() > 1e-7f) held[k] = h.normalized()
                    pos[k] = carry(pos[k], free, follow, immobile[k])
                    prev[k] = carry(prev[k], free, follow, immobile[k])
                }
            }
            lastParent = parentWorld
            pos[0] = anim[0]
            prev[0] = anim[0]
            shapes()
            repeat(steps) {
                step(down)
                this.kick = Vec3.ZERO
            }
            settle()
            write()
        }

        /** 使う局所の姿勢（isAnimated でなければ初期姿勢）と、アニメーションどおりの位置・各軸の拡大率・骨の長さ */
        private fun prepare(parentWorld: Mat4) {
            for (k in 0 until size) {
                val n = node[k]
                if (n >= 0) {
                    val tr = if (spring.isAnimated) skinner.pose[n] else avatar.nodes[n].rest
                    lt[k] = tr.t; lr[k] = tr.r; ls[k] = tr.s
                    val world = (if (k == 0) parentWorld else animWorld[parent[k]]) * tr.toMatrix()
                    animWorld[k] = world
                    anim[k] = world.translation()
                    scaleW[k] = world.scale()
                } else {
                    lt[k] = spring.endpoint!!
                    anim[k] = animWorld[parent[k]].transformPoint(lt[k])
                }
                if (k > 0) segLen[k] = (anim[k] - anim[parent[k]]).length()
            }
            radiusScale = (scaleW[0].x + scaleW[0].y + scaleW[0].z) / 3f
        }

        private fun shapes() {
            for ((k, index) in colliders.withIndex()) {
                val c = avatar.springs.colliders[index]
                shapeOn[k] = colliderEnabled(index)
                val m = colliderWorld(c.node)
                val s = m.scale()
                val scale = (s.x + s.y + s.z) / 3f
                val center = m.transformPoint(c.position)
                val axis = (m.rotation() * c.rotation).rotate(Vec3.UP).normalized()
                val r = c.radius * scale
                shapeKind[k] = c.shape
                // 平面に insideBounds は効かない（裏返すと、保存された姿勢のまま置いた骨が最初のフレームで反対側へ飛ぶアバターがある）
                shapeAxis[k] = axis
                shapeRadius[k] = r
                val half = if (c.shape == ColliderShape.CAPSULE) max(c.height * scale / 2f - r, 0f) else 0f
                shapeA[k] = center - axis * half
                shapeB[k] = center + axis * half
            }
        }

        /** 骨の向き。向く子があれば、元の姿勢の向きから子の点の向きへ回す */
        private fun rot(k: Int): Quat {
            if (rotStamp[k] == stamp) return rotMemo[k]
            val base = base(k)
            var r = base
            val kids = aim[k]
            if (kids.isNotEmpty()) {
                var rest = Vec3.ZERO
                var now = Vec3.ZERO
                for (c in kids) {
                    rest += base.rotate(mul(scaleW[k], lt[c])).normalized()
                    now += (pos[c] - pos[k]).normalized()
                }
                if (rest.length() > 1e-6f && now.length() > 1e-6f) r = (Quat.fromTo(rest, now) * base).normalized()
            }
            rotMemo[k] = r
            rotStamp[k] = stamp
            return r
        }

        /** 親の（計算した）向きに、骨の局所の回転を重ねたもの。点の元の姿勢の向きはこれで決まる */
        private fun base(k: Int): Quat = (if (k == 0) parentRot else rot(parent[k])) * lr[k]

        private fun step(down: Vec3) {
            stamp++
            val grabbing = grabbed
            if (grabbing) solveGrab()
            for (k in 1 until size) {
                val p = parent[k]
                val bp = pos[p]
                if (pinned[k]) {
                    pos[k] = bp + rot(p).rotate(mul(scaleW[p], lt[k]))
                    prev[k] = pos[k]
                    continue
                }
                val base = base(p)
                val len = segLen[k]
                // ポーズしていれば、ポーズの向きと長さが元の姿勢の代わり。掴んでいる骨までの鎖は、FABRIK で置いた姿勢での親の骨から見た向きと長さが代わり
                var restDir = if (posed) base.rotate(poseDir[k]).normalized() else base.rotate(mul(scaleW[p], lt[k])).normalized()
                var rest = if (posed) len * poseRatio[k] else len
                val onPath = grabbing && onGrabPath[k]
                if (onPath) {
                    val ikDir = (ikPos[k] - ikPos[p]).normalized()
                    if (ikDir != Vec3.ZERO) restDir = if (p == 0) ikDir else (rot(parent[p]) * ikRot[parent[p]].conjugate()).rotate(ikDir).normalized()
                    rest = ikLen[k]
                }
                val cur = pos[k]
                // gravityFalloff: 置き直したときより重力に対して傾くほど、重力が戻る（90° で全部）。ポーズの間と、掴んでいる骨までの鎖には重力が効かない
                val tilt = min(abs(angle(restDir, down) - restAngle[k]) / HALF_PI, 1f)
                val g = if (posed || onPath) 0f else gravity[k] * (1f - falloff[k] * (1f - tilt))
                // 1.1 の重力は、向かう先を下（負なら上）へ g の割合だけ倒す。1.0 は力として足す
                val targetDir = if (v11 && g != 0f) towards(restDir, if (g > 0f) down else -down, abs(g)) else restDir
                val target = bp + targetDir * rest
                // 進む速さの変わり目は、immobile で打ち消した残りを点の速さに足す
                var next = cur + (cur - prev[k] + kick * (1f - immobile[k])) * keep[k] + (target - cur) * pull[k]
                if (!v11 && g != 0f) next += down * (g * len)
                // stiffness: 前の刻みの骨の向き（親が回っても回さない）を保つ（動きを抑える）。動かした位置と前の向きの位置を 1 : stiffness で混ぜる（Unity で測った決まり）
                if (stiffness[k] > 0f) next = lerp(next, bp + held[k] * rest, stiffness[k] / (1f + stiffness[k]))
                next = limit(k, p, base, bp, next)
                var length = lengthAfterMotion(k, len * ratio[k], (next - bp).length(), rest)
                var d = (next - bp).normalized()
                if (d == Vec3.ZERO) d = targetDir
                if (onPath && grabMovement > 0f) {
                    // 掴んでいる骨までの鎖は、動かしたあと、上の向きと長さの位置へ grabMovement の割合だけ寄せて、長さを収め直す
                    val q = limit(k, p, base, bp, lerp(bp + d * length, bp + restDir * rest, grabMovement))
                    val e = q - bp
                    val el = e.length()
                    if (el > 1e-7f) {
                        d = e * (1f / el)
                        length = el.coerceIn(len * (1f - squish[k]), len * (1f + stretch[k]))
                    }
                }
                // 押し出すのは 1 刻みに 1 回（長さに戻すと少し入り込むが、VRChat も同じ）。押されて縮む（伸びる）ことは stretchMotion によらない
                val pushed = collide(k, p, bp, bp + d * length, length)
                val e = pushed - bp
                val el = e.length()
                if (el > 1e-7f) {
                    d = e * (1f / el)
                    length = el.coerceIn(len * (1f - squish[k]), len * (1f + stretch[k]))
                }
                prev[k] = cur
                pos[k] = bp + d * length
                ratio[k] = if (len > 0f) length / len else 1f
                held[k] = d
            }
        }

        /**
         * 根元から掴んでいる点までの鎖を、目標へ届くように置く（[ikPos]）。長さの合計は根元から目標までの距離を最小と最大に収めたもので、
         * 骨ごとには伸び縮みできる分に比例して配る（どの骨も同じ割合なら、元の長さに比例する）。
         * 長さに使う目標は [LENGTH_LAG] 刻み前のもの（VRChat でも長さは目標より遅れて変わり、伸ばす途中の曲がり方がこれで 0.1 mm ほどまで合う）。
         * FABRIK は先から根元へ、根元から先へを 1 回とし、骨の先が目標から [margin] より近くなるまで最大 [FABRIK_ITERATIONS] 回。今の位置から始める
         */
        private fun solveGrab() {
            val path = grabPath
            val n = path.size - 1
            var rest = 0f
            var lo = 0f
            var hi = 0f
            var up = 0f
            var downward = 0f
            for (i in 1..n) {
                val k = path[i]
                val l = segLen[k]
                rest += l
                lo += l * (1f - squish[k])
                hi += l * (1f + stretch[k])
                up += l * stretch[k]
                downward += l * squish[k]
            }
            val root = pos[0]
            for (i in 0 until LENGTH_LAG) lengthTargets[i] = lengthTargets[i + 1]
            lengthTargets[LENGTH_LAG] = grabTarget
            val total = ((if (grabMovement >= 1f) lengthTargets[0] else grabTarget) - root).length().coerceIn(lo, hi)
            val lengths = FloatArray(n + 1)
            for (i in 1..n) {
                val k = path[i]
                val l = segLen[k]
                lengths[i] = when {
                    total > rest && up > 0f -> l + (total - rest) * (l * stretch[k] / up)
                    total < rest && downward > 0f -> l - (rest - total) * (l * squish[k] / downward)
                    else -> l
                }
            }
            val pts = Array(n + 1) { pos[path[it]] }
            fun toward(from: Vec3, to: Vec3, length: Float, fallback: Vec3): Vec3 {
                val d = (to - from).normalized()
                return from + (if (d == Vec3.ZERO) fallback else d) * length
            }
            for (iteration in 0 until FABRIK_ITERATIONS) {
                pts[n] = grabTarget
                for (i in n - 1 downTo 0) pts[i] = toward(pts[i + 1], pts[i], lengths[i + 1], Vec3.UP)
                pts[0] = root
                for (i in 1..n) pts[i] = toward(pts[i - 1], pts[i], lengths[i], -Vec3.UP)
                if ((pts[n] - grabTarget).length() < margin) break
            }
            for (i in path.indices) {
                ikPos[path[i]] = pts[i]
                ikLen[path[i]] = lengths[i]
            }
            // その姿勢での点の向き（rot と同じく、元の姿勢の向きから次の点への向きへ回したもの）
            for (i in 0 until n) {
                val j = path[i]
                val ikBase = (if (j == 0) parentRot else ikRot[parent[j]]) * lr[j]
                val restDir = ikBase.rotate(mul(scaleW[j], lt[path[i + 1]])).normalized()
                val now = (pts[i + 1] - pts[i]).normalized()
                ikRot[j] = if (restDir != Vec3.ZERO && now != Vec3.ZERO) (Quat.fromTo(restDir, now) * ikBase).normalized() else ikBase
            }
        }

        /**
         * 自由に動かした点と親の点の距離 [f] から、骨の新しい長さを決める（今の長さ [current]、戻る先の長さ [rest]）。
         * 1.1: [rest] へ戻る向きはそのまま使い、[rest] を越える分と、[rest] から離れる向きは stretchMotion の割合だけ使う。
         * 1.0: stretchMotion は効かず、刻みごとに 1 − pull ÷ 2 の割合で [rest] へ戻る。どちらも最小と最大に収める
         */
        private fun lengthAfterMotion(k: Int, current: Float, f: Float, rest: Float): Float {
            val len = segLen[k]
            val lo = len * (1f - squish[k])
            val hi = len * (1f + stretch[k])
            if (hi <= lo) return len
            val s = motion[k]
            val next = if (v11) {
                if ((f - current) * (rest - current) > 0f) {
                    if (abs(f - current) <= abs(rest - current)) f else rest + (f - rest) * s
                } else {
                    current + (f - current) * s
                }
            } else {
                rest + (current - rest) * (1f - pull[k] / 2f)
            }
            return next.coerceIn(lo, hi)
        }

        /** 根元が動いたあとの、付いて動く点の位置と骨の長さを直す（刻みのないフレームでも） */
        private fun settle() {
            stamp++
            for (k in 1 until size) {
                val p = parent[k]
                val bp = pos[p]
                if (pinned[k]) {
                    pos[k] = bp + rot(p).rotate(mul(scaleW[p], lt[k]))
                    prev[k] = pos[k]
                    continue
                }
                var d = (pos[k] - bp).normalized()
                val base = base(p)
                if (d == Vec3.ZERO) d = base.rotate(mul(scaleW[p], lt[k])).normalized()
                val fixed = bp + d * (segLen[k] * ratio[k])
                prev[k] += fixed - pos[k]
                pos[k] = fixed
                held[k] = d
            }
        }

        private fun write() {
            stamp++
            for (k in 0 until size) {
                val n = node[k]
                if (n < 0) continue
                val r = rot(k)
                val parentR = if (k == 0) parentRot else rot(parent[k])
                skinner.pose[n] = Transform(lt[k] * ratio[k], (parentR.conjugate() * r).normalized(), ls[k])
                written[n] = skinner.pose[n]
                moved[n] = Mat4.fromTRS(pos[k], r, scaleW[k])
            }
        }

        /**
         * 曲がる範囲に収める。範囲の基準は、親の骨の元の姿勢で骨が向く向きを +Y とし、limit.rotation（Unity と同じ Z→X→Y の順）で回したもの。
         * angle は +Y の周りの円すい、hinge は X に垂直な面（YZ 面）の中の扇形、polar は YZ 面の角（縦）と YX 面の角（横）
         */
        private fun limit(k: Int, p: Int, base: Quat, bp: Vec3, next: Vec3): Vec3 {
            val type = spring.limit?.type ?: return next
            if (type == LimitType.NONE) return next
            val frame = base * Quat.fromTo(Vec3.UP, mul(scaleW[p], lt[k])) * limitRotation
            val local = frame.conjugate().rotate(next - bp)
            val len = local.length()
            if (len < 1e-7f) return next
            val u = local * (1f / len)
            val clamped = when (type) {
                LimitType.ANGLE -> cone(u, maxAngle[k])
                LimitType.HINGE -> {
                    val h = Vec3(0f, u.y, u.z)
                    cone(if (h.length() < 1e-6f) Vec3.UP else h.normalized(), maxAngle[k])
                }
                LimitType.POLAR -> polar(u, maxPitch[k], maxYaw[k])
                LimitType.NONE -> u
            }
            return bp + frame.rotate(clamped) * len
        }

        /**
         * コライダーから押し出す。骨は親から点までのカプセル（コライダーが bonesAsSphere なら点の球）。
         * 親の端がもうコライダーの中にあるとき（髪の根元が頭の中にあるなど）は、骨を回しても抜けないので、点の球だけで見る。
         * 骨の途中が当たったときも、当たったところを押し出す分だけ点を動かす。
         * insideBounds（内側に閉じ込める）は、点の球だけを見て、芯からの距離をコライダーの半径 － 点の半径までにする（点の半径のほうが大きければ芯の反対側まで）。
         * どれも Unity で測った決まり。平面は、骨の長さを保ったまま、先が平面の上に出るところまで骨を回す
         */
        private fun collide(k: Int, p: Int, bp: Vec3, next: Vec3, len: Float): Vec3 {
            var q = next
            val r = radius[k] * radiusScale
            val rootR = radius[p] * radiusScale
            for (c in colliders.indices) {
                if (!shapeOn[c]) continue
                val kind = shapeKind[c]
                if (kind == ColliderShape.PLANE) {
                    q = abovePlane(bp, q, len, shapeA[c], shapeAxis[c], r)
                    continue
                }
                val collider = avatar.springs.colliders[colliders[c]]
                if (collider.insideBounds) {
                    val core = shapeA[c] + (shapeB[c] - shapeA[c]) * closest(q, q, shapeA[c], shapeB[c]).second
                    val away = q - core
                    val dist = away.length()
                    val most = shapeRadius[c] - r
                    if (dist <= most) continue
                    q = if (dist > 1e-6f) core + away * (most / dist) else core
                    continue
                }
                val rootCore = shapeA[c] + (shapeB[c] - shapeA[c]) * closest(bp, bp, shapeA[c], shapeB[c]).second
                val rootDist = (bp - rootCore).length()
                val rootStuck = rootDist < shapeRadius[c] + rootR
                var s = 1f
                var t = closest(q, q, shapeA[c], shapeB[c]).second
                if (!collider.bonesAsSphere && !rootStuck) {
                    val st = closest(bp, q, shapeA[c], shapeB[c])
                    s = st.first
                    t = st.second
                }
                val point = bp + (q - bp) * s
                val core = shapeA[c] + (shapeB[c] - shapeA[c]) * t
                val away = point - core
                val dist = away.length()
                val least = shapeRadius[c] + r
                if (dist >= least) continue
                val n = if (dist > 1e-6f) away * (1f / dist) else (q - bp).normalized().takeIf { it != Vec3.ZERO } ?: Vec3.UP
                q += n * (least - dist)
            }
            // 手と指・global のコライダー（allowCollision が許すものだけ）
            if (touchSelf) for (cap in selfCapsules) q = pushOut(bp, q, r, rootR, cap)
            if (touchOthers) for (cap in others) q = pushOut(bp, q, r, rootR, cap)
            return q
        }

        /** カプセルの外へ押し出す（insideBounds でも bonesAsSphere でもないコライダーと同じ） */
        private fun pushOut(bp: Vec3, q: Vec3, r: Float, rootR: Float, cap: SpringCapsule): Vec3 {
            val a = cap.a
            val b = cap.b
            val rootCore = a + (b - a) * closest(bp, bp, a, b).second
            val rootStuck = (bp - rootCore).length() < cap.radius + rootR
            var s = 1f
            var t = closest(q, q, a, b).second
            if (!rootStuck) {
                val st = closest(bp, q, a, b)
                s = st.first
                t = st.second
            }
            val away = bp + (q - bp) * s - (a + (b - a) * t)
            val dist = away.length()
            val least = cap.radius + r
            if (dist >= least) return q
            val n = if (dist > 1e-6f) away * (1f / dist) else (q - bp).normalized().takeIf { it != Vec3.ZERO } ?: Vec3.UP
            return q + n * ((least - dist) / max(s, 0.5f))
        }
    }

    companion object {
        /** 計算の刻み（秒） */
        const val STEP = 1f / 60f

        /** すべての揺れものを動かす */
        val ALL: (Int) -> Boolean = { true }

        /** 1 フレームに進める刻みの数の上限。重いフレームが続いても計算が積もらないように */
        const val MAX_STEPS = 8

        /** これより遠くへ 1 フレームで動いたら、瞬間移動として点を置き直す（ブロック） */
        const val TELEPORT = 8f

        /**
         * アバターが進む動きのうち、点を世界に止めて慣性にする割合の既定値。0 なら同じ速さで歩くあいだは風を受けない。
         * Minecraft は歩く速さ（4.317 m/s）が人の歩く速さ（約 1.4 m/s）の約 3 倍あり、元の計算のままだと、遅れが根元から積み重なる長い鎖ほど
         * 前から強い風を受けたようになびく。0.1 は、歩くあいだ少しだけなびく強さ（0・0.1・0.2・0.25 を絵で比べて選んだ）
         */
        const val HEADWIND = 0.1f

        /** これより短い骨（m）は向きが決まらないので計算しない */
        const val MIN_LENGTH = 1e-4f

        /** FABRIK の回数の上限と、止める距離（m）。VRChat SDK の値 */
        const val FABRIK_ITERATIONS = 16
        const val FABRIK_MARGIN = 0.01f

        /** 手と指のコライダーの大きさの上限（m）。半径はこの半分まで、長さはこれまで（VRChat の COLLIDER_MAX_SIZE） */
        const val HAND_MAX_SIZE = 6f

        /** 掴んだ鎖の長さが目標に遅れる刻みの数 */
        const val LENGTH_LAG = 2

        private val DOWN = Vec3(0f, -1f, 0f)
        private const val PI_F = PI.toFloat()
        private const val HALF_PI = (PI / 2).toFloat()

        private fun radians(deg: Float) = deg * (PI_F / 180f)

        private fun uniform(s: Float) = Vec3(s, s, s)

        private fun mul(a: Vec3, b: Vec3) = Vec3(a.x * b.x, a.y * b.y, a.z * b.z)

        private fun lerp(a: Vec3, b: Vec3, t: Float) = a + (b - a) * t

        /**
         * 根元 [bp] から長さ [len] の骨の先 [q] が、点 [point] を通り法線 [n] の平面から [r] 以上離れるように、
         * 骨の向きをいちばん小さく回す（届かないときは法線の向きにする）
         */
        private fun abovePlane(bp: Vec3, q: Vec3, len: Float, point: Vec3, n: Vec3, r: Float): Vec3 {
            if ((q - point).dot(n) >= r || len < 1e-7f) return q
            val h = (r - (bp - point).dot(n)) / len
            if (h >= 1f) return bp + n * len
            val d = (q - bp).normalized()
            var side = d - n * d.dot(n)
            if (side.length() < 1e-6f) side = n.cross(if (kotlin.math.abs(n.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 0f, 1f))
            side = side.normalized()
            return bp + (n * h + side * kotlin.math.sqrt(1f - h * h)) * len
        }

        private fun carry(p: Vec3, free: Mat4, follow: Mat4, t: Float) = lerp(free.transformPoint(p), follow.transformPoint(p), t)

        private fun angle(a: Vec3, b: Vec3): Float {
            val la = a.length()
            val lb = b.length()
            if (la < 1e-8f || lb < 1e-8f) return 0f
            return acos((a.dot(b) / (la * lb)).coerceIn(-1f, 1f))
        }

        /** [from] を [to] へ [t] の割合だけ倒した向き */
        private fun towards(from: Vec3, to: Vec3, t: Float): Vec3 =
            Quat.slerp(Quat.IDENTITY, Quat.fromTo(from, to), t.coerceIn(0f, 1f)).rotate(from).normalized()

        /** +Y の周りの円すい（半角 [max]）に収める */
        private fun cone(u: Vec3, max: Float): Vec3 {
            if (acos(u.y.coerceIn(-1f, 1f)) <= max) return u
            var axis = Vec3.UP.cross(u)
            if (axis.length() < 1e-6f) axis = Vec3(1f, 0f, 0f)
            return Quat.axisAngle(axis, max).rotate(Vec3.UP)
        }

        /** 縦（YZ 面、X の周り）と横（YX 面、Z の周り）の角をそれぞれ収める */
        private fun polar(u: Vec3, maxPitch: Float, maxYaw: Float): Vec3 {
            val pitch = atan2(u.z, u.y)
            val yaw = asin(u.x.coerceIn(-1f, 1f))
            val p = pitch.coerceIn(-maxPitch, maxPitch)
            val y = yaw.coerceIn(-maxYaw, maxYaw)
            if (p == pitch && y == yaw) return u
            return Vec3(sin(y), cos(y) * cos(p), cos(y) * sin(p))
        }

        /**
         * 線分 a0–a1 と b0–b1 のいちばん近い点の位置（それぞれ 0..1）。
         * 片方が点（両端が同じ）でもよい
         */
        private fun closest(a0: Vec3, a1: Vec3, b0: Vec3, b1: Vec3): Pair<Float, Float> {
            val d1 = a1 - a0
            val d2 = b1 - b0
            val r = a0 - b0
            val a = d1.dot(d1)
            val e = d2.dot(d2)
            val f = d2.dot(r)
            if (a <= EPS && e <= EPS) return 0f to 0f
            if (a <= EPS) return 0f to (f / e).coerceIn(0f, 1f)
            val c = d1.dot(r)
            if (e <= EPS) return (-c / a).coerceIn(0f, 1f) to 0f
            val b = d1.dot(d2)
            val denom = a * e - b * b
            var s = if (denom > EPS) ((b * f - c * e) / denom).coerceIn(0f, 1f) else 0f
            var t = (b * s + f) / e
            if (t < 0f) {
                t = 0f
                s = (-c / a).coerceIn(0f, 1f)
            } else if (t > 1f) {
                t = 1f
                s = ((b - c) / a).coerceIn(0f, 1f)
            }
            return s to t
        }

        /** ノードごとに、そのノードが動かすメッシュ。スキンのあるメッシュは頂点の重みが 0 より大きい骨、スキンの無いメッシュはそれを持つノード */
        private fun meshesByNode(avatar: Avatar): Array<BitSet?> {
            val out = arrayOfNulls<BitSet>(avatar.nodes.size)
            fun mark(node: Int, mesh: Int) {
                if (node !in out.indices) return
                (out[node] ?: BitSet().also { out[node] = it }).set(mesh)
            }
            for ((m, mesh) in avatar.meshes.withIndex()) {
                val skin = avatar.skins.getOrNull(mesh.skin)
                if (skin == null) {
                    mark(mesh.node, m)
                    continue
                }
                val used = BooleanArray(skin.joints.size)
                for (p in mesh.primitives) {
                    val j = p.joints ?: continue
                    val w = p.weights ?: continue
                    for (i in 0 until min(j.size, w.size)) if (w[i] > 0f && j[i] in used.indices) used[j[i]] = true
                }
                for (i in used.indices) if (used[i]) mark(skin.joints[i], m)
            }
            return out
        }

        /** ノードごとに、そのノードとその下のノードが動かすメッシュ（[Avatar.nodeOrder] は親が先なので、後ろから順に子の分を足す） */
        private fun below(avatar: Avatar, own: Array<BitSet?>): Array<BitSet?> {
            val out = arrayOfNulls<BitSet>(avatar.nodes.size)
            for (i in avatar.nodeOrder.indices.reversed()) {
                val n = avatar.nodeOrder[i]
                var bits = own[n]?.clone() as BitSet?
                for (c in avatar.nodes[n].children) {
                    val sub = out.getOrNull(c) ?: continue
                    bits = (bits ?: BitSet()).also { it.or(sub) }
                }
                out[n] = bits
            }
            return out
        }

        private const val EPS = 1e-12f
    }
}

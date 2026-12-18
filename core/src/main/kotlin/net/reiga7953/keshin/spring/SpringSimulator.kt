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
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.skin.Skinner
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
 * 揺れもの（springs.json）を動かす。VRChat の PhysBone の公開されている説明をもとにした、Keshin 独自の計算
 * （設計書「揺れものの計算」）。
 *
 * - 骨の位置を点として、60 Hz の固定の刻みで進める。点は「元の姿勢の向き」へ pull で引かれ、前の動きを spring（momentum）の割合で残す
 * - 計算はモデル空間で行う。アバターが世界の中で動いた分は、[Placement] の差から点を逆に動かして慣性にし、immobile の割合だけ打ち消す
 * - 1 フレームの終わりに、点へ向くように骨の回転を決めて [Skinner.pose] に書く（骨の長さは変えない）
 *
 * 根元が別の揺れものの中にあるときは、外側を先に計算し、その結果の上に内側を載せる。
 * 外側の鎖は、内側の根元から先を含まない（PhysBone の ignoreOtherPhysBones と同じ）。
 * 内側が止まっていても、外側の鎖の切り方は変えない。
 *
 * 揺れものは [update] の active で止められる（部品が無効なときや、部品を持つ物体が隠れているとき）。
 * 止まった鎖は骨を書かないので、骨はアニメーションの姿勢のままになる。動き出すときは点を今の姿勢に置き直す。
 * 同じ根元の揺れものがいくつかあれば、動かせるもののうち最初の 1 つだけを動かす。
 *
 * 伸び縮み（maxStretch・maxSquish・stretchMotion）は、VRChat を Unity で動かして測った決まり（設計書「揺れものの掴む・伸び縮み・ポーズ」）。
 * 骨の長さは元の長さとの比で持ち、骨を書くときに局所の位置をその比だけ伸ばす。
 */
class SpringSimulator(private val avatar: Avatar, private val skinner: Skinner) {
    private val chains: List<Chain>
    private var placement: Placement? = null
    private var accumulator = 0f

    /** このフレームに動かした骨のモデル空間の姿勢。入れ子の揺れものとコライダーの位置に使う */
    private val moved = HashMap<Int, Mat4>()

    /** このフレームに動かした鎖の根元（同じ根元の 2 つ目を動かさないため） */
    private val taken = HashSet<Int>()

    init {
        val springs = avatar.springs.springs
        val roots = springs.map { it.root }.toHashSet()
        val order = IntArray(avatar.nodes.size)
        avatar.nodeOrder.forEachIndexed { i, n -> order[n] = i }
        // 並べ替えは安定なので、同じ根元の鎖は springs.json の順のまま
        chains = springs.mapIndexed { i, s -> Chain(i, s, roots) }.filter { it.size > 1 }.sortedBy { order[it.rootNode] }
    }

    val isEmpty: Boolean get() = chains.isEmpty()

    /** 次の [update] で、すべての点を今の姿勢に置き直す */
    fun reset() {
        placement = null
        accumulator = 0f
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
        var free: Mat4? = null
        var turn: Mat4? = null
        if (last != null) {
            val dx = (last.x - where.x).toFloat()
            val dy = (last.y - where.y).toFloat()
            val dz = (last.z - where.z).toFloat()
            val ratio = where.scale / last.scale
            if (dx * dx + dy * dy + dz * dz <= TELEPORT * TELEPORT && ratio in 0.5f..2f) {
                // 前のフレームのモデル空間の点を、今のモデル空間へ。free は世界に止まっている点、turn はアバターの移動にだけ付いてくる点
                val back = Mat4.fromTRS(Vec3.ZERO, where.rotation.conjugate(), uniform(1f / where.scale))
                free = back * Mat4.fromTRS(Vec3(dx, dy, dz), last.rotation, uniform(last.scale))
                turn = back * Mat4.fromTRS(Vec3.ZERO, last.rotation, uniform(last.scale))
            }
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
            c.update(free, turn, down, steps)
        }
    }

    /** 揺れものの計算を反映したモデル空間の姿勢（このフレームにまだ計算していない骨はアニメーションのまま） */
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

    /** PhysBone 1 つ（[index] は springs.json の番号）。点は根元の骨・揺れる骨・末端の仮の骨で、親を子より先に、深さの順に並ぶ */
    private inner class Chain(val index: Int, val spring: Spring, roots: Set<Int>) {
        val rootNode = spring.root
        private val rootParent = avatar.nodes[rootNode].parent
        private val v11 = spring.version == PhysBoneVersion.V1_1

        /** ノードの番号。末端の仮の骨は -1 */
        private val node: IntArray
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

        /** 前の刻みの骨の向き（親の元の姿勢から見た向き）。stiffness で保つ */
        private val held: Array<Vec3>

        /** 置き直したときの、元の姿勢の向きと重力のなす角（gravityFalloff に使う） */
        private val restAngle: FloatArray
        private var lastParent: Mat4? = null

        // 骨の回転の覚え書き（刻みごとに stamp を進めて捨てる）
        private val rotMemo: Array<Quat>
        private val rotStamp: IntArray
        private var stamp = 0

        // コライダー（フレームごとにモデル空間で）
        private val shapeKind = arrayOfNulls<ColliderShape>(colliders.size)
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
            keep = FloatArray(size) { v(if (advanced) spring.momentum else spring.spring, it).coerceIn(0f, 1f) }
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
            restAngle = FloatArray(size)
            rotMemo = Array(size) { Quat.IDENTITY }
            rotStamp = IntArray(size) { -1 }
        }

        /** このフレームは動かさない。次に動かすときは点を置き直す */
        fun sleep() {
            lastParent = null
        }

        /** [free] が null なら点を置き直す */
        fun update(free: Mat4?, turn: Mat4?, down: Vec3, steps: Int) {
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
                    held[k] = mul(scaleW[parent[k]], lt[k]).normalized()
                    restAngle[k] = angle(anim[k] - anim[parent[k]], down)
                }
            } else {
                // 前のフレームからの動き。immobile の割合だけ、根元の親（world なら移動だけ）に付いていく
                val follow = if (spring.immobileType == ImmobileType.ALL_MOTION) parentWorld * last.inverse() else turn
                for (k in 1 until size) {
                    pos[k] = carry(pos[k], free, follow, immobile[k])
                    prev[k] = carry(prev[k], free, follow, immobile[k])
                }
            }
            lastParent = parentWorld
            pos[0] = anim[0]
            prev[0] = anim[0]
            shapes()
            repeat(steps) { step(down) }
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
                val m = worldOf(c.node)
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
                val restDir = base.rotate(mul(scaleW[p], lt[k])).normalized()
                // gravityFalloff: 置き直したときより重力に対して傾くほど、重力が戻る（90° で全部）
                val tilt = min(abs(angle(restDir, down) - restAngle[k]) / HALF_PI, 1f)
                val g = gravity[k] * (1f - falloff[k] * (1f - tilt))
                // 1.1 の重力は、向かう先を下（負なら上）へ g の割合だけ倒す。1.0 は力として足す
                val targetDir = if (v11 && g != 0f) towards(restDir, if (g > 0f) down else -down, abs(g)) else restDir
                val target = bp + targetDir * len
                val cur = pos[k]
                var next = cur + (cur - prev[k]) * keep[k] + (target - cur) * pull[k]
                if (!v11 && g != 0f) next += down * (g * len)
                // stiffness: 親から見た前の刻みの向きを、その割合だけ保つ（動きを抑える）
                if (stiffness[k] > 0f) next = lerp(next, bp + base.rotate(held[k]) * len, stiffness[k])
                next = limit(k, p, base, bp, next)
                var length = lengthAfterMotion(k, len * ratio[k], (next - bp).length(), len)
                var d = (next - bp).normalized()
                if (d == Vec3.ZERO) d = targetDir
                // 押し出したあと骨の長さに戻すと少し入り込むので、2 回繰り返す。押されて縮む（伸びる）ことは stretchMotion によらない
                repeat(2) {
                    val pushed = collide(k, p, bp, bp + d * length, length)
                    val e = pushed - bp
                    val el = e.length()
                    if (el > 1e-7f) {
                        d = e * (1f / el)
                        length = el.coerceIn(len * (1f - squish[k]), len * (1f + stretch[k]))
                    }
                }
                prev[k] = cur
                pos[k] = bp + d * length
                ratio[k] = if (len > 0f) length / len else 1f
                held[k] = base.conjugate().rotate(d)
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
                held[k] = base.conjugate().rotate(d)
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
         * 平面は、骨の長さを保ったまま、先が平面の上に出るところまで骨を回す
         */
        private fun collide(k: Int, p: Int, bp: Vec3, next: Vec3, len: Float): Vec3 {
            var q = next
            val r = radius[k] * radiusScale
            val rootR = radius[p] * radiusScale
            for (c in colliders.indices) {
                val kind = shapeKind[c]
                if (kind == ColliderShape.PLANE) {
                    q = abovePlane(bp, q, len, shapeA[c], shapeAxis[c], r)
                    continue
                }
                val collider = avatar.springs.colliders[colliders[c]]
                val rootCore = shapeA[c] + (shapeB[c] - shapeA[c]) * closest(bp, bp, shapeA[c], shapeB[c]).second
                val rootDist = (bp - rootCore).length()
                val rootStuck = if (collider.insideBounds) rootDist > shapeRadius[c] - rootR else rootDist < shapeRadius[c] + rootR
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
                val push = if (!collider.insideBounds) {
                    val least = shapeRadius[c] + r
                    if (dist >= least) continue
                    val n = if (dist > 1e-6f) away * (1f / dist) else (q - bp).normalized().takeIf { it != Vec3.ZERO } ?: Vec3.UP
                    n * (least - dist)
                } else {
                    val most = max(shapeRadius[c] - r, 0f)
                    if (dist <= most) continue
                    away * (-(dist - most) / dist)
                }
                // 骨の途中が当たったときは、点を大きめに動かして当たったところを押し出す（2 倍まで）
                q += push * (1f / max(s, 0.5f))
            }
            return q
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

        /** これより短い骨（m）は向きが決まらないので計算しない */
        const val MIN_LENGTH = 1e-4f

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

        private const val EPS = 1e-12f
    }
}

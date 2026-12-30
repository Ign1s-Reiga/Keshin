package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.BlendType
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.InterruptionSource
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.SpringCollisionCode
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val PI_F = 3.1415927f
private const val TWO_PI = 6.2831855f

/** 位置・回転・拡縮の曲線（レイヤーのマスクが止めるもの） */
private val TRANSFORM_KINDS = setOf(TrackKind.POSITION, TrackKind.ROTATION, TrackKind.EULER, TrackKind.SCALE)

/**
 * アバターのギミック（FX レイヤー）を再生する。Unity の Animator の動きを、よく使われる範囲で真似る（動きは Unity で確かめたもの。tools/unity-probe）。
 *
 * - パラメーターの値で状態が遷移し、状態のアニメーションがノードの表示・シェイプキー・マテリアル・ノードの姿勢を動かす
 *   （と揺れもの・コンストレイントの有効・無効、コンストレイントの重み）
 * - 遷移には切り替え時間があり、その間は前後の状態を混ぜる。割り込まれたら、そのときの値から次の行き先へ切り替える。
 *   状態の長さに対する割合の切り替え時間は、遷移を起こしたときの状態の正規化した時間で数える
 * - 表示・有効は 0 と 1 の間の値も混ぜ、0 より大きければ表示・有効とする（切り替えの間は、出すほうは始めから、消すほうは終わりまで出る）。
 *   マテリアルの差し替えのように混ぜられない値は、重みの大きいほう（同じなら元の状態）を採る
 * - 出口のあとは入口の遷移を確かめる。トリガーは、条件に使った遷移が起きると偽に戻る
 * - Write Defaults が ON の状態は、動かしていない値を初期値に戻す。OFF なら、そのレイヤーが最後に書いた値を保つ
 * - 上のレイヤーから順に重ね、下のレイヤーほど優先される（Unity と同じ）
 *
 * - 状態はアニメーション 1 本か、ブレンドツリー（1 次元・2 次元・ダイレクト、入れ子も）を流す（[StateMotion]）
 * - レイヤーのマスクは位置・回転・拡縮の曲線だけを止める。加算のレイヤーは、アニメーションの基準からの差を足す（[AnimLayer.additive]）
 *
 * 対応しないもの: 加算のレイヤーの回転。
 *
 * 何人分も毎フレーム回すので、再生の途中では表を作らない。動かす値（[props]）に通し番号を振り、
 * レイヤーごとに「書く値の並び」と、状態ごとに「曲線 → 並びの中の位置」の表を最初に作っておく。
 * 結果の問い合わせも、ノード・シェイプキー・プリミティブ・揺れものの番号から値の番号を引く配列で答える。
 */
class GimmickRuntime(val avatar: Avatar) {
    private val gimmick = avatar.gimmick

    /** 最初に表示しているノード（gimmick.json の hidden にないもの） */
    private val activeByDefault = BooleanArray(avatar.nodes.size) { true }.also { a -> for (n in gimmick.hidden) a[n] = false }

    /** 最初にメッシュを描くノード（gimmick.json の disabled にないもの） */
    private val rendererByDefault = BooleanArray(avatar.nodes.size) { true }.also { a -> for (n in gimmick.disabled) a[n] = false }

    /** 最初に有効な揺れもの（gimmick.json の disabledSprings にないもの） */
    private val springByDefault = BooleanArray(avatar.springs.springs.size) { true }.also { a -> for (s in gimmick.disabledSprings) a[s] = false }

    /** 最初に有効なコンストレイント（gimmick.json の disabledConstraints にないもの） */
    private val constraintByDefault = BooleanArray(avatar.constraints.list.size) { true }.also { a -> for (c in gimmick.disabledConstraints) a[c] = false }

    /** 最初に有効なコライダー（gimmick.json の disabledColliders にないもの） */
    private val colliderByDefault = BooleanArray(avatar.springs.colliders.size) { true }.also { a -> for (c in gimmick.disabledColliders) a[c] = false }

    /** 最初に有効な音（gimmick.json の disabledSounds にないもの） */
    private val soundByDefault = BooleanArray(avatar.sounds.sources.size) { true }.also { a -> for (s in gimmick.disabledSounds) a[s] = false }

    /** 最初に粒を出すパーティクル（gimmick.json の disabledParticleEmissions にないもの） */
    private val emissionByDefault = BooleanArray(avatar.particles.systems.size) { true }.also { a -> for (p in gimmick.disabledParticleEmissions) a[p] = false }

    /** 最初に粒を描くパーティクル（gimmick.json の disabledParticleRenderers にないもの） */
    private val particleRendererByDefault = BooleanArray(avatar.particles.systems.size) { true }.also { a -> for (p in gimmick.disabledParticleRenderers) a[p] = false }

    /** シェイプキーの通し番号順の最初の重み */
    private val morphDefaults = FloatArray(avatar.morphCount).also { out ->
        for (m in avatar.meshes) m.morphWeights.copyInto(out, m.firstMorph)
    }

    /** プリミティブの通し番号順の最初のマテリアル */
    private val primitiveDefaults = IntArray(avatar.primitiveCount).also { out ->
        for (m in avatar.meshes) for ((k, p) in m.primitives.withIndex()) out[m.firstPrimitive + k] = p.material
    }

    // ------------------------------------------------------------------ パラメーター

    val params = FloatArray(gimmick.parameters.size) { gimmick.parameters[it].default }
    private val paramIndex = gimmick.parameters.withIndex().associate { it.value.name to it.index }
    private val changed = LinkedHashSet<Int>()

    fun paramIndexOf(name: String): Int = paramIndex[name] ?: -1

    /** [local] なら、送るパラメーターの変化（[drainChangedSynced]）に入れない（どのクライアントでも同じように計算する値） */
    fun setParam(index: Int, value: Float, local: Boolean = false) {
        if (index !in params.indices) return
        val v = when (gimmick.parameters[index].type) {
            ParamType.BOOL, ParamType.TRIGGER -> if (value != 0f) 1f else 0f
            ParamType.INT -> value.toInt().coerceIn(0, 255).toFloat()
            ParamType.FLOAT -> value.coerceIn(-1f, 1f)
        }
        if (params[index] != v) {
            params[index] = v
            if (!local) changed += index
        }
    }

    fun setParam(name: String, value: Float, local: Boolean = false) = setParam(paramIndexOf(name), value, local)

    fun param(name: String): Float = paramIndex[name]?.let { params[it] } ?: 0f

    /** FX レイヤーから見た値。FX での型が違えば VRChat の決まりで変える（小数から整数は Mathf.Round と同じ偶数への四捨五入、0 以外は真） */
    private fun animatorValue(index: Int): Float {
        val v = params[index]
        return when (gimmick.parameters[index].animatorType ?: return v) {
            ParamType.BOOL, ParamType.TRIGGER -> if (v != 0f) 1f else 0f
            ParamType.INT -> round(v)
            ParamType.FLOAT -> v
        }
    }

    /** 前回呼んでから値が変わった、同期するパラメーター（通信用） */
    fun drainChangedSynced(): List<Pair<Int, Float>> {
        val out = changed.filter { gimmick.parameters[it].synced }.map { it to params[it] }
        changed.clear()
        return out
    }

    // ------------------------------------------------------------------ 動かす値の表

    private class Prop(val kind: TrackKind, val target: Int, val component: Int)

    private val props = ArrayList<Prop>()

    /** clip → (曲線番号 → 値の番号) */
    private val clipProps: Array<IntArray>

    init {
        val propIndex = HashMap<Long, Int>()
        // 成分を持たない種類の component は -1 なので、1 足して詰める
        fun key(kind: TrackKind, target: Int, comp: Int) = (kind.ordinal.toLong() shl 40) or (target.toLong() shl 8) or (comp + 1).toLong()
        clipProps = Array(gimmick.clips.size) { ci ->
            val clip = gimmick.clips[ci]
            IntArray(clip.tracks.size) { ti ->
                val t = clip.tracks[ti]
                propIndex.getOrPut(key(t.kind, t.target, t.component)) { props += Prop(t.kind, t.target, t.component); props.size - 1 }
            }
        }
    }

    private val defaults = FloatArray(props.size) { defaultOf(props[it]) }
    private val values = defaults.copyOf()

    /** マテリアルの差し替えのように混ぜられない値（重みの大きいほうを採る。Unity で確かめた） */
    private val picked = BooleanArray(props.size) {
        when (props[it].kind) {
            TrackKind.MATERIAL, TrackKind.SPRING_COLLISION -> true
            else -> false
        }
    }

    private fun defaultOf(p: Prop): Float = when (p.kind) {
        TrackKind.ACTIVE -> if (activeByDefault[p.target]) 1f else 0f
        TrackKind.RENDERER_ENABLED -> if (rendererByDefault[p.target]) 1f else 0f
        TrackKind.MORPH -> morphDefaults[p.target]
        TrackKind.MATERIAL -> primitiveDefaults[p.target].toFloat()
        TrackKind.POSITION -> avatar.nodes[p.target].rest.t.let { floatArrayOf(it.x, it.y, it.z)[p.component] }
        TrackKind.ROTATION -> avatar.nodes[p.target].rest.r.let { floatArrayOf(it.x, it.y, it.z, it.w)[p.component] }
        TrackKind.EULER -> UnitySpace.quatToEuler(avatar.nodes[p.target].rest.r)[p.component]
        TrackKind.SCALE -> avatar.nodes[p.target].rest.s.let { floatArrayOf(it.x, it.y, it.z)[p.component] }
        TrackKind.SPRING_ENABLED -> if (springByDefault[p.target]) 1f else 0f
        TrackKind.CONSTRAINT_ENABLED -> if (constraintByDefault[p.target]) 1f else 0f
        TrackKind.CONSTRAINT_WEIGHT -> avatar.constraints.list[p.target].weight
        TrackKind.CONSTRAINT_SOURCE_WEIGHT -> avatar.constraints.list[p.target].sources[p.component].weight
        TrackKind.COLLIDER_ENABLED -> if (colliderByDefault[p.target]) 1f else 0f
        TrackKind.SPRING_COLLISION -> SpringCollisionCode.code(avatar.springs.springs[p.target].allowCollision).toFloat()
        TrackKind.SOUND_ENABLED -> if (soundByDefault[p.target]) 1f else 0f
        TrackKind.PARTICLE_EMISSION -> if (emissionByDefault[p.target]) 1f else 0f
        TrackKind.PARTICLE_RENDERER -> if (particleRendererByDefault[p.target]) 1f else 0f
    }

    /** 対象（ノード・シェイプキー・プリミティブ・揺れもの・コンストレイント）の番号から値の番号。曲線が無ければ -1 */
    private fun lookup(kind: TrackKind, size: Int): IntArray =
        IntArray(size) { -1 }.also { out -> props.forEachIndexed { i, p -> if (p.kind == kind) out[p.target] = i } }

    private val activeProp = lookup(TrackKind.ACTIVE, avatar.nodes.size)
    private val rendererProp = lookup(TrackKind.RENDERER_ENABLED, avatar.nodes.size)
    private val morphProp = lookup(TrackKind.MORPH, avatar.morphCount)
    private val materialProp = lookup(TrackKind.MATERIAL, avatar.primitiveCount)
    private val springProp = lookup(TrackKind.SPRING_ENABLED, avatar.springs.springs.size)
    private val constraintProp = lookup(TrackKind.CONSTRAINT_ENABLED, avatar.constraints.list.size)
    private val constraintWeightProp = lookup(TrackKind.CONSTRAINT_WEIGHT, avatar.constraints.list.size)
    private val colliderProp = lookup(TrackKind.COLLIDER_ENABLED, avatar.springs.colliders.size)
    private val collisionProp = lookup(TrackKind.SPRING_COLLISION, avatar.springs.springs.size)
    private val soundProp = lookup(TrackKind.SOUND_ENABLED, avatar.sounds.sources.size)
    private val emissionProp = lookup(TrackKind.PARTICLE_EMISSION, avatar.particles.systems.size)
    private val particleRendererProp = lookup(TrackKind.PARTICLE_RENDERER, avatar.particles.systems.size)

    /** コンストレイントの番号 → source の番号 → 値の番号。曲線が無ければ -1（曲線を持たないコンストレイントは null） */
    private val sourceWeightProp: Array<IntArray?> = arrayOfNulls<IntArray>(avatar.constraints.list.size).also { out ->
        props.forEachIndexed { i, p ->
            if (p.kind != TrackKind.CONSTRAINT_SOURCE_WEIGHT) return@forEachIndexed
            val row = out[p.target] ?: IntArray(avatar.constraints.list[p.target].sources.size) { -1 }.also { out[p.target] = it }
            row[p.component] = i
        }
    }

    // ------------------------------------------------------------------ レイヤー

    /** [update] のたびに増える。ブレンドツリーの重みを 1 回の更新で 1 度だけ求めるため */
    private var frame = 0

    /** 状態 [s] の長さ（秒）。ブレンドツリーではパラメーターの値で変わる（[StateMotion.length]）。何も流さない状態は 1 秒 */
    private fun lengthOf(ls: LayerState, s: Int): Float = ls.motions[s]?.let { it.evaluate(); it.length } ?: 1f

    /** 状態の速さ。速さのパラメーターがあれば掛ける */
    private fun speedOf(s: AnimState): Float = if (s.speedParam >= 0) s.speed * animatorValue(s.speedParam) else s.speed

    /** 状態 [s] が [dt] 秒で進む、正規化した時間 */
    private fun step(ls: LayerState, s: Int, dt: Float): Float = dt * speedOf(ls.layer.states[s]) / lengthOf(ls, s)

    /** 状態 [s] の正規化した時間 [norm] を秒にする */
    private fun seconds(ls: LayerState, s: Int, norm: Float): Float = norm * lengthOf(ls, s) / maxOf(abs(speedOf(ls.layer.states[s])), 1e-6f)

    // ------------------------------------------------------------------ 状態で流すもの（ブレンドツリー）

    /**
     * ブレンドツリーの節。子 k は葉（アニメーション。[leaf] の k 番がその番号）か、下の節（[sub] の k 番）。
     * [w] は最後に求めた子の重み（この節の中での割合）
     */
    private class BlendNode(val blend: Motion.Blend, val leaf: IntArray, val sub: Array<BlendNode?>) {
        val n = blend.children.size
        val w = FloatArray(n)

        /** 1 次元: しきい値の小さい順の子の番号 */
        val order: IntArray = blend.children.indices.sortedBy { blend.children[it].threshold }.toIntArray()

        /** 2 次元: 子の点の大きさと向き（ラジアン） */
        val mag = FloatArray(n) { sqrt(blend.children[it].x * blend.children[it].x + blend.children[it].y * blend.children[it].y) }
        val ang = FloatArray(n) { atan2(blend.children[it].y, blend.children[it].x) }

        /** 単純な方向: 真ん中（0, 0）の子。なければ -1 */
        val center = (0 until n).firstOrNull { mag[it] == 0f } ?: -1
    }

    /**
     * 状態で流すものを、アニメーション（葉）の並びに平らにしたもの。葉ごとの重み・状態の長さ・既定の姿の重みを、パラメーターの値から求める
     * （Unity で確かめた決まり。tools/unity-probe の ScenariosMore.cs・ScenariosBlend.cs）。
     *
     * - 重みは入れ子のブレンドツリーの重みを掛けたもの。重みが 0 の子は再生しない
     * - ダイレクトのブレンドツリーは、重みの和 W が 0 と 1 の間なら、残りの 1 - W に既定の姿（初期値）を混ぜる。W が 0 なら何も出さない
     * - 状態の長さは、葉の長さ（子の速さで割る）を重みで混ぜ、重みの和が 1 より小さければ和で割る。0 秒なら 1 秒
     */
    private inner class StateMotion(motion: Motion) {
        private val clipList = ArrayList<Int>()
        private val offsetList = ArrayList<Float>()
        private val scaleList = ArrayList<Float>()
        private val root: BlendNode? = (motion as? Motion.Blend)?.let { build(it, 0f, 1f) }

        init {
            if (motion is Motion.Clip) addLeaf(motion.clip, 0f, 1f)
        }

        /** 葉のアニメーションの番号 */
        val clips: IntArray = clipList.toIntArray()

        /** 葉の再生位置のずれ（正規化した時間。入れ子の Cycle Offset を足したもの） */
        val offsets: FloatArray = offsetList.toFloatArray()

        /** 葉の速さ（入れ子の Time Scale を掛けたもの。長さだけに効く） */
        private val scales: FloatArray = scaleList.toFloatArray()

        /** 最後に求めた葉の重み */
        val weight = FloatArray(clips.size)

        /** 最後に求めた既定の姿の重み（ダイレクトのブレンドツリーの重みの和が 1 より小さいとき） */
        var defaultWeight = 0f

        /** 最後に求めた状態の長さ（秒） */
        var length = 1f

        private var evaluated = -1

        private fun addLeaf(clip: Int, offset: Float, scale: Float): Int {
            clipList += clip
            offsetList += offset
            scaleList += scale
            return clipList.size - 1
        }

        private fun build(b: Motion.Blend, offset: Float, scale: Float): BlendNode {
            val leaf = IntArray(b.children.size) { -1 }
            val sub = arrayOfNulls<BlendNode>(b.children.size)
            for ((k, c) in b.children.withIndex()) {
                val o = offset + c.cycleOffset
                val sc = scale * c.timeScale
                when (val m = c.motion) {
                    is Motion.Clip -> leaf[k] = addLeaf(m.clip, o, sc)
                    is Motion.Blend -> sub[k] = build(m, o, sc)
                }
            }
            return BlendNode(b, leaf, sub)
        }

        /** いまのパラメーターの値で重みと長さを求める（1 回の [update] で 1 度だけ） */
        fun evaluate() {
            if (evaluated == frame) return
            evaluated = frame
            weight.fill(0f)
            defaultWeight = 0f
            val r = root
            if (r == null) {
                if (weight.isNotEmpty()) weight[0] = 1f
            } else {
                spread(r, 1f)
            }
            var sum = 0f
            var len = 0f
            for (i in weight.indices) {
                val w = weight[i]
                if (w <= 0f) continue
                sum += w
                len += w * gimmick.clips[clips[i]].length / scales[i]
            }
            if (sum > 0f && sum < 1f) len /= sum
            length = if (len > 0f) len else 1f
        }

        private fun spread(node: BlendNode, parent: Float) {
            weigh(node)
            for (k in 0 until node.n) {
                val w = parent * node.w[k]
                if (w <= 0f) continue
                val l = node.leaf[k]
                if (l >= 0) weight[l] = w else spread(node.sub[k]!!, w)
            }
            if (node.blend.type == BlendType.DIRECT) {
                var total = 0f
                for (k in 0 until node.n) total += node.w[k]
                if (total > 0f && total < 1f) defaultWeight += parent * (1f - total)
            }
        }
    }

    /**
     * 加算の基準の値: アニメーション [ci] の曲線 [ti] と同じものを動かす、基準のアニメーションの曲線の基準の時刻の値。
     * 基準が無ければ自分の最初のフレーム、基準のアニメーションがその値を動かさなければ 0（Unity で確かめた）
     */
    private fun reference(ci: Int, ti: Int): Float {
        val clip = gimmick.clips[ci]
        val t = clip.tracks[ti]
        val r = clip.additiveReference ?: return Curves.evaluate(t.keys, 0f)
        val same = gimmick.clips[r.clip].tracks.firstOrNull { it.kind == t.kind && it.target == t.target && it.component == t.component } ?: return 0f
        return Curves.evaluate(same.keys, r.time)
    }

    /** 節 [node] の子の重み [BlendNode.w] を、いまのパラメーターの値で求める */
    private fun weigh(node: BlendNode) {
        val b = node.blend
        val w = node.w
        w.fill(0f)
        if (node.n == 0) return
        when (b.type) {
            BlendType.SIMPLE_1D -> weigh1D(node, animatorValue(b.param))
            BlendType.DIRECT -> {
                var total = 0f
                for (k in 0 until node.n) {
                    val v = maxOf(0f, animatorValue(b.children[k].param))
                    w[k] = v
                    total += v
                }
                if (b.normalized && total > 1f) for (k in 0 until node.n) w[k] /= total
            }
            BlendType.SIMPLE_DIRECTIONAL_2D -> simpleDirectional(node, animatorValue(b.param), animatorValue(b.paramY))
            BlendType.FREEFORM_DIRECTIONAL_2D -> freeform(node, animatorValue(b.param), animatorValue(b.paramY), true)
            BlendType.FREEFORM_CARTESIAN_2D -> freeform(node, animatorValue(b.param), animatorValue(b.paramY), false)
        }
    }

    /** 1 次元: しきい値の隣り合う 2 つの子をまっすぐ混ぜる。両端の外は端の子だけ */
    private fun weigh1D(node: BlendNode, v: Float) {
        val o = node.order
        val c = node.blend.children
        val w = node.w
        if (v <= c[o[0]].threshold) {
            w[o[0]] = 1f
            return
        }
        if (v >= c[o[o.size - 1]].threshold) {
            w[o[o.size - 1]] = 1f
            return
        }
        for (i in 0 until o.size - 1) {
            val lo = c[o[i]].threshold
            val hi = c[o[i + 1]].threshold
            if (v < lo || v > hi) continue
            val t = if (hi > lo) (v - lo) / (hi - lo) else 0f
            w[o[i]] = 1f - t
            w[o[i + 1]] = t
            return
        }
    }

    /**
     * 単純な方向: 点の向きの両隣（時計回りに近い子と、反時計回りに近い子）で点を表し（p = a·p_i + b·p_j）、a + b が 1 を超えれば
     * a と b を和で割る。超えなければ残りを真ん中の子へ、真ん中が無ければすべての子へ等しく分ける。点が (0, 0) なら真ん中か、すべての子へ等しく
     */
    private fun simpleDirectional(node: BlendNode, x: Float, y: Float) {
        val w = node.w
        val c = node.blend.children
        val center = node.center
        val n = node.n
        val others = if (center >= 0) n - 1 else n
        if (others == 0) {
            w[center] = 1f
            return
        }
        if (x == 0f && y == 0f) {
            if (center >= 0) w[center] = 1f else for (k in 0 until n) w[k] = 1f / others
            return
        }
        val angle = atan2(y, x)
        var i = -1
        var j = -1
        var di = Float.MAX_VALUE
        var dj = Float.MAX_VALUE
        for (k in 0 until n) {
            if (k == center) continue
            val cw = turn(angle - node.ang[k])
            if (cw < di) {
                di = cw
                i = k
            }
            val ccw = turn(node.ang[k] - angle).let { if (it == 0f) TWO_PI else it }
            if (ccw < dj) {
                dj = ccw
                j = k
            }
        }
        val det = c[i].x * c[j].y - c[j].x * c[i].y
        var a: Float
        var b: Float
        if (i == j || abs(det) < 1e-9f) {
            // 子が 1 つか、両隣が真反対（Unity でも混ぜ方が決まらない並び）: 向きの近さで両隣を分け、大きさは点の大きさに合わせる
            val m = sqrt(x * x + y * y)
            val t = if (i == j) 0f else di / (di + dj)
            a = (1f - t) * m / node.mag[i]
            b = if (i == j) 0f else t * m / node.mag[j]
        } else {
            a = (x * c[j].y - c[j].x * y) / det
            b = (c[i].x * y - x * c[i].y) / det
        }
        a = maxOf(a, 0f)
        b = maxOf(b, 0f)
        val rest = 1f - a - b
        if (rest < 0f) {
            w[i] += a / (a + b)
            w[j] += b / (a + b)
        } else {
            w[i] += a
            w[j] += b
            if (center >= 0) w[center] += rest else for (k in 0 until n) w[k] += rest / others
        }
    }

    /**
     * 自由な直交・自由な方向: 勾配の帯（Johansen の Gradient Bands）。子 i の重みは、ほかの子 j ごとの「i から j へどれだけ近づいたか」の
     * 1 からの残りの最小（0 より小さければ 0）を、和で割ったもの。方向（[polar]）では大きさの差（2 つの子の大きさの平均で割る）と向きの差で測る。
     * 大きさ 0 の子の向きは点の向きにする。Unity と 1e-6 ほどで合う（子の点から大きく外れた点では 1% ほど違うことがある）
     */
    private fun freeform(node: BlendNode, x: Float, y: Float, polar: Boolean) {
        val w = node.w
        val c = node.blend.children
        val n = node.n
        val mp = sqrt(x * x + y * y)
        val ap = atan2(y, x)
        var total = 0f
        for (i in 0 until n) {
            var h = 1e9f
            for (j in 0 until n) {
                if (i == j) continue
                val v = if (polar) polarBand(node, i, j, mp, ap) else {
                    val dx = c[j].x - c[i].x
                    val dy = c[j].y - c[i].y
                    val d = dx * dx + dy * dy
                    if (d == 0f) Float.NaN else 1f - ((x - c[i].x) * dx + (y - c[i].y) * dy) / d
                }
                if (v < h) h = v
            }
            w[i] = maxOf(h, 0f)
            total += w[i]
        }
        if (total > 0f) for (i in 0 until n) w[i] /= total
    }

    /** 自由な方向の、子 [i] から子 [j] への帯（[mp]・[ap] は点の大きさと向き）。決まらなければ NaN */
    private fun polarBand(node: BlendNode, i: Int, j: Int, mp: Float, ap: Float): Float {
        val mi = node.mag[i]
        val mj = node.mag[j]
        val avg = (mi + mj) / 2f
        if (avg == 0f) return Float.NaN
        // 大きさ 0 のものの向きは点の向き。点も大きさ 0 なら j の向き
        var p = if (mp > 0f) ap else Float.NaN
        var ai = if (mi > 0f) node.ang[i] else p
        var aj = if (mj > 0f) node.ang[j] else p
        if (p.isNaN()) p = if (aj.isNaN()) 0f else aj
        if (ai.isNaN()) ai = p
        if (aj.isNaN()) aj = p
        val ijm = (mj - mi) / avg
        val ija = wrap(aj - ai)
        val ipm = (mp - mi) / avg
        val ipa = wrap(p - ai)
        val d = ijm * ijm + ija * ija
        if (d == 0f) return Float.NaN
        return 1f - (ipm * ijm + ipa * ija) / d
    }

    /** 角度を 0..2π に */
    private fun turn(a: Float): Float = a - TWO_PI * floor(a / TWO_PI)

    /** 角度を -π..π に */
    private fun wrap(a: Float): Float {
        var v = a
        while (v > PI_F) v -= TWO_PI
        while (v < -PI_F) v += TWO_PI
        return v
    }

    /**
     * レイヤー 1 つの再生の状態と、そのレイヤーが書く値の入れ物。
     * 時間は Unity と同じく、正規化した時間と切り替えの進み（0..1）を毎回の更新で足していく（終わりや終了時刻を越えるフレームが Unity と同じになる）
     */
    private inner class LayerState(val layer: AnimLayer) {
        /** いまの状態（切り替え中なら行き先） */
        var state = layer.defaultState.coerceIn(0, maxOf(0, layer.states.size - 1))

        /** いまの状態の正規化した時間 */
        var norm = 0f

        /** 切り替え中の遷移。なければ null */
        var transition: Transition? = null

        /** 切り替えの元の状態。-1 なら割り込まれたときの姿（[frozen]）から */
        var srcState = -1
        var srcNorm = 0f

        /** 割り込みで「元の状態の遷移」として見る状態。なければ -1 */
        var sourceList = -1

        /** 状態の長さに対する割合の切り替え時間を数える状態（遷移を起こしたときの状態） */
        var durationState = -1

        /** 切り替えの進み（0..1） */
        var progress = 0f

        /** 状態ごとの流すもの。何も流さない状態は null */
        val motions: Array<StateMotion?> = Array(layer.states.size) { s -> layer.states[s].motion?.let { StateMotion(it) } }

        /** このレイヤーのどれかの状態が書く値の番号 */
        val pids: IntArray

        /** 状態 → 葉（[StateMotion.clips] の順）→ 曲線 → [pids] の中の位置。マスクで止めた曲線と、加算のレイヤーの回転は -1 */
        val slots: Array<Array<IntArray>>

        /** 加算のレイヤーの、状態 → 葉 → 曲線の基準の値。加算でなければ null */
        val refs: Array<Array<FloatArray>>?

        init {
            val mask = layer.mask?.let { m -> BooleanArray(avatar.nodes.size).also { a -> for (n in m) a[n] = true } }
            fun skip(t: Track): Boolean =
                (mask != null && t.kind in TRANSFORM_KINDS && !mask[t.target]) || (layer.additive && (t.kind == TrackKind.ROTATION || t.kind == TrackKind.EULER))
            val local = LinkedHashMap<Int, Int>()
            for (m in motions) {
                if (m == null) continue
                for (c in m.clips) {
                    val tracks = gimmick.clips[c].tracks
                    for (ti in tracks.indices) if (!skip(tracks[ti])) local.getOrPut(clipProps[c][ti]) { local.size }
                }
            }
            pids = local.keys.toIntArray()
            slots = Array(layer.states.size) { s ->
                val clips = motions[s]?.clips ?: IntArray(0)
                Array(clips.size) { k ->
                    val tracks = gimmick.clips[clips[k]].tracks
                    IntArray(tracks.size) { if (skip(tracks[it])) -1 else local.getValue(clipProps[clips[k]][it]) }
                }
            }
            refs = if (!layer.additive) null else Array(layer.states.size) { s ->
                val clips = motions[s]?.clips ?: IntArray(0)
                Array(clips.size) { k -> FloatArray(gimmick.clips[clips[k]].tracks.size) { reference(clips[k], it) } }
            }
        }

        /** 取り出すときの、値ごとの重みの和と、混ぜられない値の採った重み */
        val cover = FloatArray(pids.size)
        val best = FloatArray(pids.size)

        /** 最後に出した値（重みを掛ける前）。割り込まれたときはこれから切り替える */
        val cur = FloatArray(pids.size)
        val curSet = BooleanArray(pids.size)
        val prev = FloatArray(pids.size)
        val prevSet = BooleanArray(pids.size)
        val frozen = FloatArray(pids.size)
        val frozenSet = BooleanArray(pids.size)

        /** Write Defaults OFF のために、このレイヤーが最後に書いた値を覚える */
        val written = FloatArray(pids.size)
        val hasWritten = BooleanArray(pids.size)
    }

    private val layerStates = gimmick.layers.filter { it.states.isNotEmpty() }.map { LayerState(it) }

    /** 表情の上書き用（設定ファイルで作った表情）。-1 ならなし */
    var expressionClip = -1

    fun update(dt: Float) {
        frame++
        val step = dt.coerceIn(0f, 0.25f)
        for (ls in layerStates) advance(ls, step)
        defaults.copyInto(values)
        for (ls in layerStates) apply(ls)
        if (expressionClip in gimmick.clips.indices) {
            val clip = gimmick.clips[expressionClip]
            val pids = clipProps[expressionClip]
            for (ti in clip.tracks.indices) values[pids[ti]] = Curves.evaluate(clip.tracks[ti].keys, 0f)
        }
        updateShown()
    }

    private fun conditionsMet(list: List<Condition>): Boolean {
        for (i in list.indices) {
            val c = list[i]
            val v = animatorValue(c.param)
            val ok = when (c.mode) {
                ConditionMode.IF -> v != 0f
                ConditionMode.IF_NOT -> v == 0f
                ConditionMode.GREATER -> v > c.threshold
                ConditionMode.LESS -> v < c.threshold
                ConditionMode.EQUALS -> abs(v - c.threshold) < 1e-4f
                ConditionMode.NOT_EQUAL -> abs(v - c.threshold) >= 1e-4f
            }
            if (!ok) return false
        }
        return true
    }

    /** 遷移に使ったトリガーを偽に戻す */
    private fun consume(list: List<Condition>) {
        for (i in list.indices) {
            val p = list[i].param
            if (gimmick.parameters[p].type == ParamType.TRIGGER) params[p] = 0f
        }
    }

    /** Unity で使える遷移か（条件か終了時刻のどちらかがある） */
    private fun usable(t: Transition): Boolean = t.conditions.isNotEmpty() || t.hasExitTime

    /**
     * 終了時刻を越えたか。越えたなら越えた分（正規化した時間）、越えていなければ null。終了時刻のない遷移はいつでも 0。
     * 終了時刻が 1 以下なら毎周（整数 + 終了時刻）、1 より大きければその時刻だけ（Unity で確かめた。ちょうど 1 も毎周）。越えたかは「前回より後で、今回まで」
     */
    private fun exitOvershoot(t: Transition, before: Float, now: Float): Float? {
        if (!t.hasExitTime) return 0f
        if (now <= before) return null
        val e = t.exitTime
        val at = if (e <= 1f) floor(now - e) + e else e
        return if (at > before && at <= now) now - at else null
    }

    /** 遷移の行き先（分かれと、出口なら入口の遷移も確かめる）。トリガーは使わない */
    private inner class Route {
        var destination = -1
        var branch: List<Condition>? = null
        var entry: List<Condition>? = null
    }

    private val route = Route()

    private fun resolve(layer: AnimLayer, t: Transition): Route {
        route.destination = t.destination
        route.branch = null
        route.entry = null
        for (b in t.branches) {
            if (conditionsMet(b.conditions)) {
                route.destination = b.destination
                route.branch = b.conditions
                break
            }
        }
        if (route.destination < 0) {
            for (e in layer.entry) {
                if (conditionsMet(e.conditions)) {
                    route.destination = e.destination
                    route.entry = e.conditions
                    break
                }
            }
            if (route.destination < 0) route.destination = layer.defaultState
        }
        return route
    }

    private fun advance(ls: LayerState, dt: Float) {
        val layer = ls.layer
        val states = layer.states
        val before = ls.norm
        ls.norm += step(ls, ls.state, dt)
        val t = ls.transition
        if (t != null) {
            val srcBefore = ls.srcNorm
            if (ls.srcState >= 0) ls.srcNorm += step(ls, ls.srcState, dt)
            ls.progress += progressOf(ls, t, dt)
            if (ls.progress >= 1f) {
                // 終わったフレームは次の遷移を見ない（Unity と同じ）
                ls.transition = null
                ls.srcState = -1
                return
            }
            if (t.interruption != InterruptionSource.NONE) interrupt(ls, t, before, srcBefore)
            return
        }
        for (any in layer.anyStateTransitions) {
            if (!usable(any)) continue
            val over = exitOvershoot(any, before, ls.norm) ?: continue
            if (!conditionsMet(any.conditions)) continue
            val r = resolve(layer, any)
            if (!any.canTransitionToSelf && r.destination == ls.state) continue
            fire(ls, any, r, seconds(ls, ls.state, over), ls.state, false)
            return
        }
        for (own in states[ls.state].transitions) {
            if (!usable(own)) continue
            val over = exitOvershoot(own, before, ls.norm) ?: continue
            if (!conditionsMet(own.conditions)) continue
            fire(ls, own, resolve(layer, own), seconds(ls, ls.state, over), ls.state, false)
            return
        }
    }

    /**
     * 切り替え中の割り込み（Unity で確かめた動き。tools/unity-probe）。割り込めるなら、まず Any State の遷移（自分への遷移も止めない）、
     * 次に元の状態・行き先の状態の遷移を [Transition.interruption] の順に見る。[Transition.orderedInterruption] なら、元の状態の遷移は
     * 並びでいまの遷移より前のものだけで、いまの遷移に来たらそこで見るのをやめる（行き先の状態の遷移も見ない）。
     * 順を決めないなら、いまの遷移も自分に割り込む（条件が続く間、切り替えが始めからやり直しになる。Unity と同じ）
     */
    private fun interrupt(ls: LayerState, t: Transition, before: Float, srcBefore: Float) {
        val layer = ls.layer
        val states = layer.states
        for (any in layer.anyStateTransitions) {
            if (!usable(any)) continue
            val over = exitOvershoot(any, before, ls.norm) ?: continue
            if (!conditionsMet(any.conditions)) continue
            fire(ls, any, resolve(layer, any), seconds(ls, ls.state, over), ls.state, true)
            return
        }
        var stopped = false

        /** 状態 [s] の遷移を見る。[playing] でなければ終了時刻のある遷移は見ない（時間が無い） */
        fun check(s: Int, isSource: Boolean, playing: Boolean, from: Float, to: Float): Boolean {
            if (s < 0) return false
            for (c in states[s].transitions) {
                if (isSource && t.orderedInterruption && c === t) {
                    stopped = true
                    return false
                }
                if (!usable(c) || (c.hasExitTime && !playing)) continue
                val over = exitOvershoot(c, from, to) ?: continue
                if (!conditionsMet(c.conditions)) continue
                fire(ls, c, resolve(layer, c), seconds(ls, s, over), s, true)
                return true
            }
            return false
        }
        val source = ls.sourceList
        val sourcePlaying = ls.srcState >= 0 && ls.srcState == source
        val dest = ls.state
        when (t.interruption) {
            InterruptionSource.NONE -> Unit
            InterruptionSource.SOURCE -> check(source, true, sourcePlaying, srcBefore, ls.srcNorm)
            InterruptionSource.DESTINATION -> check(dest, false, true, before, ls.norm)
            InterruptionSource.SOURCE_THEN_DESTINATION -> if (!check(source, true, sourcePlaying, srcBefore, ls.srcNorm) && !stopped) check(dest, false, true, before, ls.norm)
            InterruptionSource.DESTINATION_THEN_SOURCE -> if (!check(dest, false, true, before, ls.norm)) check(source, true, sourcePlaying, srcBefore, ls.srcNorm)
        }
    }

    /**
     * 切り替えが [dt] 秒で進む割合。切り替え時間が状態の長さに対する割合なら、[LayerState.durationState] の正規化した時間の進みで数える
     * （その状態の長さや速さが変わると、切り替えの速さも変わる。Unity で確かめた）
     */
    private fun progressOf(ls: LayerState, t: Transition, dt: Float): Float =
        if (t.durationRelative) abs(step(ls, ls.durationState, dt)) / t.duration else dt / t.duration

    /**
     * 遷移 [t] を起こす。トリガーを使い、行き先を [offset][Transition.offset] と越えた分 [overshoot]（秒）だけ進めて始める。
     * 切り替え時間が 0 ならすぐに行き先へ。[interrupted] なら、最後に出した値（[LayerState.cur]）から切り替える。
     * [from] はこの遷移を持つ状態（Any State の遷移なら、いまの状態）で、次の割り込みで「元の状態の遷移」として見る。
     * 状態の長さに対する割合の切り替え時間も、[from] の時間で数える
     */
    private fun fire(ls: LayerState, t: Transition, r: Route, overshoot: Float, from: Int, interrupted: Boolean) {
        val states = ls.layer.states
        val dest = r.destination
        consume(t.conditions)
        r.branch?.let { consume(it) }
        r.entry?.let { consume(it) }
        if (dest !in states.indices) return
        val start = t.offset + step(ls, dest, overshoot)
        if (t.duration <= 0f) {
            ls.transition = null
            ls.srcState = -1
            ls.state = dest
            ls.norm = start
            return
        }
        if (interrupted) {
            ls.cur.copyInto(ls.frozen)
            ls.curSet.copyInto(ls.frozenSet)
            ls.srcState = -1
        } else {
            ls.srcState = ls.state
            ls.srcNorm = ls.norm
        }
        ls.sourceList = from
        ls.durationState = from
        ls.transition = t
        ls.state = dest
        ls.norm = start
        ls.progress = progressOf(ls, t, overshoot)
    }

    /**
     * アニメーション [clip] を流す時刻（秒）。ブレンドツリーの子も状態と同じ割合で進め、[offset]（Cycle Offset）を足す。
     * 再生位置のパラメーターがあれば、その値（0..1）を正規化した時間にする
     */
    private fun clipTime(clip: AnimClip, s: AnimState, norm: Float, offset: Float): Float {
        var n = norm
        if (s.timeParam >= 0) {
            val v = animatorValue(s.timeParam).coerceIn(0f, 1f)
            if (offset == 0f) return v * clip.length
            n = v
        }
        if (clip.length <= 0f) return 0f
        val t = (n + offset) * clip.length
        return if (clip.loop) t - floor(t / clip.length) * clip.length else t.coerceIn(0f, clip.length)
    }

    /**
     * 状態 [s] の値を、レイヤーの並びで [out] に書く（書いたところの [set] を真にする。[set] は呼ぶ側で消しておく）。
     * 葉の値を重みで混ぜ、重みの和が 1 に足りない値は、Write Defaults が ON なら初期値、OFF ならこのレイヤーが最後に書いた値で埋める
     * （Unity で確かめた。OFF のブレンドツリーで子が動かさない値は、前のフレームの値に寄っていく）。
     * マテリアルの差し替えのように混ぜられない値は、それを動かす葉のうち重みのいちばん大きいもの（同じなら前の子）を採る
     */
    private fun sampleState(ls: LayerState, s: Int, norm: Float, out: FloatArray, set: BooleanArray) {
        val sm = ls.motions[s] ?: return
        sm.evaluate()
        val state = ls.layer.states[s]
        val slots = ls.slots[s]
        val additive = ls.layer.additive
        val refs = ls.refs?.get(s)
        val n = ls.pids.size
        val cover = ls.cover
        val best = ls.best
        cover.fill(0f, 0, n)
        best.fill(0f, 0, n)
        out.fill(0f, 0, n)
        for (leaf in sm.clips.indices) {
            val w = sm.weight[leaf]
            if (w <= 0f) continue
            val clip = gimmick.clips[sm.clips[leaf]]
            val time = clipTime(clip, state, norm, sm.offsets[leaf])
            val slot = slots[leaf]
            val tracks = clip.tracks
            for (ti in tracks.indices) {
                val i = slot[ti]
                if (i < 0) continue
                val v = Curves.evaluate(tracks[ti].keys, time)
                if (picked[ls.pids[i]]) {
                    if (w > best[i]) {
                        best[i] = w
                        out[i] = v
                    }
                    cover[i] = 1f
                } else {
                    out[i] += w * (if (refs != null) v - refs[leaf][ti] else v)
                    cover[i] += w
                }
            }
        }
        val dw = if (additive) 0f else sm.defaultWeight
        if (dw > 0f) {
            for (i in 0 until n) {
                val pid = ls.pids[i]
                if (picked[pid]) continue
                out[i] += dw * defaults[pid]
                cover[i] += dw
            }
        }
        val wd = state.writeDefaults
        for (i in 0 until n) {
            val c = cover[i]
            val pid = ls.pids[i]
            // 加算のレイヤーは動かさない値も書く（差 0。Write Defaults が OFF なら初期値を差として足す。Unity で確かめた）
            if (c <= 0f && (!additive || picked[pid])) continue
            if (c < 1f) {
                val fill = when {
                    additive -> if (wd) 0f else defaults[pid]
                    wd -> defaults[pid]
                    ls.hasWritten[i] -> ls.written[i]
                    else -> values[pid]
                }
                out[i] += (1f - c) * fill
            }
            set[i] = true
        }
    }

    /** Write Defaults OFF の状態は、書かなかった値にこのレイヤーが最後に書いた値を入れる */
    private fun keepWritten(ls: LayerState, out: FloatArray, set: BooleanArray) {
        for (i in ls.pids.indices) {
            if (!set[i] && ls.hasWritten[i]) {
                out[i] = ls.written[i]
                set[i] = true
            }
        }
    }

    private fun apply(ls: LayerState) {
        val states = ls.layer.states
        val n = ls.pids.size
        if (n == 0) return
        ls.curSet.fill(false)
        sampleState(ls, ls.state, ls.norm, ls.cur, ls.curSet)
        if (!states[ls.state].writeDefaults) keepWritten(ls, ls.cur, ls.curSet)
        if (ls.transition != null) {
            if (ls.srcState >= 0) {
                ls.prevSet.fill(false)
                sampleState(ls, ls.srcState, ls.srcNorm, ls.prev, ls.prevSet)
                if (!states[ls.srcState].writeDefaults) keepWritten(ls, ls.prev, ls.prevSet)
            } else {
                ls.frozen.copyInto(ls.prev)
                ls.frozenSet.copyInto(ls.prevSet)
            }
            val w = ls.progress.coerceIn(0f, 1f)
            for (i in 0 until n) {
                if (!ls.prevSet[i] && !ls.curSet[i]) continue
                val pid = ls.pids[i]
                val a = if (ls.prevSet[i]) ls.prev[i] else values[pid]
                val b = if (ls.curSet[i]) ls.cur[i] else values[pid]
                ls.cur[i] = blend(pid, a, b, w)
                ls.curSet[i] = true
            }
        }
        val lw = ls.layer.weight.coerceIn(0f, 1f)
        for (i in 0 until n) {
            if (!ls.curSet[i]) continue
            val pid = ls.pids[i]
            values[pid] = if (ls.layer.additive && !picked[pid]) values[pid] + lw * ls.cur[i] else blend(pid, values[pid], ls.cur[i], lw)
            ls.written[i] = ls.cur[i]
            ls.hasWritten[i] = true
        }
    }

    /** [a] から [b] へ [w] だけ混ぜる。混ぜられない値は、[w] が半分を超えたら [b]（ちょうど半分なら [a]。Unity で確かめた） */
    private fun blend(pid: Int, a: Float, b: Float, w: Float): Float = if (picked[pid]) (if (w > 0.5f) b else a) else a * (1f - w) + b * w

    // ------------------------------------------------------------------ 結果

    /** ノードとその祖先がすべて表示中か。[update] のたびに親から順に作り直す */
    private val shown = BooleanArray(avatar.nodes.size)

    private fun updateShown() {
        for (n in avatar.nodeOrder) {
            val p = avatar.nodes[n].parent
            shown[n] = nodeActive(n) && (p < 0 || shown[p])
        }
    }

    init {
        updateShown()
    }

    /** ノードごとの表示（自分だけ。祖先は見ない）。混ぜた値が 0 より大きければ表示（Unity で確かめた） */
    fun nodeActive(node: Int): Boolean {
        val p = activeProp[node]
        return if (p >= 0) values[p] > 0f else activeByDefault[node]
    }

    /** ノードとその祖先がすべて表示中か（Unity の activeInHierarchy）。最後の [update] の結果 */
    fun nodeShown(node: Int): Boolean = shown[node]

    /** メッシュを描くか。持っているノードとその祖先がすべて表示中で、メッシュ自体が有効なとき */
    fun meshVisible(mesh: Int): Boolean {
        val n = avatar.meshes[mesh].node
        val p = rendererProp[n]
        val renderer = if (p >= 0) values[p] > 0f else rendererByDefault[n]
        return renderer && shown[n]
    }

    /** プリミティブ（通し番号）を描くマテリアル。差し替えられていればそちら。マテリアルがなければ -1 */
    fun primitiveMaterial(primitive: Int): Int {
        val p = materialProp[primitive]
        val v = if (p >= 0) values[p].toInt() else primitiveDefaults[primitive]
        return if (v in avatar.materials.indices) v else primitiveDefaults[primitive]
    }

    /** 揺れもの（springs.json の番号）の部品が有効か。部品を持つノードが隠れているかは見ない */
    fun springEnabled(spring: Int): Boolean {
        val p = springProp[spring]
        return if (p >= 0) values[p] > 0f else springByDefault[spring]
    }

    /** コンストレイント（constraints.json の番号）の部品が有効か。部品を持つノードが隠れているかは見ない */
    fun constraintEnabled(constraint: Int): Boolean {
        val p = constraintProp[constraint]
        return if (p >= 0) values[p] > 0f else constraintByDefault[constraint]
    }

    /** コライダー（springs.json の colliders の番号）の部品が有効か。コライダーを付けるノードが隠れているかは見ない */
    fun colliderEnabled(collider: Int): Boolean {
        val p = colliderProp[collider]
        return if (p >= 0) values[p] > 0f else colliderByDefault[collider]
    }

    /** 音（sounds.json の sources の番号）の部品が有効か。鳴らすノードが隠れているかは見ない。混ぜた値が 0 より大きければ有効 */
    fun soundEnabled(sound: Int): Boolean {
        val p = soundProp[sound]
        return if (p >= 0) values[p] > 0f else soundByDefault[sound]
    }

    /** パーティクル（particles.json の番号）が粒を出すか（Emission モジュール）。出すノードが隠れているかは見ない。混ぜた値が 0 より大きければ出す */
    fun particleEmission(particle: Int): Boolean {
        val p = emissionProp[particle]
        return if (p >= 0) values[p] > 0f else emissionByDefault[particle]
    }

    /** パーティクルの粒を描くか（ParticleSystemRenderer）。出すノードが隠れているかは見ない。混ぜた値が 0 より大きければ描く */
    fun particleRenderer(particle: Int): Boolean {
        val p = particleRendererProp[particle]
        return if (p >= 0) values[p] > 0f else particleRendererByDefault[particle]
    }

    /** 揺れもの（springs.json の番号）の allowCollision。曲線が無ければ springs.json の値 */
    fun springCollision(spring: Int): Permission {
        val p = collisionProp[spring]
        if (p < 0) return avatar.springs.springs[spring].allowCollision
        return SpringCollisionCode.permission(values[p].roundToInt()) ?: avatar.springs.springs[spring].allowCollision
    }

    /**
     * コンストレイントの weight と source の重みを、アニメーションの値（曲線が無ければ constraints.json の値）で書く。
     * [weights] はコンストレイントの番号順、[sources] はコンストレイントごとの source の番号順。weight は 0〜1 に収める
     */
    fun constraintWeights(weights: FloatArray, sources: Array<FloatArray>) {
        val list = avatar.constraints.list
        for (i in list.indices) {
            val p = constraintWeightProp[i]
            weights[i] = if (p >= 0) values[p].coerceIn(0f, 1f) else list[i].weight
            val row = sourceWeightProp[i] ?: continue
            val out = sources[i]
            for (k in out.indices) out[k] = if (row[k] >= 0) values[row[k]] else list[i].sources[k].weight
        }
    }

    /** シェイプキーの重み（通し番号順）を out に書く */
    fun morphWeights(out: FloatArray) {
        for (i in out.indices) {
            val p = morphProp[i]
            out[i] = if (p >= 0) values[p] else morphDefaults[i]
        }
    }

    /** アニメーションで姿勢を動かすノード 1 つ。成分ごとの値の番号（曲線が無ければ -1） */
    private class Bone(val node: Int, val position: IntArray, val rotation: IntArray, val euler: IntArray, val scale: IntArray, val restEuler: FloatArray) {
        val hasPosition = position.any { it >= 0 }
        val hasRotation = rotation.any { it >= 0 }
        val hasEuler = euler.any { it >= 0 }
        val hasScale = scale.any { it >= 0 }
    }

    private val bones: Array<Bone> = run {
        val kinds = setOf(TrackKind.POSITION, TrackKind.ROTATION, TrackKind.EULER, TrackKind.SCALE)
        val nodes = props.filter { it.kind in kinds }.map { it.target }.distinct()
        Array(nodes.size) { k ->
            val node = nodes[k]
            fun of(kind: TrackKind, n: Int) = IntArray(n) { c -> props.indexOfFirst { it.kind == kind && it.target == node && it.component == c } }
            Bone(node, of(TrackKind.POSITION, 3), of(TrackKind.ROTATION, 4), of(TrackKind.EULER, 3), of(TrackKind.SCALE, 3), UnitySpace.quatToEuler(avatar.nodes[node].rest.r))
        }
    }

    /** アニメーションで動かしているノードの姿勢を、手続きアニメーションの後に上書きする */
    fun applyBones(skinner: Skinner) {
        for (b in bones) {
            val node = b.node
            val rest = avatar.nodes[node].rest
            val cur = skinner.pose[node]
            fun v(pid: Int, fallback: Float) = if (pid >= 0) values[pid] else fallback
            val t = if (b.hasPosition) Vec3(v(b.position[0], rest.t.x), v(b.position[1], rest.t.y), v(b.position[2], rest.t.z)) else cur.t
            val r = when {
                b.hasRotation -> Quat(v(b.rotation[0], rest.r.x), v(b.rotation[1], rest.r.y), v(b.rotation[2], rest.r.z), v(b.rotation[3], rest.r.w)).normalized()
                b.hasEuler -> UnitySpace.eulerToQuat(v(b.euler[0], b.restEuler[0]), v(b.euler[1], b.restEuler[1]), v(b.euler[2], b.restEuler[2]))
                else -> cur.r
            }
            val s = if (b.hasScale) Vec3(v(b.scale[0], rest.s.x), v(b.scale[1], rest.s.y), v(b.scale[2], rest.s.z)) else cur.s
            skinner.pose[node] = Transform(t, r, s)
        }
    }

    /** 状態名（デバッグ表示用） */
    fun currentStates(): List<String> = layerStates.map { "${it.layer.name}: ${it.layer.states[it.state].name}" }
}

package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.abs
import kotlin.math.floor

/**
 * アバターのギミック（FX レイヤー）を再生する。Unity の Animator の動きを、よく使われる範囲で真似る。
 *
 * - パラメーターの値で状態が遷移し、状態のアニメーションがノードの表示・シェイプキー・マテリアル・ノードの姿勢を動かす
 *   （と揺れものの有効・無効）
 * - 遷移には切り替え時間があり、その間は前後の状態を混ぜる
 * - Write Defaults が ON の状態は、動かしていない値を初期値に戻す。OFF なら、そのレイヤーが最後に書いた値を保つ
 * - 上のレイヤーから順に重ね、下のレイヤーほど優先される（Unity と同じ）
 *
 * 対応しないもの: サブステートマシンの入口遷移、2 次元のブレンドツリー、トリガー型（真偽値として扱う）、
 * 遷移の割り込み、レイヤーのマスクと加算合成。
 */
class GimmickRuntime(val avatar: Avatar) {
    private val gimmick = avatar.gimmick

    /** 最初に表示しているノード（gimmick.json の hidden にないもの） */
    private val activeByDefault = BooleanArray(avatar.nodes.size) { true }.also { a -> for (n in gimmick.hidden) a[n] = false }

    /** 最初にメッシュを描くノード（gimmick.json の disabled にないもの） */
    private val rendererByDefault = BooleanArray(avatar.nodes.size) { true }.also { a -> for (n in gimmick.disabled) a[n] = false }

    /** 最初に有効な揺れもの（gimmick.json の disabledSprings にないもの） */
    private val springByDefault = BooleanArray(avatar.springs.springs.size) { true }.also { a -> for (s in gimmick.disabledSprings) a[s] = false }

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

    fun setParam(index: Int, value: Float) {
        if (index !in params.indices) return
        val v = when (gimmick.parameters[index].type) {
            ParamType.BOOL -> if (value != 0f) 1f else 0f
            ParamType.INT -> value.toInt().coerceIn(0, 255).toFloat()
            ParamType.FLOAT -> value.coerceIn(-1f, 1f)
        }
        if (params[index] != v) {
            params[index] = v
            changed += index
        }
    }

    fun setParam(name: String, value: Float) = setParam(paramIndexOf(name), value)

    fun param(name: String): Float = paramIndex[name]?.let { params[it] } ?: 0f

    /** 前回呼んでから値が変わった、同期するパラメーター（通信用） */
    fun drainChangedSynced(): List<Pair<Int, Float>> {
        val out = changed.filter { gimmick.parameters[it].synced }.map { it to params[it] }
        changed.clear()
        return out
    }

    // ------------------------------------------------------------------ 動かす値の表

    private class Prop(val kind: TrackKind, val target: Int, val component: Int)

    private val props = ArrayList<Prop>()
    private val propIndex = HashMap<Long, Int>()

    /** 成分を持たない種類の component は -1 なので、1 足して詰める */
    private fun key(kind: TrackKind, target: Int, comp: Int = -1) = (kind.ordinal.toLong() shl 40) or (target.toLong() shl 8) or (comp + 1).toLong()

    /** clip → (曲線番号 → 値の番号) */
    private val clipProps: Array<IntArray>

    init {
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
    }

    // ------------------------------------------------------------------ レイヤー

    private inner class LayerState(val layer: AnimLayer) {
        var state = layer.defaultState.coerceIn(0, maxOf(0, layer.states.size - 1))
        var time = 0f
        var prevState = -1
        var prevTime = 0f
        var fade = 0f
        var fadeDuration = 0f
        /** Write Defaults OFF のために、このレイヤーが最後に書いた値を覚える */
        val written = HashMap<Int, Float>()
    }

    private val layerStates = gimmick.layers.filter { it.states.isNotEmpty() }.map { LayerState(it) }

    /** 表情の上書き用（設定ファイルで作った表情）。-1 ならなし */
    var expressionClip = -1

    fun update(dt: Float) {
        val step = dt.coerceIn(0f, 0.25f)
        for (ls in layerStates) advance(ls, step)
        values.indices.forEach { values[it] = defaults[it] }
        for (ls in layerStates) apply(ls)
        if (expressionClip in gimmick.clips.indices) {
            val sample = HashMap<Int, Float>()
            sampleClip(expressionClip, 0f, sample)
            for ((pid, v) in sample) values[pid] = v
        }
    }

    private fun stateLength(s: AnimState): Float = when (val m = s.motion) {
        null -> 0f
        is Motion.Clip -> gimmick.clips[m.clip].length
        is Motion.Blend1D -> m.clips.maxOfOrNull { gimmick.clips[it].length } ?: 0f
    }

    private fun conditionsMet(t: Transition): Boolean = t.conditions.all { c ->
        val v = params[c.param]
        when (c.mode) {
            ConditionMode.IF -> v != 0f
            ConditionMode.IF_NOT -> v == 0f
            ConditionMode.GREATER -> v > c.threshold
            ConditionMode.LESS -> v < c.threshold
            ConditionMode.EQUALS -> abs(v - c.threshold) < 1e-4f
            ConditionMode.NOT_EQUAL -> abs(v - c.threshold) >= 1e-4f
        }
    }

    private fun advance(ls: LayerState, dt: Float) {
        val states = ls.layer.states
        val cur = states[ls.state]
        ls.time += dt * cur.speed
        if (ls.prevState >= 0) {
            ls.prevTime += dt * states[ls.prevState].speed
            ls.fade += dt
            if (ls.fade >= ls.fadeDuration) ls.prevState = -1
            return // 切り替え中は次の遷移を見ない
        }
        val len = stateLength(cur)
        val normalized = if (len > 0f) ls.time / len else 1f
        val any = ls.layer.anyStateTransitions.firstOrNull { t ->
            val dest = if (t.destination < 0) ls.layer.defaultState else t.destination
            dest != ls.state && t.conditions.isNotEmpty() && conditionsMet(t)
        }
        val next = any ?: cur.transitions.firstOrNull { t ->
            (!t.hasExitTime || normalized >= t.exitTime) && (t.conditions.isNotEmpty() || t.hasExitTime) && conditionsMet(t)
        } ?: return
        val dest = if (next.destination < 0) ls.layer.defaultState else next.destination
        if (dest !in states.indices) return
        if (next.duration > 0f) {
            ls.prevState = ls.state; ls.prevTime = ls.time; ls.fade = 0f; ls.fadeDuration = next.duration
        }
        ls.state = dest
        ls.time = 0f
    }

    /** 状態 1 つ分の値を sample に書く */
    private fun sampleState(s: AnimState, time: Float, sample: HashMap<Int, Float>) {
        when (val m = s.motion) {
            null -> Unit
            is Motion.Clip -> sampleClip(m.clip, clipTime(gimmick.clips[m.clip], s, time, stateLength(s)), sample)
            is Motion.Blend1D -> {
                if (m.clips.isEmpty()) return
                val v = params[m.param]
                val order = m.thresholds.indices.sortedBy { m.thresholds[it] }
                val lo = order.lastOrNull { m.thresholds[it] <= v } ?: order.first()
                val hi = order.firstOrNull { m.thresholds[it] >= v } ?: order.last()
                val w = if (lo == hi) 0f else ((v - m.thresholds[lo]) / (m.thresholds[hi] - m.thresholds[lo])).coerceIn(0f, 1f)
                val len = stateLength(s)
                val a = HashMap<Int, Float>(); val b = HashMap<Int, Float>()
                sampleClip(m.clips[lo], clipTime(gimmick.clips[m.clips[lo]], s, time, len), a)
                sampleClip(m.clips[hi], clipTime(gimmick.clips[m.clips[hi]], s, time, len), b)
                for (pid in a.keys + b.keys) {
                    val va = a[pid] ?: defaults[pid]; val vb = b[pid] ?: defaults[pid]
                    sample[pid] = va + (vb - va) * w
                }
            }
        }
    }

    private fun clipTime(clip: AnimClip, s: AnimState, time: Float, stateLen: Float): Float {
        if (s.timeParam >= 0) return params[s.timeParam].coerceIn(0f, 1f) * clip.length
        if (clip.length <= 0f) return 0f
        // ブレンドツリーの子は同じ割合で進める
        val normalized = if (stateLen > 0f) time / stateLen else 0f
        val t = normalized * clip.length
        return if (clip.loop) t - floor(t / clip.length) * clip.length else t.coerceAtMost(clip.length)
    }

    private fun sampleClip(ci: Int, time: Float, sample: HashMap<Int, Float>) {
        val clip = gimmick.clips[ci]
        val pids = clipProps[ci]
        clip.tracks.forEachIndexed { ti, t -> sample[pids[ti]] = Curves.evaluate(t.keys, time) }
    }

    private fun apply(ls: LayerState) {
        val states = ls.layer.states
        val cur = states[ls.state]
        val now = HashMap<Int, Float>()
        sampleState(cur, ls.time, now)
        // Write Defaults OFF: 前に書いた値を保つ
        if (!cur.writeDefaults) for ((pid, v) in ls.written) now.putIfAbsent(pid, v)
        if (ls.prevState >= 0) {
            val prev = HashMap<Int, Float>()
            val ps = states[ls.prevState]
            sampleState(ps, ls.prevTime, prev)
            if (!ps.writeDefaults) for ((pid, v) in ls.written) prev.putIfAbsent(pid, v)
            val w = if (ls.fadeDuration > 0f) (ls.fade / ls.fadeDuration).coerceIn(0f, 1f) else 1f
            for (pid in prev.keys + now.keys) {
                val a = prev[pid] ?: values[pid]
                val b = now[pid] ?: values[pid]
                now[pid] = blend(pid, a, b, w)
            }
        }
        val lw = ls.layer.weight.coerceIn(0f, 1f)
        for ((pid, v) in now) {
            values[pid] = blend(pid, values[pid], v, lw)
            ls.written[pid] = v
        }
    }

    /** 表示や差し替えのような離散値は混ぜずに、半分を超えた側を採る */
    private fun blend(pid: Int, a: Float, b: Float, w: Float): Float = when (props[pid].kind) {
        TrackKind.ACTIVE, TrackKind.RENDERER_ENABLED, TrackKind.MATERIAL, TrackKind.SPRING_ENABLED -> if (w >= 0.5f) b else a
        else -> a + (b - a) * w
    }

    // ------------------------------------------------------------------ 結果

    /** ノードごとの表示（自分だけ。祖先は見ない） */
    fun nodeActive(node: Int): Boolean =
        propIndex[key(TrackKind.ACTIVE, node)]?.let { values[it] > 0.5f } ?: activeByDefault[node]

    /** ノードとその祖先がすべて表示中か（Unity の activeInHierarchy） */
    fun nodeShown(node: Int): Boolean {
        var n = node
        while (n >= 0) {
            if (!nodeActive(n)) return false
            n = avatar.nodes[n].parent
        }
        return true
    }

    /** メッシュを描くか。持っているノードとその祖先がすべて表示中で、メッシュ自体が有効なとき */
    fun meshVisible(mesh: Int): Boolean {
        val n = avatar.meshes[mesh].node
        val renderer = propIndex[key(TrackKind.RENDERER_ENABLED, n)]?.let { values[it] > 0.5f } ?: rendererByDefault[n]
        return renderer && nodeShown(n)
    }

    /** プリミティブ（通し番号）を描くマテリアル。差し替えられていればそちら。マテリアルがなければ -1 */
    fun primitiveMaterial(primitive: Int): Int {
        val v = propIndex[key(TrackKind.MATERIAL, primitive)]?.let { values[it].toInt() } ?: primitiveDefaults[primitive]
        return if (v in avatar.materials.indices) v else primitiveDefaults[primitive]
    }

    /** 揺れもの（springs.json の番号）の部品が有効か。部品を持つノードが隠れているかは見ない */
    fun springEnabled(spring: Int): Boolean =
        propIndex[key(TrackKind.SPRING_ENABLED, spring)]?.let { values[it] > 0.5f } ?: springByDefault[spring]

    /** シェイプキーの重み（通し番号順）を out に書く */
    fun morphWeights(out: FloatArray) {
        for (i in out.indices) {
            out[i] = propIndex[key(TrackKind.MORPH, i)]?.let { values[it] } ?: morphDefaults[i]
        }
    }

    /** アニメーションで動かしているノードの姿勢を、手続きアニメーションの後に上書きする */
    fun applyBones(skinner: Skinner) {
        for ((node, kinds) in animatedNodes) {
            val rest = avatar.nodes[node].rest
            val cur = skinner.pose[node]
            fun v(kind: TrackKind, c: Int, fallback: Float) = propIndex[key(kind, node, c)]?.let { values[it] } ?: fallback
            val t = if (TrackKind.POSITION in kinds) Vec3(v(TrackKind.POSITION, 0, rest.t.x), v(TrackKind.POSITION, 1, rest.t.y), v(TrackKind.POSITION, 2, rest.t.z)) else cur.t
            val r = when {
                TrackKind.ROTATION in kinds -> Quat(v(TrackKind.ROTATION, 0, rest.r.x), v(TrackKind.ROTATION, 1, rest.r.y), v(TrackKind.ROTATION, 2, rest.r.z), v(TrackKind.ROTATION, 3, rest.r.w)).normalized()
                TrackKind.EULER in kinds -> {
                    val e = UnitySpace.quatToEuler(rest.r)
                    UnitySpace.eulerToQuat(v(TrackKind.EULER, 0, e[0]), v(TrackKind.EULER, 1, e[1]), v(TrackKind.EULER, 2, e[2]))
                }
                else -> cur.r
            }
            val s = if (TrackKind.SCALE in kinds) Vec3(v(TrackKind.SCALE, 0, rest.s.x), v(TrackKind.SCALE, 1, rest.s.y), v(TrackKind.SCALE, 2, rest.s.z)) else cur.s
            skinner.pose[node] = Transform(t, r, s)
        }
    }

    private val animatedNodes: Map<Int, Set<TrackKind>> = props
        .filter { it.kind in setOf(TrackKind.POSITION, TrackKind.ROTATION, TrackKind.EULER, TrackKind.SCALE) }
        .groupBy({ it.target }, { it.kind }).mapValues { it.value.toSet() }

    /** 状態名（デバッグ表示用） */
    fun currentStates(): List<String> = layerStates.map { "${it.layer.name}: ${it.layer.states[it.state].name}" }
}

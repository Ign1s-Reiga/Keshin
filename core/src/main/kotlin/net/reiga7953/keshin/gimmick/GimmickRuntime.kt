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
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.SpringCollisionCode
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * アバターのギミック（FX レイヤー）を再生する。Unity の Animator の動きを、よく使われる範囲で真似る。
 *
 * - パラメーターの値で状態が遷移し、状態のアニメーションがノードの表示・シェイプキー・マテリアル・ノードの姿勢を動かす
 *   （と揺れもの・コンストレイントの有効・無効、コンストレイントの重み）
 * - 遷移には切り替え時間があり、その間は前後の状態を混ぜる
 * - Write Defaults が ON の状態は、動かしていない値を初期値に戻す。OFF なら、そのレイヤーが最後に書いた値を保つ
 * - 上のレイヤーから順に重ね、下のレイヤーほど優先される（Unity と同じ）
 *
 * 対応しないもの: サブステートマシンの入口遷移、2 次元のブレンドツリー、トリガー型（真偽値として扱う）、
 * 遷移の割り込み、レイヤーのマスクと加算合成。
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
            ParamType.BOOL -> if (value != 0f) 1f else 0f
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

    /** 表示や差し替えのような離散値（混ぜずに、半分を超えた側を採る） */
    private val discrete = BooleanArray(props.size) {
        when (props[it].kind) {
            TrackKind.ACTIVE, TrackKind.RENDERER_ENABLED, TrackKind.MATERIAL, TrackKind.SPRING_ENABLED, TrackKind.CONSTRAINT_ENABLED, TrackKind.COLLIDER_ENABLED, TrackKind.SPRING_COLLISION -> true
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

    /** コンストレイントの番号 → source の番号 → 値の番号。曲線が無ければ -1（曲線を持たないコンストレイントは null） */
    private val sourceWeightProp: Array<IntArray?> = arrayOfNulls<IntArray>(avatar.constraints.list.size).also { out ->
        props.forEachIndexed { i, p ->
            if (p.kind != TrackKind.CONSTRAINT_SOURCE_WEIGHT) return@forEachIndexed
            val row = out[p.target] ?: IntArray(avatar.constraints.list[p.target].sources.size) { -1 }.also { out[p.target] = it }
            row[p.component] = i
        }
    }

    // ------------------------------------------------------------------ レイヤー

    private fun clipLength(ci: Int): Float = gimmick.clips[ci].length

    private fun stateLength(s: AnimState): Float = when (val m = s.motion) {
        null -> 0f
        is Motion.Clip -> clipLength(m.clip)
        is Motion.Blend1D -> m.clips.maxOfOrNull { clipLength(it) } ?: 0f
    }

    /** レイヤー 1 つの再生の状態と、そのレイヤーが書く値の入れ物 */
    private inner class LayerState(val layer: AnimLayer) {
        var state = layer.defaultState.coerceIn(0, maxOf(0, layer.states.size - 1))
        var time = 0f
        var prevState = -1
        var prevTime = 0f
        var fade = 0f
        var fadeDuration = 0f

        /** このレイヤーのどれかの状態が書く値の番号 */
        val pids: IntArray

        /** 状態 → 流すアニメーション（ブレンドツリーなら子の順）→ 曲線 → [pids] の中の位置 */
        val slots: Array<Array<IntArray>>

        /** 状態の長さ（秒） */
        val lengths = FloatArray(layer.states.size) { stateLength(layer.states[it]) }

        /** ブレンドツリーの状態の、しきい値の小さい順の子の番号 */
        val order: Array<IntArray?> = Array(layer.states.size) { s ->
            (layer.states[s].motion as? Motion.Blend1D)?.let { m -> m.thresholds.indices.sortedBy { m.thresholds[it] }.toIntArray() }
        }

        init {
            fun clipsOf(s: AnimState): IntArray = when (val m = s.motion) {
                null -> IntArray(0)
                is Motion.Clip -> intArrayOf(m.clip)
                is Motion.Blend1D -> m.clips
            }
            val local = LinkedHashMap<Int, Int>()
            for (s in layer.states) for (c in clipsOf(s)) for (pid in clipProps[c]) local.getOrPut(pid) { local.size }
            pids = local.keys.toIntArray()
            slots = Array(layer.states.size) { s -> clipsOf(layer.states[s]).map { c -> IntArray(clipProps[c].size) { local.getValue(clipProps[c][it]) } }.toTypedArray() }
        }

        val cur = FloatArray(pids.size)
        val curSet = BooleanArray(pids.size)
        val prev = FloatArray(pids.size)
        val prevSet = BooleanArray(pids.size)

        /** Write Defaults OFF のために、このレイヤーが最後に書いた値を覚える */
        val written = FloatArray(pids.size)
        val hasWritten = BooleanArray(pids.size)
    }

    private val layerStates = gimmick.layers.filter { it.states.isNotEmpty() }.map { LayerState(it) }

    /** ブレンドツリーの 2 つの子を取り出す置き場（どのレイヤーにも足りる大きさ） */
    private val scratchSize = layerStates.maxOfOrNull { it.pids.size } ?: 0
    private val scratchA = FloatArray(scratchSize)
    private val scratchASet = BooleanArray(scratchSize)
    private val scratchB = FloatArray(scratchSize)
    private val scratchBSet = BooleanArray(scratchSize)

    /** 表情の上書き用（設定ファイルで作った表情）。-1 ならなし */
    var expressionClip = -1

    fun update(dt: Float) {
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

    private fun conditionsMet(t: Transition): Boolean {
        val list = t.conditions
        for (i in list.indices) {
            val c = list[i]
            val v = params[c.param]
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

    private fun advance(ls: LayerState, dt: Float) {
        val layer = ls.layer
        val states = layer.states
        val cur = states[ls.state]
        ls.time += dt * cur.speed
        if (ls.prevState >= 0) {
            ls.prevTime += dt * states[ls.prevState].speed
            ls.fade += dt
            if (ls.fade >= ls.fadeDuration) ls.prevState = -1
            return // 切り替え中は次の遷移を見ない
        }
        val len = ls.lengths[ls.state]
        val normalized = if (len > 0f) ls.time / len else 1f
        var next: Transition? = null
        val any = layer.anyStateTransitions
        for (i in any.indices) {
            val t = any[i]
            val dest = if (t.destination < 0) layer.defaultState else t.destination
            if (dest != ls.state && t.conditions.isNotEmpty() && conditionsMet(t)) {
                next = t
                break
            }
        }
        if (next == null) {
            val own = cur.transitions
            for (i in own.indices) {
                val t = own[i]
                if ((!t.hasExitTime || normalized >= t.exitTime) && (t.conditions.isNotEmpty() || t.hasExitTime) && conditionsMet(t)) {
                    next = t
                    break
                }
            }
        }
        if (next == null) return
        val dest = if (next.destination < 0) layer.defaultState else next.destination
        if (dest !in states.indices) return
        if (next.duration > 0f) {
            ls.prevState = ls.state; ls.prevTime = ls.time; ls.fade = 0f; ls.fadeDuration = next.duration
        }
        ls.state = dest
        ls.time = 0f
    }

    private fun clipTime(clip: AnimClip, s: AnimState, time: Float, stateLen: Float): Float {
        if (s.timeParam >= 0) return params[s.timeParam].coerceIn(0f, 1f) * clip.length
        if (clip.length <= 0f) return 0f
        // ブレンドツリーの子は同じ割合で進める
        val normalized = if (stateLen > 0f) time / stateLen else 0f
        val t = normalized * clip.length
        return if (clip.loop) t - floor(t / clip.length) * clip.length else t.coerceAtMost(clip.length)
    }

    /** アニメーション 1 本を、レイヤーの並びの位置 [slot] へ取り出す */
    private fun sampleClip(ci: Int, time: Float, slot: IntArray, out: FloatArray, set: BooleanArray) {
        val tracks = gimmick.clips[ci].tracks
        for (ti in tracks.indices) {
            val i = slot[ti]
            out[i] = Curves.evaluate(tracks[ti].keys, time)
            set[i] = true
        }
    }

    /** 状態 [s] の値を、レイヤーの並びで [out] に書く（書いたところの [set] を真にする。[set] は呼ぶ側で消しておく） */
    private fun sampleState(ls: LayerState, s: Int, time: Float, out: FloatArray, set: BooleanArray) {
        val state = ls.layer.states[s]
        val slots = ls.slots[s]
        val len = ls.lengths[s]
        when (val m = state.motion) {
            null -> Unit
            is Motion.Clip -> sampleClip(m.clip, clipTime(gimmick.clips[m.clip], state, time, len), slots[0], out, set)
            is Motion.Blend1D -> {
                if (m.clips.isEmpty()) return
                val v = params[m.param]
                val order = ls.order[s]!!
                var lo = order[0]
                for (k in order) if (m.thresholds[k] <= v) lo = k
                var hi = order[order.size - 1]
                var k = order.size - 1
                while (k >= 0) {
                    if (m.thresholds[order[k]] >= v) hi = order[k]
                    k--
                }
                val w = if (lo == hi) 0f else ((v - m.thresholds[lo]) / (m.thresholds[hi] - m.thresholds[lo])).coerceIn(0f, 1f)
                val n = ls.pids.size
                scratchASet.fill(false, 0, n)
                scratchBSet.fill(false, 0, n)
                sampleClip(m.clips[lo], clipTime(gimmick.clips[m.clips[lo]], state, time, len), slots[lo], scratchA, scratchASet)
                sampleClip(m.clips[hi], clipTime(gimmick.clips[m.clips[hi]], state, time, len), slots[hi], scratchB, scratchBSet)
                for (i in 0 until n) {
                    if (!scratchASet[i] && !scratchBSet[i]) continue
                    val pid = ls.pids[i]
                    val va = if (scratchASet[i]) scratchA[i] else defaults[pid]
                    val vb = if (scratchBSet[i]) scratchB[i] else defaults[pid]
                    out[i] = va + (vb - va) * w
                    set[i] = true
                }
            }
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
        sampleState(ls, ls.state, ls.time, ls.cur, ls.curSet)
        if (!states[ls.state].writeDefaults) keepWritten(ls, ls.cur, ls.curSet)
        if (ls.prevState >= 0) {
            ls.prevSet.fill(false)
            sampleState(ls, ls.prevState, ls.prevTime, ls.prev, ls.prevSet)
            if (!states[ls.prevState].writeDefaults) keepWritten(ls, ls.prev, ls.prevSet)
            val w = if (ls.fadeDuration > 0f) (ls.fade / ls.fadeDuration).coerceIn(0f, 1f) else 1f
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
            values[pid] = blend(pid, values[pid], ls.cur[i], lw)
            ls.written[i] = ls.cur[i]
            ls.hasWritten[i] = true
        }
    }

    /** 表示や差し替えのような離散値は混ぜずに、半分を超えた側を採る */
    private fun blend(pid: Int, a: Float, b: Float, w: Float): Float = if (discrete[pid]) (if (w >= 0.5f) b else a) else a + (b - a) * w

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

    /** ノードごとの表示（自分だけ。祖先は見ない） */
    fun nodeActive(node: Int): Boolean {
        val p = activeProp[node]
        return if (p >= 0) values[p] > 0.5f else activeByDefault[node]
    }

    /** ノードとその祖先がすべて表示中か（Unity の activeInHierarchy）。最後の [update] の結果 */
    fun nodeShown(node: Int): Boolean = shown[node]

    /** メッシュを描くか。持っているノードとその祖先がすべて表示中で、メッシュ自体が有効なとき */
    fun meshVisible(mesh: Int): Boolean {
        val n = avatar.meshes[mesh].node
        val p = rendererProp[n]
        val renderer = if (p >= 0) values[p] > 0.5f else rendererByDefault[n]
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
        return if (p >= 0) values[p] > 0.5f else springByDefault[spring]
    }

    /** コンストレイント（constraints.json の番号）の部品が有効か。部品を持つノードが隠れているかは見ない */
    fun constraintEnabled(constraint: Int): Boolean {
        val p = constraintProp[constraint]
        return if (p >= 0) values[p] > 0.5f else constraintByDefault[constraint]
    }

    /** コライダー（springs.json の colliders の番号）の部品が有効か。コライダーを付けるノードが隠れているかは見ない */
    fun colliderEnabled(collider: Int): Boolean {
        val p = colliderProp[collider]
        return if (p >= 0) values[p] > 0.5f else colliderByDefault[collider]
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

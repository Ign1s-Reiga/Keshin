package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.format.JsonObject
import net.reiga7953.keshin.format.StrictJson
import net.reiga7953.keshin.format.asArray
import net.reiga7953.keshin.format.asFloat
import net.reiga7953.keshin.format.asInt
import net.reiga7953.keshin.format.asString
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarParameter
import net.reiga7953.keshin.model.BlendChild
import net.reiga7953.keshin.model.BlendType
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.MorphTarget
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * ブレンドツリーが Unity の Animator と同じに混ざるかを、Unity で記録した値と 1 フレームずつ比べる。
 * 記録は tools/unity-probe の ScenariosMore.cs・ScenariosBlend.cs・ScenariosDiscrete.cs（結果は src/test/resources/unity-probe/blend-trees.json）。
 * 物体 Pk の値はシェイプキー k、表示はノード P0（1 番）、部品の有効はメッシュ（Root）の描画、マテリアルはプリミティブ 0 で見る
 */
class UnityBlendTreeTest {
    private val data = StrictJson.parse(javaClass.getResourceAsStream("/unity-probe/blend-trees.json")!!.readBytes(), "blend-trees.json")

    private val clips = ArrayList<AnimClip>()

    /** 長さ [length] 秒で [from] から [to] へまっすぐ動くシェイプキー [prop] の曲線（Unity の AnimationCurve.Linear）。長さ 0 ならキー 1 つ */
    private fun linear(prop: Int, from: Float, to: Float, length: Float): Track {
        if (length <= 0f) return Track(TrackKind.MORPH, prop, -1, floatArrayOf(0f, from, 0f, 0f))
        val s = (to - from) / length
        return Track(TrackKind.MORPH, prop, -1, floatArrayOf(0f, from, s, s, length, to, s, s))
    }

    private fun clip(length: Float, loop: Boolean, vararg tracks: Track): Motion.Clip {
        clips += AnimClip("c${clips.size}", length, loop, tracks.toList())
        return Motion.Clip(clips.size - 1)
    }

    /** prop [prop] を [length] 秒で 0 から 1 へ上げる、繰り返すクリップ（ScenariosBlend.cs の Ramp） */
    private fun ramp(prop: Int, length: Float) = clip(length, true, linear(prop, 0f, 1f, length))

    /** 子 k が prop k を 1 にする、長さ 1 秒のクリップ。最後の prop はすべての子が 1 にする（ScenariosMore.cs の Children） */
    private fun children(n: Int) = List(n) { k -> clip(1f, true, linear(k, 1f, 1f, 1f), linear(n, 1f, 1f, 1f)) }

    private fun float(name: String, default: Float = 0f) = AvatarParameter(name, ParamType.FLOAT, default)
    private fun bool(name: String) = AvatarParameter(name, ParamType.BOOL)

    private fun tree(type: BlendType, param: Int = -1, paramY: Int = -1, normalized: Boolean = false, children: Array<BlendChild>) = Motion.Blend(type, param, paramY, normalized, children.toList())

    private fun at(threshold: Float, motion: Motion, timeScale: Float = 1f, cycleOffset: Float = 0f) = BlendChild(motion, threshold = threshold, timeScale = timeScale, cycleOffset = cycleOffset)
    private fun point(x: Float, y: Float, motion: Motion) = BlendChild(motion, x = x, y = y)
    private fun weighted(param: Int, motion: Motion) = BlendChild(motion, param = param)

    private fun state(name: String, motion: Motion?, vararg transitions: Transition, writeDefaults: Boolean = true) =
        AnimState(name, motion, 1f, writeDefaults, -1, transitions.toList())

    /** 状態 1 つ（ブレンドツリー）のレイヤー */
    private fun single(motion: Motion) = AnimLayer("Base Layer", 1f, 0, listOf(state("BT", motion)), emptyList(), emptyList())

    private fun layer(vararg states: AnimState) = AnimLayer("Base Layer", 1f, 0, states.toList(), emptyList(), emptyList())

    /** メッシュはノード 0（Root）、表示を見るノード P0（1 番）、マテリアル [materials] 個（0 が start、1 が A、2 が B、3 が C） */
    private fun avatar(params: List<AvatarParameter>, layer: AnimLayer, props: Int, defaults: Float, materials: Int): Avatar {
        val prim = Primitive(0, FloatArray(3), floatArrayOf(0f, 0f, 1f), FloatArray(2), null, null, null, null, intArrayOf(0, 0, 0), List(props) { MorphTarget.dense(FloatArray(3), null) })
        val gimmick = Gimmick(IntArray(0), params, clips.toList(), listOf(layer), emptyList(), emptyList())
        return TestAvatars.build(
            "probe", 1f, listOf(TestAvatars.NodeSpec("Root", -1, Transform.IDENTITY), TestAvatars.NodeSpec("P0", 0, Transform.IDENTITY)), meshNode = 0, joints = IntArray(0),
            primitive = prim, morphNames = List(props) { "p$it" }, materials = List(materials) { TestAvatars.material("m$it") }, gimmick = gimmick,
            morphWeights = FloatArray(props) { defaults },
        )
    }

    /** 記録の prop [k] の [key]（a・e・m）のフレーム [f] の値 */
    private fun JsonObject.recorded(key: String, k: Int, f: Int): String = array(key).items[k].asArray(key).items[f].let { if (key == "m") it.asString(key) else it.asInt(key, 0..1).toString() }

    /**
     * Unity の記録 [name] と、同じパラメーターの変化で 1 フレームずつ値を比べる（物体の値の既定は [defaults]）。
     * [tolerance] はフレームごとの許す差、[check] はほかの値を比べて違いを返す
     */
    private fun compare(
        name: String, params: List<AvatarParameter>, layer: AnimLayer, props: Int, defaults: Float = 0f, materials: Int = 1,
        tolerance: (Map<String, Float>) -> Float = { 2e-4f }, check: ((JsonObject, GimmickRuntime, Int) -> List<String>)? = null,
    ) {
        val s: JsonObject = data.obj(name)
        val dt = s.float("dt")
        val events = s.array("events").items.map { e ->
            val a = e.asArray(name).items
            Triple(a[0].asInt(name, 0..100000), a[1].asString(name), a[2].asFloat(name))
        }
        val expected = s.array("v").items.map { v -> v.asArray(name).items.map { it.asFloat(name) } }
        val rt = GimmickRuntime(avatar(params, layer, props, defaults, materials))
        val weights = FloatArray(props)
        val now = HashMap<String, Float>()
        val wrong = ArrayList<String>()
        for (f in expected[0].indices) {
            for ((frame, p, v) in events) {
                if (frame != f) continue
                // VRChat の小数のパラメーターは -1〜1 だが、混ぜ方を確かめるために外の値も入れる（setParam は -1〜1 に収める）
                rt.params[rt.paramIndexOf(p)] = v
                now[p] = v
            }
            rt.update(if (f == 0) 0f else dt)
            rt.morphWeights(weights)
            val tol = tolerance(now)
            for (k in 0 until minOf(props, expected.size)) {
                if (abs(weights[k] - expected[k][f]) > tol) wrong += "フレーム $f（$now）の値 $k: Unity ${expected[k][f]}、Keshin ${weights[k]}"
            }
            if (check != null) wrong += check(s, rt, f)
        }
        assertTrue(wrong.isEmpty(), "$name で Unity と ${wrong.size} か所違う\n" + wrong.take(12).joinToString("\n"))
    }

    @Test
    fun oneDimensionIsPiecewiseLinearAndClamped() {
        val c = children(4)
        compare("bt01_1d", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(-1f, c[0]), at(0f, c[1]), at(0.5f, c[2]), at(1f, c[3])))), props = 5)
        clips.clear()
        // 子が動かさない値は、Write Defaults が ON なら初期値で埋める
        val d = children(2)
        compare("bt09_1d_defaults", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, d[0]), at(1f, d[1])))), props = 3, defaults = 0.5f)
    }

    @Test
    fun twoDimensionsMixByDirectionAndPosition() {
        val layouts = listOf(
            Triple("bt02_simple_directional_center", BlendType.SIMPLE_DIRECTIONAL_2D, listOf(0f to 0f, 0f to 1f, 1f to 0f, 0f to -1f, -1f to 0f)),
            Triple("bt03_simple_directional_nocenter", BlendType.SIMPLE_DIRECTIONAL_2D, listOf(0f to 1f, 1f to 0f, 0f to -1f, -1f to 0f)),
            Triple("bt04_simple_directional_uneven", BlendType.SIMPLE_DIRECTIONAL_2D, listOf(0f to 0f, 0f to 1f, 0.8f to 0.6f, -0.5f to -0.5f)),
            Triple("bt05_freeform_directional", BlendType.FREEFORM_DIRECTIONAL_2D, listOf(0f to 0f, 0f to 1f, 0f to 2f, 1f to 0f, -0.7f to -0.7f, 0.5f to 0.5f)),
            Triple("bt06_freeform_cartesian", BlendType.FREEFORM_CARTESIAN_2D, listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f, -1f to 0.5f)),
            Triple("bt07_freeform_directional_nocenter", BlendType.FREEFORM_DIRECTIONAL_2D, listOf(0f to 1f, 1f to 0f, 0f to -1f, -1f to 0f, 0.5f to 0.5f)),
        )
        for ((name, type, points) in layouts) {
            clips.clear()
            val c = children(points.size)
            val t = tree(type, 0, 1, children = points.mapIndexed { k, (x, y) -> point(x, y, c[k]) }.toTypedArray())
            // 自由な方向は、子の点からいちばん大きいもの（2）より外の点で Unity と 1% ほど違うことがある
            val tol = { now: Map<String, Float> -> if (type == BlendType.FREEFORM_DIRECTIONAL_2D && maxOf(abs(now["x"] ?: 0f), abs(now["y"] ?: 0f)) > 2f) 1e-2f else 2e-4f }
            compare(name, listOf(float("x"), float("y")), single(t), props = points.size + 1, tolerance = tol)
        }
    }

    @Test
    fun directWeightsAreTheParametersAndTheRestIsTheDefaultPose() {
        for (normalized in listOf(false, true)) {
            for (defaults in listOf("0", "0.5")) {
                clips.clear()
                val c = children(3)
                val t = tree(BlendType.DIRECT, normalized = normalized, children = Array(3) { weighted(it, c[it]) })
                compare("bt08_direct_${if (normalized) "normalized" else "raw"}_default$defaults", listOf(float("p0"), float("p1"), float("p2")), single(t), props = 5, defaults = defaults.toFloat())
            }
        }
        clips.clear()
        // 入れ子: ダイレクトの中の 1 次元
        val c = children(3)
        val inner = tree(BlendType.SIMPLE_1D, 2, children = arrayOf(at(0f, c[0]), at(1f, c[1])))
        compare("bt10_nested_direct_1d", listOf(float("p0"), float("p1"), float("x")), single(tree(BlendType.DIRECT, children = arrayOf(weighted(0, inner), weighted(1, c[2])))), props = 4)
    }

    @Test
    fun theStateLengthMixesTheChildrenByWeight() {
        for (type in listOf("Simple1D", "Direct")) {
            clips.clear()
            val one = ramp(0, 1f)
            val two = ramp(1, 2f)
            val t = if (type == "Simple1D") tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, one), at(1f, two))) else tree(BlendType.DIRECT, children = arrayOf(weighted(1, one), weighted(2, two)))
            compare("bt11_lengths_$type", listOf(float("x", 0.5f), float("p0", 0.5f), float("p1", 0.5f)), single(t), props = 2)
        }
        // ダイレクトで重みの和が 1 より小さければ和で割る（0 なら 1 秒）。和で割るのは状態全体の重み
        for (normalized in listOf(false, true)) {
            clips.clear()
            val t = tree(BlendType.DIRECT, normalized = normalized, children = arrayOf(weighted(0, ramp(0, 1f)), weighted(1, ramp(1, 2f))))
            compare("bt12_direct_lengths_${if (normalized) "normalized" else "raw"}", listOf(float("p0"), float("p1")), single(t), props = 2)
        }
        clips.clear()
        val inner = tree(BlendType.SIMPLE_1D, 2, children = arrayOf(at(0f, ramp(0, 1f)), at(1f, ramp(1, 3f))))
        compare("bt13_nested_lengths", listOf(float("p0"), float("p1"), float("x")), single(tree(BlendType.DIRECT, children = arrayOf(weighted(0, inner), weighted(1, ramp(2, 2f))))), props = 3)
        clips.clear()
        val corners = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)
        compare("bt14_lengths_2d", listOf(float("x"), float("y")), single(tree(BlendType.FREEFORM_CARTESIAN_2D, 0, 1, children = Array(4) { point(corners[it].first, corners[it].second, ramp(it, it + 1f)) })), props = 4)
        clips.clear()
        val direct = tree(BlendType.DIRECT, children = arrayOf(weighted(1, ramp(0, 1f))))
        compare("bt19_nested_direct_in_1d", listOf(float("x", 0.5f), float("p0", 0.4f)), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, direct), at(1f, ramp(1, 3f))))), props = 3, defaults = 0.5f)
    }

    @Test
    fun timeScaleOnlyChangesTheLengthAndCycleOffsetShiftsTheChild() {
        compare("bt15_timescale", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, ramp(0, 1f)), at(1f, ramp(1, 1f), timeScale = 2f)))), props = 2)
        clips.clear()
        compare("bt16_cycleoffset", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, ramp(0, 1f)), at(1f, ramp(1, 1f), cycleOffset = 0.25f)))), props = 2)
    }

    @Test
    fun emptyChildrenAreLeftOutAndZeroLengthClipsAddNoLength() {
        // モーションの無い子は Unity でも無いもの（変換ツールは書かない）
        compare("bt17_empty_child_null", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(1f, ramp(1, 2f))))), props = 2, defaults = 0.5f)
        for ((name, first) in listOf("nocurves" to { clip(0f, false) }, "zero" to { clip(0f, false, linear(0, 1f, 1f, 0f)) })) {
            clips.clear()
            compare("bt17_empty_child_$name", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, first()), at(1f, ramp(1, 2f))))), props = 2, defaults = 0.5f)
        }
    }

    @Test
    fun writeDefaultsOffFillsTheRestWithTheLastValue() {
        for (type in listOf("Simple1D", "Direct")) {
            for (wd in listOf(false, true)) {
                clips.clear()
                val before = clip(1f, true, linear(0, 0.9f, 0.9f, 1f), linear(1, 0.9f, 0.9f, 1f), linear(2, 0.9f, 0.9f, 1f))
                val only0 = clip(1f, true, linear(0, 1f, 1f, 1f))
                val only1 = clip(1f, true, linear(1, 1f, 1f, 1f))
                val t = if (type == "Simple1D") tree(BlendType.SIMPLE_1D, 1, children = arrayOf(at(0f, only0), at(1f, only1))) else tree(BlendType.DIRECT, children = arrayOf(weighted(2, only0), weighted(3, only1)))
                val p = state("P", before, Transition(1, listOf(Condition(0, ConditionMode.IF, 0f))), writeDefaults = wd)
                val params = listOf(bool("h"), float("x", 0.5f), float("p0", 0.5f), float("p1"))
                compare("bt18_wd_${type}_${if (wd) "on" else "off"}", params, layer(p, state("T", t, writeDefaults = wd)), props = 3, defaults = 0.2f)
            }
        }
    }

    @Test
    fun relativeDurationsFollowTheBlendTreeLength() {
        val t = tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, clip(1f, true, linear(0, 1f, 1f, 1f))), at(1f, clip(3f, true, linear(0, 1f, 1f, 3f)))))
        val go = Transition(1, listOf(Condition(1, ConditionMode.IF, 0f)), duration = 0.5f, durationRelative = true)
        compare("bt21_relative_duration", listOf(float("x"), bool("h")), layer(state("BT", t, go), state("B", clip(1f, true, linear(1, 1f, 1f, 1f)))), props = 2)
    }

    @Test
    fun switchesInBlendTreesAreOnAboveZeroAndMaterialsTakeTheHeaviestChild() {
        fun active(v: Float) = clip(1f, true, Track(TrackKind.ACTIVE, 1, -1, floatArrayOf(0f, v, 0f, 0f)))
        compare("bt20_active_blend", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, active(1f)), at(1f, active(0f))))), props = 1) { s, rt, f ->
            val a = if (rt.nodeActive(1)) "1" else "0"
            if (a != s.recorded("a", 0, f)) listOf("フレーム $f の表示: Unity ${s.recorded("a", 0, f)}、Keshin $a") else emptyList()
        }
        clips.clear()
        fun enabled(v: Float) = clip(1f, true, Track(TrackKind.RENDERER_ENABLED, 0, -1, floatArrayOf(0f, v, 0f, 0f)))
        compare("dc02_enabled_blend", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, enabled(1f)), at(1f, enabled(0f))))), props = 1) { s, rt, f ->
            val e = if (rt.meshVisible(0)) "1" else "0"
            if (e != s.recorded("e", 0, f)) listOf("フレーム $f の有効: Unity ${s.recorded("e", 0, f)}、Keshin $e") else emptyList()
        }
        val names = listOf("start", "A", "B", "C")
        fun material(m: Float) = clip(1f, true, Track(TrackKind.MATERIAL, 0, -1, floatArrayOf(0f, m, 0f, 0f)))
        val checkMaterial = { s: JsonObject, rt: GimmickRuntime, f: Int ->
            val m = names[rt.primitiveMaterial(0)]
            if (m != s.recorded("m", 0, f)) listOf("フレーム $f のマテリアル: Unity ${s.recorded("m", 0, f)}、Keshin $m") else emptyList()
        }
        for (three in listOf(false, true)) {
            clips.clear()
            val kids = listOfNotNull(at(0f, material(1f)), at(1f, material(2f)), if (three) at(2f, material(3f)) else null)
            compare("dc04_material_blend_${if (three) 3 else 2}", listOf(float("x")), single(tree(BlendType.SIMPLE_1D, 0, children = kids.toTypedArray())), props = 1, materials = 4, check = checkMaterial)
        }
        // 片方の子しか動かさなければ、その子の重みが 0 になるまでその子のマテリアル
        clips.clear()
        val partial = tree(BlendType.SIMPLE_1D, 0, children = arrayOf(at(0f, material(1f)), at(1f, clip(1f, true, linear(0, 1f, 1f, 1f)))))
        compare("dc05_material_partial", listOf(float("x")), single(partial), props = 1, materials = 4, check = checkMaterial)
    }
}

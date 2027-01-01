package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.format.JsonObject
import net.reiga7953.keshin.format.StrictJson
import net.reiga7953.keshin.format.asArray
import net.reiga7953.keshin.format.asFloat
import net.reiga7953.keshin.format.asInt
import net.reiga7953.keshin.format.asString
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.model.AdditiveReference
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
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * レイヤーのマスクと加算が Unity の Animator と同じに重なるかを、Unity で記録した値と 1 フレームずつ比べる。
 * 記録は tools/unity-probe の ScenariosMore.cs・ScenariosLayers.cs（結果は src/test/resources/unity-probe/layers.json）。
 * 物体 Pk はノード k + 1 で、値はシェイプキー k、位置の x・拡縮の x・表示はそのノード、マテリアルはプリミティブ 0（P0）で見る
 */
class UnityLayerTest {
    private val data = StrictJson.parse(javaClass.getResourceAsStream("/unity-probe/layers.json")!!.readBytes(), "layers.json")

    private val clips = ArrayList<AnimClip>()

    /** 長さ [length] 秒で [from] から [to] へまっすぐ動く曲線（Unity の AnimationCurve.Linear） */
    private fun linear(kind: TrackKind, target: Int, component: Int, from: Float, to: Float, length: Float): Track {
        val s = (to - from) / length
        return Track(kind, target, component, floatArrayOf(0f, from, s, s, length, to, s, s))
    }

    /** 物体 [prop] の値（シェイプキー） */
    private fun v(prop: Int, from: Float, to: Float, length: Float = 1f) = linear(TrackKind.MORPH, prop, -1, from, to, length)

    /** 物体 [prop] の位置の x */
    private fun x(prop: Int, from: Float, to: Float) = linear(TrackKind.POSITION, prop + 1, 0, from, to, 1f)

    /** 物体 [prop] の拡縮の x */
    private fun scale(prop: Int, from: Float, to: Float) = linear(TrackKind.SCALE, prop + 1, 0, from, to, 1f)

    /** 物体 [prop] のオイラー角（度） */
    private fun euler(prop: Int, x0: Float, x1: Float, z0: Float, z1: Float) =
        arrayOf(linear(TrackKind.EULER, prop + 1, 0, x0, x1, 1f), linear(TrackKind.EULER, prop + 1, 1, 0f, 0f, 1f), linear(TrackKind.EULER, prop + 1, 2, z0, z1, 1f))

    /** 物体 [prop] の表示 */
    private fun active(prop: Int, value: Float) = Track(TrackKind.ACTIVE, prop + 1, -1, floatArrayOf(0f, value, 0f, 0f))

    /** P0 のマテリアル（1 が A、2 が B） */
    private fun material(m: Float) = Track(TrackKind.MATERIAL, 0, -1, floatArrayOf(0f, m, 0f, 0f))

    private fun clip(loop: Boolean, vararg tracks: Track, reference: AdditiveReference? = null): Motion.Clip {
        clips += AnimClip("c${clips.size}", 1f, loop, tracks.toList(), reference)
        return Motion.Clip(clips.size - 1)
    }

    private fun state(name: String, motion: Motion?, vararg transitions: Transition, writeDefaults: Boolean = true) =
        AnimState(name, motion, 1f, writeDefaults, -1, transitions.toList())

    private fun layer(vararg states: AnimState, weight: Float = 1f, additive: Boolean = false, mask: IntArray? = null) =
        AnimLayer("L", weight, 0, states.toList(), emptyList(), emptyList(), additive, mask)

    /** 状態 1 つ（何も流さない）のいちばん下のレイヤー */
    private val empty: AnimLayer get() = layer(state("Base", null))

    private fun avatar(params: List<AvatarParameter>, layers: List<AnimLayer>, props: Int, defaults: FloatArray): Avatar {
        val prim = Primitive(0, FloatArray(3), floatArrayOf(0f, 0f, 1f), FloatArray(2), null, null, null, null, intArrayOf(0, 0, 0), List(props) { MorphTarget.dense(FloatArray(3), null) })
        val gimmick = Gimmick(IntArray(0), params, clips.toList(), layers, emptyList(), emptyList())
        val nodes = listOf(TestAvatars.NodeSpec("Root", -1, Transform.IDENTITY)) + List(props) { TestAvatars.NodeSpec("P$it", 0, Transform.IDENTITY) }
        return TestAvatars.build(
            "probe", 1f, nodes, meshNode = 0, joints = IntArray(0), primitive = prim, morphNames = List(props) { "p$it" },
            materials = listOf("start", "A", "B").map { TestAvatars.material(it) }, gimmick = gimmick, morphWeights = defaults,
        )
    }

    private fun JsonObject.recorded(key: String, k: Int, f: Int): Float = array(key).items[k].asArray(key).items[f].asFloat(key)

    /**
     * Unity の記録 [name] と 1 フレームずつ比べる（物体の値の既定は [defaults]）。値と位置の x と表示はいつも、
     * [scales] なら拡縮の x、[materials] なら P0 のマテリアルも比べる
     */
    private fun compare(
        name: String, params: List<AvatarParameter>, layers: List<AnimLayer>, props: Int, defaults: FloatArray = FloatArray(props),
        scales: Boolean = false, materials: Boolean = false,
    ) {
        val s: JsonObject = data.obj(name)
        val dt = s.float("dt")
        val events = s.array("events").items.map { e ->
            val a = e.asArray(name).items
            Triple(a[0].asInt(name, 0..100000), a[1].asString(name), a[2].asFloat(name))
        }
        val avatar = avatar(params, layers, props, defaults)
        val rt = GimmickRuntime(avatar)
        val skinner = Skinner(avatar)
        val weights = FloatArray(props)
        val names = listOf("start", "A", "B")
        val wrong = ArrayList<String>()
        val frames = s.array("v").items[0].asArray(name).items.size
        for (f in 0 until frames) {
            for ((frame, p, v) in events) if (frame == f) rt.setParam(p, v, local = true)
            rt.update(if (f == 0) 0f else dt)
            rt.morphWeights(weights)
            rt.applyBones(skinner)
            for (k in 0 until props) {
                fun near(what: String, unity: Float, keshin: Float) {
                    if (abs(unity - keshin) > 2e-4f) wrong += "フレーム $f の P$k の$what: Unity $unity、Keshin $keshin"
                }
                near("値", s.recorded("v", k, f), weights[k])
                near("位置の x", s.recorded("x", k, f), skinner.pose[k + 1].t.x)
                if (scales) near("拡縮の x", s.recorded("s", k, f), skinner.pose[k + 1].s.x)
                val shown = if (rt.nodeActive(k + 1)) 1f else 0f
                if (shown != s.recorded("a", k, f)) wrong += "フレーム $f の P$k の表示: Unity ${s.recorded("a", k, f)}、Keshin $shown"
            }
            if (materials) {
                val m = names[rt.primitiveMaterial(0)]
                val unity = s.array("m").items[0].asArray("m").items[f].asString("m")
                if (m != unity) wrong += "フレーム $f のマテリアル: Unity $unity、Keshin $m"
            }
        }
        assertTrue(wrong.isEmpty(), "$name で Unity と ${wrong.size} か所違う\n" + wrong.take(12).joinToString("\n"))
    }

    @Test
    fun masksStopOnlyTransformCurves() {
        // P0 を外したマスク（いちばん上の "" はノードでない）。表示とシェイプキーは止めない
        for (variant in listOf("listed", "unlisted")) {
            clips.clear()
            val set = clip(false, v(0, 1f, 1f), x(0, 1f, 1f), active(0, 0f), v(1, 1f, 1f), x(1, 1f, 1f), active(1, 0f), v(2, 1f, 1f))
            compare("ly01_mask_$variant", emptyList(), listOf(empty, layer(state("Set", set), mask = intArrayOf(2))), props = 3)
        }
        // Transform が 1 つも無いマスクは何も止めない（変換ツールはマスクなしにする）。いちばん下のレイヤーのマスクも効く
        clips.clear()
        val set = clip(false, v(0, 1f, 1f), x(0, 1f, 1f), x(1, 1f, 1f))
        compare("ly04_mask_empty", emptyList(), listOf(empty, layer(state("Set", set))), props = 2)
        compare("ly04_mask_base", emptyList(), listOf(layer(state("Set", set), mask = intArrayOf(2))), props = 2)
    }

    @Test
    fun additiveLayersAddTheDifferenceFromTheFirstFrame() {
        for (weight in listOf("1", "0.5")) {
            clips.clear()
            val base = clip(false, v(0, 0.5f, 0.5f), x(0, 0.5f, 0.5f))
            val add = clip(true, v(0, 0.2f, 1.2f), x(0, 0.2f, 1.2f), v(1, 0.3f, 0.3f), x(1, 0.3f, 0.7f), active(2, 0f))
            val layers = listOf(layer(state("Base", base)), layer(state("Add", add), weight = weight.toFloat(), additive = true))
            compare("ly02_additive_w$weight", emptyList(), layers, props = 3, defaults = floatArrayOf(0f, 0.1f, 0f))
        }
        // 基準を別のアニメーションにする。基準のアニメーションが動かさない値の基準は 0
        clips.clear()
        val base = clip(false, v(0, 0.5f, 0.5f))
        val reference = clip(false, v(0, 0.7f, 0.7f))
        val add = clip(true, v(0, 0.2f, 1.2f), reference = AdditiveReference(reference.clip, 0f))
        compare("ly03_additive_reference", emptyList(), listOf(layer(state("Base", base)), layer(state("Add", add), additive = true)), props = 2)
        clips.clear()
        val base2 = clip(false, v(0, 0.5f, 0.5f))
        val reference2 = clip(false, v(1, 0.7f, 0.7f))
        val add2 = clip(true, v(0, 0.2f, 1.2f), v(1, 0.3f, 0.3f), reference = AdditiveReference(reference2.clip, 0f))
        compare("ly11_additive_reference_missing", emptyList(), listOf(layer(state("Base", base2)), layer(state("Add", add2), additive = true)), props = 2, defaults = floatArrayOf(0.1f, 0.05f))
    }

    @Test
    fun additiveScalesAddAndRotationsAreLeftOut() {
        for (weight in listOf("1", "0.5")) {
            clips.clear()
            val base = clip(false, *euler(0, 0f, 0f, 90f, 90f), scale(0, 2f, 2f))
            val add = clip(true, *euler(0, 0f, 60f, 0f, 0f), scale(0, 1f, 1.5f))
            // 回転は比べない（加算のレイヤーの回転は再生しない）
            compare("ly05_additive_rotation_w$weight", emptyList(), listOf(layer(state("Base", base)), layer(state("Add", add), weight = weight.toFloat(), additive = true)), props = 1, scales = true)
        }
    }

    @Test
    fun additiveWriteDefaultsOffAddsTheDefaultOfWhatTheStateDoesNotMove() {
        for (wd in listOf(false, true)) {
            clips.clear()
            val base = clip(false, v(0, 0.5f, 0.5f), v(1, 0.5f, 0.5f))
            val a = state("A", clip(true, v(0, 0.2f, 0.6f)), Transition(1, listOf(Condition(0, ConditionMode.IF, 0f)), duration = 0.25f), writeDefaults = wd)
            val b = state("B", clip(true, v(1, 0.1f, 0.4f)), writeDefaults = wd)
            val layers = listOf(layer(state("Base", base)), layer(a, b, additive = true))
            compare("ly07_additive_wd_${if (wd) "on" else "off"}", listOf(AvatarParameter("b", ParamType.BOOL)), layers, props = 2, defaults = floatArrayOf(0.1f, 0.1f))
        }
    }

    @Test
    fun additiveBlendTreesAddEachChildsDifference() {
        val base = clip(false, v(0, 0.5f, 0.5f))
        val tree = Motion.Blend(BlendType.SIMPLE_1D, 0, -1, false, listOf(BlendChild(clip(true, v(0, 0.2f, 0.4f)), threshold = 0f), BlendChild(clip(true, v(0, 0.6f, 1.2f)), threshold = 1f)))
        val layers = listOf(layer(state("Base", base)), layer(state("Tree", tree), additive = true))
        compare("ly08_additive_tree", listOf(AvatarParameter("x", ParamType.FLOAT, 0.5f)), layers, props = 2)
    }

    @Test
    fun materialsAreReplacedEvenInAdditiveLayersAndPastHalfTheWeight() {
        val base = clip(false, material(1f))
        val add = clip(true, active(1, 0f), material(2f))
        compare("ly09_additive_switch", emptyList(), listOf(layer(state("Base", base)), layer(state("Add", add), additive = true)), props = 2, materials = true)
        for (weight in listOf("0.25", "0.5", "0.75")) {
            clips.clear()
            val over = clip(true, active(1, 0f), material(2f))
            compare("ly10_override_switch_w$weight", emptyList(), listOf(empty, layer(state("Over", over), weight = weight.toFloat())), props = 2, materials = true)
        }
    }
}

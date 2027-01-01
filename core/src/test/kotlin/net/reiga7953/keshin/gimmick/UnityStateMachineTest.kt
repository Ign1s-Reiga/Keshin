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
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.InterruptionSource
import net.reiga7953.keshin.model.MorphTarget
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.model.TransitionBranch
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 状態機械が Unity の Animator と同じに動くかを、Unity で記録した値と 1 フレームずつ比べる。
 * 記録は tools/unity-probe の Scenarios.cs（結果は src/test/resources/unity-probe/state-machines.json）。
 * 状態はシェイプキー 0 の値で見分ける（A=1・B=2・C=3・D=4・E=5・H=6）。
 * ここで組むギミックは、Unity のコントローラーを変換ツールと同じ決まりで 1 列に開いたもの（GimmickBuilder.Layer）
 */
class UnityStateMachineTest {
    private val data = StrictJson.parse(javaClass.getResourceAsStream("/unity-probe/state-machines.json")!!.readBytes(), "state-machines.json")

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

    /** prop に値 v を出し続ける、長さ 1 秒のクリップ（Scenarios.cs の Mark） */
    private fun mark(v: Float, prop: Int = 0) = clip(1f, false, linear(prop, v, v, 1f))

    private fun cond(p: Int, mode: ConditionMode = ConditionMode.IF, threshold: Float = 0f) = Condition(p, mode, threshold)

    private fun state(name: String, motion: Motion?, vararg transitions: Transition, writeDefaults: Boolean = true, speed: Float = 1f, speedParam: Int = -1) =
        AnimState(name, motion, speed, writeDefaults, -1, transitions.toList(), speedParam)

    private fun go(
        destination: Int, vararg conditions: Condition, duration: Float = 0f, exitTime: Float? = null, offset: Float = 0f,
        interruption: InterruptionSource = InterruptionSource.NONE, ordered: Boolean = false, toSelf: Boolean = false, branches: List<TransitionBranch> = emptyList(),
        relative: Boolean = false,
    ) = Transition(destination, conditions.toList(), exitTime != null, exitTime ?: 1f, duration, offset, interruption, ordered, toSelf, branches, relative)

    private fun branch(destination: Int, vararg conditions: Condition) = TransitionBranch(destination, conditions.toList())

    private fun bool(name: String, default: Float = 0f) = AvatarParameter(name, ParamType.BOOL, default)
    private fun trigger(name: String) = AvatarParameter(name, ParamType.TRIGGER)
    private fun float(name: String, default: Float) = AvatarParameter(name, ParamType.FLOAT, default)

    private fun layer(states: List<AnimState>, default: Int = 0, any: List<Transition> = emptyList(), entry: List<TransitionBranch> = emptyList()) =
        AnimLayer("Base Layer", 1f, default, states, any, entry)

    /** メッシュはノード 0（Root）。[children] 個の子ノード（P0、P1…）と、[materials] 個のマテリアルを持つ */
    private fun avatar(params: List<AvatarParameter>, layer: AnimLayer, props: Int, children: Int = 0, materials: Int = 1): Avatar {
        val prim = Primitive(0, FloatArray(3), floatArrayOf(0f, 0f, 1f), FloatArray(2), null, null, null, null, intArrayOf(0, 0, 0), List(props) { MorphTarget.dense(FloatArray(3), null) })
        val gimmick = Gimmick(IntArray(0), params, clips.toList(), listOf(layer), emptyList(), emptyList())
        val nodes = listOf(TestAvatars.NodeSpec("Root", -1, Transform.IDENTITY)) + List(children) { TestAvatars.NodeSpec("P$it", 0, Transform.IDENTITY) }
        return TestAvatars.build(
            "probe", 1f, nodes, meshNode = 0, joints = IntArray(0), primitive = prim,
            morphNames = List(props) { "p$it" }, materials = List(materials) { TestAvatars.material("m$it") }, gimmick = gimmick,
        )
    }

    /**
     * Unity の記録 [name] と、同じパラメーターの変化で 1 フレームずつ比べる。トリガーの値も比べる。
     * [check] は記録とランタイムを受け取り、ほかの値を比べて違いを返す（[avatar] の [children]・[materials] で組んだもの）
     */
    private fun compare(
        name: String, params: List<AvatarParameter>, layer: AnimLayer, props: Int = 2, children: Int = 0, materials: Int = 1,
        check: ((JsonObject, GimmickRuntime, Int) -> List<String>)? = null,
    ) {
        val s: JsonObject = data.obj(name)
        val dt = s.float("dt")
        val events = s.array("events").items.map { e ->
            val a = e.asArray(name).items
            Triple(a[0].asInt(name, 0..100000), a[1].asString(name), a[2].asFloat(name))
        }
        val expected = s.array("v").items.map { v -> v.asArray(name).items.map { it.asFloat(name) } }
        val triggers = params.filter { it.type == ParamType.TRIGGER }.map { p -> p.name to s.obj("p").array(p.name).items.map { it.asFloat(name) } }
        val rt = GimmickRuntime(avatar(params, layer, props, children, materials))
        val weights = FloatArray(props)
        val wrong = ArrayList<String>()
        for (f in expected[0].indices) {
            for ((frame, p, v) in events) if (frame == f) rt.setParam(p, v, local = true)
            rt.update(if (f == 0) 0f else dt)
            rt.morphWeights(weights)
            for (k in 0 until minOf(props, expected.size)) {
                if (abs(weights[k] - expected[k][f]) > 2e-4f) wrong += "フレーム $f の値 $k: Unity ${expected[k][f]}、Keshin ${weights[k]}"
            }
            for ((p, values) in triggers) if (rt.param(p) != values[f]) wrong += "フレーム $f のトリガー $p: Unity ${values[f]}、Keshin ${rt.param(p)}"
            if (check != null) wrong += check(s, rt, f)
        }
        assertTrue(wrong.isEmpty(), "$name で Unity と ${wrong.size} か所違う\n" + wrong.take(12).joinToString("\n"))
    }

    /** 記録の prop [k] の [key]（a・e・m）のフレーム [f] の値 */
    private fun JsonObject.recorded(key: String, k: Int, f: Int): String = array(key).items[k].asArray(key).items[f].let { if (key == "m") it.asString(key) else it.asInt(key, 0..1).toString() }

    @Test
    fun entryTransitionsAreNotCheckedAtTheStart() {
        compare("sm01_entry_start", listOf(bool("a", 1f)), layer(listOf(state("A", mark(1f)), state("B", mark(2f))), entry = listOf(branch(1, cond(0)))))
    }

    @Test
    fun theExitGoesBackThroughTheEntryTransitions() {
        val a = state("A", mark(1f), go(-1, cond(1), duration = 0.5f))
        val b = state("B", mark(2f), go(-1, cond(2)))
        compare("sm02_exit_reenter", listOf(bool("a"), bool("b"), bool("c")), layer(listOf(a, b), entry = listOf(branch(1, cond(0)))))
    }

    @Test
    fun enteringASubStateMachineChecksItsEntryTransitions() {
        for (a in listOf("0", "1")) {
            clips.clear()
            // A → サブステートマシン S（入口: a なら S1、そうでなければ最初の状態 S2）
            val states = listOf(state("A", mark(1f), go(2, cond(1), duration = 0.25f, branches = listOf(branch(1, cond(0))))), state("S/S1", mark(2f)), state("S/S2", mark(3f)))
            compare("sm03_sub_entry_a$a", listOf(bool("a", a.toFloat()), bool("b")), layer(states))
        }
        clips.clear()
        compare("sm04_sub_nested_direct", listOf(bool("b")), layer(listOf(state("A", mark(1f), go(1, cond(0))), state("S/T/T1", mark(2f)), state("S/S1", mark(3f)))))
    }

    @Test
    fun leavingASubStateMachineFollowsTheParentsTransitionsOrItsDefault() {
        // 状態: 0 A・1 B・2 C・3 E・4 S/S1。いちばん上の入口: a なら E
        val params = listOf(bool("b"), bool("c"), bool("d"), bool("a"))
        val exits = mapOf(
            // S の出口から: [S→B（d）, S→C] → 最後の条件のない C
            "uncond" to go(2, cond(1), duration = 0.25f, branches = listOf(branch(1, cond(2)))),
            "cond_true" to go(2, cond(1), duration = 0.25f, branches = listOf(branch(1, cond(2)))),
            // [S→B（d）] だけ → 合わなければ親の最初の状態 A（親の入口の遷移は見ない）
            "cond_false" to go(0, cond(1), duration = 0.25f, branches = listOf(branch(1, cond(2)))),
            "none" to go(0, cond(1), duration = 0.25f),
            // S の出口から親の出口へ → いちばん上の入口の遷移
            "to_exit" to go(-1, cond(1), duration = 0.25f),
        )
        for ((variant, exit) in exits) {
            clips.clear()
            val states = listOf(state("A", mark(1f), go(4, cond(0))), state("B", mark(2f)), state("C", mark(3f)), state("E", mark(5f)), state("S/S1", mark(4f), exit))
            compare("sm05_sub_exit_$variant", params, layer(states, entry = listOf(branch(3, cond(3)))))
        }
    }

    @Test
    fun anyStateTransitionsOfSubStateMachinesAreIgnored() {
        val states = listOf(state("A", mark(1f)), state("B", mark(2f)), state("S/S1", mark(3f)), state("S/S2", mark(4f)))
        compare("sm06_any_in_sub", listOf(bool("e"), bool("f")), layer(states, any = listOf(go(1, cond(1)))))
        for ((variant, target) in listOf("direct" to 1, "nested" to 3)) {
            clips.clear()
            val inner = listOf(state("A", mark(1f), go(target, cond(0))), state("S/S1", mark(2f)), state("S/S2", mark(3f)), state("S/T/T1", mark(4f)))
            compare("sm16_any_sub_inside_$variant", listOf(bool("b"), bool("e")), layer(inner))
        }
    }

    @Test
    fun triggersWaitUntilATransitionUsesThem() {
        val states = listOf(
            state("A", mark(1f), go(1, cond(0), cond(1))),
            state("B", mark(2f), go(2, cond(2), duration = 0.5f)),
            state("C", mark(3f), go(0, cond(2))),
        )
        compare("sm07_trigger", listOf(trigger("t"), bool("g"), trigger("u")), layer(states))
        clips.clear()
        compare("sm23_two_triggers", listOf(trigger("t"), trigger("u"), trigger("w")), layer(listOf(state("A", mark(1f), go(1, cond(0), cond(1)), go(1, cond(2))), state("B", mark(2f)))))
        clips.clear()
        val entry = listOf(state("A", mark(1f), go(-1, cond(1))), state("B", mark(2f), go(-1, cond(1))))
        compare("sm15_entry_trigger", listOf(trigger("t"), bool("g")), layer(entry, entry = listOf(branch(1, cond(0)))))
    }

    @Test
    fun anyStateCanRestartTheCurrentStateOnlyWhenAllowed() {
        for (self in listOf(false, true)) {
            clips.clear()
            val any = listOf(go(0, cond(0), duration = 0.25f, toSelf = self), go(0, cond(1), duration = 0.1f, toSelf = self))
            compare("sm08_any_self_${if (self) "True" else "False"}", listOf(trigger("t"), bool("g")), layer(listOf(state("A", clip(1f, false, linear(0, 0f, 1f, 1f)))), any = any))
        }
    }

    @Test
    fun interruptionsFollowTheSourceAndOrder() {
        val sources = listOf(
            "None" to InterruptionSource.NONE, "Source" to InterruptionSource.SOURCE, "Destination" to InterruptionSource.DESTINATION,
            "SourceThenDestination" to InterruptionSource.SOURCE_THEN_DESTINATION, "DestinationThenSource" to InterruptionSource.DESTINATION_THEN_SOURCE,
        )
        val params = listOf(bool("b"), bool("c"), bool("d"), bool("e"), bool("h"))
        for ((tag, source) in sources) {
            for (ordered in listOf(false, true)) {
                if (ordered && (source == InterruptionSource.NONE || source == InterruptionSource.DESTINATION)) continue
                for (variant in listOf("dest", "srclater", "srcearlier", "any", "both")) {
                    clips.clear()
                    // 状態: 0 A・1 B・2 C・3 D・4 E・5 H。A の遷移は [A→H（h）, A→B（b、割り込まれうる）, A→D（d）]
                    val states = listOf(
                        state("A", mark(1f), go(5, cond(4), duration = 0.5f), go(1, cond(0), duration = 1f, interruption = source, ordered = ordered), go(3, cond(2), duration = 0.5f)),
                        state("B", mark(2f), go(2, cond(1), duration = 0.5f)),
                        state("C", mark(3f)), state("D", mark(4f)), state("E", mark(5f)), state("H", mark(6f)),
                    )
                    compare("sm09_interrupt_${tag}_${if (ordered) "ordered" else "any"}_$variant", params, layer(states, any = listOf(go(4, cond(3), duration = 0.5f))))
                }
            }
        }
    }

    @Test
    fun interruptingAndAnyStateDuringATransition() {
        for ((variant, target) in listOf("dest" to 1, "src" to 0)) {
            clips.clear()
            val states = listOf(state("A", mark(1f), go(1, cond(0), duration = 1f, interruption = InterruptionSource.DESTINATION)), state("B", mark(2f)))
            compare("sm17_any_self_during_transition_$variant", listOf(bool("b"), bool("e")), layer(states, any = listOf(go(target, cond(1), duration = 0.5f))))
        }
        clips.clear()
        val chain = listOf(
            state("A", mark(1f), go(1, cond(0), duration = 1f, interruption = InterruptionSource.DESTINATION)),
            state("B", mark(2f), go(2, cond(1), duration = 1f, interruption = InterruptionSource.DESTINATION)),
            state("C", mark(3f), go(3, cond(2), duration = 0.5f)),
            state("D", mark(4f)),
        )
        compare("sm20_interrupt_chain", listOf(bool("b"), bool("c"), bool("d")), layer(chain))
    }

    @Test
    fun exitTimesComeBackEveryLoopBelowOne() {
        for ((name, exitAt, loop) in listOf(Triple("0.5_loop", 0.5f, true), Triple("1.5_loop", 1.5f, true), Triple("0.5_once", 0.5f, false), Triple("0_loop", 0f, true))) {
            clips.clear()
            val a = state("A", clip(1f, loop, linear(1, 0f, 1f, 1f), linear(0, 1f, 1f, 1f)), go(1, cond(0), exitTime = exitAt))
            compare("sm10_exit_time_$name", listOf(bool("h")), layer(listOf(a, state("B", mark(2f)))))
        }
        // ちょうど 1 も毎周
        for (loop in listOf("loop", "once")) {
            clips.clear()
            val a = state("A", clip(1f, loop == "loop", linear(1, 0f, 1f, 1f), linear(0, 1f, 1f, 1f)), go(1, cond(0), exitTime = 1f))
            compare("sm24_exit_time_one_$loop", listOf(bool("h")), layer(listOf(a, state("B", mark(2f)))))
        }
        clips.clear()
        val only = state("A", clip(1f, true, linear(1, 0f, 1f, 1f), linear(0, 1f, 1f, 1f)), go(1, duration = 0.25f, exitTime = 0.75f))
        compare("sm11_exit_time_only", emptyList(), layer(listOf(only, state("B", mark(2f)))))
        clips.clear()
        compare("sm18_exit_time_zero", emptyList(), layer(listOf(state("A", mark(1f), go(1, exitTime = 0f)), state("B", mark(2f), go(2, exitTime = 0f)), state("C", mark(3f)))))
        clips.clear()
        // 何も流さない状態と、長さ 0 のクリップの状態は 1 秒
        val empty = listOf(state("A", null, go(1, exitTime = 1f)), state("B", clip(0f, false, linear(0, 2f, 2f, 0f)), go(2, exitTime = 3f)), state("C", mark(3f)))
        compare("sm19_empty_and_zero_length", emptyList(), layer(empty))
    }

    @Test
    fun offsetSpeedParameterAndWriteDefaults() {
        // 切り替え時間 0.25 は元の状態（2 秒）に対する割合なので 0.5 秒
        val a = state("A", clip(2f, false, linear(0, 1f, 1f, 2f)), go(1, cond(0), duration = 0.25f, offset = 0.5f, relative = true))
        val b = state("B", clip(1f, false, linear(0, 2f, 2f, 1f), linear(1, 0f, 1f, 1f)))
        compare("sm12_offset_relative_duration", listOf(bool("b")), layer(listOf(a, b)))
        clips.clear()
        compare("sm13_speed_parameter", listOf(float("sp", 0.5f)), layer(listOf(state("A", clip(1f, true, linear(1, 0f, 1f, 1f)), speed = 2f, speedParam = 0))))
        clips.clear()
        val wd = listOf(
            state("A", clip(1f, false, linear(0, 1f, 1f, 1f)), go(1, cond(0), duration = 0.5f)),
            state("B", clip(1f, false, linear(1, 1f, 1f, 1f)), go(0, cond(0, ConditionMode.IF_NOT), duration = 0.5f), writeDefaults = false),
        )
        compare("sm14_blend_write_defaults", listOf(bool("b")), layer(wd))
    }

    @Test
    fun relativeDurationsCountTheTimeOfTheStateThatStartedThem() {
        // 切り替え時間 0.5 は A（長さ 1 秒・速さ 2）の時間で数えるので 0.25 秒
        for (useParam in listOf(false, true)) {
            clips.clear()
            val a = if (useParam) state("A", mark(1f), go(1, cond(0), duration = 0.5f, relative = true), speedParam = 1) else state("A", mark(1f), go(1, cond(0), duration = 0.5f, relative = true), speed = 2f)
            compare("rd01_relative_speed_${if (useParam) "param" else "state"}", listOf(bool("h"), float("sp", 2f)), layer(listOf(a, state("B", mark(1f, 1)))))
        }
        // Any State の遷移も、行き先（長さ 2 秒・速さ 4）ではなく、そのときにいた A の時間で数える
        clips.clear()
        val states = listOf(state("A", mark(1f)), state("B", clip(2f, false, linear(1, 1f, 1f, 2f)), speed = 4f))
        compare("rd02_relative_any", listOf(bool("h")), layer(states, any = listOf(go(1, cond(0), duration = 0.5f, relative = true))))
    }

    @Test
    fun objectsAndComponentsAreOnWhileTheBlendedValueIsAboveZero() {
        // ノード P0（1）の表示と、メッシュ（Root）の描画の有効。出すほうは切り替えの始めから、消すほうは終わりまで出る。値 2 は切り替えの進み
        fun switches(v: Float) = clip(1f, false, Track(TrackKind.ACTIVE, 1, -1, floatArrayOf(0f, v, 0f, 0f)), Track(TrackKind.RENDERER_ENABLED, 0, -1, floatArrayOf(0f, v, 0f, 0f)), linear(2, v, v, 1f))
        val states = listOf(state("A", switches(0f), go(1, cond(0), duration = 0.5f)), state("B", switches(1f), go(0, cond(0, ConditionMode.IF_NOT), duration = 0.5f)))
        compare("dc01_discrete_transition", listOf(bool("h")), layer(states), props = 3, children = 1) { s, rt, f ->
            val active = if (rt.nodeActive(1)) "1" else "0"
            val enabled = if (rt.meshVisible(0)) "1" else "0"
            listOfNotNull(
                if (active != s.recorded("a", 0, f)) "フレーム $f の表示: Unity ${s.recorded("a", 0, f)}、Keshin $active" else null,
                if (enabled != s.recorded("e", 1, f)) "フレーム $f の有効: Unity ${s.recorded("e", 1, f)}、Keshin $enabled" else null,
            )
        }
    }

    @Test
    fun materialsSwitchPastHalfTheTransition() {
        // マテリアル 0 が start、1 が A、2 が B
        fun material(m: Float) = clip(1f, true, Track(TrackKind.MATERIAL, 0, -1, floatArrayOf(0f, m, 0f, 0f)))
        val states = listOf(state("A", material(1f), go(1, cond(0), duration = 0.5f)), state("B", material(2f), go(0, cond(0, ConditionMode.IF_NOT), duration = 0.5f)))
        val names = listOf("start", "A", "B")
        compare("dc03_material_transition", listOf(bool("h")), layer(states), props = 1, materials = 3) { s, rt, f ->
            val m = names[rt.primitiveMaterial(0)]
            if (m != s.recorded("m", 0, f)) listOf("フレーム $f のマテリアル: Unity ${s.recorded("m", 0, f)}、Keshin $m") else emptyList()
        }
    }

    @Test
    fun subStateMachinesThroughAnyStateAndAsTheFirstState() {
        compare("sm21_default_in_sub", emptyList(), layer(listOf(state("A", mark(1f)), state("S/S1", mark(2f))), default = 1))
        for (a in listOf("0", "1")) {
            clips.clear()
            val states = listOf(state("A", mark(1f)), state("S/S1", mark(2f)), state("S/S2", mark(3f)))
            compare("sm22_any_to_sub_a$a", listOf(bool("a", a.toFloat()), bool("e")), layer(states, any = listOf(go(2, cond(1), branches = listOf(branch(1, cond(0)))))))
        }
    }
}

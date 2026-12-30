package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.BlendType
import net.reiga7953.keshin.model.ColliderShape
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.ControlType
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.InterruptionSource
import net.reiga7953.keshin.model.LimitType
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.TrackKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** gimmick.json と springs.json */
class GimmickReaderTest {
    private val inf = Float.POSITIVE_INFINITY

    private fun TestKeshin.clips() = gimmick.a("clips")

    private fun TestKeshin.track(clip: Int, track: Int = 0) = gimmick.a("clips").at(clip).a("tracks").at(track)

    @Test
    fun readsTheGimmick() = checkGimmick(KeshinReader.read(TestKeshin().build()).gimmick)

    /** [TestKeshin] の gimmick.json を読んだ値。C# が書いた見本（[SampleFilesTest]）にも使う */
    fun checkGimmick(g: Gimmick) {
        assertContentEquals(intArrayOf(0), g.hidden)
        assertContentEquals(intArrayOf(0), g.disabled)
        assertContentEquals(intArrayOf(0), g.disabledSprings)
        assertEquals(listOf("Hat", "Smile", "Outfit"), g.parameters.map { it.name })
        assertEquals(listOf(ParamType.BOOL, ParamType.FLOAT, ParamType.INT), g.parameters.map { it.type })
        assertEquals(listOf(0f, 0.5f, 2f), g.parameters.map { it.default })
        assertTrue(g.parameters[0].saved && g.parameters[0].synced)
        assertTrue(!g.parameters[1].saved && !g.parameters[1].synced)
        assertEquals(1, g.paramIndex("Smile"))

        val (active, spring) = g.clips[0].tracks
        assertEquals(TrackKind.ACTIVE, active.kind)
        assertEquals(0, active.target)
        assertEquals(-1, active.component)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf), active.keys)
        // 揺れものの有効: target は揺れものの番号
        assertEquals(TrackKind.SPRING_ENABLED, spring.kind)
        assertEquals(0, spring.target)
        assertEquals(-1, spring.component)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf), spring.keys)
        // マテリアルの差し替え: 帽子のプリミティブ（通し番号 1）。値は materials の番号（1 と 2）に直してある
        val material = g.clips[1].tracks.single()
        assertEquals(TrackKind.MATERIAL, material.kind)
        assertEquals(1, material.target)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf, 0.5f, 2f, inf, inf), material.keys)
        val (morph, rotation) = g.clips[2].tracks
        assertEquals(TrackKind.MORPH, morph.kind)
        assertEquals(0, morph.target)
        assertEquals(2, morph.keyCount)
        assertEquals(TrackKind.ROTATION, rotation.kind)
        assertEquals(4, rotation.target)
        assertEquals(3, rotation.component)
        assertTrue(g.clips[2].loop)
        assertEquals(1f, g.clips[2].length)

        val (hat, face) = g.layers
        assertEquals(0, hat.defaultState)
        assertEquals(1f, hat.weight)
        val off = hat.states[0]
        assertNull(off.motion)
        assertEquals(1, off.transitions.single().destination)
        assertEquals(ConditionMode.IF, off.transitions.single().conditions.single().mode)
        val on = hat.states[1]
        assertEquals(0, assertIs<Motion.Clip>(on.motion).clip)
        assertEquals(-1, on.transitions.single().destination)
        assertTrue(on.writeDefaults)
        assertEquals(-1, on.timeParam)

        assertEquals(0.5f, face.weight)
        val blendState = face.states.single()
        assertEquals(2f, blendState.speed)
        assertTrue(!blendState.writeDefaults)
        assertEquals(1, blendState.timeParam)
        val blend = assertIs<Motion.Blend>(blendState.motion)
        assertEquals(BlendType.SIMPLE_1D, blend.type)
        assertEquals(1, blend.param)
        assertEquals(listOf(0f, 1f), blend.children.map { it.threshold })
        assertEquals(listOf(1, 2), blend.children.map { assertIs<Motion.Clip>(it.motion).clip })
        assertEquals(listOf(1f, 1f), blend.children.map { it.timeScale })
        val any = face.anyStateTransitions.single()
        assertEquals(0, any.destination)
        assertEquals(0.25f, any.duration)
        assertTrue(any.hasExitTime)
        assertEquals(0.75f, any.exitTime)
        assertEquals(ConditionMode.GREATER, any.conditions.single().mode)
        assertEquals(1f, any.conditions.single().threshold)
        assertEquals(2, any.conditions.single().param)

        val (toggle, sub) = g.menus[0].controls
        assertEquals(ControlType.TOGGLE, toggle.type)
        assertEquals("帽子", toggle.name)
        assertEquals(0, toggle.param)
        assertEquals(0, toggle.icon)
        assertEquals(1f, toggle.value)
        assertEquals(ControlType.SUBMENU, sub.type)
        assertEquals(1, sub.subMenu)
        assertEquals(-1, sub.param)
        assertContentEquals(intArrayOf(1), g.menus[1].controls.single().subParams)

        assertEquals(3, g.expressions[0].gesture)
        assertEquals(2, g.expressions[0].clip)
        assertEquals(0, g.expressions[1].gesture)
        assertEquals(-1, g.expressions[1].clip)

        val poses = g.poses!!
        assertEquals(2, poses.parameter)
        val pose = poses.items.single()
        assertEquals(1, pose.value)
        assertEquals("pose.1", pose.motion)
        assertEquals(1, pose.timeParam)
        assertEquals(pose, poses.at(1))
        assertNull(poses.at(2))
    }

    @Test
    fun readsTheStateMachinePlayback() {
        val keshin = TestKeshin().apply {
            gimmick.a("parameters") += obj("name" to "Go", "type" to "trigger")
            gimmick.a("parameters").at(2)["animatorType"] = "float"
            val face = gimmick.a("layers").at(1)
            face["entry"] = arr(obj("destination" to 0, "conditions" to arr(obj("parameter" to 3, "mode" to "if"))))
            face.a("states").at(0)["speedParameter"] = 1
            face.a("anyState").at(0).apply {
                this["durationRelative"] = true
                this["offset"] = 0.25f
                this["interruption"] = "sourceThenDestination"
                this["orderedInterruption"] = true
                this["canTransitionToSelf"] = true
                this["branches"] = arr(obj("destination" to 0, "conditions" to arr(obj("parameter" to 0, "mode" to "ifNot"))))
            }
        }
        val g = KeshinReader.read(keshin.build()).gimmick
        assertEquals(ParamType.TRIGGER, g.parameters[3].type)
        assertEquals(ParamType.FLOAT, g.parameters[2].animatorType)
        val face = g.layers[1]
        assertEquals(0, face.entry.single().destination)
        assertEquals(3, face.entry.single().conditions.single().param)
        assertEquals(1, face.states[0].speedParam)
        val any = face.anyStateTransitions.single()
        assertTrue(any.durationRelative)
        assertEquals(0.25f, any.offset)
        assertEquals(InterruptionSource.SOURCE_THEN_DESTINATION, any.interruption)
        assertTrue(any.orderedInterruption)
        assertTrue(any.canTransitionToSelf)
        assertEquals(ConditionMode.IF_NOT, any.branches.single().conditions.single().mode)
        // 書いていなければ秒
        assertFalse(g.layers[0].states[0].transitions.single().durationRelative)
    }

    /** Face の状態 Blend の motion を、入れ子のブレンドツリー（ダイレクトの中に 2 次元と 1 次元）にする */
    private fun TestKeshin.withTrees(): TestKeshin = apply {
        gimmick.a("layers").at(1).a("states").at(0)["motion"] = obj(
            "type" to "direct", "normalized" to true,
            "children" to arr(
                obj("parameter" to 1, "clip" to 1, "timeScale" to 2),
                obj(
                    "parameter" to 1,
                    "motion" to obj(
                        "type" to "blend2d", "blend" to "simpleDirectional", "parameter" to 1, "parameterY" to 1,
                        "children" to arr(obj("position" to arr(0, 0), "clip" to 1), obj("position" to arr(1, -0.5f), "clip" to 2, "cycleOffset" to 0.25f)),
                    ),
                ),
                obj("parameter" to 1, "motion" to obj("type" to "blend1d", "parameter" to 1, "children" to arr(obj("threshold" to 0.5f, "clip" to 2)))),
            ),
        )
    }

    private fun TestKeshin.tree() = gimmick.a("layers").at(1).a("states").at(0).o("motion")

    @Test
    fun readsBlendTrees() {
        val tree = assertIs<Motion.Blend>(KeshinReader.read(TestKeshin().withTrees().build()).gimmick.layers[1].states[0].motion)
        assertEquals(BlendType.DIRECT, tree.type)
        assertTrue(tree.normalized)
        assertEquals(-1, tree.param)
        val (clip, plane, line) = tree.children
        assertEquals(1, clip.param)
        assertEquals(2f, clip.timeScale)
        assertEquals(1, assertIs<Motion.Clip>(clip.motion).clip)
        val p = assertIs<Motion.Blend>(plane.motion)
        assertEquals(BlendType.SIMPLE_DIRECTIONAL_2D, p.type)
        assertEquals(1, p.paramY)
        assertEquals(1f, p.children[1].x)
        assertEquals(-0.5f, p.children[1].y)
        assertEquals(0.25f, p.children[1].cycleOffset)
        val l = assertIs<Motion.Blend>(line.motion)
        assertEquals(BlendType.SIMPLE_1D, l.type)
        assertEquals(0.5f, l.children.single().threshold)
    }

    @Test
    fun rejectsBrokenBlendTrees() {
        fun TestKeshin.child(i: Int) = withTrees().tree().a("children").at(i)
        assertRejects("には clip か motion のどちらか 1 つを書きます") { child(0)["motion"] = obj("type" to "clip", "clip" to 0) }
        assertRejects("には clip か motion のどちらか 1 つを書きます") { child(0).remove("clip") }
        assertRejects("parameter がありません") { child(0).remove("parameter") }
        assertRejects("threshold は書けません（1 次元でないとき）") { child(0)["threshold"] = 0 }
        assertRejects("position がありません") { child(1).o("motion").a("children").at(0).remove("position") }
        assertRejects("position の要素は 2 個です") { child(1).o("motion").a("children").at(0)["position"] = arr(0) }
        assertRejects("blend の値 \"radial\" は使えません") { child(1).o("motion")["blend"] = "radial" }
        assertRejects("parameterY は書けません（type が blend1d のとき）") { child(2).o("motion")["parameterY"] = 0 }
        assertRejects("parameter は書けません（type が direct のとき）") { withTrees().tree()["parameter"] = 0 }
        assertRejects("timeScale が範囲外です") { child(0)["timeScale"] = 0 }
        assertRejects("のブレンドツリーの入れ子が深すぎます（1 段まで）", KeshinLimits.DEFAULT.copy(maxBlendDepth = 1)) { withTrees() }
        assertRejects("の子が多すぎます（3 個。2 まで）", KeshinLimits.DEFAULT.copy(maxBlendChildren = 2)) { withTrees() }
        assertRejects("状態の motion の中のアニメーションとブレンドツリーが多すぎます（6 個まで）", KeshinLimits.DEFAULT.copy(maxBlendMotions = 6)) { withTrees() }
    }

    @Test
    fun readsAdditiveLayersMasksAndReferences() {
        val keshin = TestKeshin().apply {
            gimmick.a("layers").at(1)["blending"] = "additive"
            gimmick.a("layers").at(1)["mask"] = arr("4-Head", "0-Hat")
            gimmick.a("clips").at(2)["additiveReference"] = obj("clip" to 1, "time" to 0.5f)
        }
        val g = KeshinReader.read(keshin.build()).gimmick
        assertTrue(g.layers[1].additive)
        assertContentEquals(intArrayOf(4, 0), g.layers[1].mask)
        assertFalse(g.layers[0].additive)
        assertNull(g.layers[0].mask)
        assertEquals(1, g.clips[2].additiveReference!!.clip)
        assertEquals(0.5f, g.clips[2].additiveReference!!.time)
        assertNull(g.clips[0].additiveReference)
    }

    @Test
    fun rejectsBrokenAdditiveLayersMasksAndReferences() {
        assertRejects("blending の値 \"multiply\" は使えません") { gimmick.a("layers").at(1)["blending"] = "multiply" }
        assertRejects("mask に同じノード（0 番）が 2 回あります") { gimmick.a("layers").at(1)["mask"] = arr("0-Hat", "0-Hat") }
        assertRejects("の名前が、ノード 4 番の名前 \"Head\" と合いません") { gimmick.a("layers").at(1)["mask"] = arr("4-Neck") }
        assertRejects("additiveReference.clip の番号 9 が範囲外です") { gimmick.a("clips").at(2)["additiveReference"] = obj("clip" to 9, "time" to 0) }
        assertRejects("additiveReference.time が範囲外です") { gimmick.a("clips").at(2)["additiveReference"] = obj("clip" to 1, "time" to -1) }
    }

    @Test
    fun rejectsBrokenTracks() {
        assertRejects("番号が範囲外です（ノード は 18 個）") { track(0)["node"] = "99-Hat" }
        assertRejects("の名前が、ノード 0 番の名前 \"Hat\" と合いません") { track(0)["node"] = "0-Cap" }
        assertRejects("ノード 4 番にはメッシュがありません") { track(2)["node"] = "4-Head" }
        assertRejects("の名前が、シェイプキー 0 番の名前 \"Smile\" と合いません") { track(2)["morph"] = "0-Frown" }
        assertRejects("morph がありません") { track(2).remove("morph") }
        assertRejects("slot の番号 1 が範囲外です") { track(1)["slot"] = 1 }
        assertRejects("materials の中の位置（0〜1）にします") { track(1)["keys"] = arr(0, 2, null, null) }
        assertRejects("materials の中の位置（0〜1）にします") { track(1)["keys"] = arr(0, 0.5f, null, null) }
        assertRejects("の名前が、マテリアル 1 番の名前 \"Hat\" と合いません") { track(1)["materials"] = arr("1-Cap") }
        assertRejects("materials が空です") { track(1)["materials"] = arr() }
        assertRejects("時刻が増えていく順ではありません") { track(2)["keys"] = arr(0, 0, 0, 0, 0, 1, 0, 0) }
        assertRejects("長さが 4 の倍数ではありません") { track(0)["keys"] = arr(0, 1, null) }
        assertRejects("キーがありません") { track(0)["keys"] = arr() }
        assertRejects("keys[1] が数ではありません") { track(0)["keys"] = arr(0, null, null, null) }
        assertRejects("kind の値 \"color\" は使えません") { track(0)["kind"] = "color" }
        assertRejects("component がありません") { track(0)["kind"] = "position" }
        assertRejects("component が範囲外です") { track(2, 1)["component"] = 4 }
        assertRejects("component は書けません（kind が active のとき）") { track(0)["component"] = 0 }
        assertRejects("morph は書けません（kind が active のとき）") { track(0)["morph"] = "0-Smile" }
        assertRejects("の値 0.5 は 0 か 1 にします") { track(0)["keys"] = arr(0, 0.5f, null, null) }
        assertRejects("の値 1.5 は 0〜1 にします") { track(2)["keys"] = arr(0, 1.5f, 0, 0) }
        assertRejects("length が範囲外です") { clips().at(0)["length"] = 4000 }
        assertRejects("のキーが多すぎます", KeshinLimits.DEFAULT.copy(maxKeysPerTrack = 1)) { }
    }

    @Test
    fun rejectsBrokenGimmicks() {
        assertRejects("hidden に同じノード（0 番）が 2 回あります") { gimmick!!["hidden"] = arr("0-Hat", "0-Hat") }
        assertRejects("ほかのパラメーターと同じ名前です") { gimmick.a("parameters").at(1)["name"] = "Hat" }
        assertRejects("bool の値として範囲外です") { gimmick.a("parameters").at(0)["default"] = 0.5f }
        assertRejects("int の値として範囲外です") { gimmick.a("parameters").at(2)["default"] = 2.5f }
        assertRejects("float の値として範囲外です") { gimmick.a("parameters").at(1)["default"] = 2 }
        assertRejects("type の値 \"string\" は使えません") { gimmick.a("parameters").at(1)["type"] = "string" }
        assertRejects("defaultState の番号 2 が範囲外です") { gimmick.a("layers").at(0)["defaultState"] = 2 }
        assertRejects("destination の番号 5 が範囲外です") { gimmick.a("layers").at(0).a("states").at(0).a("transitions").at(0)["destination"] = 5 }
        assertRejects("parameter の番号 9 が範囲外です（パラメーター は 3 個）") {
            gimmick.a("layers").at(0).a("states").at(0).a("transitions").at(0).a("conditions").at(0)["parameter"] = 9
        }
        assertRejects("mode の値 \"between\" は使えません") {
            gimmick.a("layers").at(0).a("states").at(0).a("transitions").at(0).a("conditions").at(0)["mode"] = "between"
        }
        assertRejects("の \"blend3d\" は使えません") { gimmick.a("layers").at(1).a("states").at(0).o("motion")["type"] = "blend3d" }
        assertRejects("clip の番号 9 が範囲外です") { gimmick.a("layers").at(1).a("states").at(0).o("motion").a("children").at(1)["clip"] = 9 }
        assertRejects("duration が範囲外です") { gimmick.a("layers").at(1).a("anyState").at(0)["duration"] = 61 }
        assertRejects("weight が範囲外です") { gimmick.a("layers").at(1)["weight"] = 2 }
        assertRejects("icon の番号 1 が範囲外です（アイコン は 1 個）") { gimmick.a("menus").at(0).a("controls").at(1)["icon"] = 1 }
        assertRejects("subMenu の番号 5 が範囲外です") { gimmick.a("menus").at(0).a("controls").at(1)["subMenu"] = 5 }
        assertRejects("type の値 \"slider\" は使えません") { gimmick.a("menus").at(0).a("controls").at(0)["type"] = "slider" }
        assertRejects("gesture が範囲外です") { gimmick.a("expressions").at(0)["gesture"] = 8 }
        assertRejects("の項目が多すぎます", KeshinLimits.DEFAULT.copy(maxMenuControls = 1)) { }
        assertRejects("のパラメーターが多すぎます", KeshinLimits.DEFAULT.copy(maxParameters = 2)) { }
        // 同じキーが 2 回ある JSON
        assertRejectsEntries("gimmick.json") { it.replace("gimmick.json", "{\"hidden\":[],\"hidden\":[]}".toByteArray()) }
    }

    @Test
    fun rejectsBrokenDisabledAndPoses() {
        assertRejects("disabled[0] のノード 4 番にはメッシュがありません") { gimmick!!["disabled"] = arr("4-Head") }
        assertRejects("disabled に同じノード（17 番）が 2 回あります") { gimmick!!["disabled"] = arr("17-Body", "17-Body") }
        val poses = { k: TestKeshin -> k.gimmick.o("poses") }
        assertRejects("poses.parameter のパラメーター「Hat」は int ではありません") { poses(this)["parameter"] = 0 }
        assertRejects("poses.parameter の番号 9 が範囲外です") { poses(this)["parameter"] = 9 }
        assertRejects("poses.items が空です") { poses(this)["items"] = arr() }
        assertRejects("poses.items[0].value が範囲外です") { poses(this).a("items").at(0)["value"] = 0 }
        assertRejects("poses.items[1].value の 1 がほかの寝姿勢と同じです") { poses(this).a("items") += obj("value" to 1, "motion" to "pose.1") }
        assertRejects("poses.items[0].motion の \"walk\" は寝姿勢の名前（pose.1〜pose.255）ではありません") { poses(this).a("items").at(0)["motion"] = "walk" }
        assertRejects("poses.items[0].timeParameter の番号 3 が範囲外です") { poses(this).a("items").at(0)["timeParameter"] = 3 }
        assertRejects("gimmick.json の寝姿勢の値 2 が指すモーション \"pose.2\" が motions.json にありません") { poses(this).a("items") += obj("value" to 2, "motion" to "pose.2") }
        assertRejects("gimmick.json の寝姿勢の値 1 が指すモーション \"pose.1\" が motions.json にありません") { motions = null }
    }

    @Test
    fun rejectsBrokenSpringToggles() {
        assertRejects("disabledSprings[0] の番号 1 が範囲外です（揺れもの は 1 個）") { gimmick!!["disabledSprings"] = arr(1) }
        assertRejects("disabledSprings に同じ揺れもの（0 番）が 2 回あります") { gimmick!!["disabledSprings"] = arr(0, 0) }
        assertRejects("disabledSprings[0] の番号 0 が範囲外です（揺れもの は 0 個）") { springs = null }
        assertRejects("spring の番号 1 が範囲外です（揺れもの は 1 個）") { track(0, 1)["spring"] = 1 }
        assertRejects("spring がありません") { track(0, 1).remove("spring") }
        assertRejects("のノード 4 番は、揺れもの 0 番「Hair」の部品を持つノード（3 番）ではありません") { track(0, 1)["node"] = "4-Head" }
        assertRejects("の値 0.5 は 0 か 1 にします") { track(0, 1)["keys"] = arr(0, 0.5f, null, null) }
        assertRejects("spring は書けません（kind が active のとき）") { track(0)["spring"] = 0 }
    }

    /** コライダー 0 番「Head」は 4 番 Head に付け、揺れもの 0 番「Hair」の部品は 3 番 Spine が持つ */
    private fun TestKeshin.withColliderTracks(): TestKeshin = apply {
        gimmick!!["disabledColliders"] = arr(0)
        val tracks = gimmick.a("clips").at(0).a("tracks")
        tracks += obj("kind" to "colliderEnabled", "node" to "4-Head", "collider" to 0, "keys" to arr(0, 1, null, null))
        tracks += obj("kind" to "springCollision", "node" to "3-Spine", "spring" to 0, "keys" to arr(0, 0, null, null, 1, 3, null, null))
    }

    @Test
    fun readsColliderAndCollisionTracks() {
        val g = KeshinReader.read(TestKeshin().withColliderTracks().build()).gimmick
        assertContentEquals(intArrayOf(0), g.disabledColliders)
        val (collider, collision) = g.clips[0].tracks.drop(2)
        assertEquals(TrackKind.COLLIDER_ENABLED, collider.kind)
        assertEquals(0, collider.target)
        assertEquals(-1, collider.component)
        assertEquals(TrackKind.SPRING_COLLISION, collision.kind)
        assertEquals(0, collision.target)
        assertEquals(3f, collision.keys[5])
    }

    @Test
    fun rejectsBrokenColliderAndCollisionTracks() {
        fun TestKeshin.t(i: Int) = withColliderTracks().track(0, 2 + i)
        assertRejects("disabledColliders[0] の番号 2 が範囲外です（コライダー は 2 個）") { withColliderTracks(); gimmick!!["disabledColliders"] = arr(2) }
        assertRejects("disabledColliders に同じコライダー（1 番）が 2 回あります") { withColliderTracks(); gimmick!!["disabledColliders"] = arr(1, 1) }
        assertRejects("collider の番号 2 が範囲外です（コライダー は 2 個）") { t(0)["collider"] = 2 }
        assertRejects("collider がありません") { t(0).remove("collider") }
        assertRejects("のノード 1 番は、コライダー 0 番「Head」を付けるノード（4 番）ではありません") { t(0)["node"] = "1-Root" }
        assertRejects("の値 0.5 は 0 か 1 にします") { t(0)["keys"] = arr(0, 0.5f, null, null) }
        assertRejects("spring は書けません（kind が colliderEnabled のとき）") { t(0)["spring"] = 0 }
        assertRejects("collider は書けません（kind が springCollision のとき）") { t(1)["collider"] = 0 }
        assertRejects("のノード 4 番は、揺れもの 0 番「Hair」の部品を持つノード（3 番）ではありません") { t(1)["node"] = "4-Head" }
        assertRejects("の値 4.0 は 0～3（0 が none、1 が all、2 が self、3 が others）にします") { t(1)["keys"] = arr(0, 4, null, null) }
        assertRejects("の値 1.5 は 0～3（0 が none、1 が all、2 が self、3 が others）にします") { t(1)["keys"] = arr(0, 1.5f, null, null) }
        assertRejects("collider は書けません（kind が active のとき）") { track(0)["collider"] = 0 }
    }

    /** コンストレイント 0 番「Hat」は 0 番 Hat の部品で、source が 1 つ（7 番 LeftHand） */
    private fun TestKeshin.withConstraintTracks(): TestKeshin = apply {
        gimmick!!["disabledConstraints"] = arr(0)
        val tracks = gimmick.a("clips").at(0).a("tracks")
        tracks += obj("kind" to "constraintEnabled", "node" to "0-Hat", "constraint" to 0, "keys" to arr(0, 1, null, null))
        tracks += obj("kind" to "constraintWeight", "node" to "0-Hat", "constraint" to 0, "keys" to arr(0, 0.5f, 0, 0))
        tracks += obj("kind" to "constraintSourceWeight", "node" to "0-Hat", "constraint" to 0, "component" to 0, "keys" to arr(0, -2, 0, 0))
    }

    @Test
    fun readsConstraintTracks() {
        val g = KeshinReader.read(TestKeshin().withConstraintTracks().build()).gimmick
        assertContentEquals(intArrayOf(0), g.disabledConstraints)
        val (enabled, weight, source) = g.clips[0].tracks.drop(2)
        assertEquals(TrackKind.CONSTRAINT_ENABLED, enabled.kind)
        assertEquals(0, enabled.target)
        assertEquals(TrackKind.CONSTRAINT_WEIGHT, weight.kind)
        assertEquals(0.5f, weight.keys[1])
        assertEquals(TrackKind.CONSTRAINT_SOURCE_WEIGHT, source.kind)
        assertEquals(0, source.target)
        assertEquals(0, source.component)
        assertEquals(-2f, source.keys[1])
    }

    @Test
    fun rejectsBrokenConstraintTracks() {
        fun TestKeshin.t(i: Int) = withConstraintTracks().track(0, 2 + i)
        assertRejects("disabledConstraints[0] の番号 2 が範囲外です（コンストレイント は 2 個）") { withConstraintTracks(); gimmick!!["disabledConstraints"] = arr(2) }
        assertRejects("disabledConstraints に同じコンストレイント（0 番）が 2 回あります") { withConstraintTracks(); gimmick!!["disabledConstraints"] = arr(0, 0) }
        assertRejects("disabledConstraints[0] の番号 0 が範囲外です（コンストレイント は 0 個）") { withConstraintTracks(); constraints = null }
        assertRejects("のノード 4 番は、コンストレイント 0 番「Hat」の部品を持つノード（0 番）ではありません") { t(0)["node"] = "4-Head" }
        assertRejects("constraint がありません") { t(0).remove("constraint") }
        assertRejects("component の番号 1 が範囲外です（source は 1 個）") { t(2)["component"] = 1 }
        assertRejects("component は書けません（kind が constraintEnabled のとき）") { t(0)["component"] = 0 }
        assertRejects("の値 0.5 は 0 か 1 にします") { t(0)["keys"] = arr(0, 0.5f, null, null) }
        assertRejects("の値 1.5 は 0〜1 にします") { t(1)["keys"] = arr(0, 1.5f, 0, 0) }
        assertRejects("constraint は書けません（kind が active のとき）") { track(0)["constraint"] = 0 }
    }

    @Test
    fun readsSprings() = checkSprings(KeshinReader.read(TestKeshin().build()).springs)

    /** [TestKeshin] の springs.json を読んだ値。C# が書いた見本にも使う */
    fun checkSprings(s: Springs) {
        val hair = s.springs.single()
        assertEquals("Hair", hair.name)
        assertEquals(PhysBoneVersion.V1_1, hair.version)
        assertEquals(4, hair.root)
        assertEquals(3, hair.owner)
        assertContentEquals(intArrayOf(0), hair.ignore)
        assertEquals(Vec3(0f, 0.1f, 0f), hair.endpoint)
        assertEquals(MultiChild.IGNORE, hair.multiChild)
        assertEquals(Integration.ADVANCED, hair.integration)
        assertEquals(0.2f, hair.pull.value)
        assertContentEquals(floatArrayOf(0f, 1f, 0f, 0f, 1f, 0.5f, 0f, 0f), hair.pull.curve)
        assertEquals(0.8f, hair.spring.value)
        assertEquals(0f, hair.momentum.value)
        assertNull(hair.momentum.curve)
        assertEquals(ImmobileType.ALL_MOTION, hair.immobileType)
        val limit = hair.limit!!
        assertEquals(LimitType.ANGLE, limit.type)
        assertEquals(45f, limit.maxAngle.value)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf), limit.maxAngle.curve)
        assertEquals(Vec3(0f, 10f, 0f), limit.rotation)
        assertEquals(Permission.OTHERS, hair.allowCollision)
        assertContentEquals(intArrayOf(0), hair.colliders)
        assertEquals(Permission.SELF, hair.allowGrabbing)
        assertEquals(Permission.ALL, hair.allowPosing)
        assertEquals("Hair", hair.parameter)

        val (head, floor) = s.colliders
        assertEquals(4, head.node)
        assertEquals(ColliderShape.SPHERE, head.shape)
        assertEquals(0.09f, head.radius)
        assertEquals(Vec3(0f, 0.07f, 0f), head.position)
        assertEquals(Quat.IDENTITY, head.rotation)
        assertTrue(head.global)
        assertEquals(ColliderShape.PLANE, floor.shape)
        assertEquals(1, floor.node)

        val (hand, finger) = s.hands
        assertEquals("handL", hand.name)
        assertEquals(7, hand.node)
        assertEquals(0.05f, hand.radius)
        assertEquals(0.15f, hand.height)
        assertEquals(Vec3(0f, 0.02f, 0f), hand.position)
        assertEquals(0.70710677f, hand.rotation.z, 1e-6f)
        assertEquals(0.70710677f, hand.rotation.w, 1e-6f)
        assertFalse(hand.isFinger)
        assertEquals("fingerIndexR", finger.name)
        assertEquals(10, finger.node)
        assertEquals(0.08f, finger.height)
        assertTrue(finger.isFinger)
    }

    @Test
    fun rejectsBrokenSprings() {
        val spring = { k: TestKeshin -> k.springs.a("springs").at(0) }
        val collider = { k: TestKeshin, i: Int -> k.springs.a("colliders").at(i) }
        assertRejects("version の値 \"2.0\" は使えません") { spring(this)["version"] = "2.0" }
        assertRejects("version がありません") { spring(this).remove("version") }
        assertRejects("の名前が、ノード 4 番の名前 \"Head\" と合いません") { spring(this)["root"] = "4-Neck" }
        assertRejects("owner の参照 \"3-Neck\" の名前が、ノード 3 番の名前 \"Spine\" と合いません") { spring(this)["owner"] = "3-Neck" }
        // owner が無ければ根元（4 番 Head）が部品を持つので、3 番 Spine で切り替える曲線は合わない
        assertRejects("のノード 3 番は、揺れもの 0 番「Hair」の部品を持つノード（4 番）ではありません") { spring(this).remove("owner") }
        assertRejects("colliders[0] の番号 5 が範囲外です") { spring(this)["colliders"] = arr(5) }
        assertRejects("colliders に同じコライダー（0 番）が 2 回あります") { spring(this)["colliders"] = arr(0, 0) }
        assertRejects("pullCurve[4] が範囲外です") { spring(this)["pullCurve"] = arr(0, 1, 0, 0, 1.5f, 1, 0, 0) }
        assertRejects("limit.type がありません") { spring(this).o("limit").remove("type") }
        assertRejects("endpoint の要素は 3 個です") { spring(this)["endpoint"] = arr(0, 1) }
        assertRejects("allowGrabbing の値 \"friends\" は使えません") { spring(this)["allowGrabbing"] = "friends" }
        assertRejects("parameter が空です") { spring(this)["parameter"] = "" }
        assertRejects("global は sphere と capsule にだけ付けられます") { collider(this, 1)["global"] = true }
        assertRejects("global が多すぎます", KeshinLimits.DEFAULT.copy(maxGlobalColliders = 0)) { }
        assertRejects("rotation が単位クォータニオンではありません") { collider(this, 1)["rotation"] = arr(0, 0, 0, 2) }
        assertRejects("shape の値 \"box\" は使えません") { collider(this, 0)["shape"] = "box" }
        assertRejects("揺れものが多すぎます", KeshinLimits.DEFAULT.copy(maxSpringChains = 0)) { }
        assertRejects("コライダーが多すぎます", KeshinLimits.DEFAULT.copy(maxColliders = 1)) { }
        assertRejects("allowCollision の値 \"friends\" は使えません") { spring(this)["allowCollision"] = "friends" }
        val hand = { k: TestKeshin, i: Int -> k.springs.a("handColliders").at(i) }
        assertRejects("name の値 \"footL\" は使えません") { hand(this, 0)["name"] = "footL" }
        assertRejects("の handL が重なっています") { hand(this, 1)["name"] = "handL" }
        assertRejects("radius が範囲外です") { hand(this, 0)["radius"] = -0.1f }
        assertRejects("node の参照 \"7-RightHand\" の名前が") { hand(this, 0)["node"] = "7-RightHand" }
    }

    @Test
    fun readsTheOldAllowCollision() {
        // 古いファイルの allowCollision は真偽
        val spring = { k: TestKeshin -> k.springs.a("springs").at(0) }
        assertEquals(Permission.NONE, KeshinReader.read(TestKeshin().apply { spring(this)["allowCollision"] = false }.build()).springs.springs.single().allowCollision)
        assertEquals(Permission.ALL, KeshinReader.read(TestKeshin().apply { spring(this)["allowCollision"] = true }.build()).springs.springs.single().allowCollision)
        assertEquals(Permission.ALL, KeshinReader.read(TestKeshin().apply { spring(this).remove("allowCollision") }.build()).springs.springs.single().allowCollision)
    }
}

package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.anim.BodyEmote
import net.reiga7953.keshin.anim.EmotePlayer
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.anim.MotionPlayer
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.format.a
import net.reiga7953.keshin.format.arr
import net.reiga7953.keshin.format.at
import net.reiga7953.keshin.format.obj
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarParameter
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.ControlType
import net.reiga7953.keshin.model.Expression
import net.reiga7953.keshin.model.ExpressionMenu
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.MenuControl
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.skin.Skinner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GimmickRuntimeTest {

    private val step = Float.POSITIVE_INFINITY
    private fun constant(v: Float) = floatArrayOf(0f, v, step, step)

    /**
     * 板（メッシュ 0）が「帽子」のノード（1 番 tip。最初は隠れている）の子に付いたアバター。
     * パラメーター: 0 Hat(真偽) / 1 Stretch(小数) / 2 GestureLeft(整数) / 3 GestureRight(整数) / 4 Swap(真偽) / 5 Spin(真偽)
     */
    private fun gimmickAvatar(faceWriteDefaults: Boolean = true): Avatar {
        val clips = listOf(
            AnimClip("hat_off", 0f, false, listOf(Track(TrackKind.ACTIVE, 1, -1, constant(0f)))),
            AnimClip("hat_on", 0f, false, listOf(Track(TrackKind.ACTIVE, 1, -1, constant(1f)))),
            AnimClip("stretch", 1f, false, listOf(Track(TrackKind.MORPH, 0, -1, floatArrayOf(0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f)))),
            AnimClip("smile", 0f, false, listOf(Track(TrackKind.MORPH, 0, -1, constant(1f)))),
            AnimClip("swap", 0f, false, listOf(Track(TrackKind.MATERIAL, 0, -1, constant(1f)))),
            AnimClip("spin", 1f, true, listOf(Track(TrackKind.EULER, 1, 1, floatArrayOf(0f, 0f, 90f, 90f, 1f, 90f, 90f, 90f)))),
        )
        val params = listOf(
            AvatarParameter("Hat", ParamType.BOOL, 0f, saved = true, synced = true),
            AvatarParameter("Stretch", ParamType.FLOAT),
            AvatarParameter("GestureLeft", ParamType.INT),
            AvatarParameter("GestureRight", ParamType.INT),
            AvatarParameter("Swap", ParamType.BOOL),
            AvatarParameter("Spin", ParamType.BOOL),
        )
        val layers = listOf(
            AnimLayer(
                "Hat", 1f, 0,
                listOf(
                    AnimState("Off", Motion.Clip(0), transitions = listOf(Transition(1, listOf(Condition(0, ConditionMode.IF, 0f))))),
                    AnimState("On", Motion.Clip(1), transitions = listOf(Transition(0, listOf(Condition(0, ConditionMode.IF_NOT, 0f))))),
                ),
            ),
            AnimLayer("Radial", 1f, 0, listOf(AnimState("Radial", Motion.Clip(2), timeParam = 1))),
            AnimLayer(
                "Face", 1f, 0,
                listOf(AnimState("Idle", null, writeDefaults = faceWriteDefaults), AnimState("Smile", Motion.Clip(3), writeDefaults = faceWriteDefaults)),
                anyStateTransitions = listOf(
                    Transition(1, listOf(Condition(2, ConditionMode.EQUALS, 2f))),
                    Transition(0, listOf(Condition(2, ConditionMode.EQUALS, 0f)), duration = 0.5f),
                ),
            ),
            AnimLayer(
                "Swap", 1f, 0,
                listOf(
                    AnimState("Normal", null, transitions = listOf(Transition(1, listOf(Condition(4, ConditionMode.IF, 0f))))),
                    AnimState("Swapped", Motion.Clip(4), transitions = listOf(Transition(0, listOf(Condition(4, ConditionMode.IF_NOT, 0f))))),
                ),
            ),
            AnimLayer(
                "Spin", 1f, 0,
                listOf(
                    AnimState("Still", null, transitions = listOf(Transition(1, listOf(Condition(5, ConditionMode.IF, 0f))))),
                    AnimState("Spin", Motion.Clip(5)),
                ),
            ),
        )
        val gimmick = Gimmick(
            hidden = intArrayOf(1),
            parameters = params, clips = clips, layers = layers,
            menus = listOf(
                ExpressionMenu("root", listOf(MenuControl("帽子", ControlType.TOGGLE, 0, 1f), MenuControl("伸び", ControlType.RADIAL, subParams = intArrayOf(1)), MenuControl("サブ", ControlType.SUBMENU, subMenu = 1))),
                ExpressionMenu("sub", listOf(MenuControl("回る", ControlType.TOGGLE, 5, 1f, icon = 0))),
            ),
            expressions = listOf(Expression("笑顔", gesture = 2), Expression("設定の表情", clip = 3)),
        )
        return TestAvatars.twoBone(
            materials = listOf(TestAvatars.material("mat", image = 0), TestAvatars.material("gold", baseColor = floatArrayOf(1f, 0.8f, 0.2f, 1f))),
            gimmick = gimmick,
        )
    }

    @Test
    fun curvesInterpolateAndStep() {
        val linear = floatArrayOf(0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f)
        assertEquals(0.5f, Curves.evaluate(linear, 0.5f), 1e-5f)
        assertEquals(1f, Curves.evaluate(linear, 3f), 1e-5f)
        val stepped = floatArrayOf(0f, 0f, step, step, 1f, 1f, step, step)
        assertEquals(0f, Curves.evaluate(stepped, 0.99f), 1e-5f)
        assertEquals(1f, Curves.evaluate(stepped, 1f), 1e-5f)
    }

    @Test
    fun unityEulerRoundTrips() {
        val q = UnitySpace.eulerToQuat(20f, 35f, -10f)
        val e = UnitySpace.quatToEuler(q)
        assertEquals(20f, e[0], 1e-3f); assertEquals(35f, e[1], 1e-3f); assertEquals(-10f, e[2], 1e-3f)
    }

    @Test
    fun toggleRadialGestureAndSwap() {
        val a = gimmickAvatar()
        val g = GimmickRuntime(a)
        g.update(0.016f)
        assertFalse(g.meshVisible(0), "帽子は最初は隠れている")
        g.setParam("Hat", 1f)
        g.update(0.016f)
        assertTrue(g.meshVisible(0))

        val weights = FloatArray(a.morphCount)
        g.setParam("Stretch", 0.25f)
        g.update(0.016f); g.morphWeights(weights)
        assertEquals(0.25f, weights[0], 1e-3f) // つまみ（時間パラメーター）

        g.setParam("GestureLeft", 2f)
        g.update(0.016f); g.morphWeights(weights)
        assertEquals(1f, weights[0], 1e-3f) // 下のレイヤーの笑顔が優先

        g.setParam("GestureLeft", 0f)
        g.update(0.016f) // ここで遷移が始まる
        g.update(0.25f); g.morphWeights(weights)
        assertTrue(weights[0] in 0.4f..0.85f, "0.5 秒かけて戻る途中: ${weights[0]}")
        g.update(0.25f); g.update(0.25f); g.morphWeights(weights)
        assertEquals(0.25f, weights[0], 1e-3f) // 戻ったらつまみの値

        assertEquals(0, g.primitiveMaterial(0))
        g.setParam("Swap", 1f); g.update(0.016f)
        assertEquals(1, g.primitiveMaterial(0))
    }

    @Test
    fun writeDefaultsOffKeepsLastValue() {
        val g = GimmickRuntime(gimmickAvatar(faceWriteDefaults = false))
        val w = FloatArray(1)
        g.setParam("GestureLeft", 2f); g.update(0.016f)
        g.setParam("GestureLeft", 0f); g.update(1f); g.update(0.016f)
        g.morphWeights(w)
        assertEquals(1f, w[0], 1e-3f, "Write Defaults OFF の空の状態は前の値を保つ")
    }

    @Test
    fun disabledRendererStartsHiddenUntilACurveEnablesIt() {
        val plate = TestAvatars.twoBone().meshes[0].node
        val gimmick = Gimmick(
            hidden = IntArray(0),
            parameters = listOf(AvatarParameter("Show", ParamType.BOOL)),
            clips = listOf(AnimClip("show", 0f, false, listOf(Track(TrackKind.RENDERER_ENABLED, plate, -1, constant(1f))))),
            layers = listOf(
                AnimLayer(
                    "Show", 1f, 0,
                    listOf(
                        AnimState("Off", null, transitions = listOf(Transition(1, listOf(Condition(0, ConditionMode.IF, 0f))))),
                        AnimState("On", Motion.Clip(0), transitions = listOf(Transition(0, listOf(Condition(0, ConditionMode.IF_NOT, 0f))))),
                    ),
                ),
            ),
            menus = emptyList(), expressions = emptyList(),
            disabled = intArrayOf(plate),
        )
        val g = GimmickRuntime(TestAvatars.twoBone(gimmick = gimmick))
        g.update(0.016f)
        assertFalse(g.meshVisible(0), "最初は描かない")
        g.setParam("Show", 1f); g.update(0.016f)
        assertTrue(g.meshVisible(0))
        g.setParam("Show", 0f); g.update(0.016f)
        assertFalse(g.meshVisible(0), "Write Defaults で最初の値（描かない）に戻る")

        val still = GimmickRuntime(TestAvatars.twoBone(gimmick = Gimmick(IntArray(0), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), disabled = intArrayOf(plate))))
        still.update(0.016f)
        assertFalse(still.meshVisible(0), "曲線が無くても最初は描かない")
    }

    @Test
    fun disabledSpringStartsOffUntilACurveEnablesIt() {
        // 見本の髪の揺れものは最初は無効で、帽子を出すアニメーションが有効にする
        val g = GimmickRuntime(net.reiga7953.keshin.format.KeshinReader.read(net.reiga7953.keshin.format.TestKeshin().build()))
        g.update(0.016f)
        assertFalse(g.springEnabled(0), "最初は無効")
        g.setParam("Hat", 1f); g.update(0.016f)
        assertTrue(g.springEnabled(0))
        g.setParam("Hat", 0f); g.update(0.016f)
        assertFalse(g.springEnabled(0), "Write Defaults で最初の値（無効）に戻る")
    }

    @Test
    fun theHatClipTurnsTheHeadColliderOnAndTheHairCollisionOff() {
        // 見本の頭のコライダーを最初は無効にし、帽子を出すアニメーションが有効にして、髪の allowCollision（springs.json では others）を none にする
        val k = net.reiga7953.keshin.format.TestKeshin().apply {
            gimmick!!["disabledColliders"] = arr(0)
            val tracks = gimmick.a("clips").at(0).a("tracks")
            tracks += obj("kind" to "colliderEnabled", "node" to "4-Head", "collider" to 0, "keys" to arr(0, 1, null, null))
            tracks += obj("kind" to "springCollision", "node" to "3-Spine", "spring" to 0, "keys" to arr(0, 0, null, null))
        }
        val g = GimmickRuntime(net.reiga7953.keshin.format.KeshinReader.read(k.build()))
        g.update(0.016f)
        assertFalse(g.colliderEnabled(0), "最初は無効")
        assertTrue(g.colliderEnabled(1), "disabledColliders に無いものは有効")
        assertEquals(Permission.OTHERS, g.springCollision(0))
        g.setParam("Hat", 1f); g.update(0.016f)
        assertTrue(g.colliderEnabled(0))
        assertEquals(Permission.NONE, g.springCollision(0))
        g.setParam("Hat", 0f); g.update(0.016f)
        assertFalse(g.colliderEnabled(0), "Write Defaults で最初の値（無効）に戻る")
        assertEquals(Permission.OTHERS, g.springCollision(0))
    }

    @Test
    fun nodeShownLooksAtTheAncestors() {
        // 板（2 番）は隠れている帽子（1 番 tip）の子
        val g = GimmickRuntime(gimmickAvatar())
        g.update(0.016f)
        assertTrue(g.nodeShown(0))
        assertFalse(g.nodeShown(2), "親が隠れている")
        g.setParam("Hat", 1f); g.update(0.016f)
        assertTrue(g.nodeShown(2))
    }

    @Test
    fun boneAnimationRotatesHat() {
        val a = gimmickAvatar()
        val g = GimmickRuntime(a)
        val s = Skinner(a)
        g.setParam("Spin", 1f)
        g.update(0.016f)
        g.update(0.25f); g.update(0.25f) // 1 回の更新は 0.25 秒までに抑えている
        g.applyBones(s)
        // オイラー角の曲線は書き出しのときに右手系へ直してあるので、Y 軸 45 度のまま
        val expected = Quat.axisAngle(Vec3(0f, 1f, 0f), (45.0 * Math.PI / 180).toFloat())
        assertTrue(Quat.approxEquals(expected, s.pose[1].r, 2e-2f), "rotation ${s.pose[1].r}")
    }

    @Test
    fun syncedParamsAreReported() {
        val g = GimmickRuntime(gimmickAvatar())
        g.setParam("Hat", 1f); g.setParam("Stretch", 0.4f)
        assertEquals(listOf(0 to 1f), g.drainChangedSynced())
        assertTrue(g.drainChangedSynced().isEmpty())
        // 揺れもののパラメーターのように、どのクライアントでも計算する値は送らない
        g.setParam("Hat", 0f, local = true)
        assertEquals(0f, g.param("Hat"))
        assertTrue(g.drainChangedSynced().isEmpty())
    }

    @Test
    fun driverExpressionsSetGesturesOrClip() {
        val d = AvatarDriver(gimmickAvatar())
        d.setExpression(0)
        assertEquals(2f, d.gimmicks.param("GestureLeft"))
        assertEquals(2f, d.gimmicks.param("GestureRight"))
        d.setExpression(1)
        assertEquals(0f, d.gimmicks.param("GestureLeft"))
        assertEquals(3, d.gimmicks.expressionClip)
        d.update(MotionInput(), net.reiga7953.keshin.avatar.BuiltinInput(), 0.016f)
        assertEquals(1f, d.skinned.morphWeights[0], 1e-3f)
        d.setExpression(-1)
        assertEquals(-1, d.gimmicks.expressionClip)
    }

    /**
     * 変換ツールが VRM の表情から作る形: 4 秒ごとにまばたきするレイヤーと、まばたきのシェイプキーを 0 にする表情。
     * レイヤーは繰り返して 3.9 秒ごとに目を閉じ、表情はレイヤーのあとに上書きするので、その間はまばたきしない
     */
    @Test
    fun anExpressionHoldsBackTheAutoBlink() {
        val blink = floatArrayOf(0f, 0f, 0f, 0f, 3.82f, 0f, 0f, 0f, 3.9f, 1f, 0f, 0f, 3.98f, 0f, 0f, 0f, 4f, 0f, 0f, 0f)
        val gimmick = Gimmick(
            hidden = IntArray(0), parameters = emptyList(),
            clips = listOf(
                AnimClip("vrm.blink.auto", 4f, true, listOf(Track(TrackKind.MORPH, 0, -1, blink))),
                AnimClip("vrm.expression.happy", 0f, false, listOf(Track(TrackKind.MORPH, 0, -1, floatArrayOf(0f, 0f, 0f, 0f)))),
            ),
            layers = listOf(AnimLayer("VRM blink", 1f, 0, listOf(AnimState("Blink", Motion.Clip(0))))),
            menus = emptyList(),
            expressions = listOf(Expression("Happy", clip = 1)),
        )
        val g = GimmickRuntime(TestAvatars.twoBone(materials = listOf(TestAvatars.material("mat", image = 0)), gimmick = gimmick))
        val weights = FloatArray(1)
        fun at(seconds: Float): Float {
            repeat((seconds / 0.1f).toInt()) { g.update(0.1f) }
            g.morphWeights(weights)
            return weights[0]
        }
        assertEquals(0f, at(1f), 1e-4f)
        assertEquals(1f, at(2.9f), 0.05f)
        // 次の周期も閉じる
        assertEquals(0f, at(1f), 1e-4f)
        assertEquals(1f, at(3f), 0.05f)
        g.expressionClip = 1
        assertEquals(0f, at(4f), 1e-6f)
    }

    @Test
    fun waveRaisesRightForearm() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val motions = MotionPlayer(skinner, rig)
        val emotes = EmotePlayer(rig)
        emotes.play(BodyEmote.WAVE)
        emotes.update(1.0f)
        motions.update(MotionInput(), 0f)
        emotes.apply()
        skinner.update()
        fun pos(b: HumanBone) = skinner.globals[avatar.humanoid[b]].translation()
        val forearm = (pos(HumanBone.RIGHT_HAND) - pos(HumanBone.RIGHT_LOWER_ARM)).normalized()
        assertTrue(forearm.y > 0.8f, "前腕が上を向く: $forearm")
        val upper = (pos(HumanBone.RIGHT_LOWER_ARM) - pos(HumanBone.RIGHT_UPPER_ARM)).normalized()
        assertTrue(upper.x < -0.5f, "上腕は右（-X）へ開く: $upper")
        val left = (pos(HumanBone.LEFT_LOWER_ARM) - pos(HumanBone.LEFT_UPPER_ARM)).normalized()
        assertTrue(left.y < -0.9f, "左腕は下ろしたまま: $left")

        emotes.update(5f)
        assertEquals(null, emotes.playing)
    }

    @Test
    fun everyEmoteRunsWithoutErrors() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val motions = MotionPlayer(skinner, rig)
        val emotes = EmotePlayer(rig)
        for (e in BodyEmote.entries) {
            emotes.play(e)
            var t = 0f
            while (emotes.playing != null) {
                motions.update(MotionInput(), 0.1f); emotes.apply(); skinner.update()
                skinner.globals.forEach { m -> assertTrue(m.m.all { it.isFinite() }, "$e at $t") }
                emotes.update(0.1f); t += 0.1f
            }
        }
    }
}

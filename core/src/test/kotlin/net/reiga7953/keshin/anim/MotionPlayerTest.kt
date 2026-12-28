package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.BodyMotion
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionPlayerTest {

    private class Rigged(val avatar: Avatar, library: MotionLibrary = MotionLibrary.builtIn) {
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val anchors = ItemAnchors(avatar, rig)
        val player = MotionPlayer(skinner, rig, library, anchors)
        var swing = 0f

        fun pos(b: HumanBone): Vec3 = skinner.globals[avatar.humanoid[b]].translation()

        /** 手の持ち物の座標（原点と、軸 x・y・z） */
        fun hand(right: Boolean): List<Vec3> {
            val g = FloatArray(12)
            assertTrue(anchors.hand(skinner, right, g))
            return List(4) { Vec3(g[it * 3], g[it * 3 + 1], g[it * 3 + 2]) }
        }

        fun dir(a: HumanBone, b: HumanBone): Vec3 = (pos(b) - pos(a)).normalized()

        fun bend(a: HumanBone, b: HumanBone, c: HumanBone): Double =
            Math.toDegrees(acos(dir(a, b).dot(dir(b, c)).coerceIn(-1f, 1f).toDouble()))

        /** 1 フレーム進める。[swingPerTick] はバニラの脚の振りが 1 tick に進む量（歩きで 0.86） */
        fun step(input: MotionInput = MotionInput(), swingPerTick: Float = 0f, dt: Float = 1f / 60f) {
            swing += swingPerTick * 20f * dt
            player.update(input.copy(limbSwing = swing, limbSwingAmount = if (swingPerTick > 0f) swingPerTick.coerceAtMost(1f) else input.limbSwingAmount), dt)
            skinner.update()
        }
    }

    @Test
    fun standingHangsTheArmsAndTurnsTheHead() {
        val r = Rigged(TestAvatars.humanoid())
        r.step(MotionInput(headYawDeg = 90f))
        val left = r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM)
        assertTrue(left.y < -0.9f && left.x > 0f, "left arm hangs on the left: $left")
        val right = r.dir(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM)
        assertTrue(right.y < -0.9f && right.x < 0f, "right arm hangs on the right: $right")
        // 肘は少し曲がり、前腕が前へ出る
        assertTrue(r.bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND) > 8.0)
        assertTrue(r.pos(HumanBone.LEFT_HAND).z > r.pos(HumanBone.LEFT_LOWER_ARM).z)
        // 頭の向き: 首と頭で半分ずつ回し、合計で 85 度（上限）
        val forward = r.skinner.globals[r.avatar.humanoid[HumanBone.HEAD]].transformDir(Vec3(0f, 0f, 1f)).normalized()
        assertTrue(forward.x > 0.95f, "head looks to the avatar's left: $forward")
        assertEquals(1f, r.player.weight(MotionSlot.IDLE), 1e-6f)
    }

    private fun assertNear(expected: Vec3, actual: Vec3, eps: Float = 1e-3f) = assertTrue((expected - actual).length() < eps, "$expected / $actual")

    /**
     * 盾を構えると、拳を胸の前（肩より下で前。体の真ん中を越えない）に置いて肘を曲げ、手首は前腕にまっすぐ揃える。
     * 盾の向き（手の持ち物の座標に、手の中で戻す回転を掛けたもの）はバニラの BLOCK の腕のまま（しゃがんでも前へ倒さない）で、拳の原点のまわりに回すので置く所も変えない。
     * 使い終わると、腕はモーションの形（下ろした腕）へ戻る
     */
    @Test
    fun blockingHoldsTheShieldInFrontOfTheChestWithTheElbowBent() {
        val expected = Quat.axisAngle(Vec3(0f, 1f, 0f), -ItemUsePose.BLOCK_INWARD) * Quat.axisAngle(Vec3(1f, 0f, 0f), -ItemUsePose.BLOCK_RAISE) * ItemUsePose.HANGING
        for (crouch in listOf(false, true)) {
            val r = Rigged(TestAvatars.humanoid())
            repeat(10) { r.step(MotionInput(crouching = crouch, use = ArmUse.BLOCK, useRight = false, itemScale = ITEM_SCALE), dt = 1f / 20f) }
            val (fist, x, y, z) = r.hand(right = false)
            val shoulder = r.pos(HumanBone.LEFT_UPPER_ARM)
            assertTrue(fist.z > shoulder.z + 0.1f && fist.y < shoulder.y && fist.x > -0.02f && fist.x < shoulder.x, "$fist $shoulder")
            assertTrue(r.bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND) > 45.0)
            val fix = r.player.heldItemTransform(right = false)!!.rotation()
            fun inHand(v: Vec3) = x * v.x + y * v.y + z * v.z
            for (axis in listOf(Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f))) assertNear(expected.rotate(axis), inHand(fix.rotate(axis)), 1e-2f)
            assertNear(Vec3.ZERO, r.player.heldItemTransform(right = false)!!.translation(), 1e-6f)
            assertEquals(null, r.player.heldItemTransform(right = true))
            // 指の向き（手の持ち物の座標の －z）が前腕の向きにそろう
            val forearm = r.dir(HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND)
            assertTrue((-z).normalized().dot(forearm) > 0.98f, "${-z} $forearm")
            repeat(20) { r.step(MotionInput(crouching = crouch), dt = 1f / 20f) }
            assertTrue(r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM).y < -0.8f, "${r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM)}")
        }
    }

    /**
     * 弓を引くと（右手で持っても左手で持っても）、足を止めているあいだは弓を持つ腕の側を的へ向けて横向きに立ち（引く腕の肩から弓を持つ腕の肩への向きが視線の向きに近く、頭は視線の向きのまま）、
     * 弓の絵の矢が視線の向き（しゃがんでも下へ向けない）を指す。弓は 1〜2 倍に大きくして矢を拳の上に通し（弓を持つ手だけ）、引く手の拳が矢筈（引ききった絵）に来る。
     * 矢筈は頭の高さで頭より前にある。弓を持つ腕はほぼ伸ばして視線の向きへ向け、引く腕の肘は矢筈より後ろへ張る
     */
    @Test
    fun drawingABowStandsSideOnAndAimsTheArrowAlongTheLook() {
        for (right in listOf(true, false)) for (crouch in listOf(false, true)) {
            val r = Rigged(TestAvatars.humanoid())
            for (t in 0..30) r.step(MotionInput(crouching = crouch, headPitchDeg = -20f, headYawDeg = 10f, use = ArmUse.BOW, useRight = right, useTicks = t.toFloat(), itemScale = ITEM_SCALE), dt = 1f / 20f)
            val (grip, x, y, z) = r.hand(right)
            // 左手の弓の絵は、手の持ち物の座標で右手のものを x について裏返した所にある（バニラの bow の thirdperson_lefthand）
            fun sprite(p: Vec3) = if (right) p else Vec3(-p.x, p.y, p.z)
            fun inHand(p: Vec3) = x * p.x + y * p.y + z * p.z
            val aim = Quat.axisAngle(Vec3(0f, 1f, 0f), Math.toRadians(10.0).toFloat()).rotate(Quat.axisAngle(Vec3(1f, 0f, 0f), Math.toRadians(-20.0).toFloat()).rotate(Vec3(0f, 0f, 1f)))
            assertNear(aim, inHand(sprite(ItemUsePose.BOW_ARROW)).normalized(), 1e-2f)
            val bow = r.player.heldItemTransform(right)!!
            val sigma = bow.scale().x
            assertTrue(sigma >= ItemUsePose.BOW_SCALE_MIN && sigma <= ItemUsePose.BOW_SCALE_MAX, "$sigma")
            assertEquals(null, r.player.heldItemTransform(!right))
            val nock = grip + inHand(bow.translation() + sprite(ItemUsePose.BOW_NOCK[2]) * sigma) * ITEM_SCALE
            assertNear(nock, r.hand(!right)[0], 1e-2f)
            val head = r.pos(HumanBone.HEAD)
            assertTrue(abs(nock.y - head.y) < 0.15f && (nock - head).dot(aim) > 0f, "$nock $head")
            val (bowUpper, bowLower, bowHand) = if (right) Triple(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND) else Triple(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND)
            val (drawUpper, drawLower) = if (right) HumanBone.LEFT_UPPER_ARM to HumanBone.LEFT_LOWER_ARM else HumanBone.RIGHT_UPPER_ARM to HumanBone.RIGHT_LOWER_ARM
            val shoulders = r.pos(bowUpper) - r.pos(drawUpper)
            val flat = Vec3(aim.x, 0f, aim.z).normalized()
            assertTrue(Vec3(shoulders.x, 0f, shoulders.z).normalized().dot(flat) > 0.9f, "$shoulders $aim")
            val face = r.skinner.globals[r.avatar.humanoid[HumanBone.HEAD]].transformDir(Vec3(0f, 0f, 1f)).normalized()
            assertTrue(face.dot(aim) > 0.95f, "$face $aim")
            assertTrue(r.bend(bowUpper, bowLower, bowHand) < 30.0)
            assertTrue((grip - r.pos(bowUpper)).normalized().dot(aim) > 0.9f)
            assertTrue((r.pos(drawLower) - nock).dot(aim) < 0f)
        }
    }

    /**
     * しゃがんで止まったまま弓を引くと片膝立ちになる（弓を持つ手の側の足を的の向きへ出して足の裏を地面に着け、反対の膝を地面につく）。
     * 弓を放しても [MotionPlayer.KNEEL_HOLD] 秒のあいだは膝をついたままで、そのあと元のしゃがみに戻る。しゃがみ歩きのあいだは片膝立ちにしない
     */
    @Test
    fun crouchingToDrawABowKneelsOnTheDrawingSideKnee() {
        for (right in listOf(true, false)) {
            val r = Rigged(TestAvatars.humanoid())
            val leg = r.rig.legLength
            val (frontKnee, frontFoot, backKnee) = if (right) Triple(HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT, HumanBone.LEFT_LOWER_LEG) else Triple(HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT, HumanBone.RIGHT_LOWER_LEG)
            fun step(use: ArmUse?, ticks: Int, walking: Boolean = false) {
                repeat(ticks) { t -> r.step(MotionInput(crouching = true, use = use, useRight = right, useTicks = t.toFloat(), itemScale = ITEM_SCALE), swingPerTick = if (walking) 0.26f else 0f, dt = 1f / 20f) }
            }
            fun kneeling(): Boolean = r.pos(backKnee).y < 0.12f * leg && r.pos(frontKnee).y > 0.45f * leg
            step(null, 20)
            assertFalse(kneeling(), "しゃがんだだけでは膝をつかない")
            step(ArmUse.BOW, 20)
            assertTrue(kneeling(), "${r.pos(backKnee)} ${r.pos(frontKnee)}")
            // 立てる足は足の裏を地面に着け、的（前）の向きへ出す。つく膝は腰より後ろ
            assertTrue(r.pos(frontFoot).y < 0.12f * leg && r.pos(frontFoot).z > 0.3f * leg, "${r.pos(frontFoot)}")
            assertTrue(r.pos(backKnee).z < r.pos(HumanBone.HIPS).z, "${r.pos(backKnee)}")
            // 立てる膝は鋭角、つく膝は鈍角（太ももとすねのあいだの角度）
            val (frontUpper, frontLower) = if (right) HumanBone.RIGHT_UPPER_LEG to HumanBone.RIGHT_LOWER_LEG else HumanBone.LEFT_UPPER_LEG to HumanBone.LEFT_LOWER_LEG
            val (backUpper, backFoot) = if (right) HumanBone.LEFT_UPPER_LEG to HumanBone.LEFT_FOOT else HumanBone.RIGHT_UPPER_LEG to HumanBone.RIGHT_FOOT
            val frontAngle = 180.0 - r.bend(frontUpper, frontLower, frontFoot)
            val backAngle = 180.0 - r.bend(backUpper, backKnee, backFoot)
            assertTrue(frontAngle < 85.0 && backAngle > 92.0, "立てる膝 $frontAngle° つく膝 $backAngle°")
            // アバターの脚の長さに合わせて着け直す（KneelGrounding）: つく膝の関節は地面から脚の長さの KNEE_UP、立てる足の足首は T ポーズと同じ高さ
            assertEquals(KneelGrounding.KNEE_UP * leg, r.pos(backKnee).y, 0.01f * leg)
            assertEquals(r.rig.tposePosition(frontFoot)!!.y, r.pos(frontFoot).y, 0.01f * leg)
            step(null, (MotionPlayer.KNEEL_HOLD * 20f).toInt() / 2)
            assertTrue(kneeling(), "弓を放してもしばらくは膝をついたまま")
            step(null, (MotionPlayer.KNEEL_HOLD * 20f).toInt() + 20)
            assertFalse(kneeling(), "しばらくたつと元のしゃがみに戻る")
            step(ArmUse.BOW, 20, walking = true)
            assertFalse(kneeling(), "しゃがみ歩きのあいだは膝をつかない")
        }
    }

    /**
     * 食べると、牛肉の絵の表を前へ向けて上の端を顔の側へ [ItemUsePose.EAT_FACE] 倒し、長い向きを縦から体の内へ [ItemUsePose.EAT_LEAN] 倒して持ち、
     * 先（絵の真ん中から長い向きへ [ItemUsePose.BEEF_HALF]）を口（[ItemUsePose.MOUTH]）の [ItemUsePose.EAT_TIP] 前に置く。拳は真ん中より下で持つ。
     * 使い始めから 6.4 tick たつと、4 tick ごとに先を口へ [ItemUsePose.EAT_BITE] だけ寄せては離す（かじる）
     */
    @Test
    fun eatingBringsTheFoodToTheMouthAndBobsIt() {
        val r = Rigged(TestAvatars.humanoid(eyes = true))
        var axis = Vec3.ZERO
        var front = Vec3.ZERO
        var low = 0f
        fun tip(t: Int): Vec3 {
            r.step(MotionInput(use = ArmUse.EAT, useRight = true, useTicks = t.toFloat(), itemScale = ITEM_SCALE), dt = 1f / 20f)
            val (fist, x, y, z) = r.hand(right = true)
            fun inHand(v: Vec3) = x * v.x + y * v.y + z * v.z
            // 牛肉の絵の真ん中・長い向き・表の向き（手の中で回した後）
            val fix = r.player.heldItemTransform(right = true)!!
            val center = fist + inHand(fix.transformPoint(ItemUsePose.FOOD_CENTER)) * ITEM_SCALE
            axis = inHand(fix.rotation().rotate(ItemUsePose.BEEF_AXIS)).normalized()
            front = inHand(fix.rotation().rotate(Vec3(0f, 0f, 1f))).normalized()
            low = center.y - fist.y
            return center + axis * (ItemUsePose.BEEF_HALF * ITEM_SCALE)
        }
        for (t in 0..5) tip(t)
        val head = r.pos(HumanBone.HEAD)
        val h = (r.pos(HumanBone.LEFT_EYE).y + r.pos(HumanBone.RIGHT_EYE).y) / 2f - head.y
        val mouth = head + Vec3(0f, ItemUsePose.MOUTH.y * h, ItemUsePose.MOUTH.z * h)
        assertNear(mouth + Vec3(0f, 0f, ItemUsePose.EAT_TIP) * ITEM_SCALE, tip(6), 1e-2f)
        // 右手なので体の内は +X（アバターの左）
        val lean = ItemUsePose.EAT_LEAN
        val tilt = ItemUsePose.EAT_FACE
        assertNear(Vec3(kotlin.math.sin(lean), kotlin.math.cos(lean) * kotlin.math.cos(tilt), -kotlin.math.cos(lean) * kotlin.math.sin(tilt)), axis, 0.02f)
        assertNear(Vec3(0f, kotlin.math.sin(tilt), kotlin.math.cos(tilt)), front, 0.02f)
        assertTrue(low > 0.05f * ITEM_SCALE, "拳は食べ物の真ん中より下: $low")
        tip(7)
        val near = tip(8)
        tip(9)
        val far = tip(10)
        assertNear(mouth + Vec3(0f, 0f, ItemUsePose.EAT_TIP) * ITEM_SCALE, far, 1e-2f)
        assertNear(mouth + Vec3(0f, 0f, ItemUsePose.EAT_TIP - ItemUsePose.EAT_BITE) * ITEM_SCALE, near, 1e-2f)
    }

    /**
     * バニラの角度があれば、その手足はまっすぐその向きへ伸びる。腕の xRot が −90° なら前、0 なら真下。
     * yRot が負なら（バニラのモデルの +X、アバターの左へ）回り、脚の xRot が正なら後ろへ振る（バニラと同じ向き）
     */
    @Test
    fun vanillaLimbAnglesStraightenTheLimbs() {
        for (avatar in listOf(TestAvatars.humanoid(), TestAvatars.aPoseHumanoid())) {
            val r = Rigged(avatar)
            val quarter = (Math.PI / 2).toFloat()
            r.step(MotionInput(rightArm = LimbAngles(-quarter, -0.5f, 0f), leftArm = LimbAngles(0f, 0f, 0f), rightLeg = LimbAngles(0.5f, 0f, 0f)))
            val aim = Vec3(kotlin.math.sin(0.5f), 0f, kotlin.math.cos(0.5f))
            assertNear(aim, r.dir(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM))
            assertNear(aim, r.dir(HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND))
            assertNear(Vec3(0f, -1f, 0f), r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM))
            assertNear(Vec3(0f, -1f, 0f), r.dir(HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND))
            val back = Vec3(0f, -kotlin.math.cos(0.5f), -kotlin.math.sin(0.5f))
            assertNear(back, r.dir(HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG))
            assertNear(back, r.dir(HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT))
        }
    }

    /** 重みが半分なら、付け根はモーションの向きとバニラの向きの間、その先の曲がりは半分になる */
    @Test
    fun aHalfWeightBlendsWithTheMotion() {
        val plain = Rigged(TestAvatars.humanoid())
        plain.step()
        val half = Rigged(TestAvatars.humanoid())
        half.step(MotionInput(leftArm = LimbAngles(0f, 0f, 0f, weight = 0.5f)))
        val bentBefore = plain.bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND)
        val bentAfter = half.bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND)
        assertEquals(bentBefore / 2, bentAfter, 0.5)
        val motion = plain.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM)
        val blended = half.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM)
        val down = Vec3(0f, -1f, 0f)
        val angleToMotion = acos(blended.dot(motion).coerceIn(-1f, 1f))
        val angleToDown = acos(blended.dot(down).coerceIn(-1f, 1f))
        val whole = acos(motion.dot(down).coerceIn(-1f, 1f))
        assertTrue(whole > 0.05f, "the idle arm is not straight down: $motion")
        assertEquals(whole / 2, angleToMotion, 0.02f)
        assertEquals(whole / 2, angleToDown, 0.02f)
    }

    /** T ポーズのアバターと、軸の向きがばらばらな A ポーズのアバターで、腕と脚が同じ向きになる */
    @Test
    fun tPoseAndAPoseAvatarsTakeTheSamePose() {
        val t = Rigged(TestAvatars.humanoid())
        val a = Rigged(TestAvatars.aPoseHumanoid())
        val limbs = listOf(
            HumanBone.LEFT_UPPER_ARM to HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_LOWER_ARM to HumanBone.LEFT_HAND,
            HumanBone.RIGHT_UPPER_ARM to HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_LOWER_ARM to HumanBone.RIGHT_HAND,
            HumanBone.LEFT_UPPER_LEG to HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_LOWER_LEG to HumanBone.LEFT_FOOT,
            HumanBone.RIGHT_UPPER_LEG to HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_LOWER_LEG to HumanBone.RIGHT_FOOT,
        )
        repeat(40) {
            t.step(swingPerTick = 0.86f)
            a.step(swingPerTick = 0.86f)
            for ((p, c) in limbs) {
                val d = (t.dir(p, c) - a.dir(p, c)).length()
                assertTrue(d < 2e-3f, "$p→$c: ${t.dir(p, c)} / ${a.dir(p, c)}")
            }
        }
    }

    @Test
    fun walkingAlternatesTheFeetAndKeepsAFootOnTheGround() {
        val r = Rigged(TestAvatars.humanoid())
        val restAnkle = r.rig.restPosition(HumanBone.LEFT_FOOT)!!.y
        val restHips = r.rig.restPosition(HumanBone.HIPS)!!.y
        var leftAhead = false
        var rightAhead = false
        var knee = 0.0
        var hipsLow = Float.MAX_VALUE
        for (f in 0 until 150) {
            r.step(swingPerTick = 0.86f)
            if (f < 20) continue
            assertTrue(r.player.weight(MotionSlot.WALK) > 0.95f)
            val l = r.pos(HumanBone.LEFT_FOOT)
            val rf = r.pos(HumanBone.RIGHT_FOOT)
            if (l.z > rf.z + 0.15f) leftAhead = true
            if (rf.z > l.z + 0.15f) rightAhead = true
            knee = max(knee, r.bend(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT))
            hipsLow = min(hipsLow, r.pos(HumanBone.HIPS).y)
            // 低いほうの足首は、立っているときの高さから沈まず、浮きすぎない
            val low = min(l.y, rf.y) - restAnkle
            assertTrue(low > -0.02f && low < 0.05f, "frame $f: lower ankle ${low * 100} cm from rest")
        }
        assertTrue(leftAhead && rightAhead, "both feet should take turns in front")
        assertTrue(knee > 45.0, "the swinging knee bends: $knee°")
        assertTrue(hipsLow < restHips - 0.01f, "hips dip between steps: $hipsLow")
    }

    @Test
    fun sprintingRunsWithBothFeetOffTheGroundAtTimes() {
        val r = Rigged(TestAvatars.humanoid())
        val restAnkle = r.rig.restPosition(HumanBone.LEFT_FOOT)!!.y
        var flight = 0f
        for (f in 0 until 150) {
            r.step(MotionInput(sprinting = true), swingPerTick = 1f)
            if (f < 20) continue
            assertTrue(r.player.weight(MotionSlot.RUN) > 0.95f)
            flight = max(flight, min(r.pos(HumanBone.LEFT_FOOT).y, r.pos(HumanBone.RIGHT_FOOT).y) - restAnkle)
            // 肘は大きく曲げる
            assertTrue(r.bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND) > 60.0)
        }
        assertTrue(flight > 0.02f, "both feet leave the ground: ${flight * 100} cm")
    }

    @Test
    fun crouchingLowersTheBodyWithTheFeetOnTheGround() {
        val r = Rigged(TestAvatars.humanoid())
        r.step()
        val standHead = r.pos(HumanBone.HEAD).y
        val restAnkle = r.rig.restPosition(HumanBone.LEFT_FOOT)!!.y
        repeat(30) { r.step(MotionInput(crouching = true)) }
        assertTrue(r.player.weight(MotionSlot.CROUCH_IDLE) > 0.95f)
        assertTrue(r.pos(HumanBone.HEAD).y < standHead - 0.2f, "head ${r.pos(HumanBone.HEAD).y} / standing $standHead")
        assertEquals(restAnkle, r.pos(HumanBone.LEFT_FOOT).y, 0.03f)
        // 足は体の下（立っているときとほぼ同じ前後の位置）に残る
        assertEquals(0f, r.pos(HumanBone.LEFT_FOOT).z, 0.05f)
        repeat(30) { r.step(MotionInput(crouching = true), swingPerTick = 0.26f) }
        assertTrue(r.player.weight(MotionSlot.CROUCH_WALK) > 0.95f)
    }

    @Test
    fun jumpingAndFallingButNotSteppingDown() {
        val r = Rigged(TestAvatars.humanoid())
        r.step()
        // 段差を下りる: 0.15 秒だけ足が離れて下へ動く
        repeat(9) { r.step(MotionInput(onGround = false, verticalSpeed = -3f)) }
        assertFalse(r.player.airborne)
        r.step()
        // 跳ぶ
        r.step(MotionInput(onGround = false, verticalSpeed = 8.4f))
        assertTrue(r.player.airborne)
        repeat(20) { r.step(MotionInput(onGround = false, verticalSpeed = 6f)) }
        assertTrue(r.player.weight(MotionSlot.JUMP) > 0.95f)
        repeat(20) { r.step(MotionInput(onGround = false, verticalSpeed = -8f)) }
        assertTrue(r.player.weight(MotionSlot.FALL) > 0.95f)
        r.step()
        assertFalse(r.player.airborne)
        // 宙で止まる（ほかのプレイヤーの飛行は分からない）と、立つ・歩くへ戻る
        r.step(MotionInput(onGround = false, verticalSpeed = 8.4f))
        assertTrue(r.player.airborne)
        repeat(25) { r.step(MotionInput(onGround = false, verticalSpeed = 0f)) }
        assertFalse(r.player.airborne)
        // 水の中や飛行中は跳ぶ・落ちるにしない
        repeat(30) { r.step(MotionInput(onGround = false, supported = true, verticalSpeed = -8f)) }
        assertFalse(r.player.airborne)
    }

    @Test
    fun weightsChangeSmoothlyAndAddUpToOne() {
        val r = Rigged(TestAvatars.humanoid())
        r.step()
        r.step(MotionInput(sprinting = true), swingPerTick = 1f)
        val first = r.player.weight(MotionSlot.RUN)
        assertTrue(first > 0f && first < 0.5f, "$first")
        repeat(17) { r.step(MotionInput(sprinting = true), swingPerTick = 1f) }
        assertTrue(r.player.weight(MotionSlot.RUN) > 0.95f)
        assertEquals(1f, MotionSlot.entries.sumOf { r.player.weight(it).toDouble() }.toFloat(), 1e-4f)
    }

    @Test
    fun walkingBackwardRunsTheCycleBackward() {
        val r = Rigged(TestAvatars.humanoid())
        repeat(10) { r.step(swingPerTick = 0.86f) }
        val forward = r.player.phase
        r.step(swingPerTick = 0.86f)
        assertTrue(((r.player.phase - forward + 1f) % 1f) in 0.001f..0.5f)
        val before = r.player.phase
        r.step(MotionInput(forwardSpeed = -3f), swingPerTick = 0.86f)
        assertTrue(((before - r.player.phase + 1f) % 1f) in 0.001f..0.5f, "phase $before → ${r.player.phase}")
    }

    /** アバターに無い骨（ここでは UpperChest）の回転は、子の骨（首）へ持ち越す */
    @Test
    fun aMissingBonePassesItsRotationToItsChild() {
        val bones = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        bones[HumanBone.UPPER_CHEST.ordinal] = floatArrayOf(30f, 0f, 0f)
        val m = BodyMotion("bow", false, 0f, 1f, false, floatArrayOf(0f), bones, null)
        val avatar = TestAvatars.humanoid()
        assertEquals(-1, avatar.humanoid[HumanBone.UPPER_CHEST])
        val r = Rigged(avatar, MotionLibrary(MotionSlot.entries.map { s -> if (s.cyclesPerSecond > 0f) MotionLibrary.builtIn[s] else BodyMotionTrack(m) }))
        r.step()
        val neck = r.pos(HumanBone.NECK)
        assertEquals(1.35f, neck.y, 1e-4f)
        // 首から上が 30° 前へ倒れる
        val up = r.dir(HumanBone.NECK, HumanBone.HEAD)
        assertEquals(0.5f, up.z, 1e-3f)
    }

    @Test
    fun attackingSwingsTheMainArmForward() {
        val r = Rigged(TestAvatars.humanoid())
        r.step()
        val still = r.pos(HumanBone.RIGHT_HAND).z
        r.step(MotionInput(attackProgress = 0.5f))
        assertTrue(r.pos(HumanBone.RIGHT_HAND).z > still + 0.3f, "right hand ${r.pos(HumanBone.RIGHT_HAND).z} / $still")
        assertTrue(abs(r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM).z) < 0.2f, "the other arm stays down")
    }

    /** 同梱のモーションに、太ももを前へ出す fly を足したもの */
    private fun withFly(): MotionLibrary {
        val bones = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        bones[HumanBone.LEFT_UPPER_LEG.ordinal] = floatArrayOf(-40f, 0f, 0f)
        val fly = BodyMotion("fly", false, 0f, 1f, true, floatArrayOf(0f), bones, null)
        return MotionLibrary(MotionSlot.entries.map { if (it == MotionSlot.FLY) BodyMotionTrack(fly) else MotionLibrary.builtIn[it] })
    }

    @Test
    fun flyingUsesTheFlyMotionOnlyWhenTheAvatarHasOne() {
        val r = Rigged(TestAvatars.humanoid(), withFly())
        repeat(30) { r.step(MotionInput(onGround = false, flying = true)) }
        assertTrue(r.player.floating)
        assertFalse(r.player.airborne)
        assertEquals(1f, r.player.weight(MotionSlot.FLY), 1e-3f)
        assertTrue(r.dir(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG).z > 0.5f, "the thigh comes forward")

        val plain = Rigged(TestAvatars.humanoid())
        repeat(30) { plain.step(MotionInput(onGround = false, flying = true)) }
        assertEquals(1f, plain.player.weight(MotionSlot.IDLE), 1e-3f)
        assertEquals(0f, plain.player.weight(MotionSlot.FLY))
    }

    /** ほかのプレイヤーの飛行は分からないので、足が地面を離れたまま跳ぶ・落ちるでなければ飛んでいるとみなす */
    @Test
    fun hoveringInTheAirCountsAsFlying() {
        val r = Rigged(TestAvatars.humanoid(), withFly())
        repeat(12) { r.step(MotionInput(onGround = false)) }
        assertFalse(r.player.floating, "0.2 秒ではまだ")
        repeat(6) { r.step(MotionInput(onGround = false)) }
        assertTrue(r.player.floating)
        repeat(30) { r.step(MotionInput(onGround = false)) }
        assertEquals(1f, r.player.weight(MotionSlot.FLY), 1e-3f)
        // 跳んでいる間は jump
        r.step(MotionInput(onGround = false, verticalSpeed = 5f))
        assertTrue(r.player.airborne)
        assertFalse(r.player.floating)
        r.step(MotionInput(onGround = true))
        assertFalse(r.player.floating)
        assertFalse(r.player.airborne)
    }

    /**
     * 寝ているときは、右を下にした横向きで少し丸まる（体を横にする置き方は Mod。横にしたモデルでは +Z が上なので、右の側面は −Z、顔は −X を向く）。
     * 頭の向きは使わず、宙にいても跳ぶ・落ちるにしない
     */
    @Test
    fun sleepingLiesOnTheRightSideCurledUp() {
        val r = Rigged(TestAvatars.humanoid(eyes = true))
        repeat(30) { r.step(MotionInput(sleeping = true, headYawDeg = 60f, headPitchDeg = 30f)) }
        assertEquals(1f, r.player.weight(MotionSlot.SLEEP), 1e-3f)
        val across = r.dir(HumanBone.LEFT_UPPER_ARM, HumanBone.RIGHT_UPPER_ARM)
        assertTrue(across.z < -0.95f, "the right shoulder is below the left: $across")
        val hips = r.dir(HumanBone.LEFT_UPPER_LEG, HumanBone.RIGHT_UPPER_LEG)
        assertTrue(hips.z < -0.95f, "the right hip is below the left: $hips")
        val legs = listOf(
            Triple(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT),
            Triple(HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT),
        )
        for ((thigh, knee, foot) in legs) {
            assertTrue(r.dir(thigh, knee).x < -0.5f, "$thigh: the thigh comes forward (toward the face, −X)")
            assertTrue(r.bend(thigh, knee, foot) > 60.0, "$thigh: the knee bends")
        }
        // 上（左）の脚は下（右）の脚より前へ出る
        assertTrue(r.pos(HumanBone.LEFT_LOWER_LEG).x < r.pos(HumanBone.RIGHT_LOWER_LEG).x - 0.05f)
        // 肘を曲げて、両手は胸より前（−X）
        val arms = listOf(
            Triple(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND),
            Triple(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND),
        )
        for ((upper, lower, hand) in arms) {
            assertTrue(r.bend(upper, lower, hand) > 80.0, "$upper: the elbow bends")
            assertTrue(r.pos(hand).x < r.pos(HumanBone.CHEST).x - 0.1f, "$upper: the hand is in front of the chest")
        }

        // 頭の向きを入れても入れなくても、目の位置は同じ
        val still = Rigged(TestAvatars.humanoid(eyes = true))
        repeat(30) { still.step(MotionInput(sleeping = true)) }
        assertNear(still.pos(HumanBone.LEFT_EYE), r.pos(HumanBone.LEFT_EYE))

        r.step(MotionInput(sleeping = true, onGround = false, verticalSpeed = -8f))
        repeat(30) { r.step(MotionInput(sleeping = true, onGround = false, verticalSpeed = -8f)) }
        assertFalse(r.player.airborne)
        assertEquals(1f, r.player.weight(MotionSlot.SLEEP), 1e-3f)
    }

    /**
     * 生き物に乗るときはまたがる: 太ももを外へ開き、すねはほぼまっすぐ下へ垂らす。脚の開きは胴の幅（モデル空間の長さ）を脚の長さで割った値で、
     * 馬の幅（0.36）の形とストライダーの幅（0.52）の形を混ぜて決める。乗り物（またがらない）は座るモーションのまま
     */
    @Test
    fun ridingStraddlesAndSpreadsTheLegsWithTheMountWidth() {
        fun riding(width: Float) = Rigged(TestAvatars.humanoid()).also { r -> repeat(30) { r.step(MotionInput(onGround = false, sitting = true, riding = true, rideWidth = width)) } }
        fun kneeGap(r: Rigged) = r.pos(HumanBone.LEFT_LOWER_LEG).x - r.pos(HumanBone.RIGHT_LOWER_LEG).x
        val leg = Rigged(TestAvatars.humanoid()).rig.legLength

        val narrow = riding(0f)
        assertEquals(1f, narrow.player.weight(MotionSlot.RIDE), 1e-3f)
        assertFalse(narrow.player.airborne)
        for ((thigh, knee, foot) in listOf(
            Triple(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT),
            Triple(HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT),
        )) {
            val out = narrow.dir(thigh, knee)
            assertTrue(abs(out.x) > 0.7f, "$thigh: the thigh spreads out: $out")
            assertTrue(narrow.dir(knee, foot).y < -0.95f, "$knee: the shin hangs down")
        }
        // 馬の幅ちょうどなら馬の形のまま、ストライダーの幅ならその形、真ん中なら半分ずつ
        assertEquals(1f, riding(0.36f * leg).player.weight(MotionSlot.RIDE), 1e-3f)
        val wide = riding(0.52f * leg)
        assertEquals(1f, wide.player.weight(MotionSlot.RIDE_WIDE), 1e-3f)
        assertEquals(0.5f, riding(0.44f * leg).player.weight(MotionSlot.RIDE_WIDE), 1e-3f)
        assertTrue(kneeGap(wide) > kneeGap(narrow) + 0.1f, "${kneeGap(wide)} / ${kneeGap(narrow)}")

        val seated = Rigged(TestAvatars.humanoid())
        repeat(30) { seated.step(MotionInput(onGround = false, sitting = true)) }
        assertEquals(1f, seated.player.weight(MotionSlot.SIT), 1e-3f)
    }

    /** 水の中のダッシュ泳ぎは、泳ぐ度合いの重みで平泳ぎにし、バニラの泳ぐ腕と同じく脚の振り 26 で 1 かき進める */
    @Test
    fun dashSwimmingDoesTheBreaststrokeAtTheVanillaPace() {
        val r = Rigged(TestAvatars.humanoid())
        val swim = MotionInput(onGround = false, supported = true, inWater = true, swimming = 1f, sprinting = true)
        repeat(30) { r.step(swim, swingPerTick = 1f, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.SWIM), 1e-3f)
        val start = r.player.phase
        repeat(13) { r.step(swim, swingPerTick = 1f, dt = 1f / 20f) }
        assertEquals(0.5f, (r.player.phase - start + 1f) % 1f, 0.02f)

        val half = Rigged(TestAvatars.humanoid())
        repeat(30) { half.step(swim.copy(swimming = 0.5f), swingPerTick = 1f, dt = 1f / 20f) }
        assertEquals(0.5f, half.player.weight(MotionSlot.SWIM), 1e-3f)
    }

    /** 水の中で地面を離れて 0.3 秒たつと立ち泳ぎにする。浅い水で跳んだだけや、水底に立っているときは変えない */
    @Test
    fun treadingWaterStartsAfterLeavingTheBottom() {
        val r = Rigged(TestAvatars.humanoid())
        val floating = MotionInput(onGround = false, supported = true, inWater = true)
        repeat(5) { r.step(floating, dt = 1f / 20f) }
        assertEquals(0f, r.player.weight(MotionSlot.TREAD), 1e-3f)
        repeat(20) { r.step(floating, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.TREAD), 1e-3f)
        assertFalse(r.player.airborne)
        repeat(20) { r.step(floating.copy(onGround = true), dt = 1f / 20f) }
        assertEquals(0f, r.player.weight(MotionSlot.TREAD), 1e-3f)
        assertEquals(1f, r.player.weight(MotionSlot.IDLE), 1e-3f)
    }

    /**
     * 立ち泳ぎでは、手のひらを外へ向けて水を外へ押し出すようにかき、脚は左右に大きく開いてから足の裏で水を後ろへ押し出すように蹴る
     * （このアバターの骨は T ポーズで軸がモデル空間にそろっていて、手のひらと足の裏は −Y を向く）
     */
    @Test
    fun treadingPushesTheWaterOutWithThePalmsAndBackWithTheLegsApart() {
        val r = Rigged(TestAvatars.humanoid())
        val floating = MotionInput(onGround = false, supported = true, inWater = true)
        repeat(20) { r.step(floating, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.TREAD), 1e-3f)
        fun down(b: HumanBone) = r.skinner.globals[r.avatar.humanoid[b]].transformDir(Vec3(0f, -1f, 0f)).normalized()
        var hand = r.pos(HumanBone.LEFT_HAND)
        var foot = r.pos(HumanBone.LEFT_FOOT)
        var pushes = 0
        var kicks = 0
        var spread = 0f
        // 1 回のかき（1.8 秒）を 0.05 秒ずつ見る
        repeat(36) {
            r.step(floating, dt = 0.05f)
            val h = r.pos(HumanBone.LEFT_HAND)
            val f = r.pos(HumanBone.LEFT_FOOT)
            // 手が前へは出ずに外へ動いている間（水を外へ押し出している間）は、手のひらが外と、手の動く向きを向く。
            // 前へ伸ばしながら肩幅へ開く戻りでは、手のひらを下へ向けて水を切る
            if (h.x - hand.x > 0.01f && h.z <= hand.z) {
                pushes++
                val palm = down(HumanBone.LEFT_HAND)
                assertTrue(palm.x > 0.4f && palm.dot((h - hand).normalized()) > 0.6f, "palm $palm while the hand moves ${h - hand}")
            }
            // 足が後ろへ動いている間は、足の裏が後ろを向く
            if (foot.z - f.z > 0.01f) {
                kicks++
                val sole = down(HumanBone.LEFT_FOOT)
                assertTrue(sole.z < -0.3f, "sole $sole while the foot moves ${f - foot}")
            }
            spread = maxOf(spread, f.x - r.pos(HumanBone.RIGHT_FOOT).x)
            hand = h
            foot = f
        }
        assertTrue(pushes >= 4 && kicks >= 4, "$pushes / $kicks")
        // 両足首の間は、脚の長さ（0.87）より広く開く
        assertTrue(spread > 1.0f, "$spread")
    }

    /**
     * エリトラで飛ぶと滑空する形にする。ふだんは両腕を体の横に沿わせ（手は肩より下で体の近く）、上を向くほど両腕を横へ広げ、
     * 曲がるときは外側の腕を広げて内側の腕を締める（曲がる向きは少しなめらかにして変える）
     */
    @Test
    fun glidingTucksTheArmsAndSpreadsThemToSlowAndTurn() {
        val r = Rigged(TestAvatars.humanoid())
        fun handOut(side: HumanBone) = abs(r.pos(side).x)
        val dive = MotionInput(onGround = false, supported = true, gliding = 1f)
        repeat(10) { r.step(dive, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.GLIDE), 1e-3f)
        assertTrue(r.pos(HumanBone.LEFT_HAND).y < r.pos(HumanBone.LEFT_UPPER_ARM).y - 0.35f, "${r.pos(HumanBone.LEFT_HAND)}")
        val tucked = handOut(HumanBone.LEFT_HAND)
        assertTrue(tucked < 0.3f, "$tucked")
        repeat(10) { r.step(dive.copy(glideSpread = 1f), dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.GLIDE_WIDE), 1e-3f)
        assertTrue(handOut(HumanBone.LEFT_HAND) > tucked + 0.15f && handOut(HumanBone.RIGHT_HAND) > tucked + 0.15f, "${r.pos(HumanBone.LEFT_HAND)} ${r.pos(HumanBone.RIGHT_HAND)}")
        // 左へ曲がると、外側の右腕を広げ、内側の左腕を締める。曲がり始めはまだ片寄らない
        val turn = dive.copy(glideSpread = 0.4f, glideTurn = 1f)
        r.step(turn, dt = 1f / 20f)
        assertTrue(r.player.weight(MotionSlot.GLIDE_RIGHT) < 0.3f, "${r.player.weight(MotionSlot.GLIDE_RIGHT)}")
        repeat(30) { r.step(turn, dt = 1f / 20f) }
        assertTrue(r.player.weight(MotionSlot.GLIDE_RIGHT) > 0.5f, "${r.player.weight(MotionSlot.GLIDE_RIGHT)}")
        assertTrue(handOut(HumanBone.RIGHT_HAND) > handOut(HumanBone.LEFT_HAND) + 0.15f, "${r.pos(HumanBone.LEFT_HAND)} ${r.pos(HumanBone.RIGHT_HAND)}")
    }

    /**
     * 激流で回るあいだは、エリトラで飛んでいても、トライデントを持つ手を顔の前の斜め上へまっすぐ伸ばし（手は肩より上で前に出て、横へは開かない）、
     * もう片方の手を腰より下に沿わせ、足をそろえる。持つ手が変われば左右が入れ替わる
     */
    @Test
    fun riptideThrustsTheTridentHandOverTheHead() {
        val r = Rigged(TestAvatars.humanoid())
        for ((right, hand, other) in listOf(Triple(true, HumanBone.RIGHT_HAND, HumanBone.LEFT_HAND), Triple(false, HumanBone.LEFT_HAND, HumanBone.RIGHT_HAND))) {
            val spin = MotionInput(onGround = false, supported = true, gliding = 1f, riptide = 1f, riptideRight = right)
            repeat(10) { r.step(spin, dt = 1f / 20f) }
            assertEquals(1f, r.player.weight(if (right) MotionSlot.RIPTIDE_RIGHT else MotionSlot.RIPTIDE_LEFT), 1e-3f)
            val shoulder = r.pos(if (right) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM)
            assertTrue(r.pos(hand).y > shoulder.y + 0.15f && r.pos(hand).z > shoulder.z + 0.15f, "${r.pos(hand)} $shoulder")
            assertTrue(abs(r.pos(hand).x) < abs(shoulder.x) + 0.02f, "${r.pos(hand)} $shoulder")
            assertTrue(r.pos(other).y < r.pos(HumanBone.HIPS).y, "${r.pos(other)} ${r.pos(HumanBone.HIPS)}")
            assertTrue(abs(r.pos(HumanBone.LEFT_FOOT).x - r.pos(HumanBone.RIGHT_FOOT).x) < 0.25f, "${r.pos(HumanBone.LEFT_FOOT)} ${r.pos(HumanBone.RIGHT_FOOT)}")
        }
    }

    /**
     * 水の外で這うと（泳ぐ姿勢）、ほふく前進にする。左右の肘を交互に頭の側（モーションの +Y。腹ばいにすると進む向き）へ出し、肘を出した側と反対の膝を頭の側へ引き寄せる。
     * 手は肩より床の側（モーションの +Z。腹ばいにすると下）にある。這った距離（脚の振り）で進み、0.9 ブロックで 1 周する
     */
    @Test
    fun crawlingAlternatesTheElbowsWithTheOppositeKnees() {
        val r = Rigged(TestAvatars.humanoid())
        val crawl = MotionInput(onGround = true, crawling = 1f)
        repeat(10) { r.step(crawl, swingPerTick = 0.26f, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.CRAWL), 1e-3f)
        val elbows = ArrayList<Float>()
        val knees = ArrayList<Float>()
        val start = r.player.phase
        // 0.9 ブロックは脚の振り 3.6、1 tick に 0.26 進むので約 14 tick
        repeat(14) {
            r.step(crawl, swingPerTick = 0.26f, dt = 1f / 20f)
            elbows += r.pos(HumanBone.LEFT_LOWER_ARM).y - r.pos(HumanBone.RIGHT_LOWER_ARM).y
            knees += r.pos(HumanBone.LEFT_LOWER_LEG).y - r.pos(HumanBone.RIGHT_LOWER_LEG).y
            for (side in listOf(HumanBone.LEFT_HAND to HumanBone.LEFT_UPPER_ARM, HumanBone.RIGHT_HAND to HumanBone.RIGHT_UPPER_ARM)) {
                assertTrue(r.pos(side.first).z > r.pos(side.second).z, "${side.first} ${r.pos(side.first)} / ${r.pos(side.second)}")
            }
        }
        assertEquals(0f, ((r.player.phase - start + 1.5f) % 1f) - 0.5f, 0.05f)
        val ahead = elbows.indices.maxBy { elbows[it] }
        val behind = elbows.indices.minBy { elbows[it] }
        assertTrue(elbows[ahead] > 0f && elbows[behind] < 0f, "$elbows")
        assertTrue(knees[ahead] < 0f && knees[behind] > 0f, "elbows $elbows knees $knees")
    }

    /** はしご・つたでは、上下に動いた距離で登るモーションを進める（1.2 ブロックで 1 周。止まると止まり、下りると逆に回る）。左右の手は交互に上へ伸びる */
    @Test
    fun climbingMovesTheHandsAndFeetByTheDistanceClimbed() {
        val r = Rigged(TestAvatars.humanoid())
        val up = MotionInput(onGround = false, supported = true, climbing = true, verticalSpeed = 2.4f)
        repeat(20) { r.step(up, dt = 1f / 20f) }
        assertEquals(1f, r.player.weight(MotionSlot.CLIMB), 1e-3f)
        assertFalse(r.player.airborne)
        fun handGap() = r.pos(HumanBone.LEFT_HAND).y - r.pos(HumanBone.RIGHT_HAND).y
        val start = r.player.phase
        val gap = handGap()
        // 0.6 ブロック上ると半周して、上の手が入れ替わる
        repeat(5) { r.step(up, dt = 1f / 20f) }
        assertEquals(0.5f, (r.player.phase - start + 1f) % 1f, 1e-3f)
        assertTrue(handGap() * gap < 0f, "${handGap()} / $gap")
        val held = r.player.phase
        repeat(10) { r.step(up.copy(verticalSpeed = 0f), dt = 1f / 20f) }
        assertEquals(held, r.player.phase, 1e-6f)
        repeat(5) { r.step(up.copy(verticalSpeed = -2.4f), dt = 1f / 20f) }
        assertEquals(start, r.player.phase, 1e-3f)
    }

    private companion object {
        /** 持ち物の 1 ブロックの、テストのアバターのモデルの中での長さ（目の高さ 1.49 m のアバターを、バニラの目の高さに合わせて描くとき） */
        const val ITEM_SCALE = 0.86f
    }
}

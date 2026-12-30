package net.reiga7953.keshin.constraint

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMeta
import net.reiga7953.keshin.model.AvatarParameter
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.Constraint
import net.reiga7953.keshin.model.ConstraintSource
import net.reiga7953.keshin.model.ConstraintType
import net.reiga7953.keshin.model.Constraints
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.Humanoid
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.model.WorldUp
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.spring.Placement
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConstraintSolverTest {
    private val up = Vec3.UP

    /**
     * 0 root、1 a (1, 0, 0)、2 b (0, 1, 0)、3 target (0, 0, 2)、4 driven（原点）、5 child（driven の子、(0, 0, 1)）。
     * driven の親は root。[rest] で初期姿勢を替えられる
     */
    private fun avatar(constraints: List<Constraint>, rest: Map<Int, Transform> = emptyMap(), gimmick: Gimmick = Gimmick.EMPTY): Avatar {
        val parents = listOf(-1, 0, 0, 0, 0, 4)
        val defaults = listOf(Transform(), Transform(Vec3(1f, 0f, 0f)), Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0f, 2f)), Transform(), Transform(Vec3(0f, 0f, 1f)))
        val nodes = parents.indices.map { i ->
            Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rest[i] ?: defaults[i], -1)
        }
        return Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), gimmick, Springs.EMPTY, Constraints(constraints),
        )
    }

    private fun solve(a: Avatar, edit: Skinner.() -> Unit = {}): Skinner {
        val s = Skinner(a)
        s.edit()
        s.update()
        ConstraintSolver(a, s).solveBeforeSprings()
        return s
    }

    private fun Skinner.at(node: Int) = globals[node].translation()

    private fun close(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) =
        assertTrue((expected - actual).length() < eps, "$expected と $actual")

    private fun close(expected: Quat, actual: Quat) = assertTrue(Quat.approxEquals(expected, actual), "$expected と $actual")

    private fun yaw(degrees: Float) = Quat.axisAngle(up, (degrees * PI / 180).toFloat())

    @Test
    fun positionFollowsTheAverageAndAddsTheOffsetInParentSpace() {
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f), ConstraintSource(2, 1f)), positionOffset = Vec3(0f, 0f, 1f))
        val s = solve(avatar(listOf(p), mapOf(0 to Transform(r = yaw(90f)))))
        // root が Y の周りに 90° 回っているので、親の局所の +Z のずれは世界の +X になる
        val a = s.at(1)
        val b = s.at(2)
        close((a + b) * 0.5f + Vec3(1f, 0f, 0f), s.at(4))
        close(s.at(4) + Vec3(1f, 0f, 0f), s.at(5))
    }

    @Test
    fun frozenAxesAndWeightKeepPartOfThePose() {
        val p = Constraint("p", ConstraintType.POSITION, 4, 0.5f, listOf(ConstraintSource(1, 1f)), positionAxes = booleanArrayOf(true, false, false))
        val s = solve(avatar(listOf(p), mapOf(4 to Transform(Vec3(0f, 3f, 0f)))))
        close(Vec3(0.5f, 3f, 0f), s.at(4))
    }

    @Test
    fun restIsUsedWhenTheSourcesWeighNothing() {
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 0f)), restPosition = Vec3(0f, 0f, -1f))
        close(Vec3(0f, 0f, -1f), solve(avatar(listOf(p))).at(4))
    }

    @Test
    fun weightBlendsFromTheRestValuesNotFromThePose() {
        // 今の姿勢（(0, 3, 0)・ピッチ 30°）は使わず、rest と求めた値の間を取る（Unity と VRChat で測った決まり）
        val pitch = Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 6).toFloat())
        val p = Constraint("p", ConstraintType.POSITION, 4, 0.5f, listOf(ConstraintSource(1, 1f)), restPosition = Vec3(0f, 0f, -2f))
        close(Vec3(0.5f, 0f, -1f), solve(avatar(listOf(p), mapOf(4 to Transform(Vec3(0f, 3f, 0f))))).at(4))
        val r = Constraint("r", ConstraintType.ROTATION, 4, 0.5f, listOf(ConstraintSource(1, 1f)), restRotation = yaw(90f))
        close(yaw(45f), solve(avatar(listOf(r), mapOf(4 to Transform(r = pitch)))).pose[4].r)
        val pc = Constraint("pc", ConstraintType.PARENT, 4, 0f, listOf(ConstraintSource(1, 1f)), restPosition = Vec3(0f, 1f, 0f), restRotation = yaw(30f))
        val s = solve(avatar(listOf(pc), mapOf(4 to Transform(Vec3(0f, 3f, 0f), pitch))))
        close(Vec3(0f, 1f, 0f), s.at(4))
        close(yaw(30f), s.pose[4].r)
    }

    @Test
    fun rotationCopiesTheSourceThenTheOffset() {
        val r = Constraint("r", ConstraintType.ROTATION, 4, 1f, listOf(ConstraintSource(1, 1f)), rotationOffset = Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 2).toFloat()))
        val s = solve(avatar(listOf(r), mapOf(1 to Transform(Vec3(1f, 0f, 0f), yaw(90f)))))
        close(yaw(90f) * Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 2).toFloat()), s.pose[4].r)
    }

    @Test
    fun rotationAveragesSourcesLikeUnity() {
        val r = Constraint("r", ConstraintType.ROTATION, 4, 1f, listOf(ConstraintSource(1, 1f), ConstraintSource(2, 1f)))
        val s = solve(avatar(listOf(r), mapOf(2 to Transform(Vec3(0f, 1f, 0f), yaw(90f)))))
        close(yaw(45f), s.pose[4].r)
        // 3 つの source（a・b・target）の向き（ヨー）と重みから、Unity と VRChat で測った向き
        fun average(yaws: List<Float>, weights: List<Float>): Quat {
            val sources = weights.mapIndexed { k, w -> ConstraintSource(k + 1, w) }
            val rest = yaws.withIndex().associate { (k, y) -> k + 1 to Transform(Vec3(k.toFloat(), 1f, 0f), yaw(y)) }
            return solve(avatar(listOf(Constraint("r", ConstraintType.ROTATION, 4, 1f, sources)), rest)).pose[4].r
        }
        close(yaw(95.36675f), average(listOf(0f, 160f, 200f), listOf(1f, 1f, 1f)))
        close(yaw(121.5339f), average(listOf(160f, 200f, 0f), listOf(1f, 1f, 1f)))
        close(yaw(41.53775f), average(listOf(0f, 40f, 100f), listOf(1f, 1f, 1f)))
        close(yaw(56.63628f), average(listOf(0f, 40f, 100f), listOf(1f, 2f, 3f)))
        close(yaw(19.54214f), average(listOf(0f, 90f, 0f), listOf(1f, 1f, 1f)))
        close(yaw(21.59816f), average(listOf(0f, 90f), listOf(3f, 1f)))
        close(yaw(280f), average(listOf(0f, 200f), listOf(1f, 1f)))
        // 重みが 0 以下の source は使わない
        close(yaw(90f), average(listOf(0f, 90f), listOf(-1f, 2f)))
        close(yaw(60f), average(listOf(0f, 90f, 30f), listOf(0f, 1f, 1f)))
    }

    @Test
    fun weightsAreDividedByTheirSum() {
        // 位置は、source が 1 つなら重みが -1 でも 2 でも source をそのまま追う。回転は重みが正の source だけを使う
        for (w in listOf(-1f, 2f)) {
            val r = Constraint("r", ConstraintType.ROTATION, 4, 1f, listOf(ConstraintSource(1, w)))
            close(if (w > 0f) yaw(60f) else Quat.IDENTITY, solve(avatar(listOf(r), mapOf(1 to Transform(Vec3(1f, 0f, 0f), yaw(60f))))).pose[4].r)
            val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, w)))
            close(Vec3(1f, 0f, 0f), solve(avatar(listOf(p))).at(4))
        }
        // 重みが 2 と -1 なら、合計 1 で割って 2a − b
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 2f), ConstraintSource(2, -1f)))
        close(Vec3(2f, -1f, 0f), solve(avatar(listOf(p))).at(4))
    }

    @Test
    fun frozenRotationAxesKeepTheirEulerAngle() {
        // Y（ヨー）だけ動かし、X は今の値（30°）のまま
        val pitch = Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 6).toFloat())
        val r = Constraint("r", ConstraintType.ROTATION, 4, 1f, listOf(ConstraintSource(1, 1f)), rotationAxes = booleanArrayOf(false, true, false))
        val s = solve(avatar(listOf(r), mapOf(1 to Transform(Vec3(1f, 0f, 0f), yaw(60f)), 4 to Transform(r = pitch))))
        close(yaw(60f) * pitch, s.pose[4].r)
    }

    @Test
    fun scaleCopiesTheWorldScaleTimesTheOffset() {
        val sc = Constraint("s", ConstraintType.SCALE, 4, 1f, listOf(ConstraintSource(1, 1f)), scaleOffset = Vec3(1f, 2f, 1f))
        val s = solve(avatar(listOf(sc), mapOf(1 to Transform(Vec3(1f, 0f, 0f), s = Vec3(3f, 3f, 3f)))))
        close(Vec3(3f, 6f, 3f), s.pose[4].s)
    }

    @Test
    fun parentCarriesTheNodeLikeAChild() {
        val pc = Constraint(
            "p", ConstraintType.PARENT, 4, 1f,
            listOf(ConstraintSource(1, 1f, position = Vec3(0f, 0f, 1f), rotation = Quat.IDENTITY)),
        )
        // a が Y の周りに 90° 回ると、a の局所の +Z のずれは世界の +X になる
        val s = solve(avatar(listOf(pc), mapOf(1 to Transform(Vec3(1f, 0f, 0f), yaw(90f)))))
        close(Vec3(2f, 0f, 0f), s.at(4))
        close(yaw(90f), s.pose[4].r)
        // source の拡大はずれに掛けない
        val scaled = solve(avatar(listOf(pc), mapOf(1 to Transform(Vec3(1f, 0f, 0f), yaw(90f), Vec3(3f, 3f, 3f)))))
        close(Vec3(2f, 0f, 0f), scaled.at(4))
        close(yaw(90f), scaled.pose[4].r)
    }

    @Test
    fun lookAtPointsZAtTheSourceAndRolls() {
        val look = { roll: Float -> Constraint("l", ConstraintType.LOOK_AT, 4, 1f, listOf(ConstraintSource(1, 1f)), roll = roll) }
        // source は +X。+Z を +X に向けるのは Y の周りに +90°
        close(yaw(90f), solve(avatar(listOf(look(0f)))).pose[4].r)
        close(yaw(90f) * Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat()), solve(avatar(listOf(look(90f)))).pose[4].r)
    }

    @Test
    fun lookAtUpNodeGivesTheUpDirectionFromItsPosition() {
        // 上のノード b は自分の真下に置く。+Y は b のほうを向く
        val l = Constraint("l", ConstraintType.LOOK_AT, 4, 1f, listOf(ConstraintSource(3, 1f)), upNode = 2)
        val s = solve(avatar(listOf(l), mapOf(2 to Transform(Vec3(0f, -1f, 0f)))))
        close(Vec3(0f, -1f, 0f), s.pose[4].r.rotate(Vec3.UP))
        close(Vec3(0f, 0f, 1f), s.pose[4].r.rotate(Vec3(0f, 0f, 1f)))
    }

    @Test
    fun aimTurnsItsOwnAxisToTheSource() {
        val aim = { worldUp: WorldUp ->
            Constraint("a", ConstraintType.AIM, 4, 1f, listOf(ConstraintSource(3, 1f)), aimAxis = Vec3.UP, upAxis = Vec3(0f, 0f, 1f), worldUp = worldUp, worldUpVector = Vec3(1f, 0f, 0f))
        }
        val scene = solve(avatar(listOf(aim(WorldUp.SCENE)))).pose[4].r
        close(Vec3(0f, 0f, 1f), scene.rotate(Vec3.UP))
        val vector = solve(avatar(listOf(aim(WorldUp.VECTOR)))).pose[4].r
        close(Vec3(0f, 0f, 1f), vector.rotate(Vec3.UP))
        close(Vec3(1f, 0f, 0f), vector.rotate(Vec3(0f, 0f, 1f)))
        val none = solve(avatar(listOf(aim(WorldUp.NONE)))).pose[4].r
        close(Quat.fromTo(Vec3.UP, Vec3(0f, 0f, 1f)), none)
    }

    @Test
    fun aConstraintWaitsForTheOneThatMovesItsSource() {
        // ファイルでは後ろでも、source の祖先を動かすコンストレイントを先に解く
        val follower = Constraint("f", ConstraintType.POSITION, 1, 1f, listOf(ConstraintSource(5, 1f)))
        val mover = Constraint("m", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(3, 1f)))
        val a = avatar(listOf(follower, mover))
        val s = solve(a)
        close(Vec3(0f, 0f, 3f), s.at(1))
        assertContentEquals(intArrayOf(1, 0), ConstraintSolver(a, Skinner(a)).order)
    }

    @Test
    fun localSpaceUsesTheLocalValuesAsTheyAre() {
        // child（親は driven）を a（親は root）で動かす。driven は (0, 0, 3) にあって 90° 回っているが、局所の値はそのまま使う
        val rest = mapOf(4 to Transform(Vec3(0f, 0f, 3f), yaw(90f)), 1 to Transform(Vec3(1f, 0f, 0f), yaw(30f)))
        fun local(c: Constraint) = solve(avatar(listOf(c), rest)).pose[5]
        val src = listOf(ConstraintSource(1, 1f))
        close(Vec3(1f, 1f, 0f), local(Constraint("p", ConstraintType.POSITION, 5, 1f, src, positionOffset = Vec3(0f, 1f, 0f), localSpace = true)).t)
        close(yaw(30f), local(Constraint("r", ConstraintType.ROTATION, 5, 1f, src, localSpace = true)).r)
        val parent = local(Constraint("pc", ConstraintType.PARENT, 5, 1f, listOf(ConstraintSource(1, 1f, position = Vec3(0f, 0f, 1f))), localSpace = true))
        close(Vec3(1.5f, 0f, 0.8660254f), parent.t)
        close(yaw(30f), parent.r)
        val look = local(Constraint("l", ConstraintType.LOOK_AT, 5, 1f, src, localSpace = true)).r
        close(Vec3(1f, 0f, -1f).normalized(), look.rotate(Vec3(0f, 0f, 1f)))
        // 世界の値で解けば、driven の向きと位置の分だけ違う
        val world = solve(avatar(listOf(Constraint("p", ConstraintType.POSITION, 5, 1f, src)), rest)).pose[5].t
        close(yaw(-90f).rotate(Vec3(1f, 0f, -3f)), world)
    }

    @Test
    fun theSecondPassDoesNotApplyTheWeightTwice() {
        val p = Constraint("p", ConstraintType.POSITION, 4, 0.5f, listOf(ConstraintSource(1, 1f)))
        val a = avatar(listOf(p))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        solver.solveBeforeSprings()
        s.update()
        solver.solveAfterSprings()
        close(Vec3(0.5f, 0f, 0f), s.at(4))
    }

    @Test
    fun inactiveConstraintsLeaveTheirNodeWhereTheAnimationPutIt() {
        // 0 番は driven を a へ、1 番は child を target へ動かす。0 番だけ止める
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f)))
        val q = Constraint("q", ConstraintType.POSITION, 5, 1f, listOf(ConstraintSource(3, 1f)))
        val a = avatar(listOf(p, q), mapOf(4 to Transform(Vec3(0f, 3f, 0f))))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        val active = { i: Int -> i != 0 }
        solver.solveBeforeSprings(active = active)
        close(Vec3(0f, 3f, 0f), s.at(4))
        close(Vec3(0f, 0f, 2f), s.at(5))
        s.update()
        solver.solveAfterSprings(active)
        close(Vec3(0f, 3f, 0f), s.at(4))
        close(Vec3(0f, 0f, 2f), s.at(5))
    }

    @Test
    fun constraintsOnSpringBonesAreSolvedOnlyAfterTheSprings() {
        // a（1 番）を揺れものが動かすノードとする。a を source にする位置のコンストレイント p と、p が動かす driven（4 番）の子を source にする q は、
        // 揺れものの前には解かず前のフレームの最後の位置のまま、揺れものの後に解く
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f)))
        val q = Constraint("q", ConstraintType.POSITION, 3, 1f, listOf(ConstraintSource(5, 1f)))
        val a = avatar(listOf(p, q))
        val s = Skinner(a)
        val solver = ConstraintSolver(a, s).also { it.dependOnSprings { n -> n == 1 } }
        s.update()
        solver.solveBeforeSprings()
        close(Vec3.ZERO, s.at(4))
        close(Vec3(0f, 0f, 2f), s.at(3))
        // 揺れものが a を動かした
        s.pose[1] = Transform(Vec3(1f, 0f, 1f))
        s.update()
        solver.solveAfterSprings()
        close(Vec3(1f, 0f, 1f), s.at(4))
        close(Vec3(1f, 0f, 2f), s.at(3))
        // 次のフレーム: a は元の位置に戻るが、揺れものの前は前のフレームの最後の位置のまま
        s.resetToRest()
        s.update()
        solver.solveBeforeSprings()
        close(Vec3(1f, 0f, 1f), s.at(4))
        close(Vec3(1f, 0f, 2f), s.at(3))
    }

    @Test
    fun nodesKeepTheLastResultUntilTheAnimationWritesThem() {
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f)))
        val a = avatar(listOf(p))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        solver.solveBeforeSprings()
        close(Vec3(1f, 0f, 0f), s.at(4))
        // 次のフレームで解かなくても、アニメーションが書かなければ最後に解いた位置のまま（Unity でも Transform は前の値のまま）
        s.resetToRest()
        s.update()
        solver.solveBeforeSprings { false }
        close(Vec3(1f, 0f, 0f), s.at(4))
        close(Vec3(1f, 0f, 1f), s.at(5))
        // アニメーションが位置を書いたフレームは、その値
        s.resetToRest()
        s.pose[4] = Transform(Vec3(0f, 2f, 0f))
        s.update()
        solver.solveBeforeSprings { false }
        close(Vec3(0f, 2f, 0f), s.at(4))
    }

    @Test
    fun theGimmickTurnsConstraintsOnAndChangesTheirWeights() {
        // 最初は無効で、source は a（重み 1）と b（重み 0）。「On」の間は有効になり、weight 0.5・b の重み 1 になる
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f), ConstraintSource(2, 0f)))
        val step = Float.POSITIVE_INFINITY
        fun constant(v: Float) = floatArrayOf(0f, v, step, step)
        val on = AnimClip(
            "on", 0f, false,
            listOf(Track(TrackKind.CONSTRAINT_ENABLED, 0, -1, constant(1f)), Track(TrackKind.CONSTRAINT_WEIGHT, 0, -1, constant(0.5f)), Track(TrackKind.CONSTRAINT_SOURCE_WEIGHT, 0, 1, constant(1f))),
        )
        val layer = AnimLayer(
            "On", 1f, 0,
            listOf(
                AnimState("Off", null, transitions = listOf(Transition(1, listOf(Condition(0, ConditionMode.IF, 0f))))),
                AnimState("On", Motion.Clip(0), transitions = listOf(Transition(0, listOf(Condition(0, ConditionMode.IF_NOT, 0f))))),
            ),
        )
        val gimmick = Gimmick(IntArray(0), listOf(AvatarParameter("On", ParamType.BOOL)), listOf(on), listOf(layer), emptyList(), emptyList(), disabledConstraints = intArrayOf(0))
        val a = avatar(listOf(p), gimmick = gimmick)
        val g = GimmickRuntime(a)
        val s = Skinner(a)
        val solver = ConstraintSolver(a, s)
        fun frame() {
            g.update(0.016f)
            g.constraintWeights(solver.weights, solver.sourceWeights)
            s.resetToRest()
            s.update()
            solver.solveBeforeSprings { g.constraintEnabled(it) }
        }
        frame()
        assertFalse(g.constraintEnabled(0), "最初は無効")
        close(Vec3.ZERO, s.at(4))
        g.setParam("On", 1f)
        frame()
        assertTrue(g.constraintEnabled(0))
        assertContentEquals(floatArrayOf(1f, 1f), solver.sourceWeights[0])
        // rest（原点）と、a と b の平均 (0.5, 0.5, 0) の真ん中
        close(Vec3(0.25f, 0.25f, 0f), s.at(4))
        g.setParam("On", 0f)
        frame()
        assertFalse(g.constraintEnabled(0), "Write Defaults で最初の値（無効）に戻る")
        assertContentEquals(floatArrayOf(1f, 0f), solver.sourceWeights[0])
        assertTrue(solver.weights[0] == 1f)
        // 解かなくなったノードは最後に解いた姿勢のまま
        close(Vec3(0.25f, 0.25f, 0f), s.at(4))
    }

    @Test
    fun smoothingMovesFromThePoseLikeVrchat() {
        // VRChat で測った値: smoothing 0.25 秒で 1/60 秒ごとに解くと、source までの残りの距離と角度はこう縮む
        val dist = listOf(0.935507f, 0.875173f, 0.818731f)
        val angle = listOf(84.19562f, 78.76559f, 73.68576f)
        val p = Constraint("p", ConstraintType.POSITION, 4, 1f, listOf(ConstraintSource(1, 1f)), positionAxes = booleanArrayOf(true, false, true), smoothing = 0.25f)
        val r = Constraint("r", ConstraintType.ROTATION, 5, 1f, listOf(ConstraintSource(2, 1f)), smoothing = 0.25f)
        val a = avatar(listOf(p, r), mapOf(4 to Transform(Vec3(0f, 2f, 0f)), 2 to Transform(Vec3(0f, 1f, 0f), yaw(90f))))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        // 時間が経っていなければ動かない
        solver.solveBeforeSprings()
        close(Vec3(0f, 2f, 0f), s.at(4))
        for (k in 0 until 3) {
            s.resetToRest()
            s.update()
            solver.solveBeforeSprings(dt = 1f / 60f)
            // 止めた y は今の値（2）のまま
            close(Vec3(1f - dist[k], 2f, 0f), s.at(4))
            val q = s.pose[5].r
            val y = yaw(90f)
            val dot = kotlin.math.abs(q.x * y.x + q.y * y.y + q.z * y.z + q.w * y.w).coerceAtMost(1f)
            assertTrue(kotlin.math.abs(Math.toDegrees(2.0 * kotlin.math.acos(dot.toDouble())) - angle[k]) < 1e-3, "${angle[k]} と $q")
        }
    }

    @Test
    fun freezeToWorldKeepsTheFirstWorldPose() {
        // driven（root の子）は (0, 1, 0) にあって 30° 回っている。source・weight・rest は使わない
        val f = Constraint("f", ConstraintType.PARENT, 4, 0.5f, listOf(ConstraintSource(1, 1f)), restPosition = Vec3(0f, 5f, 0f), freezeToWorld = true)
        val a = avatar(listOf(f), mapOf(4 to Transform(Vec3(0f, 1f, 0f), yaw(30f))))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        solver.solveBeforeSprings()
        close(Vec3(0f, 1f, 0f), s.at(4))
        close(yaw(30f), s.pose[4].r)
        // アバターが (2, 0, 0) へ動いて 90° 回っても、世界の同じところにとどまる
        val moved = Placement(2.0, 0.0, 0.0, yaw(90f), 1f)
        s.resetToRest()
        s.update()
        solver.solveBeforeSprings(placement = moved)
        close(Vec3(0f, 1f, -2f), s.at(4))
        close(yaw(-60f), s.pose[4].r)
        // 解かないフレーム（隠れている間）があっても、覚え直さない
        s.resetToRest()
        s.update()
        solver.solveBeforeSprings(placement = Placement(5.0, 0.0, 0.0, Quat.IDENTITY, 1f)) { false }
        s.resetToRest()
        s.update()
        solver.solveBeforeSprings(placement = moved)
        close(Vec3(0f, 1f, -2f), s.at(4))
        close(yaw(-60f), s.pose[4].r)
    }

    @Test
    fun freezeToWorldKeepsTheWorldScale() {
        val f = Constraint("f", ConstraintType.SCALE, 4, 1f, emptyList(), freezeToWorld = true)
        val a = avatar(listOf(f))
        val s = Skinner(a)
        s.update()
        val solver = ConstraintSolver(a, s)
        solver.solveBeforeSprings()
        // 親（root）が 2 倍になると、自分は 0.5 倍になる
        s.resetToRest()
        s.pose[0] = Transform(s = Vec3(2f, 2f, 2f))
        s.update()
        solver.solveBeforeSprings()
        close(Vec3(0.5f, 0.5f, 0.5f), s.pose[4].s)
    }

    @Test
    fun aSourceOnItsOwnNodeUsesThePoseBeforeSolving() {
        // child（driven の子、(0, 0, 1)）を、自分と a（(4, 0, 0)、90° 回っている）の平均に置く。毎フレーム a へ半分ずつ寄る
        val pc = Constraint("pc", ConstraintType.PARENT, 5, 1f, listOf(ConstraintSource(5, 1f), ConstraintSource(1, 1f)))
        val a = avatar(listOf(pc), mapOf(1 to Transform(Vec3(4f, 0f, 0f), yaw(90f))))
        val s = Skinner(a)
        val solver = ConstraintSolver(a, s)
        fun frame(edit: Skinner.() -> Unit = {}) {
            s.resetToRest()
            s.edit()
            s.update()
            solver.solveBeforeSprings()
        }
        // Unity と VRChat で測った向き（45°、67.5°、78.75°）
        for ((k, y) in listOf(45f, 67.5f, 78.75f).withIndex()) {
            frame()
            val z = 1f / (2 shl k)
            close(Vec3(4f - 4f / (2 shl k), 0f, z), s.at(5))
            close(yaw(y), s.pose[5].r)
        }
        // 親（driven）が動くと、自分の今の位置は親について動く（局所の値が残っている）
        frame { pose[4] = Transform(Vec3(0f, 0f, 2f)) }
        close(Vec3(3.75f, 0f, 1.0625f), s.at(5))
        close(yaw(84.375f), s.pose[5].r)
        // アニメーションが位置を書けば、その値を使う
        frame { pose[4] = Transform(Vec3(0f, 0f, 2f)); pose[5] = Transform(Vec3(-10f, 0f, 0f)) }
        close(Vec3(-3f, 0f, 1f), s.at(5))
        close(yaw(87.1875f), s.pose[5].r)
    }

    // ------------------------------------------------------------ VRM（VRMC_node_constraint）

    private fun around(axis: Vec3, degrees: Float) = Quat.axisAngle(axis, (degrees * PI / 180).toFloat())

    @Test
    fun vrmRotationAddsTheSourceTurnToTheRest() {
        // driven（初期姿勢で 10° 回っている）が、a の初期姿勢からの 30° を足して 40°
        val c = Constraint("r", ConstraintType.VRM_ROTATION, 4, 1f, listOf(ConstraintSource(1, 1f)))
        val a = avatar(listOf(c), mapOf(4 to Transform(r = yaw(10f))))
        close(yaw(40f), solve(a) { pose[1] = Transform(Vec3(1f, 0f, 0f), yaw(30f)) }.pose[4].r)
        // weight 0.5 なら初期姿勢（10°）との間
        val half = avatar(listOf(Constraint("r", ConstraintType.VRM_ROTATION, 4, 0.5f, listOf(ConstraintSource(1, 1f)))), mapOf(4 to Transform(r = yaw(10f))))
        close(yaw(25f), solve(half) { pose[1] = Transform(Vec3(1f, 0f, 0f), yaw(30f)) }.pose[4].r)
    }

    @Test
    fun vrmRollTakesOnlyTheTwistAroundTheAxis() {
        // a は Y 軸まわりに 20° 振れてから X 軸まわりに 40° ねじれている。driven は X 軸まわりのねじれ 40° だけを写す
        val x = Vec3(1f, 0f, 0f)
        val c = Constraint("roll", ConstraintType.VRM_ROLL, 4, 1f, listOf(ConstraintSource(1, 1f)), vrmAxis = x)
        val s = solve(avatar(listOf(c))) { pose[1] = Transform(Vec3(1f, 0f, 0f), around(up, 20f) * around(x, 40f)) }
        close(around(x, 40f), s.pose[4].r)
        // 振れだけなら、ねじれは無い
        val swing = solve(avatar(listOf(c))) { pose[1] = Transform(Vec3(1f, 0f, 0f), around(up, 20f)) }
        close(Quat.IDENTITY, swing.pose[4].r)
    }

    @Test
    fun vrmAimTurnsTheAxisTowardTheSource() {
        // driven（原点）の +X を target（(0, 0, 2)）へ向ける: Y 軸まわりに −90°
        val c = Constraint("aim", ConstraintType.VRM_AIM, 4, 1f, listOf(ConstraintSource(3, 1f)), vrmAxis = Vec3(1f, 0f, 0f))
        val s = solve(avatar(listOf(c)))
        close(yaw(-90f), s.pose[4].r)
        close(Vec3(0f, 0f, 1f), s.globals[4].rotation().rotate(Vec3(1f, 0f, 0f)))
        // 親（root）が 90° 回っても、+X は target を向く（局所の回転は同じ −90°）
        val turned = solve(avatar(listOf(c))) { pose[0] = Transform(r = yaw(90f)) }
        close(yaw(-90f), turned.pose[4].r)
        val toward = (turned.at(3) - turned.at(4)).normalized()
        close(toward, turned.globals[4].rotation().rotate(Vec3(1f, 0f, 0f)))
    }
}

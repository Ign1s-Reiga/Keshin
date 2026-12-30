package net.reiga7953.keshin.model

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3

/*
 * コンストレイント（constraints.json）。Unity のコンストレイントの値を右手系に直したもの。
 * 計算の決まりは設計書「コンストレイントの計算」。
 */

class Constraints(val list: List<Constraint>) {
    companion object {
        val EMPTY = Constraints(emptyList())
    }
}

/**
 * 種類。VRM_ROLL・VRM_AIM・VRM_ROTATION は VRM の VRMC_node_constraint の roll・aim・rotation で、VRM の仕様の式で解く
 * （source は 1 つ、初期姿勢はノードの初期姿勢）
 */
enum class ConstraintType { POSITION, ROTATION, SCALE, PARENT, AIM, LOOK_AT, VRM_ROLL, VRM_AIM, VRM_ROTATION }

/** aim の上の向きの決め方 */
enum class WorldUp { SCENE, VECTOR, NODE, NODE_ROTATION, NONE }

/** [position] と [rotation] は parent だけが使う、source の局所空間でのずれ */
class ConstraintSource(val node: Int, val weight: Float, val position: Vec3 = Vec3.ZERO, val rotation: Quat = Quat.IDENTITY)

/**
 * コンストレイント 1 つ。種類ごとに使う欄が違い、使わない欄は既定値のまま。
 * 回転の成分（[rotationAxes]）は局所のオイラー角（Z→X→Y の順）の成分。
 */
class Constraint(
    val name: String,
    val type: ConstraintType,
    val node: Int,
    val weight: Float,
    val sources: List<ConstraintSource>,
    val positionAxes: BooleanArray = booleanArrayOf(true, true, true),
    val rotationAxes: BooleanArray = booleanArrayOf(true, true, true),
    val scaleAxes: BooleanArray = booleanArrayOf(true, true, true),
    val restPosition: Vec3 = Vec3.ZERO,
    val restRotation: Quat = Quat.IDENTITY,
    val restScale: Vec3 = Vec3.ONE,
    /** position: 親の局所空間で足す位置 */
    val positionOffset: Vec3 = Vec3.ZERO,
    /** rotation・aim・lookAt: 求めた向きに後ろから掛ける回転 */
    val rotationOffset: Quat = Quat.IDENTITY,
    /** scale: 成分ごとに掛ける倍率 */
    val scaleOffset: Vec3 = Vec3.ONE,
    val aimAxis: Vec3 = Vec3(0f, 0f, 1f),
    val upAxis: Vec3 = Vec3.UP,
    val worldUp: WorldUp = WorldUp.SCENE,
    val worldUpVector: Vec3 = Vec3.UP,
    /** aim の NODE と NODE_ROTATION、lookAt の上の向きに使うノード。なければ -1 */
    val upNode: Int = -1,
    /** lookAt: [upNode] がないときの、狙う軸（+Z）の周りの回転（度） */
    val roll: Float = 0f,
    /** vrmRoll: ねじれを写す軸（+X・+Y・+Z）。vrmAim: source へ向ける軸（±X・±Y・±Z）。どちらも自分の局所の軸 */
    val vrmAxis: Vec3 = Vec3(1f, 0f, 0f),
    /** VRChat の Solve In Local Space。source などの局所の値を使い、求めた値をそのまま局所の値にする */
    val localSpace: Boolean = false,
    /** VRChat の Freeze To World。初めて解いたときの世界の姿勢にとどめる（source・weight・rest は使わない。source は無くてもよい） */
    val freezeToWorld: Boolean = false,
    /** VRChat の Smoothing Factor（秒）。0 ならなめらかにしない */
    val smoothing: Float = 0f,
    /** 部品を持つノード。このノードとその祖先が表示中のときだけ解く（VRChat の Target Transform で別のノードを動かすとき以外は [node]） */
    val owner: Int = node,
)

package net.reiga7953.keshin.model

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3

/*
 * 揺れもの（springs.json）。VRChat の PhysBone とそのコライダーの値を、換算せずにそのまま持つ。
 * 計算は後で PhysBone に合わせて別に設計する。
 */

/**
 * [hands] はアバター記述子の手と指のコライダー（自分とほかのプレイヤーの揺れものに当たる）。
 * [vrmSprings]・[vrmColliders] は VRM のスプリングボーンとそのコライダー（PhysBone とは別の計算。[net.reiga7953.keshin.spring.VrmSpringSimulator]）
 */
class Springs(
    val springs: List<Spring>,
    val colliders: List<SpringCollider>,
    val hands: List<HandCollider> = emptyList(),
    val vrmSprings: List<VrmSpring> = emptyList(),
    val vrmColliders: List<VrmCollider> = emptyList(),
) {
    companion object {
        val EMPTY = Springs(emptyList(), emptyList())
    }
}

/**
 * 数値の欄と、鎖の位置ごとの倍率の曲線（`<名前>Curve`）。
 * [curve] は (位置 0..1, 値, 入りの傾き, 出の傾き) の 4 つ組の並び。なければ null
 */
class SpringValue(val value: Float, val curve: FloatArray?) {
    companion object {
        val ZERO = SpringValue(0f, null)
    }
}

enum class PhysBoneVersion { V1_0, V1_1 }

enum class MultiChild { IGNORE, FIRST, AVERAGE }

enum class Integration { SIMPLIFIED, ADVANCED }

enum class ImmobileType { ALL_MOTION, WORLD }

enum class Permission { ALL, SELF, OTHERS, NONE }

/** 持ち主自身（[self]）か、ほかの人（[self] が偽）に許すか */
fun Permission.allows(self: Boolean): Boolean = this == Permission.ALL || (this == Permission.SELF && self) || (this == Permission.OTHERS && !self)

enum class LimitType { NONE, ANGLE, HINGE, POLAR }

class SpringLimit(
    val type: LimitType,
    /** 度。ANGLE と HINGE */
    val maxAngle: SpringValue,
    /** 度。POLAR */
    val maxPitch: SpringValue,
    /** 度。POLAR */
    val maxYaw: SpringValue,
    /** 範囲の向き（ピッチ・ヨー・ロール、度） */
    val rotation: Vec3,
)

class Spring(
    val name: String,
    val version: PhysBoneVersion,
    /** 鎖の根元のノード */
    val root: Int,
    /** 揺らさないノード（子孫も） */
    val ignore: IntArray,
    /** 末端に足す仮の骨の位置。なければ null */
    val endpoint: Vec3?,
    val multiChild: MultiChild,
    val integration: Integration,
    val pull: SpringValue,
    val spring: SpringValue,
    val momentum: SpringValue,
    val stiffness: SpringValue,
    val gravity: SpringValue,
    val gravityFalloff: SpringValue,
    val immobile: SpringValue,
    val immobileType: ImmobileType,
    /** なければ制限なし */
    val limit: SpringLimit?,
    val radius: SpringValue,
    /** 手と指のコライダーと global のコライダーに当たるか（自分のものか、ほかのプレイヤーのものか）。[colliders] にはいつも当たる */
    val allowCollision: Permission,
    /** 当たるコライダーの番号 */
    val colliders: IntArray,
    val stretchMotion: SpringValue,
    val maxStretch: SpringValue,
    val maxSquish: SpringValue,
    val allowGrabbing: Permission,
    val allowPosing: Permission,
    val grabMovement: SpringValue,
    val snapToHand: Boolean,
    /** ギミック用のパラメーター名の頭。なければ null */
    val parameter: String?,
    val isAnimated: Boolean,
    val resetWhenDisabled: Boolean,
    /** PhysBone の部品を持つノード。この物体が隠れている間は動かさない */
    val owner: Int = root,
)

enum class ColliderShape { SPHERE, CAPSULE, PLANE }

class SpringCollider(
    val name: String,
    val node: Int,
    val shape: ColliderShape,
    val radius: Float,
    /** カプセルの長さ（Y 方向、両端の丸みを含む） */
    val height: Float,
    val position: Vec3,
    val rotation: Quat,
    val insideBounds: Boolean,
    val bonesAsSphere: Boolean,
    /** ほかのプレイヤーの揺れものにも当たるか */
    val global: Boolean,
)

/**
 * アバター記述子の手と指のコライダー。[name] は handL・handR・fingerIndexL … fingerLittleR。
 * 手は [node] の骨に付いたカプセル（[position]・[rotation]、Y 方向に両端の丸みを含めて [height]）。
 * 指は、骨の親の位置から、骨から見て（元の姿勢の骨の局所の位置の向き）×（[height] − その長さ）の位置までのカプセル（VRChat のクライアントと同じ作り方）
 */
class HandCollider(val name: String, val node: Int, val radius: Float, val height: Float, val position: Vec3, val rotation: Quat) {
    val isFinger: Boolean get() = name.startsWith("finger")

    companion object {
        val NAMES = listOf("handL", "handR", "fingerIndexL", "fingerIndexR", "fingerMiddleL", "fingerMiddleR", "fingerRingL", "fingerRingR", "fingerLittleL", "fingerLittleR")
    }
}

/**
 * VRM のスプリングボーンの鎖（springs.json の vrmSprings。設計書「VRM の揺れもの（スプリングボーン）の計算」）。値は換算せずに VRM のまま持つ。
 * 関節 i は関節 i+1 を先にして回り、最後の関節は先としてだけ使う。最後の関節に [VrmJoint.tail] があれば、それを先にして最後の関節も回る（0.x の末端の仮の先）。
 * [center] は慣性を測る基準のノード（最初の関節かその祖先。無ければ -1 で世界）、[colliders] は当たる [Springs.vrmColliders] の番号
 */
class VrmSpring(val name: String, val center: Int, val joints: List<VrmJoint>, val colliders: IntArray)

/** VRM のスプリングボーンの関節。値は、その関節が回るときに使う。[gravityDir] は世界の向き、[tail] は最後の関節の仮の先（ノードの局所の位置）か null */
class VrmJoint(
    val node: Int,
    val hitRadius: Float,
    val stiffness: Float,
    val gravityPower: Float,
    val gravityDir: Vec3,
    val dragForce: Float,
    val tail: Vec3?,
)

enum class VrmColliderShape { SPHERE, CAPSULE }

/** VRM のスプリングボーンのコライダー。[offset]（球の中心、カプセルの一方の端）と [tail]（カプセルのもう一方の端）はノードの局所の座標 */
class VrmCollider(val node: Int, val shape: VrmColliderShape, val offset: Vec3, val tail: Vec3, val radius: Float)

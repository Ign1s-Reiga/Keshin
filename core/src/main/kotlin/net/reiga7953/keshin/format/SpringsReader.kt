package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.ColliderShape
import net.reiga7953.keshin.model.HandCollider
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.LimitType
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringCollider
import net.reiga7953.keshin.model.SpringLimit
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.VrmCollider
import net.reiga7953.keshin.model.VrmColliderShape
import net.reiga7953.keshin.model.VrmJoint
import net.reiga7953.keshin.model.VrmSpring

/**
 * `springs.json` を読む（設計書「springs.json」）。値は換算せずにそのまま持ち、ノードの参照だけ番号に直す。
 * 数値の欄を省いたときは 0。`<名前>Curve` があれば鎖の位置ごとの倍率として読む。
 * VRM のスプリングボーン（`vrmSprings`・`vrmColliders`）は、省いた欄を VRM の既定値にする
 */
internal object SpringsReader {
    const val SOURCE = "springs.json"

    /** VRM のスプリングボーンの 1 つの鎖に持てる関節の数 */
    const val MAX_VRM_JOINTS = 256

    /** [parents] はノードごとの親の番号（根は -1）。VRM のスプリングボーンの関節の並びを確かめるのに使う */
    fun read(bytes: ByteArray, nodeNames: List<String>, parents: IntArray, limits: KeshinLimits): Springs {
        val o = StrictJson.parse(bytes, SOURCE)
        val colliders = readColliders(o, nodeNames, limits)
        val springs = o.arrayOrNull("springs")?.limit(limits.maxSpringChains, "揺れもの")?.objects()?.map { s ->
            readSpring(s, nodeNames, colliders.size, limits)
        } ?: emptyList()
        val vrmColliders = readVrmColliders(o, nodeNames, limits)
        return Springs(springs, colliders, readHands(o, nodeNames), readVrmSprings(o, nodeNames, parents, vrmColliders.size, limits), vrmColliders)
    }

    private fun readVrmColliders(o: JsonObject, nodeNames: List<String>, limits: KeshinLimits): List<VrmCollider> {
        val list = o.arrayOrNull("vrmColliders")?.limit(limits.maxColliders, "VRM のコライダー")?.objects() ?: return emptyList()
        return list.map { c ->
            val shape = c.choice("shape", VRM_SHAPES)
            VrmCollider(
                c.namedRef("node", nodeNames, "ノード"),
                shape,
                c.vec3OrNull("offset") ?: Vec3.ZERO,
                if (shape == VrmColliderShape.CAPSULE) c.vec3OrNull("tail") ?: Vec3.ZERO else Vec3.ZERO,
                c.floatOrNull("radius", 0f..Float.MAX_VALUE) ?: 0f,
            )
        }
    }

    /**
     * 関節は 1〜[MAX_VRM_JOINTS] 個（1 つなら tail が要る）で、次の関節は前の関節の子孫、どの関節もほかの関節（ほかの鎖のものも）と重ならない。center は最初の関節かその祖先。
     * 先としてだけ使う最後の関節（tail が無いもの）の値は読まない
     */
    private fun readVrmSprings(o: JsonObject, nodeNames: List<String>, parents: IntArray, colliderCount: Int, limits: KeshinLimits): List<VrmSpring> {
        val list = o.arrayOrNull("vrmSprings")?.limit(limits.maxSpringChains, "VRM の揺れもの")?.objects() ?: return emptyList()
        fun below(ancestor: Int, node: Int): Boolean {
            var n = parents.getOrElse(node) { -1 }
            while (n >= 0) {
                if (n == ancestor) return true
                n = parents.getOrElse(n) { -1 }
            }
            return false
        }
        val used = HashSet<Int>()
        return list.map { s ->
            val arr = s.array("joints").limit(MAX_VRM_JOINTS, "関節")
            val items = arr.objects()
            if (items.size < 2 && items.firstOrNull()?.get("tail") == null) reject("${s.at("joints")} に回る関節がありません（関節が 1 つなら tail が要ります）")
            val joints = items.mapIndexed { k, j ->
                val node = j.namedRef("node", nodeNames, "ノード")
                if (!used.add(node)) reject("${j.at("node")} のノードが、ほかの関節と重なっています")
                val tail = j.vec3OrNull("tail")
                val last = k == items.size - 1
                if (!last && tail != null) reject("${j.at("tail")} は最後の関節にだけ付けられます")
                if (k > 0 && !below(items[k - 1].let { p -> p.namedRef("node", nodeNames, "ノード") }, node)) reject("${j.at("node")} が、1 つ前の関節の子孫ではありません")
                VrmJoint(
                    node,
                    hitRadius = j.floatOrNull("hitRadius", 0f..Float.MAX_VALUE) ?: 0f,
                    stiffness = j.floatOrNull("stiffness", 0f..Float.MAX_VALUE) ?: 1f,
                    gravityPower = j.floatOrNull("gravityPower", 0f..Float.MAX_VALUE) ?: 0f,
                    gravityDir = j.vec3OrNull("gravityDir") ?: Vec3(0f, -1f, 0f),
                    dragForce = j.floatOrNull("dragForce", 0f..1f) ?: 0.5f,
                    tail = tail,
                )
            }
            val center = s["center"]?.asNamedRef(s.at("center"), nodeNames, "ノード") ?: -1
            if (center >= 0 && center != joints[0].node && !below(center, joints[0].node)) reject("${s.at("center")} が、最初の関節かその祖先ではありません")
            VrmSpring(
                name = s.textOrNull("name", limits.maxStringBytes) ?: "",
                center = center,
                joints = joints,
                colliders = s.arrayOrNull("colliders")?.let { c ->
                    c.indexArray(colliderCount, "VRM のコライダー").also { it.requireDistinct(c.path, "コライダー") }
                } ?: IntArray(0),
            )
        }
    }

    /** アバター記述子の手と指のコライダー。名前ごとに 1 つまで。指は位置と回転を使わない */
    private fun readHands(o: JsonObject, nodeNames: List<String>): List<HandCollider> {
        val list = o.arrayOrNull("handColliders")?.limit(HandCollider.NAMES.size, "手と指のコライダー")?.objects() ?: return emptyList()
        val seen = HashSet<String>()
        return list.map { c ->
            val name = c.choice("name", HAND_NAMES)
            if (!seen.add(name)) reject("${c.at("name")} の $name が重なっています")
            val finger = name.startsWith("finger")
            HandCollider(
                name,
                c.namedRef("node", nodeNames, "ノード"),
                c.float("radius", 0f..Float.MAX_VALUE),
                c.float("height", 0f..Float.MAX_VALUE),
                if (finger) Vec3.ZERO else c.vec3OrNull("position") ?: Vec3.ZERO,
                if (finger) Quat.IDENTITY else c.arrayOrNull("rotation")?.unitQuat() ?: Quat.IDENTITY,
            )
        }
    }

    private fun readColliders(o: JsonObject, nodeNames: List<String>, limits: KeshinLimits): List<SpringCollider> {
        val list = o.arrayOrNull("colliders")?.limit(limits.maxColliders, "コライダー")?.objects() ?: return emptyList()
        var globals = 0
        return list.map { c ->
            val shape = c.choice("shape", SHAPES)
            val global = c.bool("global", false)
            if (global) {
                if (shape == ColliderShape.PLANE) reject("${c.at("global")} は sphere と capsule にだけ付けられます")
                if (++globals > limits.maxGlobalColliders) reject("${o.at("colliders")} の global が多すぎます（${limits.maxGlobalColliders} まで）")
            }
            SpringCollider(
                c.text("name", limits.maxStringBytes),
                c.namedRef("node", nodeNames, "ノード"),
                shape,
                c.floatOrNull("radius") ?: 0f,
                c.floatOrNull("height") ?: 0f,
                c.vec3OrNull("position") ?: Vec3.ZERO,
                c.arrayOrNull("rotation")?.unitQuat() ?: Quat.IDENTITY,
                c.bool("insideBounds", false),
                c.bool("bonesAsSphere", false),
                global,
            )
        }
    }

    private fun readSpring(s: JsonObject, nodeNames: List<String>, colliderCount: Int, limits: KeshinLimits): Spring {
        fun value(o: JsonObject, key: String) = SpringValue(
            o.floatOrNull(key) ?: 0f,
            o.arrayOrNull(key + "Curve")?.curveKeys(limits.maxKeysPerTrack, 0f..1f),
        )
        val limit = s.objOrNull("limit")?.let { l ->
            SpringLimit(
                l.choice("type", LIMIT_TYPES),
                value(l, "maxAngle"),
                value(l, "maxPitch"),
                value(l, "maxYaw"),
                l.vec3OrNull("rotation") ?: Vec3.ZERO,
            )
        }
        val root = s.namedRef("root", nodeNames, "ノード")
        return Spring(
            name = s.text("name", limits.maxStringBytes),
            version = s.choice("version", VERSIONS),
            root = root,
            ignore = s.arrayOrNull("ignore")?.let { arr ->
                arr.namedRefs(nodeNames, "ノード").also { it.requireDistinct(arr.path, "ノード") }
            } ?: IntArray(0),
            endpoint = s.vec3OrNull("endpoint"),
            multiChild = s.choiceOrNull("multiChild", MULTI_CHILD) ?: MultiChild.IGNORE,
            integration = s.choiceOrNull("integration", INTEGRATION) ?: Integration.SIMPLIFIED,
            pull = value(s, "pull"),
            spring = value(s, "spring"),
            momentum = value(s, "momentum"),
            stiffness = value(s, "stiffness"),
            gravity = value(s, "gravity"),
            gravityFalloff = value(s, "gravityFalloff"),
            immobile = value(s, "immobile"),
            immobileType = s.choiceOrNull("immobileType", IMMOBILE_TYPES) ?: ImmobileType.ALL_MOTION,
            limit = limit,
            radius = value(s, "radius"),
            // 古いファイルは真偽（真ならだれのものにも当たる）
            allowCollision = when (val v = s["allowCollision"]) {
                null -> Permission.ALL
                is JsonBool -> if (v.value) Permission.ALL else Permission.NONE
                else -> s.choice("allowCollision", PERMISSIONS)
            },
            colliders = s.arrayOrNull("colliders")?.let { arr ->
                arr.indexArray(colliderCount, "コライダー").also { it.requireDistinct(arr.path, "コライダー") }
            } ?: IntArray(0),
            stretchMotion = value(s, "stretchMotion"),
            maxStretch = value(s, "maxStretch"),
            maxSquish = value(s, "maxSquish"),
            allowGrabbing = s.choiceOrNull("allowGrabbing", PERMISSIONS) ?: Permission.ALL,
            allowPosing = s.choiceOrNull("allowPosing", PERMISSIONS) ?: Permission.ALL,
            grabMovement = value(s, "grabMovement"),
            snapToHand = s.bool("snapToHand", false),
            parameter = s.textOrNull("parameter", limits.maxStringBytes, allowEmpty = false),
            isAnimated = s.bool("isAnimated", false),
            resetWhenDisabled = s.bool("resetWhenDisabled", false),
            owner = s["owner"]?.asNamedRef(s.at("owner"), nodeNames, "ノード") ?: root,
        )
    }

    private val VERSIONS = mapOf("1.0" to PhysBoneVersion.V1_0, "1.1" to PhysBoneVersion.V1_1)
    private val MULTI_CHILD = mapOf("ignore" to MultiChild.IGNORE, "first" to MultiChild.FIRST, "average" to MultiChild.AVERAGE)
    private val INTEGRATION = mapOf("simplified" to Integration.SIMPLIFIED, "advanced" to Integration.ADVANCED)
    private val IMMOBILE_TYPES = mapOf("allMotion" to ImmobileType.ALL_MOTION, "world" to ImmobileType.WORLD)
    private val PERMISSIONS = mapOf("all" to Permission.ALL, "self" to Permission.SELF, "others" to Permission.OTHERS, "none" to Permission.NONE)
    private val LIMIT_TYPES = mapOf("none" to LimitType.NONE, "angle" to LimitType.ANGLE, "hinge" to LimitType.HINGE, "polar" to LimitType.POLAR)
    private val SHAPES = mapOf("sphere" to ColliderShape.SPHERE, "capsule" to ColliderShape.CAPSULE, "plane" to ColliderShape.PLANE)
    private val VRM_SHAPES = mapOf("sphere" to VrmColliderShape.SPHERE, "capsule" to VrmColliderShape.CAPSULE)
    private val HAND_NAMES = HandCollider.NAMES.associateWith { it }
}

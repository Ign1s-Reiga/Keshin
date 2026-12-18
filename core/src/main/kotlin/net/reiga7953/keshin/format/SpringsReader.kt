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

/**
 * `springs.json` を読む（設計書「springs.json」）。値は換算せずにそのまま持ち、ノードの参照だけ番号に直す。
 * 数値の欄を省いたときは 0。`<名前>Curve` があれば鎖の位置ごとの倍率として読む。
 */
internal object SpringsReader {
    const val SOURCE = "springs.json"

    fun read(bytes: ByteArray, nodeNames: List<String>, limits: KeshinLimits): Springs {
        val o = StrictJson.parse(bytes, SOURCE)
        val colliders = readColliders(o, nodeNames, limits)
        val springs = o.arrayOrNull("springs")?.limit(limits.maxSpringChains, "揺れもの")?.objects()?.map { s ->
            readSpring(s, nodeNames, colliders.size, limits)
        } ?: emptyList()
        return Springs(springs, colliders, readHands(o, nodeNames))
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
    private val HAND_NAMES = HandCollider.NAMES.associateWith { it }
}

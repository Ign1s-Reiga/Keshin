package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Constraint
import net.reiga7953.keshin.model.ConstraintSource
import net.reiga7953.keshin.model.ConstraintType
import net.reiga7953.keshin.model.Constraints
import net.reiga7953.keshin.model.WorldUp

/**
 * `constraints.json` を読む（設計書「constraints.json」）。ノードの参照を番号に直し、種類で使う欄だけを読む。
 * 省いた欄は表の既定値にする。
 */
internal object ConstraintsReader {
    const val SOURCE = "constraints.json"

    fun read(bytes: ByteArray, nodeNames: List<String>, limits: KeshinLimits): Constraints {
        val o = StrictJson.parse(bytes, SOURCE)
        val list = o.arrayOrNull("constraints")?.limit(limits.maxConstraints, "コンストレイント")?.objects()?.map { c ->
            readConstraint(c, nodeNames, limits)
        } ?: emptyList()
        return Constraints(list)
    }

    private fun readConstraint(c: JsonObject, names: List<String>, limits: KeshinLimits): Constraint {
        val name = c.text("name", limits.maxStringBytes, allowEmpty = false)
        val type = c.choice("type", TYPES)
        val node = c.namedRef("node", names, "ノード")
        val owner = c["owner"]?.asNamedRef(c.at("owner"), names, "ノード") ?: node
        val weight = c.float("weight", 0f..1f)
        val local = c.bool("localSpace", false)
        val freeze = c.bool("freezeToWorld", false)
        val smoothing = c.floatOrNull("smoothing", 0f..MAX_SMOOTHING) ?: 0f
        val parent = type == ConstraintType.PARENT
        val list = c.array("sources")
        if (list.size == 0 && !freeze) reject("${list.path} が空です")
        val sources = list.limit(limits.maxConstraintSources, " source ").objects().map { s ->
            // 自分のノードも指せる（そのときの今の姿勢を使う。前のフレームの結果へ寄せる仕掛けに使われる）
            val n = s.namedRef("node", names, "ノード")
            ConstraintSource(
                n,
                s.float("weight"),
                if (parent) s.vec3OrNull("position") ?: Vec3.ZERO else Vec3.ZERO,
                if (parent) s.quat("rotation") else Quat.IDENTITY,
            )
        }
        fun upNode(): Int {
            val ref = c["upNode"] ?: return -1
            val n = ref.asNamedRef(c.at("upNode"), names, "ノード")
            if (n == node) reject("${c.at("upNode")} に自分のノードは指せません")
            return n
        }
        return when (type) {
            ConstraintType.POSITION -> Constraint(
                name, type, node, weight, sources,
                positionAxes = c.axes("axes"),
                restPosition = c.vec3OrNull("rest") ?: Vec3.ZERO,
                positionOffset = c.vec3OrNull("offset") ?: Vec3.ZERO,
                localSpace = local,
                freezeToWorld = freeze,
                smoothing = smoothing,
                owner = owner,
            )
            ConstraintType.ROTATION -> Constraint(
                name, type, node, weight, sources,
                rotationAxes = c.axes("axes"),
                restRotation = c.quat("rest"),
                rotationOffset = c.quat("offset"),
                localSpace = local,
                freezeToWorld = freeze,
                smoothing = smoothing,
                owner = owner,
            )
            ConstraintType.SCALE -> Constraint(
                name, type, node, weight, sources,
                scaleAxes = c.axes("axes"),
                restScale = c.vec3OrNull("rest") ?: Vec3.ONE,
                scaleOffset = c.vec3OrNull("offset") ?: Vec3.ONE,
                localSpace = local,
                freezeToWorld = freeze,
                smoothing = smoothing,
                owner = owner,
            )
            ConstraintType.PARENT -> Constraint(
                name, type, node, weight, sources,
                positionAxes = c.axes("positionAxes"),
                rotationAxes = c.axes("rotationAxes"),
                restPosition = c.vec3OrNull("restPosition") ?: Vec3.ZERO,
                restRotation = c.quat("restRotation"),
                localSpace = local,
                freezeToWorld = freeze,
                smoothing = smoothing,
                owner = owner,
            )
            ConstraintType.AIM -> {
                val worldUp = c.choiceOrNull("worldUp", WORLD_UPS) ?: WorldUp.SCENE
                // ローカルで解く none は VRChat の計算が分からない（どの式とも合わなかった）ので受け付けない
                if (local && worldUp == WorldUp.NONE) reject("${c.at("worldUp")} が none のものは localSpace にできません")
                val usesVector = worldUp == WorldUp.VECTOR || worldUp == WorldUp.NODE_ROTATION
                val usesNode = worldUp == WorldUp.NODE || worldUp == WorldUp.NODE_ROTATION
                Constraint(
                    name, type, node, weight, sources,
                    rotationAxes = c.axes("axes"),
                    restRotation = c.quat("rest"),
                    rotationOffset = c.quat("offset"),
                    aimAxis = c.nonZero("aim", Vec3(0f, 0f, 1f)),
                    upAxis = c.nonZero("up", Vec3.UP),
                    worldUp = worldUp,
                    worldUpVector = if (usesVector) c.nonZero("worldUpVector", Vec3.UP) else Vec3.UP,
                    upNode = if (usesNode) upNode().takeIf { it >= 0 } ?: reject("${c.at("upNode")} がありません") else -1,
                    localSpace = local,
                    freezeToWorld = freeze,
                    smoothing = smoothing,
                    owner = owner,
                )
            }
            ConstraintType.LOOK_AT -> Constraint(
                name, type, node, weight, sources,
                restRotation = c.quat("rest"),
                rotationOffset = c.quat("offset"),
                roll = c.floatOrNull("roll") ?: 0f,
                upNode = upNode(),
                localSpace = local,
                freezeToWorld = freeze,
                smoothing = smoothing,
                owner = owner,
            )
            ConstraintType.VRM_ROLL, ConstraintType.VRM_AIM, ConstraintType.VRM_ROTATION -> {
                if (sources.size != 1) reject("${list.path} は VRM のコンストレイントなので 1 つにします（${sources.size} 個あります）")
                if (sources[0].node == node) reject("${list.at(0)}.node に自分のノードは指せません")
                if (local || freeze || smoothing != 0f) reject("${c.path} は VRM のコンストレイントなので、localSpace・freezeToWorld・smoothing を使えません")
                val axis = when (type) {
                    ConstraintType.VRM_ROLL -> c.choice("axis", ROLL_AXES)
                    ConstraintType.VRM_AIM -> c.choice("axis", AIM_AXES)
                    else -> Vec3(1f, 0f, 0f)
                }
                Constraint(name, type, node, weight, sources, vrmAxis = axis, owner = owner)
            }
        }
    }

    /** 動かす成分（x, y, z）。省けばすべて真 */
    private fun JsonObject.axes(key: String): BooleanArray {
        val a = arrayOrNull(key) ?: return booleanArrayOf(true, true, true)
        if (a.size != 3) reject("${a.path} の要素は 3 個です（${a.size} 個あります）")
        return BooleanArray(3) { a.items[it].asBool(a.at(it)) }
    }

    private fun JsonObject.quat(key: String): Quat = arrayOrNull(key)?.unitQuat() ?: Quat.IDENTITY

    /** 長さ 0 を拒む向き。省けば [default] */
    private fun JsonObject.nonZero(key: String, default: Vec3): Vec3 {
        val v = vec3OrNull(key) ?: return default
        if (v.length() == 0f) reject("${at(key)} の長さが 0 です")
        return v
    }

    private val TYPES = mapOf(
        "position" to ConstraintType.POSITION, "rotation" to ConstraintType.ROTATION, "scale" to ConstraintType.SCALE,
        "parent" to ConstraintType.PARENT, "aim" to ConstraintType.AIM, "lookAt" to ConstraintType.LOOK_AT,
        "vrmRoll" to ConstraintType.VRM_ROLL, "vrmAim" to ConstraintType.VRM_AIM, "vrmRotation" to ConstraintType.VRM_ROTATION,
    )
    private val ROLL_AXES = mapOf("+x" to Vec3(1f, 0f, 0f), "+y" to Vec3(0f, 1f, 0f), "+z" to Vec3(0f, 0f, 1f))
    private val AIM_AXES = ROLL_AXES + mapOf("-x" to Vec3(-1f, 0f, 0f), "-y" to Vec3(0f, -1f, 0f), "-z" to Vec3(0f, 0f, -1f))
    private val WORLD_UPS = mapOf(
        "scene" to WorldUp.SCENE, "vector" to WorldUp.VECTOR, "node" to WorldUp.NODE,
        "nodeRotation" to WorldUp.NODE_ROTATION, "none" to WorldUp.NONE,
    )

    /** なめらかさ（秒）の上限 */
    const val MAX_SMOOTHING = 3600f
}

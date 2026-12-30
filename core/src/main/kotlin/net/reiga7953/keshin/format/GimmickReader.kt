package net.reiga7953.keshin.format

import net.reiga7953.keshin.model.AdditiveReference
import net.reiga7953.keshin.model.AnimClip
import net.reiga7953.keshin.model.AnimLayer
import net.reiga7953.keshin.model.AnimState
import net.reiga7953.keshin.model.AvatarParameter
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.BlendChild
import net.reiga7953.keshin.model.BlendType
import net.reiga7953.keshin.model.Condition
import net.reiga7953.keshin.model.ConditionMode
import net.reiga7953.keshin.model.Constraint
import net.reiga7953.keshin.model.ControlType
import net.reiga7953.keshin.model.Expression
import net.reiga7953.keshin.model.ExpressionMenu
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.InterruptionSource
import net.reiga7953.keshin.model.MenuControl
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.Motion
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.ParticleSystemDef
import net.reiga7953.keshin.model.Particles
import net.reiga7953.keshin.model.PoseItem
import net.reiga7953.keshin.model.Poses
import net.reiga7953.keshin.model.SoundSource
import net.reiga7953.keshin.model.Sounds
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringCollider
import net.reiga7953.keshin.model.SpringCollisionCode
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.Track
import net.reiga7953.keshin.model.TrackKind
import net.reiga7953.keshin.model.Transition
import net.reiga7953.keshin.model.TransitionBranch
import kotlin.math.round

/**
 * `gimmick.json` を読む（設計書「gimmick.json」）。
 * 名前付きの参照は、ノードの番号・シェイプキーの通し番号・プリミティブの通し番号に直し、
 * マテリアルの差し替えのキーの値は materials の番号に直しておく。
 * 寝姿勢が指すモーションが motions.json にあるかは、両方を読んだあと [KeshinReader] が確かめる。
 * 揺れものを指すもの（`disabledSprings` と `springEnabled` の曲線）は先に読んだ springs.json と、
 * コンストレイントを指すもの（`disabledConstraints` とコンストレイントの曲線）は先に読んだ constraints.json と、
 * 音を指すもの（`disabledSounds` と `soundEnabled` の曲線）は先に読んだ sounds.json と、
 * パーティクルを指すもの（`disabledParticleEmissions`・`disabledParticleRenderers` とパーティクルの曲線）は先に読んだ particles.json と照らし合わせる。
 */
internal object GimmickReader {
    const val SOURCE = "gimmick.json"

    fun read(bytes: ByteArray, glb: GlbModel, iconCount: Int, springs: Springs, constraints: List<Constraint>, sounds: Sounds, particles: Particles, limits: KeshinLimits): Gimmick =
        GimmickParser(glb, iconCount, springs.springs, springs.colliders, constraints, sounds.sources, particles.systems, limits).parse(StrictJson.parse(bytes, SOURCE))
}

private class GimmickParser(
    private val glb: GlbModel,
    private val iconCount: Int,
    private val springs: List<Spring>,
    private val colliders: List<SpringCollider>,
    private val constraints: List<Constraint>,
    private val sounds: List<SoundSource>,
    private val particles: List<ParticleSystemDef>,
    private val limits: KeshinLimits,
) {
    private var paramCount = 0
    private var clipCount = 0
    private var parameters: List<AvatarParameter> = emptyList()

    fun parse(o: JsonObject): Gimmick {
        val hidden = o.arrayOrNull("hidden")?.let { arr ->
            arr.namedRefs(glb.nodeNames, "ノード").also { it.requireDistinct(arr.path, "ノード") }
        } ?: IntArray(0)
        val disabled = o.arrayOrNull("disabled")?.let { arr ->
            arr.namedRefs(glb.nodeNames, "ノード").also { nodes ->
                nodes.requireDistinct(arr.path, "ノード")
                nodes.forEachIndexed { i, n -> if (glb.nodes[n].mesh < 0) reject("${arr.at(i)} のノード $n 番にはメッシュがありません") }
            }
        } ?: IntArray(0)
        val disabledSprings = o.arrayOrNull("disabledSprings")?.let { arr ->
            arr.indexArray(springs.size, "揺れもの").also { it.requireDistinct(arr.path, "揺れもの") }
        } ?: IntArray(0)
        val disabledConstraints = o.arrayOrNull("disabledConstraints")?.let { arr ->
            arr.indexArray(constraints.size, "コンストレイント").also { it.requireDistinct(arr.path, "コンストレイント") }
        } ?: IntArray(0)
        val disabledColliders = o.arrayOrNull("disabledColliders")?.let { arr ->
            arr.indexArray(colliders.size, "コライダー").also { it.requireDistinct(arr.path, "コライダー") }
        } ?: IntArray(0)
        val disabledSounds = o.arrayOrNull("disabledSounds")?.let { arr ->
            arr.indexArray(sounds.size, "音").also { it.requireDistinct(arr.path, "音") }
        } ?: IntArray(0)
        val disabledParticleEmissions = o.arrayOrNull("disabledParticleEmissions")?.let { arr ->
            arr.indexArray(particles.size, "パーティクル").also { it.requireDistinct(arr.path, "パーティクル") }
        } ?: IntArray(0)
        val disabledParticleRenderers = o.arrayOrNull("disabledParticleRenderers")?.let { arr ->
            arr.indexArray(particles.size, "パーティクル").also { it.requireDistinct(arr.path, "パーティクル") }
        } ?: IntArray(0)
        parameters = readParameters(o)
        paramCount = parameters.size
        val clipArray = o.arrayOrNull("clips")?.limit(limits.maxClips, "アニメーション")
        clipCount = clipArray?.size ?: 0
        val clips = clipArray?.objects()?.map { readClip(it) } ?: emptyList()
        val layers = o.arrayOrNull("layers")?.limit(limits.maxLayers, "レイヤー")?.objects()?.map { readLayer(it) } ?: emptyList()
        val menuArray = o.arrayOrNull("menus")?.limit(limits.maxMenus, "メニュー")
        val menuCount = menuArray?.size ?: 0
        val menus = menuArray?.objects()?.map { readMenu(it, menuCount) } ?: emptyList()
        val expressions = o.arrayOrNull("expressions")?.limit(limits.maxExpressions, "表情")?.objects()?.map { e ->
            Expression(
                e.text("name", limits.maxStringBytes),
                e.intOrNull("gesture", 0..7) ?: 0,
                e.indexOrNull("clip", clipCount, "アニメーション") ?: -1,
            )
        } ?: emptyList()
        val poses = o.objOrNull("poses")?.let { readPoses(it, parameters) }
        return Gimmick(
            hidden, parameters, clips, layers, menus, expressions, disabled, poses, disabledSprings, disabledConstraints, disabledColliders, disabledSounds,
            disabledParticleEmissions, disabledParticleRenderers,
        )
    }

    private fun readPoses(p: JsonObject, parameters: List<AvatarParameter>): Poses {
        val parameter = p.index("parameter", paramCount, "パラメーター")
        if (parameters[parameter].type != ParamType.INT) reject("${p.at("parameter")} のパラメーター「${parameters[parameter].name}」は int ではありません")
        val list = p.array("items")
        if (list.size == 0) reject("${list.path} が空です")
        val values = HashSet<Int>()
        val items = list.limit(255, "寝姿勢").objects().map { item ->
            val value = item.int("value", 1..255)
            if (!values.add(value)) reject("${item.at("value")} の $value がほかの寝姿勢と同じです")
            val motion = item.string("motion")
            if (AvatarMotions.poseValue(motion) < 0) reject("${item.at("motion")} の \"$motion\" は寝姿勢の名前（pose.1〜pose.255）ではありません")
            PoseItem(value, motion, item.indexOrNull("timeParameter", paramCount, "パラメーター") ?: -1)
        }
        return Poses(parameter, items)
    }

    private fun readParameters(o: JsonObject): List<AvatarParameter> {
        val list = o.arrayOrNull("parameters")?.limit(limits.maxParameters, "パラメーター")?.objects() ?: return emptyList()
        val names = HashSet<String>()
        return list.map { p ->
            val name = p.text("name", limits.maxStringBytes, allowEmpty = false)
            if (!names.add(name)) reject("${p.at("name")} の \"$name\" は、ほかのパラメーターと同じ名前です")
            val type = p.choice("type", PARAM_TYPES)
            val default = p.floatOrNull("default") ?: 0f
            val ok = when (type) {
                ParamType.BOOL -> default == 0f || default == 1f
                ParamType.INT -> default in 0f..255f && default == round(default)
                ParamType.FLOAT -> default in -1f..1f
                ParamType.TRIGGER -> default == 0f
            }
            if (!ok) reject("${p.at("default")} の $default は ${p.string("type")} の値として範囲外です")
            val saved = p.bool("saved", false)
            val synced = p.bool("synced", false)
            if (type == ParamType.TRIGGER && (saved || synced)) reject("${p.path} はトリガーなので、saved も synced も書けません")
            val animatorType = p.choiceOrNull("animatorType", PARAM_TYPES)
            if (animatorType != null && (animatorType == type || animatorType == ParamType.TRIGGER || type == ParamType.TRIGGER)) {
                reject("${p.at("animatorType")} の \"${p.string("animatorType")}\" は使えません（type と違い、どちらもトリガーでないこと）")
            }
            AvatarParameter(name, type, default, saved, synced, animatorType)
        }
    }

    // ------------------------------------------------------------------ アニメーション

    private fun readClip(c: JsonObject): AnimClip = AnimClip(
        c.text("name", limits.maxStringBytes),
        c.float("length", 0f..3600f),
        c.bool("loop", false),
        c.arrayOrNull("tracks")?.limit(limits.maxTracksPerClip, "曲線")?.objects()?.map { readTrack(it) } ?: emptyList(),
        c.objOrNull("additiveReference")?.let { r -> AdditiveReference(r.index("clip", clipCount, "アニメーション"), r.float("time", 0f..3600f)) },
    )

    private fun meshOf(t: JsonObject, node: Int, why: String): Mesh {
        val mesh = glb.nodes[node].mesh
        if (mesh < 0) reject("${t.at("node")} のノード $node 番にはメッシュがありません（$why）")
        return glb.meshes[mesh]
    }

    private fun readTrack(t: JsonObject): Track {
        val kind = t.choice("kind", TRACK_KINDS)
        val kindName = t.string("kind")
        val node = t.namedRef("node", glb.nodeNames, "ノード")
        val why = "kind が $kindName のとき"
        val extra = mutableListOf("morph", "slot", "materials", "component", "spring", "constraint", "collider", "sound", "particle")
        var target = node
        var component = -1
        var materials: IntArray? = null
        when (kind) {
            TrackKind.ACTIVE -> Unit
            TrackKind.RENDERER_ENABLED -> meshOf(t, node, "表示を切り替えるメッシュ")
            TrackKind.MORPH -> {
                val mesh = meshOf(t, node, "シェイプキーを動かすメッシュ")
                target = mesh.firstMorph + t.namedRef("morph", mesh.morphNames, "シェイプキー")
                extra -= "morph"
            }
            TrackKind.MATERIAL -> {
                val mesh = meshOf(t, node, "マテリアルを差し替えるメッシュ")
                target = mesh.firstPrimitive + t.index("slot", mesh.primitives.size, "マテリアル枠")
                val list = t.array("materials")
                if (list.size == 0) reject("${list.path} が空です")
                materials = list.namedRefs(glb.materialNames, "マテリアル")
                extra -= listOf("slot", "materials")
            }
            TrackKind.POSITION, TrackKind.EULER, TrackKind.SCALE -> {
                component = t.int("component", 0..2)
                extra -= "component"
            }
            TrackKind.ROTATION -> {
                component = t.int("component", 0..3)
                extra -= "component"
            }
            TrackKind.SPRING_ENABLED, TrackKind.SPRING_COLLISION -> {
                target = t.index("spring", springs.size, "揺れもの")
                val owner = springs[target].owner
                if (owner != node) reject("${t.at("node")} のノード $node 番は、揺れもの $target 番「${springs[target].name}」の部品を持つノード（$owner 番）ではありません")
                extra -= "spring"
            }
            TrackKind.COLLIDER_ENABLED -> {
                target = t.index("collider", colliders.size, "コライダー")
                val c = colliders[target]
                if (c.node != node) reject("${t.at("node")} のノード $node 番は、コライダー $target 番「${c.name}」を付けるノード（${c.node} 番）ではありません")
                extra -= "collider"
            }
            TrackKind.SOUND_ENABLED -> {
                target = t.index("sound", sounds.size, "音")
                val s = sounds[target]
                if (s.node != node) reject("${t.at("node")} のノード $node 番は、音 $target 番「${s.name}」を鳴らすノード（${s.node} 番）ではありません")
                extra -= "sound"
            }
            TrackKind.PARTICLE_EMISSION, TrackKind.PARTICLE_RENDERER -> {
                target = t.index("particle", particles.size, "パーティクル")
                val p = particles[target]
                if (p.node != node) reject("${t.at("node")} のノード $node 番は、パーティクル $target 番「${p.name}」を出すノード（${p.node} 番）ではありません")
                extra -= "particle"
            }
            TrackKind.CONSTRAINT_ENABLED, TrackKind.CONSTRAINT_WEIGHT, TrackKind.CONSTRAINT_SOURCE_WEIGHT -> {
                target = t.index("constraint", constraints.size, "コンストレイント")
                val c = constraints[target]
                if (c.owner != node) reject("${t.at("node")} のノード $node 番は、コンストレイント $target 番「${c.name}」の部品を持つノード（${c.owner} 番）ではありません")
                extra -= "constraint"
                if (kind == TrackKind.CONSTRAINT_SOURCE_WEIGHT) {
                    component = t.index("component", c.sources.size, "source")
                    extra -= "component"
                }
            }
        }
        t.forbid(extra, why)

        val keysArray = t.array("keys")
        val keys = keysArray.curveKeys(limits.maxKeysPerTrack)
        for (k in 0 until keys.size / 4) {
            val i = k * 4 + 1
            val v = keys[i]
            val where = keysArray.at(i)
            when (kind) {
                TrackKind.ACTIVE, TrackKind.RENDERER_ENABLED, TrackKind.SPRING_ENABLED, TrackKind.CONSTRAINT_ENABLED, TrackKind.COLLIDER_ENABLED, TrackKind.SOUND_ENABLED,
                TrackKind.PARTICLE_EMISSION, TrackKind.PARTICLE_RENDERER,
                -> if (v != 0f && v != 1f) reject("$where の値 $v は 0 か 1 にします")
                TrackKind.SPRING_COLLISION -> if (v != round(v) || SpringCollisionCode.permission(v.toInt()) == null) reject("$where の値 $v は 0～3（0 が none、1 が all、2 が self、3 が others）にします")
                TrackKind.MORPH -> if (v !in 0f..1f) reject("$where の値 $v は 0〜1 にします")
                TrackKind.CONSTRAINT_WEIGHT -> if (v !in 0f..1f) reject("$where の値 $v は 0〜1 にします")
                TrackKind.MATERIAL -> {
                    val list = materials!!
                    if (v != round(v) || v < 0f || v >= list.size) {
                        reject("$where の値 $v は materials の中の位置（0〜${list.size - 1}）にします")
                    }
                    keys[i] = list[v.toInt()].toFloat()
                }
                else -> Unit
            }
        }
        return Track(kind, target, component, keys)
    }

    // ------------------------------------------------------------------ レイヤー

    private fun readLayer(l: JsonObject): AnimLayer {
        val stateArray = l.arrayOrNull("states")?.limit(limits.maxStatesPerLayer, "状態")
        val stateCount = stateArray?.size ?: 0
        val states = stateArray?.objects()?.map { s ->
            AnimState(
                s.text("name", limits.maxStringBytes),
                s.objOrNull("motion")?.let { readMotion(it) },
                s.floatOrNull("speed") ?: 1f,
                s.bool("writeDefaults", true),
                s.indexOrNull("timeParameter", paramCount, "パラメーター") ?: -1,
                readTransitions(s.arrayOrNull("transitions"), stateCount),
                readSpeedParameter(s),
            )
        } ?: emptyList()
        val defaultState = l.indexOrNull("defaultState", stateCount, "状態") ?: if (stateCount > 0) 0 else -1
        return AnimLayer(
            l.text("name", limits.maxStringBytes),
            l.floatOrNull("weight", 0f..1f) ?: 1f,
            defaultState,
            states,
            readTransitions(l.arrayOrNull("anyState"), stateCount, anyState = true),
            readBranches(l.arrayOrNull("entry"), stateCount, allowExit = false),
            (l.choiceOrNull("blending", BLENDINGS) ?: false),
            l.arrayOrNull("mask")?.let { arr -> arr.namedRefs(glb.nodeNames, "ノード").also { it.requireDistinct(arr.path, "ノード") } },
        )
    }

    /** 速さに掛けるパラメーター。FX で小数のものだけ */
    private fun readSpeedParameter(s: JsonObject): Int {
        val p = s.indexOrNull("speedParameter", paramCount, "パラメーター") ?: return -1
        val param = parameters[p]
        if ((param.animatorType ?: param.type) != ParamType.FLOAT) reject("${s.at("speedParameter")} のパラメーター「${param.name}」は FX で float ではありません")
        return p
    }

    /** 状態で流すもの。ブレンドツリーは子へたどる。[count] は状態 1 つの motion の中のアニメーションとブレンドツリーの数 */
    private fun readMotion(m: JsonObject, depth: Int = 0, count: IntArray = IntArray(1)): Motion {
        countMotion(m.path, count)
        return when (val type = m.string("type")) {
            "clip" -> Motion.Clip(m.index("clip", clipCount, "アニメーション"))
            "blend1d", "blend2d", "direct" -> {
                if (depth + 1 > limits.maxBlendDepth) reject("${m.path} のブレンドツリーの入れ子が深すぎます（${limits.maxBlendDepth} 段まで）")
                val blend = when (type) {
                    "blend1d" -> BlendType.SIMPLE_1D
                    "direct" -> BlendType.DIRECT
                    else -> m.choiceOrNull("blend", BLENDS) ?: reject("${m.at("blend")} がありません")
                }
                val plane = type == "blend2d"
                if (!plane) m.forbid(listOf("blend", "parameterY"), "type が $type のとき")
                if (blend == BlendType.DIRECT) m.forbid(listOf("parameter"), "type が direct のとき") else m.forbid(listOf("normalized"), "type が $type のとき")
                val children = m.arrayOrNull("children")?.limit(limits.maxBlendChildren, "子")?.objects() ?: emptyList()
                Motion.Blend(
                    blend,
                    if (blend == BlendType.DIRECT) -1 else m.index("parameter", paramCount, "パラメーター"),
                    if (plane) m.index("parameterY", paramCount, "パラメーター") else -1,
                    m.bool("normalized", false),
                    children.map { readBlendChild(it, blend, plane, depth + 1, count) },
                )
            }
            else -> reject("${m.at("type")} の \"$type\" は使えません（clip・blend1d・blend2d・direct）")
        }
    }

    private fun countMotion(where: String, count: IntArray) {
        if (++count[0] > limits.maxBlendMotions) reject("$where までに、状態の motion の中のアニメーションとブレンドツリーが多すぎます（${limits.maxBlendMotions} 個まで）")
    }

    /** ブレンドツリーの子。アニメーション 1 本なら clip、ブレンドツリーなら motion */
    private fun readBlendChild(c: JsonObject, type: BlendType, plane: Boolean, depth: Int, count: IntArray): BlendChild {
        val clip = c.indexOrNull("clip", clipCount, "アニメーション")
        val nested = c.objOrNull("motion")
        if ((clip == null) == (nested == null)) reject("${c.path} には clip か motion のどちらか 1 つを書きます")
        val motion = if (clip != null) Motion.Clip(clip).also { countMotion(c.path, count) } else readMotion(nested!!, depth, count)
        if (type != BlendType.SIMPLE_1D) c.forbid(listOf("threshold"), "1 次元でないとき")
        if (!plane) c.forbid(listOf("position"), "2 次元でないとき")
        if (type != BlendType.DIRECT) c.forbid(listOf("parameter"), "ダイレクトでないとき")
        val position = if (plane) c.fixedFloatsOrNull("position", 2) ?: reject("${c.at("position")} がありません") else null
        return BlendChild(
            motion,
            if (type == BlendType.SIMPLE_1D) c.float("threshold") else 0f,
            position?.get(0) ?: 0f,
            position?.get(1) ?: 0f,
            if (type == BlendType.DIRECT) c.index("parameter", paramCount, "パラメーター") else -1,
            c.floatOrNull("timeScale", BlendChild.MIN_TIME_SCALE..BlendChild.MAX_TIME_SCALE) ?: 1f,
            c.floatOrNull("cycleOffset", -BlendChild.MAX_CYCLE_OFFSET..BlendChild.MAX_CYCLE_OFFSET) ?: 0f,
        )
    }

    private fun readTransitions(arr: JsonArray?, stateCount: Int, anyState: Boolean = false): List<Transition> {
        val list = arr?.limit(limits.maxTransitions, "遷移")?.objects() ?: return emptyList()
        return list.map { t ->
            val toSelf = t.bool("canTransitionToSelf", false)
            if (toSelf && !anyState) reject("${t.at("canTransitionToSelf")} は Any State の遷移にだけ書けます")
            Transition(
                t.indexOrNull("destination", stateCount, "状態") ?: -1,
                readConditions(t),
                t.bool("hasExitTime", false),
                t.floatOrNull("exitTime") ?: 1f,
                t.floatOrNull("duration", 0f..60f) ?: 0f,
                t.floatOrNull("offset", 0f..1f) ?: 0f,
                t.choiceOrNull("interruption", INTERRUPTIONS) ?: InterruptionSource.NONE,
                t.bool("orderedInterruption", false),
                toSelf,
                readBranches(t.arrayOrNull("branches"), stateCount, allowExit = true),
                t.bool("durationRelative", false),
            )
        }
    }

    /** 条件付きの行き先の並び。[allowExit] なら行き先を省いて出口にできる */
    private fun readBranches(arr: JsonArray?, stateCount: Int, allowExit: Boolean): List<TransitionBranch> {
        val list = arr?.limit(limits.maxTransitions, "遷移")?.objects() ?: return emptyList()
        return list.map { b ->
            val destination = if (allowExit) b.indexOrNull("destination", stateCount, "状態") ?: -1 else b.index("destination", stateCount, "状態")
            TransitionBranch(destination, readConditions(b))
        }
    }

    private fun readConditions(o: JsonObject): List<Condition> =
        o.arrayOrNull("conditions")?.limit(limits.maxConditions, "条件")?.objects()?.map { c ->
            val p = c.index("parameter", paramCount, "パラメーター")
            val mode = c.choice("mode", CONDITION_MODES)
            if (parameters[p].type == ParamType.TRIGGER && mode != ConditionMode.IF) reject("${c.at("mode")} はトリガーのパラメーターなので、if だけが使えます")
            Condition(p, mode, c.floatOrNull("threshold") ?: 0f)
        } ?: emptyList()

    // ------------------------------------------------------------------ メニュー

    private fun readMenu(m: JsonObject, menuCount: Int): ExpressionMenu = ExpressionMenu(
        m.text("name", limits.maxStringBytes),
        m.arrayOrNull("controls")?.limit(limits.maxMenuControls, "項目")?.objects()?.map { c ->
            MenuControl(
                c.text("name", limits.maxStringBytes),
                c.choice("type", CONTROL_TYPES),
                c.indexOrNull("parameter", paramCount, "パラメーター") ?: -1,
                c.floatOrNull("value") ?: 1f,
                c.indexOrNull("icon", iconCount, "アイコン") ?: -1,
                c.arrayOrNull("subParameters")?.limit(limits.maxSubParameters, "パラメーター")?.indexArray(paramCount, "パラメーター") ?: IntArray(0),
                c.indexOrNull("subMenu", menuCount, "メニュー") ?: -1,
            )
        } ?: emptyList(),
    )

    private companion object {
        val PARAM_TYPES = mapOf("bool" to ParamType.BOOL, "int" to ParamType.INT, "float" to ParamType.FLOAT, "trigger" to ParamType.TRIGGER)
        /** レイヤーの重ね方。加算なら true */
        val BLENDINGS = mapOf("override" to false, "additive" to true)
        val BLENDS = mapOf(
            "simpleDirectional" to BlendType.SIMPLE_DIRECTIONAL_2D, "freeformDirectional" to BlendType.FREEFORM_DIRECTIONAL_2D, "freeformCartesian" to BlendType.FREEFORM_CARTESIAN_2D,
        )
        val INTERRUPTIONS = mapOf(
            "none" to InterruptionSource.NONE, "source" to InterruptionSource.SOURCE, "destination" to InterruptionSource.DESTINATION,
            "sourceThenDestination" to InterruptionSource.SOURCE_THEN_DESTINATION, "destinationThenSource" to InterruptionSource.DESTINATION_THEN_SOURCE,
        )
        val TRACK_KINDS = mapOf(
            "active" to TrackKind.ACTIVE, "rendererEnabled" to TrackKind.RENDERER_ENABLED,
            "morph" to TrackKind.MORPH, "material" to TrackKind.MATERIAL,
            "position" to TrackKind.POSITION, "rotation" to TrackKind.ROTATION,
            "euler" to TrackKind.EULER, "scale" to TrackKind.SCALE,
            "springEnabled" to TrackKind.SPRING_ENABLED,
            "constraintEnabled" to TrackKind.CONSTRAINT_ENABLED,
            "constraintWeight" to TrackKind.CONSTRAINT_WEIGHT,
            "constraintSourceWeight" to TrackKind.CONSTRAINT_SOURCE_WEIGHT,
            "colliderEnabled" to TrackKind.COLLIDER_ENABLED,
            "springCollision" to TrackKind.SPRING_COLLISION,
            "soundEnabled" to TrackKind.SOUND_ENABLED,
            "particleEmission" to TrackKind.PARTICLE_EMISSION,
            "particleRenderer" to TrackKind.PARTICLE_RENDERER,
        )
        val CONDITION_MODES = mapOf(
            "if" to ConditionMode.IF, "ifNot" to ConditionMode.IF_NOT,
            "greater" to ConditionMode.GREATER, "less" to ConditionMode.LESS,
            "equals" to ConditionMode.EQUALS, "notEqual" to ConditionMode.NOT_EQUAL,
        )
        val CONTROL_TYPES = mapOf(
            "button" to ControlType.BUTTON, "toggle" to ControlType.TOGGLE, "subMenu" to ControlType.SUBMENU,
            "twoAxis" to ControlType.TWO_AXIS, "fourAxis" to ControlType.FOUR_AXIS, "radial" to ControlType.RADIAL,
        )
    }
}

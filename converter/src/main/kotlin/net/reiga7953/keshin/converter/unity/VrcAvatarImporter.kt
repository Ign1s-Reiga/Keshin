package net.reiga7953.keshin.converter.unity

import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.format.AlphaMode
import net.reiga7953.keshin.format.AnimClip
import net.reiga7953.keshin.format.AnimLayer
import net.reiga7953.keshin.format.AnimState
import net.reiga7953.keshin.format.AvatarParameter
import net.reiga7953.keshin.format.Condition
import net.reiga7953.keshin.format.ConditionMode
import net.reiga7953.keshin.format.ControlType
import net.reiga7953.keshin.format.ExpressionMenu
import net.reiga7953.keshin.format.Expression
import net.reiga7953.keshin.format.Material
import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.MenuControl
import net.reiga7953.keshin.format.Motion
import net.reiga7953.keshin.format.ParamType
import net.reiga7953.keshin.format.Shading
import net.reiga7953.keshin.format.Texture
import net.reiga7953.keshin.format.Track
import net.reiga7953.keshin.format.TrackKind
import net.reiga7953.keshin.format.Transition
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.max

/**
 * 変換中のアバター（glTF 側）への問い合わせ。Unity のパスやシェイプキー名を、こちらの番号に直すのに使う。
 */
interface SceneIndex {
    /** Unity のパス（アバターのルートからの相対、"/" 区切り）に当たる物体。なければ -1 */
    fun findObject(unityPath: String): Int
    fun meshesOf(obj: Int): List<Int>
    fun meshSlot(mesh: Int): Int
    fun morphsOf(obj: Int, name: String): List<Int>
    fun boneOf(obj: Int): Int
    fun setDefaultActive(obj: Int, active: Boolean)
    fun addMaterial(material: Material): Int
    /** テクスチャを足して番号を返す。上限を超えたら -1 */
    fun addTexture(name: String, png: ByteArray): Int
}

/**
 * VRChat のアバター（Avatars 3.0）のギミックを Unity のファイルから読む。
 *
 * 読むもの:
 * - アバターの記述子（VRCAvatarDescriptor）: 表情メニュー、パラメーター、FX レイヤーのコントローラー
 * - Modular Avatar のメニュー追加・アニメーター統合・パラメーター（同じファイルと、入れ子のプレハブの中）
 * - コントローラーのレイヤー・状態・遷移、アニメーション（.anim）、差し替え用のマテリアル（.mat）、アイコン
 * - シーン上で最初から非表示の物体
 *
 * 記述子はプレハブのバリアントにも対応する（元のプレハブまでたどり、上書きされた値を反映する）。
 */
class VrcAvatarImporter(
    private val project: UnityProject,
    private val scene: SceneIndex,
    private val warnings: MutableList<String>,
    private val limits: KeshinLimits = KeshinLimits.DEFAULT,
) {
    class Result(
        val parameters: List<AvatarParameter>,
        val clips: List<AnimClip>,
        val layers: List<AnimLayer>,
        val menus: List<ExpressionMenu>,
        val expressions: List<Expression>,
        val icons: List<Texture>,
    )

    // ------------------------------------------------------------------ パラメーター表

    private val params = LinkedHashMap<String, AvatarParameter>()
    private fun paramIndex(name: String, type: ParamType = ParamType.FLOAT): Int {
        if (name !in params) {
            if (params.size >= limits.maxParameters) {
                warnings += "パラメーターが ${limits.maxParameters} 個を超えたので '$name' は使いません"
                return -1
            }
            params[name] = AvatarParameter(name, type)
        }
        return params.keys.indexOf(name)
    }

    private fun setParam(name: String, p: AvatarParameter) {
        if (name in params || params.size < limits.maxParameters) params[name] = p
    }

    // ------------------------------------------------------------------ 結果の入れ物

    private val clips = ArrayList<AnimClip>()
    private val clipIndex = HashMap<String, Int>()
    private val layers = ArrayList<AnimLayer>()
    private val menus = ArrayList<ExpressionMenu?>()
    private val menuIndex = HashMap<String, Int>()
    private val icons = ArrayList<Texture>()
    private val iconIndex = HashMap<String, Int>()
    private val materialIndex = HashMap<String, Int>()
    private val unresolvedPaths = LinkedHashMap<String, Int>()
    private val unsupported = LinkedHashMap<String, Int>()

    // ------------------------------------------------------------------ 入口

    /**
     * @param avatarFile アバターのプレハブ（.prefab）かシーン（.unity）
     * @param avatarName シーンに複数のアバターがあるときの、ルートの物体名
     */
    fun import(avatarFile: Path, avatarName: String? = null, extraControllers: List<Path> = emptyList(), extraMenus: List<Path> = emptyList()): Result {
        val docs = project.docs(avatarFile)
        require(docs.isNotEmpty()) { "Unity のファイルを読めません（テキスト形式で保存されているか確認してください）: $avatarFile" }
        val desc = findDescriptor(docs, avatarName, 0)
            ?: throw IllegalArgumentException("アバターの記述子（VRC Avatar Descriptor）が見つかりません: ${project.relative(avatarFile)}")

        // パラメーター: 記述子のパラメーター資産 → コントローラーの順（資産の saved / synced を優先）
        desc.parameters?.let { importExpressionParameters(project.docs(it.guid)) }

        val controllers = ArrayList<Pair<Path, String>>() // (コントローラー, 説明)
        if (desc.fx != null && !desc.fxIsDefault) project.pathOf(desc.fx.guid)?.let { controllers += it to "FX" }
        extraControllers.forEach { controllers += it to "追加" }

        // Modular Avatar
        val ma = collectModularAvatar(docs, 0)
        controllers += ma.controllers.mapNotNull { project.pathOf(it.guid)?.let { p -> p to "Modular Avatar" } }
        for (p in ma.parameters) setParam(p.name, p)

        for ((path, label) in controllers) importController(path, label)

        // メニュー
        val rootMenuRef = desc.menu
        if (rootMenuRef?.guid != null && desc.customExpressions) importMenu(rootMenuRef.guid)
        val rootIndex = if (menus.isEmpty()) { menus += ExpressionMenu("メニュー", emptyList()); 0 } else 0
        val appended = ma.menus.mapNotNull { it.guid } + extraMenus.mapNotNull { p -> project.guidToPath.entries.firstOrNull { it.value == p }?.key }
        for (guid in appended) appendToRoot(rootIndex, guid)

        applyDefaultActive(docs, desc.rootGameObject)

        if (unresolvedPaths.isNotEmpty()) {
            warnings += "モデルに見つからない物体へのアニメーションを無視しました: " +
                unresolvedPaths.entries.take(12).joinToString { "${it.key}（${it.value}）" } + if (unresolvedPaths.size > 12) " ほか ${unresolvedPaths.size - 12} 件" else ""
        }
        if (unsupported.isNotEmpty()) {
            warnings += "未対応のアニメーション対象を無視しました: " + unsupported.entries.take(12).joinToString { "${it.key}（${it.value}）" }
        }

        val expressions = gestureExpressions()
        return Result(params.values.toList(), clips, layers, menus.map { it ?: ExpressionMenu("", emptyList()) }, expressions, icons)
    }

    // ------------------------------------------------------------------ 記述子

    private class Descriptor(
        val menu: URef?,
        val parameters: URef?,
        val fx: URef?,
        val fxIsDefault: Boolean,
        val customExpressions: Boolean,
        val rootGameObject: Long,
    )

    private fun findDescriptor(docs: List<UnityYaml.Doc>, avatarName: String?, depth: Int): Descriptor? {
        val candidates = docs.filter { it.classId == 114 && "baseAnimationLayers" in it.body && "expressionsMenu" in it.body }
        val named = candidates.map { d -> d to gameObjectName(docs, d.body.yref("m_GameObject")?.fileId) }
        val pick = when {
            named.isEmpty() -> null
            avatarName != null -> named.firstOrNull { it.second == avatarName }?.first
                ?: throw IllegalArgumentException("'$avatarName' という名前のアバターがありません。候補: ${named.joinToString { it.second ?: "?" }}")
            named.size == 1 -> named[0].first
            else -> throw IllegalArgumentException("アバターが複数あります。--unity-avatar-name で選んでください。候補: ${named.joinToString { it.second ?: "?" }}")
        }
        if (pick != null) {
            val b = pick.body
            val fxLayer = b.ylist("baseAnimationLayers").firstOrNull { it.yint("type") == 5 }
            return Descriptor(
                menu = b.yref("expressionsMenu"),
                parameters = b.yref("expressionParameters"),
                fx = fxLayer?.yref("animatorController"),
                fxIsDefault = fxLayer?.ybool("isDefault") ?: true,
                customExpressions = b.yint("customExpressions")?.let { it != 0 } ?: true,
                rootGameObject = b.yref("m_GameObject")?.fileId ?: 0L,
            )
        }
        // プレハブのバリアント・入れ子: 元のプレハブで探し、上書きを反映する
        if (depth >= 6) return null
        for (inst in docs.filter { it.classId == 1001 }) {
            val source = inst.body.yref("m_SourcePrefab")?.guid ?: continue
            val base = findDescriptor(project.docs(source), avatarName, depth + 1) ?: continue
            return applyModifications(base, inst)
        }
        return null
    }

    private fun applyModifications(base: Descriptor, inst: UnityYaml.Doc): Descriptor {
        var menu = base.menu; var params = base.parameters; var fx = base.fx
        var fxDefault = base.fxIsDefault; var custom = base.customExpressions
        val mods = inst.body.ymap("m_Modification").ylist("m_Modifications")
        // FX の番号（baseAnimationLayers の何番目か）は元の並びで決まる。VRChat の既定の並びでは 4 番
        val fxSlot = 4
        for (m in mods) {
            val path = m.ystr("propertyPath") ?: continue
            val obj = m.yref("objectReference")
            val value = m.ystr("value")
            when {
                path == "expressionsMenu" -> menu = obj
                path == "expressionParameters" -> params = obj
                path == "customExpressions" -> custom = value?.toIntOrNull() != 0
                path == "baseAnimationLayers.Array.data[$fxSlot].animatorController" -> fx = obj
                path == "baseAnimationLayers.Array.data[$fxSlot].isDefault" -> fxDefault = value?.toIntOrNull() != 0
            }
        }
        return Descriptor(menu, params, fx, fxDefault, custom, base.rootGameObject)
    }

    private fun gameObjectName(docs: List<UnityYaml.Doc>, fileId: Long?): String? =
        docs.firstOrNull { it.classId == 1 && it.fileId == fileId }?.body?.ystr("m_Name")

    // ------------------------------------------------------------------ Modular Avatar

    private class MaInfo(val menus: List<URef>, val controllers: List<URef>, val parameters: List<AvatarParameter>)

    private fun collectModularAvatar(docs: List<UnityYaml.Doc>, depth: Int): MaInfo {
        val menus = ArrayList<URef>(); val controllers = ArrayList<URef>(); val ps = ArrayList<AvatarParameter>()
        for (d in docs.filter { it.classId == 114 }) {
            val b = d.body
            b.yref("menuToAppend")?.takeIf { !it.isNull }?.let { menus += it }
            if ("animator" in b && "layerType" in b && b.yint("layerType") == 5) b.yref("animator")?.takeIf { !it.isNull }?.let { controllers += it }
            for (p in b.ylist("parameters")) {
                val name = p.ystr("nameOrPrefix") ?: continue
                if (p.ybool("internalParameter") || p.ybool("isPrefix")) continue
                val type = when (p.yint("syncType")) { 1 -> ParamType.INT; 2 -> ParamType.FLOAT; 3 -> ParamType.BOOL; else -> ParamType.FLOAT }
                ps += AvatarParameter(name, type, p.yfloat("defaultValue") ?: 0f, p.ybool("saved"), p.yint("syncType") in 1..3 && !p.ybool("localOnly"))
            }
        }
        if (depth < 4) {
            for (inst in docs.filter { it.classId == 1001 }) {
                val src = inst.body.yref("m_SourcePrefab")?.guid ?: continue
                val sub = collectModularAvatar(project.docs(src), depth + 1)
                menus += sub.menus; controllers += sub.controllers; ps += sub.parameters
            }
        }
        return MaInfo(menus.distinct(), controllers.distinct(), ps)
    }

    // ------------------------------------------------------------------ パラメーター資産

    private fun importExpressionParameters(docs: List<UnityYaml.Doc>) {
        val body = docs.firstOrNull { "parameters" in it.body }?.body ?: return
        for (p in body.ylist("parameters")) {
            val name = p.ystr("name")?.takeIf { it.isNotEmpty() } ?: continue
            val type = when (p.yint("valueType")) { 0 -> ParamType.INT; 2 -> ParamType.BOOL; else -> ParamType.FLOAT }
            val synced = p.yint("networkSynced")?.let { it != 0 } ?: true
            setParam(name, AvatarParameter(name, type, p.yfloat("defaultValue") ?: 0f, p.ybool("saved"), synced))
        }
    }

    // ------------------------------------------------------------------ コントローラー

    private fun importController(path: Path, label: String) {
        val docs = project.docs(path)
        val ctrl = docs.firstOrNull { it.classId == 91 } ?: run {
            warnings += "$label のコントローラーを読めません: ${project.relative(path)}"
            return
        }
        for (p in ctrl.body.ylist("m_AnimatorParameters")) {
            val name = p.ystr("m_Name") ?: continue
            if (name in params) continue
            val (type, default) = when (p.yint("m_Type")) {
                1 -> ParamType.FLOAT to (p.yfloat("m_DefaultFloat") ?: 0f)
                3 -> ParamType.INT to (p.yint("m_DefaultInt") ?: 0).toFloat()
                else -> ParamType.BOOL to (if (p.ybool("m_DefaultBool")) 1f else 0f)
            }
            setParam(name, AvatarParameter(name, type, default, synced = false))
        }
        ctrl.body.ylist("m_AnimatorLayers").forEachIndexed { li, l ->
            if (layers.size >= limits.maxLayers) return@forEachIndexed
            val machine = project.resolve(l.yref("m_StateMachine"), docs) ?: return@forEachIndexed
            val weight = if (li == 0) 1f else (l.yfloat("m_DefaultWeight") ?: 1f)
            importLayer(l.ystr("m_Name") ?: "Layer $li", weight, machine, docs, path)?.let { layers += it }
        }
    }

    private fun importLayer(name: String, weight: Float, machine: UnityYaml.Doc, docs: List<UnityYaml.Doc>, ctrlPath: Path): AnimLayer? {
        // サブステートマシンも平らに並べる
        val stateDocs = ArrayList<UnityYaml.Doc>()
        val anyTransitionRefs = ArrayList<URef>()
        val machineDefault = HashMap<Long, Long>() // マシン → 既定の状態
        fun walk(m: UnityYaml.Doc, depth: Int) {
            if (depth > 8) return
            m.body.yref("m_DefaultState")?.let { machineDefault[m.fileId] = it.fileId }
            for (cs in m.body.ylist("m_ChildStates")) project.resolve(cs.yref("m_State"), docs)?.let { stateDocs += it }
            m.body.ylist("m_AnyStateTransitions").mapNotNull { it.asRef() }.forEach { anyTransitionRefs += it }
            for (sm in m.body.ylist("m_ChildStateMachines")) project.resolve(sm.yref("m_StateMachine"), docs)?.let { walk(it, depth + 1) }
        }
        walk(machine, 0)
        if (stateDocs.isEmpty()) return null
        if (stateDocs.size > limits.maxStatesPerLayer) {
            warnings += "レイヤー $name の状態が多すぎるので読みません"
            return null
        }
        val stateIndex = stateDocs.withIndex().associate { it.value.fileId to it.index }

        fun destination(t: UnityYaml.Doc): Int {
            if (t.body.ybool("m_IsExit")) return -1
            t.body.yref("m_DstState")?.takeIf { !it.isNull }?.let { return stateIndex[it.fileId] ?: -1 }
            t.body.yref("m_DstStateMachine")?.takeIf { !it.isNull }?.let { sm -> return machineDefault[sm.fileId]?.let { stateIndex[it] } ?: -1 }
            return -1
        }

        fun stateLength(sd: UnityYaml.Doc): Float = when (val m = motionOf(sd, docs, ctrlPath)) {
            is Motion.Clip -> clips[m.clip].length
            is Motion.Blend1D -> m.clips.maxOf { clips[it].length }
            null -> 0f
        }

        fun transition(ref: URef, sourceLength: Float): Transition? {
            val t = project.resolve(ref, docs) ?: return null
            val b = t.body
            val conds = b.ylist("m_Conditions").mapNotNull { c ->
                val pName = c.ystr("m_ConditionEvent") ?: return@mapNotNull null
                val mode = when (c.yint("m_ConditionMode")) {
                    1 -> ConditionMode.IF; 2 -> ConditionMode.IF_NOT; 3 -> ConditionMode.GREATER
                    4 -> ConditionMode.LESS; 6 -> ConditionMode.EQUALS; 7 -> ConditionMode.NOT_EQUAL
                    else -> return@mapNotNull null
                }
                val idx = paramIndex(pName, if (mode == ConditionMode.IF || mode == ConditionMode.IF_NOT) ParamType.BOOL else ParamType.INT)
                if (idx < 0) null else Condition(idx, mode, c.yfloat("m_EventTreshold") ?: 0f)
            }.take(16)
            val raw = b.yfloat("m_TransitionDuration") ?: 0f
            val duration = if (b.ybool("m_HasFixedDuration")) raw else raw * sourceLength
            return Transition(destination(t), conds, b.ybool("m_HasExitTime"), b.yfloat("m_ExitTime") ?: 1f, duration.coerceIn(0f, 60f))
        }

        val states = stateDocs.map { sd ->
            val b = sd.body
            val len = stateLength(sd)
            AnimState(
                name = b.ystr("m_Name") ?: "",
                motion = motionOf(sd, docs, ctrlPath),
                speed = b.yfloat("m_Speed") ?: 1f,
                writeDefaults = b.yint("m_WriteDefaultValues")?.let { it != 0 } ?: true,
                timeParam = if (b.ybool("m_TimeParameterActive")) b.ystr("m_TimeParameter")?.let { paramIndex(it) } ?: -1 else -1,
                transitions = b.ylist("m_Transitions").mapNotNull { it.asRef() }.mapNotNull { transition(it, len) }.take(limits.maxTransitions),
            )
        }
        val default = machine.body.yref("m_DefaultState")?.let { stateIndex[it.fileId] } ?: 0
        val any = anyTransitionRefs.mapNotNull { transition(it, 0f) }.take(limits.maxTransitions)
        return AnimLayer(name, weight, default, states, any)
    }

    private val motionCache = HashMap<String, Motion?>()

    private fun motionOf(state: UnityYaml.Doc, docs: List<UnityYaml.Doc>, ctrlPath: Path): Motion? {
        val ref = state.body.yref("m_Motion")?.takeIf { !it.isNull } ?: return null
        return motionCache.getOrPut("${ctrlPath}:${ref.guid}:${ref.fileId}") { motionFromRef(ref, docs, 0) }
    }

    private fun motionFromRef(ref: URef, docs: List<UnityYaml.Doc>, depth: Int): Motion? {
        val doc = project.resolve(ref, docs) ?: return null
        return when (doc.classId) {
            74 -> importClip(ref, doc)?.let { Motion.Clip(it) }
            206 -> {
                val b = doc.body
                val children = b.ylist("m_Childs")
                if (b.yint("m_BlendType") != 0) warnings += "2 次元のブレンドツリー（${b.ystr("m_Name")}）は 1 次元として扱います"
                val param = b.ystr("m_BlendParameter")?.let { paramIndex(it) } ?: -1
                val pairs = children.mapNotNull { c ->
                    val cref = c.yref("m_Motion")?.takeIf { !it.isNull } ?: return@mapNotNull null
                    val m = if (depth < 3) motionFromRef(cref, docs, depth + 1) else null
                    val clip = when (m) { is Motion.Clip -> m.clip; is Motion.Blend1D -> m.clips.firstOrNull(); null -> null } ?: return@mapNotNull null
                    (c.yfloat("m_Threshold") ?: 0f) to clip
                }.take(32)
                if (pairs.isEmpty() || param < 0) null
                else if (pairs.size == 1) Motion.Clip(pairs[0].second)
                else Motion.Blend1D(param, pairs.map { it.first }.toFloatArray(), pairs.map { it.second }.toIntArray())
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ アニメーション

    private fun importClip(ref: URef, doc: UnityYaml.Doc): Int? {
        val key = "${ref.guid}:${doc.fileId}"
        clipIndex[key]?.let { return it }
        if (clips.size >= limits.maxClips) return null
        val b = doc.body
        val name = b.ystr("m_Name") ?: "clip"
        val settings = b.ymap("m_AnimationClipSettings")
        val tracks = ArrayList<Track>()
        var maxTime = 0f

        fun keysOf(curveList: List<Any?>, comp: String? = null, negate: Boolean = false, stepped: Boolean = false, scale: Float = 1f): FloatArray {
            val out = FloatArray(curveList.size * 4)
            curveList.forEachIndexed { k, key ->
                fun read(field: String): Float {
                    val v = if (comp == null) key.yfloat(field) else key.ymap(field).yfloat(comp)
                    return (v ?: 0f) * scale * (if (negate) -1f else 1f)
                }
                val t = key.yfloat("time") ?: 0f
                maxTime = max(maxTime, t)
                out[k * 4] = t
                out[k * 4 + 1] = read("value")
                out[k * 4 + 2] = if (stepped) Float.POSITIVE_INFINITY else read("inSlope")
                out[k * 4 + 3] = if (stepped) Float.POSITIVE_INFINITY else read("outSlope")
            }
            return out
        }

        fun add(kind: TrackKind, target: Int, comp: Int, keys: FloatArray) {
            if (keys.isEmpty() || tracks.size >= limits.maxTracksPerClip) return
            tracks += Track(kind, target, comp, keys.copyOf(minOf(keys.size, limits.maxKeysPerTrack * 4)))
        }

        fun obj(path: String): Int {
            val o = scene.findObject(path)
            if (o < 0) unresolvedPaths.merge(path.ifEmpty { "(ルート)" }, 1, Int::plus)
            return o
        }

        fun bone(path: String): Int {
            val o = obj(path)
            if (o < 0) return -1
            val bone = scene.boneOf(o)
            if (bone < 0) unsupported.merge("ボーンでない物体の移動: $path", 1, Int::plus)
            return bone
        }

        for (c in b.ylist("m_FloatCurves")) {
            val attr = c.ystr("attribute") ?: continue
            val path = c.ystr("path") ?: ""
            val classId = c.yint("classID") ?: 0
            val keyList = c.ymap("curve").ylist("m_Curve")
            when {
                classId == 1 && attr == "m_IsActive" -> obj(path).takeIf { it >= 0 }?.let { add(TrackKind.OBJECT_ACTIVE, it, 0, keysOf(keyList, stepped = true)) }
                (classId == 137 || classId == 23) && attr == "m_Enabled" -> obj(path).takeIf { it >= 0 }?.let { add(TrackKind.RENDERER_ENABLED, it, 0, keysOf(keyList, stepped = true)) }
                classId == 137 && attr.startsWith("blendShape.") -> {
                    val o = obj(path)
                    if (o >= 0) {
                        val morphs = scene.morphsOf(o, attr.removePrefix("blendShape."))
                        if (morphs.isEmpty()) unsupported.merge("シェイプキー $attr", 1, Int::plus)
                        val keys = keysOf(keyList, scale = 0.01f)
                        morphs.forEach { add(TrackKind.MORPH, it, 0, keys) }
                    }
                }
                classId == 4 && attr.startsWith("m_LocalPosition.") -> bone(path).takeIf { it >= 0 }?.let { bi ->
                    val comp = "xyz".indexOf(attr.last())
                    add(TrackKind.BONE_POSITION, bi, comp, keysOf(keyList, negate = comp == 0))
                }
                classId == 4 && attr.startsWith("m_LocalRotation.") -> bone(path).takeIf { it >= 0 }?.let { bi ->
                    val comp = "xyzw".indexOf(attr.last())
                    add(TrackKind.BONE_ROTATION, bi, comp, keysOf(keyList, negate = comp == 1 || comp == 2))
                }
                classId == 4 && attr.startsWith("localEulerAnglesRaw.") -> bone(path).takeIf { it >= 0 }?.let { bi ->
                    add(TrackKind.BONE_EULER, bi, "xyz".indexOf(attr.last()), keysOf(keyList))
                }
                classId == 4 && attr.startsWith("m_LocalScale.") -> bone(path).takeIf { it >= 0 }?.let { bi ->
                    add(TrackKind.BONE_SCALE, bi, "xyz".indexOf(attr.last()), keysOf(keyList))
                }
                else -> unsupported.merge(attr.substringBefore('.').ifEmpty { attr }, 1, Int::plus)
            }
        }

        // ベクトルの曲線（位置・回転・オイラー角・拡縮）
        fun vectorCurves(field: String, kind: TrackKind, comps: String, negate: (Int) -> Boolean) {
            for (c in b.ylist(field)) {
                val path = c.ystr("path") ?: ""
                val bi = bone(path)
                if (bi < 0) continue
                val keyList = c.ymap("curve").ylist("m_Curve")
                comps.forEachIndexed { ci, ch -> add(kind, bi, ci, keysOf(keyList, comp = ch.toString(), negate = negate(ci))) }
            }
        }
        vectorCurves("m_PositionCurves", TrackKind.BONE_POSITION, "xyz") { it == 0 }
        vectorCurves("m_RotationCurves", TrackKind.BONE_ROTATION, "xyzw") { it == 1 || it == 2 }
        vectorCurves("m_EulerCurves", TrackKind.BONE_EULER, "xyz") { false }
        vectorCurves("m_ScaleCurves", TrackKind.BONE_SCALE, "xyz") { false }

        // マテリアルの差し替え
        for (c in b.ylist("m_PPtrCurves")) {
            val attr = c.ystr("attribute") ?: continue
            val slot = Regex("""m_Materials\.Array\.data\[(\d+)]""").find(attr)?.groupValues?.get(1)?.toIntOrNull()
            if (slot == null) { unsupported.merge(attr, 1, Int::plus); continue }
            val o = obj(c.ystr("path") ?: "")
            if (o < 0) continue
            val keyList = c.ylist("curve")
            val keys = FloatArray(keyList.size * 4)
            var ok = true
            keyList.forEachIndexed { k, key ->
                val mat = key.yref("value")?.guid?.let { importMaterial(it) } ?: -1
                if (mat < 0) ok = false
                val t = key.yfloat("time") ?: 0f
                maxTime = max(maxTime, t)
                keys[k * 4] = t; keys[k * 4 + 1] = mat.toFloat(); keys[k * 4 + 2] = Float.POSITIVE_INFINITY; keys[k * 4 + 3] = Float.POSITIVE_INFINITY
            }
            if (!ok) continue
            scene.meshesOf(o).filter { scene.meshSlot(it) == slot }.forEach { add(TrackKind.MATERIAL, it, 0, keys) }
        }

        val length = max(settings.yfloat("m_StopTime") ?: 0f, maxTime)
        clips += AnimClip(name, length, settings.ybool("m_LoopTime"), tracks)
        return (clips.size - 1).also { clipIndex[key] = it }
    }

    // ------------------------------------------------------------------ マテリアル

    private fun importMaterial(guid: String): Int {
        materialIndex[guid]?.let { return it }
        val doc = project.docs(guid).firstOrNull { it.classId == 21 } ?: return (-1).also { materialIndex[guid] = it }
        val b = doc.body
        val saved = b.ymap("m_SavedProperties")
        fun prop(list: String, key: String): Any? = saved.ylist(list).firstNotNullOfOrNull { (it as? Map<*, *>)?.get(key) }
        val color = prop("m_Colors", "_Color")?.let { c -> floatArrayOf(c.yfloat("r") ?: 1f, c.yfloat("g") ?: 1f, c.yfloat("b") ?: 1f, c.yfloat("a") ?: 1f) } ?: floatArrayOf(1f, 1f, 1f, 1f)
        val texGuid = prop("m_TexEnvs", "_MainTex").yref("m_Texture")?.guid
        val texture = texGuid?.let { loadImage(it, limits.maxTextureSize) }?.let { png -> scene.addTexture(project.pathOf(texGuid)?.fileName?.toString() ?: "texture", png) } ?: -1
        val floats = saved.ylist("m_Floats")
        fun f(key: String) = floats.firstNotNullOfOrNull { (it as? Map<*, *>)?.get(key)?.toString()?.let { v -> parseUnityFloat(v) } }
        val keywords = b.ystr("m_ShaderKeywords") ?: ""
        val alpha = when {
            f("_TransparentMode")?.toInt() == 1 || f("_Mode")?.toInt() == 1 || "_ALPHATEST_ON" in keywords -> AlphaMode.CUTOUT
            (f("_TransparentMode")?.toInt() ?: 0) >= 2 || (f("_Mode")?.toInt() ?: 0) >= 2 -> AlphaMode.BLEND
            else -> AlphaMode.OPAQUE
        }
        val m = Material(b.ystr("m_Name") ?: "material", Shading.TOON, color, texture = texture, alphaMode = alpha, alphaCutoff = f("_Cutoff") ?: 0.5f)
        val index = scene.addMaterial(m)
        if (index < 0) warnings += "マテリアルが上限を超えたので ${m.name} への差し替えは使いません"
        materialIndex[guid] = index
        return index
    }

    private fun loadImage(guid: String, maxSide: Int): ByteArray? {
        val path = project.pathOf(guid) ?: return null
        val img = runCatching { Files.newInputStream(path).use { ImageIO.read(it) } }.getOrNull()
        if (img == null) {
            warnings += "画像を読めません（PNG / JPEG のみ）: ${project.relative(path)}"
            return null
        }
        var out: BufferedImage = img
        val side = max(img.width, img.height)
        if (side > maxSide) {
            val s = maxSide.toDouble() / side
            val w = max(1, (img.width * s).toInt()); val h = max(1, (img.height * s).toInt())
            out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { dst ->
                val g = dst.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(img, 0, 0, w, h, null); g.dispose()
            }
        }
        return ByteArrayOutputStream().also { ImageIO.write(out, "png", it) }.toByteArray()
    }

    // ------------------------------------------------------------------ メニュー

    private fun importMenu(guid: String, depth: Int = 0): Int {
        menuIndex[guid]?.let { return it }
        if (menus.size >= limits.maxMenus || depth > 16) return -1
        val index = menus.size
        menus += null
        menuIndex[guid] = index
        val body = project.docs(guid).firstOrNull { "controls" in it.body }?.body
        val name = body?.ystr("m_Name") ?: project.pathOf(guid)?.fileName?.toString()?.removeSuffix(".asset") ?: "メニュー"
        val controls = body.ylist("controls").mapNotNull { c -> control(c, depth) }.take(16)
        menus[index] = ExpressionMenu(name, controls)
        return index
    }

    private fun control(c: Any?, depth: Int): MenuControl? {
        val type = when (c.yint("type")) {
            101 -> ControlType.BUTTON; 102 -> ControlType.TOGGLE; 103 -> ControlType.SUBMENU
            201 -> ControlType.TWO_AXIS; 202 -> ControlType.FOUR_AXIS; 203 -> ControlType.RADIAL
            else -> return null
        }
        val paramName = c.ymap("parameter").ystr("name")?.takeIf { it.isNotEmpty() }
        val paramType = if (type == ControlType.TOGGLE || type == ControlType.BUTTON) ParamType.INT else ParamType.FLOAT
        val param = paramName?.let { paramIndex(it, paramType) } ?: -1
        val subs = c.ylist("subParameters").map { sp -> sp.ystr("name")?.takeIf { it.isNotEmpty() }?.let { paramIndex(it, ParamType.FLOAT) } ?: -1 }.take(4).toIntArray()
        val sub = if (type == ControlType.SUBMENU) c.yref("subMenu")?.guid?.let { importMenu(it, depth + 1) } ?: -1 else -1
        return MenuControl(c.ystr("name") ?: "", type, param, c.yfloat("value") ?: 1f, icon(c.yref("icon")?.guid), subs, sub)
    }

    private fun icon(guid: String?): Int {
        if (guid == null) return -1
        iconIndex[guid]?.let { return it }
        if (icons.size >= limits.maxIcons) return -1
        val png = loadImage(guid, 128) ?: return (-1).also { iconIndex[guid] = it }
        val (w, h) = net.reiga7953.keshin.format.PngInfo.size(png)!!
        icons += Texture(project.pathOf(guid)?.fileName?.toString() ?: "icon", png, w, h)
        return (icons.size - 1).also { iconIndex[guid] = it }
    }

    /** Modular Avatar のメニューを、ルートに入りきらなければまとめてサブメニューにする */
    private fun appendToRoot(root: Int, guid: String) {
        val extra = importMenu(guid)
        if (extra < 0) return
        val rootMenu = menus[root] ?: return
        val add = menus[extra]?.controls ?: return
        menus[root] = if (rootMenu.controls.size + add.size <= 11) ExpressionMenu(rootMenu.name, rootMenu.controls + add)
        else ExpressionMenu(rootMenu.name, rootMenu.controls + MenuControl(menus[extra]!!.name, ControlType.SUBMENU, subMenu = extra))
    }

    // ------------------------------------------------------------------ 最初から非表示の物体

    private fun applyDefaultActive(docs: List<UnityYaml.Doc>, root: Long) {
        val gos = docs.filter { it.classId == 1 }.associateBy { it.fileId }
        val transforms = docs.filter { it.classId == 4 || it.classId == 224 }
        val goOfTransform = transforms.associate { it.fileId to (it.body.yref("m_GameObject")?.fileId ?: 0L) }
        val parentOfGo = transforms.associate { t ->
            (t.body.yref("m_GameObject")?.fileId ?: 0L) to (t.body.yref("m_Father")?.fileId?.let { goOfTransform[it] } ?: 0L)
        }
        for ((id, go) in gos) {
            if (go.body.yint("m_IsActive") != 0 || id == root) continue
            // ルートからのパスを作る
            val names = ArrayList<String>()
            var cur = id
            var guard = 0
            while (cur != 0L && cur != root && guard++ < 128) {
                names += gos[cur]?.body?.ystr("m_Name") ?: break
                cur = parentOfGo[cur] ?: 0L
            }
            if (cur != root) continue
            val o = scene.findObject(names.reversed().joinToString("/"))
            if (o >= 0) scene.setDefaultActive(o, false)
        }
    }

    // ------------------------------------------------------------------ 表情（ハンドジェスチャー）

    /** GestureLeft / GestureRight == n で入る状態の名前を、表情の名前にする */
    private fun gestureExpressions(): List<Expression> {
        val names = arrayOfNulls<String>(8)
        val gl = params.keys.indexOf(AvatarDriver.GESTURE_LEFT)
        val gr = params.keys.indexOf(AvatarDriver.GESTURE_RIGHT)
        if (gl < 0 && gr < 0) return emptyList()
        for (layer in layers) {
            for (t in layer.anyStateTransitions + layer.states.flatMap { it.transitions }) {
                val c = t.conditions.firstOrNull { (it.param == gl || it.param == gr) && it.mode == ConditionMode.EQUALS } ?: continue
                val n = c.threshold.toInt()
                if (n !in 1..7 || names[n] != null || t.destination < 0) continue
                val state = layer.states[t.destination]
                names[n] = (state.motion as? Motion.Clip)?.let { clips[it.clip].name } ?: state.name
            }
        }
        return (1..7).mapNotNull { n -> names[n]?.let { Expression(it, gesture = n) } }
    }
}

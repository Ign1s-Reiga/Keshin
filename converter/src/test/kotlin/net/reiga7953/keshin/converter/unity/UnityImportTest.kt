package net.reiga7953.keshin.converter.unity

import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.converter.AvatarConfig
import net.reiga7953.keshin.converter.GlbBuilder
import net.reiga7953.keshin.converter.GltfToKeshin
import net.reiga7953.keshin.converter.gltf.GltfDocument
import net.reiga7953.keshin.format.ControlType
import net.reiga7953.keshin.format.KeshinCodec
import net.reiga7953.keshin.format.ParamType
import net.reiga7953.keshin.gimmick.GimmickRuntime
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 小さな Unity プロジェクト（記述子・FX コントローラー・アニメーション・メニュー・パラメーター・マテリアル・アイコン）を
 * その場で作り、glTF と合わせて変換し、ギミックが動くところまで確かめる。
 */
class UnityImportTest {

    private val guids = mapOf(
        "fx" to "f0000000000000000000000000000001",
        "menu" to "f0000000000000000000000000000002",
        "sub" to "f0000000000000000000000000000003",
        "params" to "f0000000000000000000000000000004",
        "hat_off" to "f0000000000000000000000000000005",
        "hat_on" to "f0000000000000000000000000000006",
        "smile" to "f0000000000000000000000000000007",
        "stretch" to "f0000000000000000000000000000008",
        "swap" to "f0000000000000000000000000000009",
        "gold" to "f000000000000000000000000000000a",
        "goldtex" to "f000000000000000000000000000000b",
        "icon" to "f000000000000000000000000000000c",
        "ma_fx" to "f000000000000000000000000000000d",
        "ma_menu" to "f000000000000000000000000000000e",
        "outfit" to "f000000000000000000000000000000f",
        "blink" to "f0000000000000000000000000000010",
    )

    private fun g(name: String) = guids.getValue(name)

    private fun write(root: Path, rel: String, text: String, guidKey: String? = null) {
        val p = root.resolve(rel)
        Files.createDirectories(p.parent)
        Files.writeString(p, text.trimIndent() + "\n")
        if (guidKey != null) Files.writeString(p.resolveSibling(p.fileName.toString() + ".meta"), "fileFormatVersion: 2\nguid: ${g(guidKey)}\n")
    }

    private fun png(w: Int, h: Int): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    private fun floatClip(name: String, path: String, classId: Int, attr: String, keys: List<Pair<Float, Float>>, stop: Float = 0f) = """
        %YAML 1.1
        %TAG !u! tag:unity3d.com,2011:
        --- !u!74 &7400000
        AnimationClip:
          m_Name: $name
          m_RotationCurves: []
          m_FloatCurves:
          - curve:
              serializedVersion: 2
              m_Curve:
${keys.joinToString("\n") { (t, v) -> "              - serializedVersion: 3\n                time: $t\n                value: $v\n                inSlope: 100\n                outSlope: 100" }}
            attribute: $attr
            path: $path
            classID: $classId
            script: {fileID: 0}
          m_PPtrCurves: []
          m_AnimationClipSettings:
            m_StopTime: $stop
            m_LoopTime: 0
    """

    private fun makeProject(): Path {
        val root = Files.createTempDirectory("unity-project")
        // アバター: ルート MyAvatar、その下に最初は非表示の Hat。記述子と、入れ子のプレハブ（衣装）
        write(
            root, "Assets/Avatar/MyAvatar.prefab", """
            %YAML 1.1
            %TAG !u! tag:unity3d.com,2011:
            --- !u!1 &100
            GameObject:
              m_Name: MyAvatar
              m_IsActive: 1
            --- !u!4 &400
            Transform:
              m_GameObject: {fileID: 100}
              m_Father: {fileID: 0}
            --- !u!1 &101
            GameObject:
              m_Name: Hat
              m_IsActive: 0
            --- !u!4 &401
            Transform:
              m_GameObject: {fileID: 101}
              m_Father: {fileID: 400}
            --- !u!114 &11400000
            MonoBehaviour:
              m_GameObject: {fileID: 100}
              m_Name:
              customExpressions: 1
              expressionsMenu: {fileID: 11400000, guid: ${g("menu")}, type: 2}
              expressionParameters: {fileID: 11400000, guid: ${g("params")}, type: 2}
              baseAnimationLayers:
              - isEnabled: 0
                type: 0
                animatorController: {fileID: 0}
                isDefault: 1
              - isEnabled: 0
                type: 2
                animatorController: {fileID: 0}
                isDefault: 1
              - isEnabled: 0
                type: 3
                animatorController: {fileID: 0}
                isDefault: 1
              - isEnabled: 0
                type: 4
                animatorController: {fileID: 0}
                isDefault: 1
              - isEnabled: 1
                type: 5
                animatorController: {fileID: 9100000, guid: ${g("fx")}, type: 2}
                isDefault: 0
            --- !u!1001 &500
            PrefabInstance:
              m_Modification:
                m_Modifications: []
              m_SourcePrefab: {fileID: 100100000, guid: ${g("outfit")}, type: 3}
            """,
        )
        // 衣装のプレハブ（Modular Avatar のメニュー追加とアニメーター統合）
        write(
            root, "Assets/Outfit/Outfit.prefab", """
            %YAML 1.1
            --- !u!114 &1
            MonoBehaviour:
              menuToAppend: {fileID: 11400000, guid: ${g("ma_menu")}, type: 2}
              installTargetMenu: {fileID: 0}
            --- !u!114 &2
            MonoBehaviour:
              animator: {fileID: 9100000, guid: ${g("ma_fx")}, type: 2}
              layerType: 5
              pathMode: 0
            --- !u!114 &3
            MonoBehaviour:
              parameters:
              - nameOrPrefix: Blink
                internalParameter: 0
                isPrefix: 0
                syncType: 3
                localOnly: 0
                defaultValue: 0
                saved: 1
            """, "outfit",
        )
        write(
            root, "Assets/Avatar/FX.controller", """
            %YAML 1.1
            %TAG !u! tag:unity3d.com,2011:
            --- !u!91 &9100000
            AnimatorController:
              m_Name: FX
              m_AnimatorParameters:
              - m_Name: Hat
                m_Type: 4
                m_DefaultFloat: 0
                m_DefaultInt: 0
                m_DefaultBool: 0
              - m_Name: GestureLeft
                m_Type: 3
                m_DefaultInt: 0
              - m_Name: Stretch
                m_Type: 1
                m_DefaultFloat: 0
              - m_Name: Swap
                m_Type: 4
                m_DefaultBool: 0
              m_AnimatorLayers:
              - serializedVersion: 5
                m_Name: Base Layer
                m_StateMachine: {fileID: 110}
                m_DefaultWeight: 0
              - serializedVersion: 5
                m_Name: Hat
                m_StateMachine: {fileID: 120}
                m_DefaultWeight: 1
              - serializedVersion: 5
                m_Name: Radial
                m_StateMachine: {fileID: 140}
                m_DefaultWeight: 1
              - serializedVersion: 5
                m_Name: Face
                m_StateMachine: {fileID: 130}
                m_DefaultWeight: 1
              - serializedVersion: 5
                m_Name: Swap
                m_StateMachine: {fileID: 150}
                m_DefaultWeight: 1
            --- !u!1107 &110
            AnimatorStateMachine:
              m_Name: Base Layer
              m_ChildStates: []
              m_AnyStateTransitions: []
              m_DefaultState: {fileID: 0}
            --- !u!1107 &120
            AnimatorStateMachine:
              m_Name: Hat
              m_ChildStates:
              - serializedVersion: 1
                m_State: {fileID: 121}
              - serializedVersion: 1
                m_State: {fileID: 122}
              m_ChildStateMachines: []
              m_AnyStateTransitions: []
              m_DefaultState: {fileID: 121}
            --- !u!1102 &121
            AnimatorState:
              m_Name: Off
              m_Speed: 1
              m_Transitions:
              - {fileID: 123}
              m_WriteDefaultValues: 0
              m_Motion: {fileID: 7400000, guid: ${g("hat_off")}, type: 2}
            --- !u!1102 &122
            AnimatorState:
              m_Name: On
              m_Speed: 1
              m_Transitions:
              - {fileID: 124}
              m_WriteDefaultValues: 0
              m_Motion: {fileID: 7400000, guid: ${g("hat_on")}, type: 2}
            --- !u!1101 &123
            AnimatorStateTransition:
              m_Conditions:
              - m_ConditionMode: 1
                m_ConditionEvent: Hat
                m_EventTreshold: 0
              m_DstState: {fileID: 122}
              m_TransitionDuration: 0
              m_HasFixedDuration: 1
              m_HasExitTime: 0
              m_ExitTime: 0
              m_IsExit: 0
            --- !u!1101 &124
            AnimatorStateTransition:
              m_Conditions:
              - m_ConditionMode: 2
                m_ConditionEvent: Hat
                m_EventTreshold: 0
              m_DstState: {fileID: 121}
              m_TransitionDuration: 0
              m_HasFixedDuration: 1
              m_HasExitTime: 0
              m_IsExit: 0
            --- !u!1107 &130
            AnimatorStateMachine:
              m_Name: Face
              m_ChildStates:
              - serializedVersion: 1
                m_State: {fileID: 131}
              - serializedVersion: 1
                m_State: {fileID: 132}
              m_AnyStateTransitions:
              - {fileID: 133}
              - {fileID: 134}
              m_DefaultState: {fileID: 131}
            --- !u!1102 &131
            AnimatorState:
              m_Name: Idle
              m_Speed: 1
              m_Transitions: []
              m_WriteDefaultValues: 1
              m_Motion: {fileID: 0}
            --- !u!1102 &132
            AnimatorState:
              m_Name: Smile
              m_Speed: 1
              m_Transitions: []
              m_WriteDefaultValues: 1
              m_Motion: {fileID: 7400000, guid: ${g("smile")}, type: 2}
            --- !u!1101 &133
            AnimatorStateTransition:
              m_Conditions:
              - m_ConditionMode: 6
                m_ConditionEvent: GestureLeft
                m_EventTreshold: 2
              m_DstState: {fileID: 132}
              m_TransitionDuration: 0.1
              m_HasFixedDuration: 1
              m_HasExitTime: 0
            --- !u!1101 &134
            AnimatorStateTransition:
              m_Conditions:
              - m_ConditionMode: 6
                m_ConditionEvent: GestureLeft
                m_EventTreshold: 0
              m_DstState: {fileID: 131}
              m_TransitionDuration: 0.1
              m_HasFixedDuration: 1
              m_HasExitTime: 0
            --- !u!1107 &140
            AnimatorStateMachine:
              m_Name: Radial
              m_ChildStates:
              - serializedVersion: 1
                m_State: {fileID: 141}
              m_AnyStateTransitions: []
              m_DefaultState: {fileID: 141}
            --- !u!1102 &141
            AnimatorState:
              m_Name: Stretch
              m_Speed: 1
              m_Transitions: []
              m_WriteDefaultValues: 1
              m_TimeParameterActive: 1
              m_TimeParameter: Stretch
              m_Motion: {fileID: 7400000, guid: ${g("stretch")}, type: 2}
            --- !u!1107 &150
            AnimatorStateMachine:
              m_Name: Swap
              m_ChildStates:
              - serializedVersion: 1
                m_State: {fileID: 151}
              - serializedVersion: 1
                m_State: {fileID: 152}
              m_AnyStateTransitions: []
              m_DefaultState: {fileID: 151}
            --- !u!1102 &151
            AnimatorState:
              m_Name: Normal
              m_Transitions:
              - {fileID: 153}
              m_WriteDefaultValues: 1
              m_Motion: {fileID: 0}
            --- !u!1102 &152
            AnimatorState:
              m_Name: Gold
              m_Transitions: []
              m_WriteDefaultValues: 1
              m_Motion: {fileID: 7400000, guid: ${g("swap")}, type: 2}
            --- !u!1101 &153
            AnimatorStateTransition:
              m_Conditions:
              - m_ConditionMode: 1
                m_ConditionEvent: Swap
                m_EventTreshold: 0
              m_DstState: {fileID: 152}
              m_HasFixedDuration: 1
              m_TransitionDuration: 0
              m_HasExitTime: 0
            """, "fx",
        )
        write(root, "Assets/Avatar/Anim/hat_off.anim", floatClip("hat_off", "Hat", 1, "m_IsActive", listOf(0f to 0f)), "hat_off")
        write(root, "Assets/Avatar/Anim/hat_on.anim", floatClip("hat_on", "Hat", 1, "m_IsActive", listOf(0f to 1f)), "hat_on")
        write(root, "Assets/Avatar/Anim/smile.anim", floatClip("smile", "Body", 137, "blendShape.smile", listOf(0f to 100f)), "smile")
        write(root, "Assets/Avatar/Anim/stretch.anim", floatClip("stretch", "Body", 137, "blendShape.smile", listOf(0f to 0f, 1f to 100f), stop = 1f), "stretch")
        write(root, "Assets/Outfit/blink.anim", floatClip("blink", "Body", 137, "blendShape.smile", listOf(0f to 50f)), "blink")
        write(
            root, "Assets/Avatar/Anim/swap.anim", """
            %YAML 1.1
            --- !u!74 &7400000
            AnimationClip:
              m_Name: swap
              m_FloatCurves: []
              m_PPtrCurves:
              - curve:
                - time: 0
                  value: {fileID: 2100000, guid: ${g("gold")}, type: 2}
                attribute: m_Materials.Array.data[0]
                path: Body
                classID: 137
                script: {fileID: 0}
              m_AnimationClipSettings:
                m_StopTime: 0
            """, "swap",
        )
        write(
            root, "Assets/Avatar/Gold.mat", """
            %YAML 1.1
            --- !u!21 &2100000
            Material:
              m_Name: Gold
              m_ShaderKeywords:
              m_SavedProperties:
                m_TexEnvs:
                - _MainTex:
                    m_Texture: {fileID: 2800000, guid: ${g("goldtex")}, type: 3}
                m_Floats:
                - _TransparentMode: 1
                - _Cutoff: 0.3
                m_Colors:
                - _Color: {r: 1, g: 0.8, b: 0.2, a: 1}
            """, "gold",
        )
        Files.write(root.resolve("Assets/Avatar/gold.png"), png(8, 8))
        Files.writeString(root.resolve("Assets/Avatar/gold.png.meta"), "fileFormatVersion: 2\nguid: ${g("goldtex")}\n")
        Files.write(root.resolve("Assets/Avatar/icon_hat.png"), png(512, 512))
        Files.writeString(root.resolve("Assets/Avatar/icon_hat.png.meta"), "fileFormatVersion: 2\nguid: ${g("icon")}\n")
        write(
            root, "Assets/Avatar/Menu.asset", """
            %YAML 1.1
            --- !u!114 &11400000
            MonoBehaviour:
              m_Name: Menu
              controls:
              - name: "帽子"
                icon: {fileID: 2800000, guid: ${g("icon")}, type: 3}
                type: 102
                parameter:
                  name: Hat
                value: 1
                style: 0
                subMenu: {fileID: 0}
                subParameters: []
                labels: []
              - name: Stretch
                icon: {fileID: 0}
                type: 203
                parameter:
                  name:
                value: 1
                subMenu: {fileID: 0}
                subParameters:
                - name: Stretch
                labels: []
              - name: More
                icon: {fileID: 0}
                type: 103
                parameter:
                  name:
                value: 1
                subMenu: {fileID: 11400000, guid: ${g("sub")}, type: 2}
                subParameters: []
            """, "menu",
        )
        write(
            root, "Assets/Avatar/Sub.asset", """
            %YAML 1.1
            --- !u!114 &11400000
            MonoBehaviour:
              m_Name: Sub
              controls:
              - name: Gold
                icon: {fileID: 0}
                type: 102
                parameter:
                  name: Swap
                value: 1
                subMenu: {fileID: 0}
                subParameters: []
            """, "sub",
        )
        write(
            root, "Assets/Avatar/Params.asset", """
            %YAML 1.1
            --- !u!114 &11400000
            MonoBehaviour:
              m_Name: Params
              parameters:
              - name: Hat
                valueType: 2
                saved: 1
                defaultValue: 0
                networkSynced: 1
              - name: Stretch
                valueType: 1
                saved: 0
                defaultValue: 0.25
                networkSynced: 1
              - name: Swap
                valueType: 2
                saved: 0
                defaultValue: 0
                networkSynced: 1
            """, "params",
        )
        write(
            root, "Assets/Outfit/OutfitFX.controller", """
            %YAML 1.1
            --- !u!91 &9100000
            AnimatorController:
              m_Name: OutfitFX
              m_AnimatorParameters:
              - m_Name: Blink
                m_Type: 4
                m_DefaultBool: 0
              m_AnimatorLayers:
              - m_Name: Blink
                m_StateMachine: {fileID: 210}
                m_DefaultWeight: 1
            --- !u!1107 &210
            AnimatorStateMachine:
              m_ChildStates:
              - m_State: {fileID: 211}
              m_DefaultState: {fileID: 211}
            --- !u!1102 &211
            AnimatorState:
              m_Name: Blink
              m_Transitions: []
              m_WriteDefaultValues: 1
              m_Motion: {fileID: 7400000, guid: ${g("blink")}, type: 2}
            """, "ma_fx",
        )
        write(
            root, "Assets/Outfit/OutfitMenu.asset", """
            %YAML 1.1
            --- !u!114 &11400000
            MonoBehaviour:
              m_Name: OutfitMenu
              controls:
              - name: Blink
                icon: {fileID: 0}
                type: 101
                parameter:
                  name: Blink
                value: 1
                subMenu: {fileID: 0}
                subParameters: []
            """, "ma_menu",
        )
        return root
    }

    /** glTF: Armature の下に Body（シェイプキー smile）と Hat。Unity のパスは "Body" / "Hat" */
    private fun glb(): ByteArray {
        val g = GlbBuilder()
        val tri = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        return g.build(
            mapOf(
                "nodes" to listOf(
                    mapOf("name" to "Armature", "children" to intArrayOf(1, 2)),
                    mapOf("name" to "Body", "mesh" to 0),
                    mapOf("name" to "Hat", "translation" to floatArrayOf(0f, 1.5f, 0f), "mesh" to 1),
                ),
                "meshes" to listOf(
                    mapOf(
                        "extras" to mapOf("targetNames" to listOf("smile")),
                        "primitives" to listOf(
                            mapOf(
                                "attributes" to mapOf("POSITION" to g.floats(tri, "VEC3")),
                                "material" to 0,
                                "targets" to listOf(mapOf("POSITION" to g.floats(floatArrayOf(0f, 0.1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), "VEC3"))),
                            ),
                        ),
                    ),
                    mapOf("primitives" to listOf(mapOf("attributes" to mapOf("POSITION" to g.floats(tri, "VEC3")), "material" to 0))),
                ),
                "materials" to listOf(mapOf("name" to "Skin")),
            ),
        )
    }

    private fun convert(): GltfToKeshin.Result {
        val project = makeProject()
        val cfg = AvatarConfig(unity = AvatarConfig.UnityConfig(project.toString(), "Assets/Avatar/MyAvatar.prefab"), height = 1.6f)
        return GltfToKeshin().convert(GltfDocument.readGlb(glb()), cfg, "test")
    }

    @Test
    fun importsGimmicksFromUnityProject() {
        val r = convert()
        val a = r.avatar
        // パラメーター: 資産の saved / synced と、コントローラーの型
        val hat = a.parameters[a.paramIndex("Hat")]
        assertEquals(ParamType.BOOL, hat.type)
        assertTrue(hat.saved && hat.synced)
        assertEquals(0.25f, a.parameters[a.paramIndex("Stretch")].default)
        assertTrue(a.paramIndex("Blink") >= 0, "Modular Avatar のパラメーター")
        // レイヤー: 状態のない Base Layer は除き、Hat / Radial / Face / Swap と Modular Avatar の Blink
        assertEquals(listOf("Hat", "Radial", "Face", "Swap", "Blink"), a.layers.map { it.name })
        // 最初は非表示
        val hatObj = a.objects.indexOfFirst { it.name == "Hat" }
        assertFalse(a.objects[hatObj].defaultActive)
        // メニュー: 帽子（アイコン付き）・つまみ・サブメニュー ＋ Modular Avatar のボタン
        val root = a.menus[0]
        assertEquals(listOf("帽子", "Stretch", "More", "Blink"), root.controls.map { it.name })
        assertEquals(ControlType.RADIAL, root.controls[1].type)
        assertEquals("Gold", a.menus[root.controls[2].subMenu].controls[0].name)
        assertEquals(0, root.controls[0].icon)
        assertEquals(128, a.icons[0].width) // 512px のアイコンは 128px に縮める
        // ハンドジェスチャーの表情（状態のアニメーション名）
        assertEquals(listOf("smile"), a.expressions.map { it.name })
        assertEquals(2, a.expressions[0].gesture)
        // 差し替え用のマテリアルとテクスチャ
        assertEquals("Gold", a.materials.last().name)
        assertTrue(a.materials.last().texture >= 0)
        assertTrue(r.warnings.none { "見つからない" in it }, r.warnings.toString())

        // 書いて読める
        val back = KeshinCodec.read(KeshinCodec.write(a))
        assertEquals(a.layers.size, back.layers.size)
    }

    @Test
    fun importedGimmicksPlay() {
        val a = KeshinCodec.read(KeshinCodec.write(convert().avatar))
        val g = GimmickRuntime(a)
        val hatMesh = a.meshes.indexOfFirst { it.name == "Hat" }
        val bodyMesh = a.meshes.indexOfFirst { it.name == "Body" }
        val w = FloatArray(a.morphs.size)
        g.update(0.016f)
        assertFalse(g.meshVisible(hatMesh))
        g.setParam("Hat", 1f); g.update(0.016f)
        assertTrue(g.meshVisible(hatMesh))

        // つまみ: 既定 0.25 → シェイプキー 25%。ただし Modular Avatar の Blink レイヤー（最後）が 50% で上書きする
        g.update(0.016f); g.morphWeights(w)
        assertEquals(0.5f, w[0], 1e-3f)

        g.setParam("Swap", 1f); g.update(0.016f)
        assertEquals(a.materials.size - 1, g.meshMaterial(bodyMesh))

        // 表情: GestureLeft = 2 で笑顔へ（0.1 秒かけて）。下にある Blink レイヤーが優先なのでここでは 0.5 のまま
        val d = AvatarDriver(a)
        d.setExpression(0)
        assertEquals(2f, d.gimmicks.param("GestureLeft"))
    }
}

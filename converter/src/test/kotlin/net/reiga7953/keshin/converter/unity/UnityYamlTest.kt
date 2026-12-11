package net.reiga7953.keshin.converter.unity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnityYamlTest {

    @Test
    fun parsesAnimationClipShapes() {
        val text = """
            %YAML 1.1
            %TAG !u! tag:unity3d.com,2011:
            --- !u!74 &7400000
            AnimationClip:
              m_ObjectHideFlags: 0
              m_Name: "笑顔"
              m_RotationCurves: []
              m_EulerCurves:
              - curve:
                  serializedVersion: 2
                  m_Curve:
                  - serializedVersion: 3
                    time: 0
                    value: {x: 0, y: 0, z: 0}
                    inSlope: {x: 0, y: 90, z: 0}
                    outSlope: {x: 0, y: 90, z: 0}
                  - serializedVersion: 3
                    time: 1
                    value: {x: 0, y: 90, z: 0}
                    inSlope: {x: 0, y: 90, z: 0}
                    outSlope: {x: 0, y: 90, z: 0}
                path: Armature/Hat
              m_FloatCurves:
              - curve:
                  serializedVersion: 2
                  m_Curve:
                  - serializedVersion: 3
                    time: 0
                    value: 0
                    inSlope: Infinity
                    outSlope: -Infinity
                attribute: m_IsActive
                path: 'Outfit A'
                classID: 1
                script: {fileID: 0}
              m_PPtrCurves:
              - curve:
                - time: 0
                  value: {fileID: 2100000, guid: 0123456789abcdef0123456789abcdef, type: 2}
                attribute: m_Materials.Array.data[1]
                path: Body
                classID: 137
              m_AnimationClipSettings:
                m_StopTime: 1
                m_LoopTime: 1
            --- !u!1 &100 stripped
            GameObject:
              m_Name: Root
        """.trimIndent()
        val docs = UnityYaml.parse(text)
        assertEquals(2, docs.size)
        val clip = docs[0]
        assertEquals(74, clip.classId)
        assertEquals(7400000L, clip.fileId)
        assertEquals("AnimationClip", clip.type)
        assertEquals("笑顔", clip.body.ystr("m_Name"))
        assertTrue(clip.body.ylist("m_RotationCurves").isEmpty())
        val euler = clip.body.ylist("m_EulerCurves").single()
        assertEquals("Armature/Hat", euler.ystr("path"))
        val keys = euler.ymap("curve").ylist("m_Curve")
        assertEquals(2, keys.size)
        assertEquals(90f, keys[1].ymap("value").yfloat("y"))
        val f = clip.body.ylist("m_FloatCurves").single()
        assertEquals("Outfit A", f.ystr("path"))
        assertEquals(Float.NEGATIVE_INFINITY, f.ymap("curve").ylist("m_Curve")[0].yfloat("outSlope"))
        val pptr = clip.body.ylist("m_PPtrCurves").single()
        assertEquals("0123456789abcdef0123456789abcdef", pptr.ylist("curve")[0].yref("value")?.guid)
        assertEquals("m_Materials.Array.data[1]", pptr.ystr("attribute"))
        assertEquals(1, clip.body.ymap("m_AnimationClipSettings").yint("m_LoopTime"))
        assertTrue(docs[1].stripped)
    }

    @Test
    fun parsesMaterialPropertyLists() {
        val text = """
            %YAML 1.1
            --- !u!21 &2100000
            Material:
              m_Name: Gold
              m_ShaderKeywords: _ALPHATEST_ON
              m_SavedProperties:
                serializedVersion: 3
                m_TexEnvs:
                - _BumpMap:
                    m_Texture: {fileID: 0}
                    m_Scale: {x: 1, y: 1}
                - _MainTex:
                    m_Texture: {fileID: 2800000, guid: aaaabbbbccccddddeeeeffff00001111, type: 3}
                    m_Scale: {x: 1, y: 1}
                    m_Offset: {x: 0, y: 0}
                m_Floats:
                - _Cutoff: 0.3
                m_Colors:
                - _Color: {r: 1, g: 0.8, b: 0.2, a: 1}
        """.trimIndent()
        val mat = UnityYaml.parse(text).single().body
        val texEnvs = mat.ymap("m_SavedProperties").ylist("m_TexEnvs")
        val main = texEnvs.firstNotNullOf { (it as Map<*, *>)["_MainTex"] }
        assertEquals("aaaabbbbccccddddeeeeffff00001111", main.yref("m_Texture")?.guid)
        val color = mat.ymap("m_SavedProperties").ylist("m_Colors").firstNotNullOf { (it as Map<*, *>)["_Color"] }
        assertEquals(0.8f, color.yfloat("g"))
    }

    @Test
    fun parsesMultilineAndQuotedStrings() {
        val text = """
            %YAML 1.1
            --- !u!114 &11400000
            MonoBehaviour:
              m_Name: menu
              controls:
              - name: "帽子を\
                  かぶる"
                type: 102
                parameter:
                  name: Hat
                subParameters: []
              - name: 'It''s a long
                  plain text'
                type: 101
              - name: plain long text that
                  continues here
                type: 103
        """.trimIndent()
        val controls = UnityYaml.parse(text).single().body.ylist("controls")
        assertEquals("帽子をかぶる", controls[0].ystr("name"))
        assertEquals("Hat", controls[0].ymap("parameter").ystr("name"))
        assertEquals("It's a long plain text", controls[1].ystr("name"))
        assertEquals("plain long text that continues here", controls[2].ystr("name"))
        assertEquals(103, controls[2].yint("type"))
    }

    @Test
    fun parsesMetaFiles() {
        val meta = UnityYaml.parsePlain("fileFormatVersion: 2\nguid: 1234\nTextureImporter:\n  mipmaps: 1\n")
        assertEquals("1234", meta.ystr("guid"))
    }
}

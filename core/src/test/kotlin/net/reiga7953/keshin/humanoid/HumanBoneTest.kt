package net.reiga7953.keshin.humanoid

import net.reiga7953.keshin.format.ManifestReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HumanBoneTest {

    @Test
    fun numbersStayWhereTheFileFormatPutsThem() {
        // 番号は .keshin に入るので、C# 側（Keshin.Format の HumanBone）と同じ並びのまま
        assertEquals(55, HumanBone.entries.size)
        assertEquals(21, HumanBone.RIGHT_TOES.ordinal)
        assertEquals(22, HumanBone.LEFT_EYE.ordinal)
        assertEquals(24, HumanBone.JAW.ordinal)
        assertEquals(25, HumanBone.LEFT_THUMB_METACARPAL.ordinal)
        assertEquals(40, HumanBone.RIGHT_THUMB_METACARPAL.ordinal)
        assertEquals(54, HumanBone.RIGHT_LITTLE_DISTAL.ordinal)
    }

    @Test
    fun namesFollowVrm() {
        val names = ManifestReader.BONE_NAMES
        assertEquals(HumanBone.LEFT_THUMB_METACARPAL, names["leftThumbMetacarpal"])
        assertEquals(HumanBone.RIGHT_INDEX_INTERMEDIATE, names["rightIndexIntermediate"])
        assertEquals(HumanBone.JAW, names["jaw"])
        assertEquals(HumanBone.RIGHT_EYE, names["rightEye"])
        assertEquals(HumanBone.entries.size, names.size)
    }

    @Test
    fun parentsComeFirstAndFormTheVrmTree() {
        assertNull(HumanBone.PARENT[HumanBone.HIPS])
        for (bone in HumanBone.entries) {
            val parent = HumanBone.PARENT[bone] ?: continue
            assertTrue(parent.ordinal < bone.ordinal, "$bone の親 $parent が後ろにあります")
        }
        assertEquals(HumanBone.HEAD, HumanBone.PARENT[HumanBone.JAW])
        assertEquals(HumanBone.LEFT_HAND, HumanBone.PARENT[HumanBone.LEFT_THUMB_METACARPAL])
        assertEquals(HumanBone.LEFT_THUMB_METACARPAL, HumanBone.PARENT[HumanBone.LEFT_THUMB_PROXIMAL])
        assertEquals(HumanBone.LEFT_LITTLE_INTERMEDIATE, HumanBone.PARENT[HumanBone.LEFT_LITTLE_DISTAL])
        assertEquals(HumanBone.RIGHT_HAND, HumanBone.PARENT[HumanBone.RIGHT_INDEX_PROXIMAL])
        assertEquals(HumanBone.RIGHT_RING_PROXIMAL, HumanBone.PARENT[HumanBone.RIGHT_RING_INTERMEDIATE])
    }
}

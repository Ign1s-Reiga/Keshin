package net.reiga7953.keshin.humanoid

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HumanoidMapperTest {

    @Test
    fun guessesCommonNamingStyles() {
        val cases = mapOf(
            "Hips" to HumanBone.HIPS,
            "Upper_arm.L" to HumanBone.LEFT_UPPER_ARM,
            "Lower_arm.R" to HumanBone.RIGHT_LOWER_ARM,
            "Upper_leg.L" to HumanBone.LEFT_UPPER_LEG,
            "Lower_leg.R" to HumanBone.RIGHT_LOWER_LEG,
            "Toes.L" to HumanBone.LEFT_TOES,
            "Shoulder.R" to HumanBone.RIGHT_SHOULDER,
            "LeftUpperArm" to HumanBone.LEFT_UPPER_ARM,
            "Left Lower Leg" to HumanBone.LEFT_LOWER_LEG,
            "mixamorig:LeftForeArm" to HumanBone.LEFT_LOWER_ARM,
            "mixamorig:RightUpLeg" to HumanBone.RIGHT_UPPER_LEG,
            "mixamorig:RightLeg" to HumanBone.RIGHT_LOWER_LEG,
            "mixamorig:LeftArm" to HumanBone.LEFT_UPPER_ARM,
            "mixamorig:Spine1" to HumanBone.CHEST,
            "hand_l" to HumanBone.LEFT_HAND,
            "Head" to HumanBone.HEAD,
        )
        for ((name, expected) in cases) assertEquals(expected, HumanoidMapper.guess(name), name)
    }

    @Test
    fun ignoresUnrelatedNames() {
        for (name in listOf("Hair_front", "Skirt.L", "Leg_ribbon", "Breast.L", "lower", "Armature")) {
            assertNull(HumanoidMapper.guess(name), name)
        }
    }

    @Test
    fun mapsSkeletonAndDropsAccessoriesOutsideHips() {
        val names = listOf(
            "Armature", "Hips", "Spine", "Chest", "Neck", "Head",
            "Upper_arm.L", "Lower_arm.L", "Hand.L", "Upper_arm.R", "Lower_arm.R", "Hand.R",
            "Upper_leg.L", "Lower_leg.L", "Foot.L", "Upper_leg.R", "Lower_leg.R", "Foot.R",
            "Hand.L", // Hips の外にある同名ボーン（小物）。浅いが採用しない
        )
        val parents = intArrayOf(-1, 0, 1, 2, 3, 4, 3, 6, 7, 3, 9, 10, 1, 12, 13, 1, 15, 16, 0)
        val r = HumanoidMapper.map(names, parents)
        assertTrue(r.missingRequired.isEmpty(), "missing: ${r.missingRequired}")
        assertEquals(8, r.mapping[HumanBone.LEFT_HAND])
        assertEquals(1, r.mapping[HumanBone.HIPS])
    }

    @Test
    fun overridesWin() {
        val names = listOf("Root", "Pelvis", "Body", "Kubi", "Atama")
        val parents = intArrayOf(-1, 0, 1, 2, 3)
        val r = HumanoidMapper.map(names, parents, mapOf(HumanBone.HEAD to "Atama", HumanBone.SPINE to "Body"))
        assertEquals(4, r.mapping[HumanBone.HEAD])
        assertEquals(2, r.mapping[HumanBone.SPINE])
        assertEquals(1, r.mapping[HumanBone.HIPS])
        assertTrue(HumanBone.LEFT_HAND in r.missingRequired)
    }
}

package net.reiga7953.keshin.humanoid

/**
 * Humanoid の骨（VRM 1.0 と同じ骨と名前）。番号は `.keshin` に保存するので並びを変えず、足すときは後ろに足すこと。
 * 目・顎・指は 2026-12-12 に足した（どれも無くてよい）。
 */
enum class HumanBone(val required: Boolean = false) {
    HIPS(true), SPINE(true), CHEST, UPPER_CHEST, NECK, HEAD(true),
    LEFT_SHOULDER, LEFT_UPPER_ARM(true), LEFT_LOWER_ARM(true), LEFT_HAND(true),
    RIGHT_SHOULDER, RIGHT_UPPER_ARM(true), RIGHT_LOWER_ARM(true), RIGHT_HAND(true),
    LEFT_UPPER_LEG(true), LEFT_LOWER_LEG(true), LEFT_FOOT(true), LEFT_TOES,
    RIGHT_UPPER_LEG(true), RIGHT_LOWER_LEG(true), RIGHT_FOOT(true), RIGHT_TOES,
    LEFT_EYE, RIGHT_EYE, JAW,
    LEFT_THUMB_METACARPAL, LEFT_THUMB_PROXIMAL, LEFT_THUMB_DISTAL,
    LEFT_INDEX_PROXIMAL, LEFT_INDEX_INTERMEDIATE, LEFT_INDEX_DISTAL,
    LEFT_MIDDLE_PROXIMAL, LEFT_MIDDLE_INTERMEDIATE, LEFT_MIDDLE_DISTAL,
    LEFT_RING_PROXIMAL, LEFT_RING_INTERMEDIATE, LEFT_RING_DISTAL,
    LEFT_LITTLE_PROXIMAL, LEFT_LITTLE_INTERMEDIATE, LEFT_LITTLE_DISTAL,
    RIGHT_THUMB_METACARPAL, RIGHT_THUMB_PROXIMAL, RIGHT_THUMB_DISTAL,
    RIGHT_INDEX_PROXIMAL, RIGHT_INDEX_INTERMEDIATE, RIGHT_INDEX_DISTAL,
    RIGHT_MIDDLE_PROXIMAL, RIGHT_MIDDLE_INTERMEDIATE, RIGHT_MIDDLE_DISTAL,
    RIGHT_RING_PROXIMAL, RIGHT_RING_INTERMEDIATE, RIGHT_RING_DISTAL,
    RIGHT_LITTLE_PROXIMAL, RIGHT_LITTLE_INTERMEDIATE, RIGHT_LITTLE_DISTAL,
    ;

    companion object {
        val REQUIRED: List<HumanBone> = entries.filter { it.required }

        /**
         * 決まった親子関係での親（アバターが持っていない骨も含めた関係。VRM 1.0 の骨の木）。根の Hips は null。
         * 並びは親が先なので、前から順に回せば親を先に計算できる。
         */
        val PARENT: Map<HumanBone, HumanBone?> = entries.associateWith { parentOf(it) }

        private fun parentOf(b: HumanBone): HumanBone? = when (b) {
            HIPS -> null
            SPINE -> HIPS
            CHEST -> SPINE
            UPPER_CHEST -> CHEST
            NECK -> UPPER_CHEST
            HEAD -> NECK
            LEFT_EYE, RIGHT_EYE, JAW -> HEAD
            LEFT_SHOULDER, RIGHT_SHOULDER -> UPPER_CHEST
            LEFT_UPPER_ARM -> LEFT_SHOULDER
            LEFT_LOWER_ARM -> LEFT_UPPER_ARM
            LEFT_HAND -> LEFT_LOWER_ARM
            RIGHT_UPPER_ARM -> RIGHT_SHOULDER
            RIGHT_LOWER_ARM -> RIGHT_UPPER_ARM
            RIGHT_HAND -> RIGHT_LOWER_ARM
            LEFT_UPPER_LEG, RIGHT_UPPER_LEG -> HIPS
            LEFT_LOWER_LEG -> LEFT_UPPER_LEG
            LEFT_FOOT -> LEFT_LOWER_LEG
            LEFT_TOES -> LEFT_FOOT
            RIGHT_LOWER_LEG -> RIGHT_UPPER_LEG
            RIGHT_FOOT -> RIGHT_LOWER_LEG
            RIGHT_TOES -> RIGHT_FOOT
            LEFT_THUMB_METACARPAL, LEFT_INDEX_PROXIMAL, LEFT_MIDDLE_PROXIMAL, LEFT_RING_PROXIMAL, LEFT_LITTLE_PROXIMAL -> LEFT_HAND
            RIGHT_THUMB_METACARPAL, RIGHT_INDEX_PROXIMAL, RIGHT_MIDDLE_PROXIMAL, RIGHT_RING_PROXIMAL, RIGHT_LITTLE_PROXIMAL -> RIGHT_HAND
            // 指の 2 つ目・3 つ目は、ひとつ前の骨
            else -> entries[b.ordinal - 1]
        }
    }
}

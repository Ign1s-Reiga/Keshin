package net.reiga7953.keshin.humanoid

/** Unity の Humanoid に合わせた主要ボーン。番号は `.keshin` に保存するので並びを変えないこと。 */
enum class HumanBone(val required: Boolean = false) {
    HIPS(true), SPINE(true), CHEST, UPPER_CHEST, NECK, HEAD(true),
    LEFT_SHOULDER, LEFT_UPPER_ARM(true), LEFT_LOWER_ARM(true), LEFT_HAND(true),
    RIGHT_SHOULDER, RIGHT_UPPER_ARM(true), RIGHT_LOWER_ARM(true), RIGHT_HAND(true),
    LEFT_UPPER_LEG(true), LEFT_LOWER_LEG(true), LEFT_FOOT(true), LEFT_TOES,
    RIGHT_UPPER_LEG(true), RIGHT_LOWER_LEG(true), RIGHT_FOOT(true), RIGHT_TOES,
    ;

    companion object {
        val REQUIRED: List<HumanBone> = entries.filter { it.required }
    }
}

package net.reiga7953.keshin.humanoid

/**
 * ボーン名から Humanoid の対応を推定する。
 *
 * 対応する命名の例:
 * - VRChat 向けアバター（Blender 由来）: `Hips`, `Upper_arm.L`, `Lower_leg.R`, `Toes.L`
 * - Unity 書き出し: `LeftUpperArm`, `Left Lower Leg`
 * - Mixamo: `mixamorig:LeftArm`, `mixamorig:LeftForeArm`, `mixamorig:RightUpLeg`
 *
 * 推定できないボーンは、変換ツールの設定 JSON で上書きする。
 */
object HumanoidMapper {

    data class Result(val mapping: Map<HumanBone, Int>, val missingRequired: List<HumanBone>)

    /**
     * @param names ボーン名（番号順）
     * @param parents 親番号（ルートは -1）。Hips より下にあるかの確認に使う
     * @param overrides 設定ファイルでの指定。名前で上書きする
     */
    fun map(names: List<String>, parents: IntArray, overrides: Map<HumanBone, String> = emptyMap()): Result {
        val result = LinkedHashMap<HumanBone, Int>()
        val used = HashSet<Int>()
        for ((bone, name) in overrides) {
            val idx = names.indexOf(name)
            require(idx >= 0) { "設定で指定したボーン '$name' がありません" }
            result[bone] = idx; used += idx
        }
        // 浅い順に見る。同じ名前規則に複数当たったら親に近い方を採用する。
        val order = names.indices.sortedBy { depth(it, parents) }
        // まず Hips を決め、ほかのボーンは Hips の子孫からだけ選ぶ（服や小物の同名ボーン対策）
        if (HumanBone.HIPS !in result) {
            order.firstOrNull { it !in used && guess(names[it]) == HumanBone.HIPS }?.let { result[HumanBone.HIPS] = it; used += it }
        }
        val hips = result[HumanBone.HIPS]
        for (i in order) {
            if (i in used) continue
            val guess = guess(names[i]) ?: continue
            if (guess in result) continue
            if (hips != null && !isDescendant(i, hips, parents)) continue
            result[guess] = i; used += i
        }
        val missing = HumanBone.REQUIRED.filter { it !in result }
        return Result(result, missing)
    }

    private fun depth(i: Int, parents: IntArray): Int {
        var d = 0; var p = parents[i]
        while (p >= 0 && d < 512) { d++; p = parents[p] }
        return d
    }

    private fun isDescendant(i: Int, ancestor: Int, parents: IntArray): Boolean {
        var p = parents[i]; var guard = 0
        while (p >= 0 && guard++ < 512) {
            if (p == ancestor) return true
            p = parents[p]
        }
        return false
    }

    private enum class Side { LEFT, RIGHT, NONE }

    /** 1 つのボーン名から推定する。テストしやすいよう公開。 */
    fun guess(rawName: String): HumanBone? {
        var name = rawName.substringAfterLast(':').substringAfterLast('|').lowercase()
        var side = Side.NONE
        // 末尾の .l / _l / -l / " l"
        Regex("""^(.*?)[\s._-](l|r|left|right)$""").find(name)?.let {
            side = if (it.groupValues[2].startsWith("l")) Side.LEFT else Side.RIGHT
            name = it.groupValues[1]
        }
        // 先頭の left / right / l_ / r_
        if (side == Side.NONE) {
            Regex("""^(left|right|l|r)[\s._-]?(.+)$""").find(name)?.let {
                val rest = it.groupValues[2]
                // "leg" の l などを誤認しないよう、区切りがあるか left/right で始まる場合だけ
                val token = it.groupValues[1]
                val hasSep = name.length > token.length && name[token.length] in " ._-"
                if (token.length > 1 || hasSep) {
                    side = if (token.startsWith("l")) Side.LEFT else Side.RIGHT
                    name = rest
                }
            }
        }
        val key = name.replace(Regex("[^a-z0-9]"), "")
        val core = when (key) {
            "hips", "hip", "pelvis" -> return HumanBone.HIPS.takeIf { side == Side.NONE }
            // Mixamo は Spine / Spine1 / Spine2 を Spine / Chest / UpperChest に当てる
            "spine", "spine0" -> return HumanBone.SPINE.takeIf { side == Side.NONE }
            "chest", "spine1" -> return HumanBone.CHEST.takeIf { side == Side.NONE }
            "upperchest", "spine2" -> return HumanBone.UPPER_CHEST.takeIf { side == Side.NONE }
            "neck" -> return HumanBone.NECK.takeIf { side == Side.NONE }
            "head" -> return HumanBone.HEAD.takeIf { side == Side.NONE }
            "shoulder", "clavicle" -> Limb.SHOULDER
            "upperarm", "arm" -> Limb.UPPER_ARM
            "lowerarm", "forearm", "elbow" -> Limb.LOWER_ARM
            "hand", "wrist" -> Limb.HAND
            "upperleg", "upleg", "thigh" -> Limb.UPPER_LEG
            "lowerleg", "leg", "knee", "calf", "shin" -> Limb.LOWER_LEG
            "foot", "ankle" -> Limb.FOOT
            "toes", "toe", "toebase" -> Limb.TOES
            else -> return null
        }
        return when (side) {
            Side.LEFT -> core.left
            Side.RIGHT -> core.right
            Side.NONE -> null
        }
    }

    private enum class Limb(val left: HumanBone, val right: HumanBone) {
        SHOULDER(HumanBone.LEFT_SHOULDER, HumanBone.RIGHT_SHOULDER),
        UPPER_ARM(HumanBone.LEFT_UPPER_ARM, HumanBone.RIGHT_UPPER_ARM),
        LOWER_ARM(HumanBone.LEFT_LOWER_ARM, HumanBone.RIGHT_LOWER_ARM),
        HAND(HumanBone.LEFT_HAND, HumanBone.RIGHT_HAND),
        UPPER_LEG(HumanBone.LEFT_UPPER_LEG, HumanBone.RIGHT_UPPER_LEG),
        LOWER_LEG(HumanBone.LEFT_LOWER_LEG, HumanBone.RIGHT_LOWER_LEG),
        FOOT(HumanBone.LEFT_FOOT, HumanBone.RIGHT_FOOT),
        TOES(HumanBone.LEFT_TOES, HumanBone.RIGHT_TOES),
    }
}

package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.scale.HeightScale
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player

/**
 * 寝姿勢（ごろ寝）のとき、視点を寝姿勢の目の高さまで下げる（設計書「ギミックの作り方」）。
 * Camera.alignWithEntity が視点を置くところで、高さにこのずれを足す（Java の CameraMixin から呼ぶ）。
 * 当たり判定と、ブロックを狙う線の始まりは変えない（しゃがみのまま）。視点を置く前に毎フレーム呼ばれるので、寝姿勢の選び直しもここで行う
 * （一人称のときは自分のアバターの姿勢を計算しないため）
 */
object KeshinCamera {
    /** 視点を置くエンティティ [entity] の、目の高さに足すずれ（ブロック） */
    @JvmStatic
    fun eyeOffset(entity: Entity?): Double {
        val player = entity as? Player ?: return 0.0
        val avatar = ClientAvatarManager.loaded[player.uuid] ?: return 0.0
        val poses = avatar.driver.poses
        if (poses.isEmpty) return 0.0
        poses.select(player.isCrouching, avatar.driver.gimmicks.params)
        // 描くときと同じ倍率（AvatarRenderHook.applyModelTransform）で、モデルの m をブロックに直す
        val scale = player.scale * HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        if (!(scale > 0f)) return 0.0
        val vanilla = player.eyeHeight
        val eye = poses.cameraEye(vanilla / scale) * scale
        return (eye - vanilla).toDouble()
    }
}

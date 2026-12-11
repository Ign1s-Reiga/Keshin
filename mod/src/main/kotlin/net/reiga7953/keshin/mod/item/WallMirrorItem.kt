package net.reiga7953.keshin.mod.item

import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Item
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.gameevent.GameEvent
import net.reiga7953.keshin.mod.entity.MirrorSize
import net.reiga7953.keshin.mod.entity.WallMirrorEntity

/** 壁ミラーを置くアイテム。絵画と同じく、ブロックの横の面に使うと掛かる */
class WallMirrorItem(private val size: MirrorSize, properties: Item.Properties) : Item(properties) {

    override fun useOn(context: UseOnContext): InteractionResult {
        val face = context.clickedFace
        if (face.axis.isVertical) return InteractionResult.FAIL
        val pos = context.clickedPos.relative(face)
        val player = context.player
        val stack = context.itemInHand
        if (player != null && !player.mayUseItemAt(pos, face, stack)) return InteractionResult.FAIL
        val level = context.level
        val mirror = WallMirrorEntity(level, pos, face, size)
        if (!mirror.survives()) return InteractionResult.CONSUME
        if (!level.isClientSide) {
            mirror.playPlacementSound()
            level.gameEvent(player, GameEvent.ENTITY_PLACE, mirror.position())
            level.addFreshEntity(mirror)
        }
        stack.shrink(1)
        return InteractionResult.SUCCESS
    }
}

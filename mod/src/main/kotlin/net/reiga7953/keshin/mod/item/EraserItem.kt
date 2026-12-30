package net.reiga7953.keshin.mod.item

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.level.Level
import net.reiga7953.keshin.mod.server.PenService

/**
 * ペンの線を消す消しゴム（設計書「追加アイテムとレシピ」）。使っている間、目の前で触れた線を消す
 * （クライアントが点を送り、サーバーが消す。[net.reiga7953.keshin.mod.client.Pens]）。しゃがんで使うと、自分の線をすべて消す
 */
class EraserItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        if (player.isSecondaryUseActive) {
            if (player is ServerPlayer) PenService.clear(player)
            return InteractionResult.SUCCESS
        }
        player.startUsingItem(hand)
        return InteractionResult.CONSUME
    }

    override fun getUseDuration(itemStack: ItemStack, user: LivingEntity): Int = PenItem.USE_TICKS

    override fun getUseAnimation(itemStack: ItemStack): ItemUseAnimation = ItemUseAnimation.NONE
}

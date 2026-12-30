package net.reiga7953.keshin.mod.item

import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.level.Level

/**
 * 空中に線を描くペン（設計書「追加アイテムとレシピ」）。使っている（右クリックを押している）間、
 * クライアントが目の前に点を打ってサーバーへ送る（[net.reiga7953.keshin.mod.client.Pens]）。線の色はペンを染めた色
 */
class PenItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        player.startUsingItem(hand)
        return InteractionResult.CONSUME
    }

    override fun getUseDuration(itemStack: ItemStack, user: LivingEntity): Int = USE_TICKS

    override fun getUseAnimation(itemStack: ItemStack): ItemUseAnimation = ItemUseAnimation.NONE

    companion object {
        /** 押している間ずっと使い続けられる長さ（1 時間） */
        const val USE_TICKS = 72_000
    }
}

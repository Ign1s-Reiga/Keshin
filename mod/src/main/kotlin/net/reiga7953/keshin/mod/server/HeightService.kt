package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.scale.HeightScale
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import kotlin.math.abs

/**
 * 身長はバニラの `minecraft:scale` 属性で変える。当たり判定・目の高さ・描画の大きさはバニラが合わせ、
 * 属性は全員に同期される。モディファイアは永続なので、ログインし直しても残る。
 */
object HeightService {
    private val MODIFIER_ID = KeshinMod.id("avatar_height")

    fun apply(player: ServerPlayer, meters: Float) {
        val attr = player.getAttribute(Attributes.SCALE) ?: return
        val min = KeshinConfig.MIN_HEIGHT.get().toFloat()
        val max = KeshinConfig.MAX_HEIGHT.get().toFloat()
        val value = HeightScale.modifierValue(meters, min, max)
        if (abs(value) < 1e-4) {
            attr.removeModifier(MODIFIER_ID)
        } else {
            attr.addOrReplacePermanentModifier(AttributeModifier(MODIFIER_ID, value, AttributeModifier.Operation.ADD_MULTIPLIED_BASE))
        }
    }
}

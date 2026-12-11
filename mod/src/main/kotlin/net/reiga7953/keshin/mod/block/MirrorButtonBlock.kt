package net.reiga7953.keshin.mod.block

import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.StringRepresentable
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.phys.BlockHitResult

/** 鏡の画質。ブロックの状態として保存し、上の LED の色で示す。 */
enum class MirrorMode(private val id: String) : StringRepresentable {
    OFF("off"), LQ("lq"), HQ("hq");

    override fun getSerializedName(): String = id
}

/**
 * ミラーボタン。押すたびに オフ → LQ → HQ と切り替える。
 *
 * 隣のガラスを鏡として描く処理はフェーズ 4（設計書「機能別設計」）で、クライアント側の
 * MirrorRenderer がこのブロックの状態を見て行う。ここでは状態の切り替えだけを持つ。
 */
class MirrorButtonBlock(properties: BlockBehaviour.Properties) : Block(properties) {

    init {
        registerDefaultState(stateDefinition.any().setValue(MODE, MirrorMode.OFF))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(MODE)
    }

    override fun useWithoutItem(state: BlockState, level: Level, pos: BlockPos, player: Player, hitResult: BlockHitResult): InteractionResult {
        if (!level.isClientSide) {
            val next = state.cycle(MODE)
            level.setBlock(pos, next, Block.UPDATE_ALL)
            val pitch = if (next.getValue(MODE) == MirrorMode.OFF) 0.5f else 0.7f
            level.playSound(null, pos, SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.4f, pitch)
        }
        return InteractionResult.SUCCESS
    }

    companion object {
        val MODE: EnumProperty<MirrorMode> = EnumProperty.create("mode", MirrorMode::class.java)
    }
}

package net.reiga7953.keshin.mod.entity

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerEntity
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.reiga7953.keshin.mod.registry.ModEntities
import net.reiga7953.keshin.mod.registry.ModItems

/** 壁ミラーの大きさ（ブロック数） */
enum class MirrorSize(val width: Int, val height: Int) {
    SMALL(1, 2),
    LARGE(2, 3),
}

/**
 * 壁に掛ける鏡。絵画（Painting）と同じく、置いた面に掛かり、支えの壁がなくなると落ちる。
 * 鏡に映すのはプレイヤーとアバターだけで、描くのはクライアント（WallMirrors と WallMirrorRenderer）。
 */
class WallMirrorEntity(type: EntityType<out WallMirrorEntity>, level: Level) : HangingEntity(type, level) {

    constructor(level: Level, pos: BlockPos, direction: Direction, size: MirrorSize) : this(ModEntities.WALL_MIRROR.get(), level) {
        this.pos = pos
        setSize(size)
        setDirection(direction)
    }

    val size: MirrorSize get() = MirrorSize.entries.getOrElse(entityData.get(DATA_SIZE)) { MirrorSize.SMALL }

    private fun setSize(size: MirrorSize) {
        entityData.set(DATA_SIZE, size.ordinal)
    }

    override fun defineSynchedData(entityData: SynchedEntityData.Builder) {
        super.defineSynchedData(entityData)
        entityData.define(DATA_SIZE, MirrorSize.SMALL.ordinal)
    }

    override fun onSyncedDataUpdated(accessor: EntityDataAccessor<*>) {
        super.onSyncedDataUpdated(accessor)
        if (accessor == DATA_SIZE) recalculateBoundingBox()
    }

    /** 絵画と同じ置き方。奇数の大きさはブロックの中心、偶数は境目に合わせる */
    override fun calculateBoundingBox(pos: BlockPos, direction: Direction): AABB {
        val s = size
        val attached = Vec3.atCenterOf(pos).relative(direction, -0.46875)
        val left = direction.counterClockWise
        val center = attached.relative(left, offset(s.width)).relative(Direction.UP, offset(s.height))
        val x = if (direction.axis == Direction.Axis.X) DEPTH.toDouble() else s.width.toDouble()
        val z = if (direction.axis == Direction.Axis.Z) DEPTH.toDouble() else s.width.toDouble()
        return AABB.ofSize(center, x, s.height.toDouble(), z)
    }

    private fun offset(size: Int): Double = if (size % 2 == 0) 0.5 else 0.0

    override fun addAdditionalSaveData(output: ValueOutput) {
        output.store("facing", Direction.LEGACY_ID_CODEC_2D, direction)
        output.putInt("size", size.ordinal)
        super.addAdditionalSaveData(output)
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        val facing = input.read("facing", Direction.LEGACY_ID_CODEC_2D).orElse(Direction.SOUTH)
        setSize(MirrorSize.entries.getOrElse(input.getIntOr("size", 0)) { MirrorSize.SMALL })
        super.readAdditionalSaveData(input)
        setDirection(facing)
    }

    override fun dropItem(level: ServerLevel, causedBy: Entity?) {
        if (!level.gameRules.get(GameRules.ENTITY_DROPS)) return
        playSound(SoundEvents.GLASS_BREAK, 1f, 1f)
        if (!(causedBy is Player && causedBy.hasInfiniteMaterials())) spawnAtLocation(level, item())
    }

    override fun playPlacementSound() {
        playSound(SoundEvents.PAINTING_PLACE, 1f, 1f)
    }

    override fun snapTo(x: Double, y: Double, z: Double, yRot: Float, xRot: Float) {
        setPos(x, y, z)
    }

    override fun trackingPosition(): Vec3 = Vec3.atLowerCornerOf(pos)

    override fun getAddEntityPacket(serverEntity: ServerEntity): Packet<ClientGamePacketListener> =
        ClientboundAddEntityPacket(this, direction.get3DDataValue(), getPos())

    override fun recreateFromPacket(packet: ClientboundAddEntityPacket) {
        super.recreateFromPacket(packet)
        setDirection(Direction.from3DDataValue(packet.data))
    }

    override fun getPickResult(): ItemStack = ItemStack(item())

    private fun item(): Item = when (size) {
        MirrorSize.SMALL -> ModItems.WALL_MIRROR_SMALL.get()
        MirrorSize.LARGE -> ModItems.WALL_MIRROR_LARGE.get()
    }

    companion object {
        /** 板の厚さ（絵画と同じ 1/16 ブロック） */
        const val DEPTH = 0.0625f

        private val DATA_SIZE: EntityDataAccessor<Int> = SynchedEntityData.defineId(WallMirrorEntity::class.java, EntityDataSerializers.INT)
    }
}

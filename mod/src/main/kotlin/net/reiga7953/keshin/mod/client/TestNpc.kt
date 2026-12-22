package net.reiga7953.keshin.mod.client

import com.mojang.authlib.GameProfile
import net.reiga7953.keshin.store.LocalAvatarFolder
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.world.entity.Entity
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * ソロで揺れものを掴む・手との当たりを試すための NPC。自分のクライアントだけにいて、サーバーには知らせないので、ほかの人には見えない。
 * ActionMenu の「試し用の NPC」から、avatars フォルダのアバターを着せて自分の 2 ブロック前に、こちらを向けて出す。
 * 中身はバニラのほかのプレイヤーと同じ RemotePlayer なので、アバターの描画・揺れもの・掴む・手との当たりは、ほかの人と同じ道を通る
 * （掴む操作は、持ち主がサーバーにいないので送らない）
 */
object TestNpc {
    /** エンティティの番号。サーバーが付ける番号と重ならないよう負にする */
    private const val ENTITY_ID = -0x4B45534E

    /** 自分の前に出す距離（ブロック） */
    private const val DISTANCE = 2.0

    val id: UUID = UUID.nameUUIDFromBytes("keshin-test-npc".toByteArray())

    private var entity: RemotePlayer? = null

    fun isNpc(player: UUID): Boolean = player == id

    val present: Boolean get() = entity != null

    /** [entry] のアバターを着せて出す。もう出ていれば、着せ替えてこちらの前へ置き直す */
    fun spawn(entry: LocalAvatarFolder.Entry) {
        ClientAvatarManager.loadForNpc(id, entry) {
            val mc = Minecraft.getInstance()
            val level = mc.level ?: return@loadForNpc
            val player = mc.player ?: return@loadForNpc
            val npc = entity?.takeIf { !it.isRemoved && it.level() === level } ?: RemotePlayer(level, GameProfile(id, "KeshinNPC")).also {
                it.setId(ENTITY_ID)
                level.addEntity(it)
                entity = it
            }
            val yaw = Math.toRadians(player.yRot.toDouble())
            val x = player.x - sin(yaw) * DISTANCE
            val z = player.z + cos(yaw) * DISTANCE
            val facing = player.yRot + 180f
            npc.snapTo(x, player.y, z, facing, 0f)
            npc.yBodyRot = facing
            npc.yBodyRotO = facing
            npc.yHeadRot = facing
            npc.yHeadRotO = facing
            npc.setOnGround(true)
            ClientAvatarManager.toast("message.keshin.npc_spawned", entry.displayName)
        }
    }

    fun remove() {
        val npc = entity ?: return
        entity = null
        if (!npc.isRemoved) (npc.level() as? ClientLevel)?.removeEntity(ENTITY_ID, Entity.RemovalReason.DISCARDED)
        ClientAvatarManager.forgetNpc(id)
        ClientAvatarManager.toast("message.keshin.npc_removed")
    }

    /** 毎 tick。ワールドを移ったなどで NPC が消えていたら、着せていたアバターも外す */
    fun tick() {
        val npc = entity ?: return
        if (!npc.isRemoved && npc.level() === Minecraft.getInstance().level) return
        entity = null
        ClientAvatarManager.forgetNpc(id)
    }

    /** ワールドを出た（アバターは ClientAvatarManager が外す） */
    fun clear() {
        entity = null
    }
}

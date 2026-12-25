package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.spring.Placement
import net.reiga7953.keshin.spring.SpringCapsule
import net.minecraft.client.Minecraft
import java.util.UUID
import net.minecraft.world.phys.Vec3 as WorldVec3

/**
 * ほかのプレイヤーの手と指・global のコライダーを、揺れものに当てる（設計書「揺れものの掴む・伸び縮み・ポーズ」）。
 * アバターを動かしたあとに、そのアバターの手などの形を世界の座標で覚え（[afterUpdate]）、
 * 別のアバターを動かす前に、近くにいる人の形をそのアバターのモデル空間へ移して渡す（[beforeUpdate]）。1 フレーム前の形を使う。
 * 自分のアバターの手などは、揺れものの計算の中で当てる。
 * 一人称では自分のアバターを描かないので、近くに揺れものを持つ人がいるときだけ、手の形のために姿勢を計算する（[poseSelf]）
 */
object HandContacts {
    /** この距離（m）より離れた人の手は見ない */
    private const val RANGE = 8.0

    /** この数より前のフレームから動かしていない（描いていない）人の手は見ない */
    private const val STALE_FRAMES = 2

    /** 世界の座標のカプセル */
    class WorldCapsule(val a: WorldVec3, val b: WorldVec3, val radius: Double)

    fun beforeUpdate(owner: UUID, la: LoadedAvatar, where: Placement) {
        val sim = la.driver.springs
        if (sim.isEmpty) return
        val out = ArrayList<SpringCapsule>()
        val frame = AvatarRenderHook.frame
        for ((id, other) in ClientAvatarManager.loaded) {
            if (id == owner || other === la) continue
            val caps = other.handCapsules
            if (caps.isEmpty() || frame - other.posedFrame > STALE_FRAMES) continue
            val p = other.placement ?: continue
            val dx = p.x - where.x
            val dy = p.y - where.y
            val dz = p.z - where.z
            if (dx * dx + dy * dy + dz * dz > RANGE * RANGE) continue
            for (c in caps) out += SpringCapsule(SpringGrabs.toModel(where, c.a), SpringGrabs.toModel(where, c.b), (c.radius / where.scale).toFloat())
        }
        sim.others = out
    }

    fun afterUpdate(la: LoadedAvatar, where: Placement) {
        val caps = la.driver.springs.globalCapsules()
        la.handCapsules = if (caps.isEmpty()) emptyList() else caps.map { WorldCapsule(SpringGrabs.toWorld(where, it.a), SpringGrabs.toWorld(where, it.b), it.radius.toDouble() * where.scale) }
    }

    /** フレームの初めに呼ぶ（RenderFrameEvent.Pre） */
    fun poseSelf(partialTick: Float) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        // VRChat 風カメラを開いている間は、一人称でも自分のアバターを描く
        if (!mc.options.cameraType.isFirstPerson || PhotoCamera.active) return
        val me = ClientAvatarManager.loaded[player.uuid] ?: return
        val springs = me.avatar.springs
        if (springs.hands.isEmpty() && springs.colliders.none { it.global }) return
        val near = ClientAvatarManager.loaded.any { (id, la) ->
            if (id == player.uuid || la.driver.springs.isEmpty) return@any false
            val p = la.placement ?: return@any false
            val dx = p.x - player.x
            val dy = p.y - player.y
            val dz = p.z - player.z
            dx * dx + dy * dy + dz * dz <= RANGE * RANGE
        }
        if (near) AvatarRenderHook.pose(me, player, partialTick)
    }
}

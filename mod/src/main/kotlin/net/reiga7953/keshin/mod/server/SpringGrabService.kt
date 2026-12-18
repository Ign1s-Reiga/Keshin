package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.mod.network.GrabAction
import net.reiga7953.keshin.mod.network.SpringGrabC2S
import net.reiga7953.keshin.mod.network.SpringGrabS2C
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.PacketDistributor
import java.util.UUID

/**
 * 揺れものを掴む操作の仲介（設計書「揺れものの掴む・伸び縮み・ポーズ」）。
 *
 * - サーバーはアバターの中身を見ないので、掴めるか・ポーズできるかの許可は受け取ったクライアントが確かめる。ここで確かめるのは、
 *   持ち主が今そのアバターを着ていること、近くにいること、値が壊れていないこと、1 つの鎖を掴めるのは 1 人だけであること
 * - 掴む・動かす・離すは、持ち主を見ている人と持ち主へ配る（掴んだ人にも届くが、掴んだ人のクライアントは自分の操作を読み飛ばす）
 * - ポーズは持ち主とアバターごとに覚えておき、あとから見えるようになった人にも送る。持ち主がアバターを変えるか、ポーズせずに離すと消す
 */
object SpringGrabService {
    /** 掴む人と持ち主の距離の上限（m）。掴む距離は 10 m で、アバターの大きさの分を足す */
    private const val MAX_DISTANCE = 32.0

    /** 目標の座標（持ち主のモデル空間）の大きさの上限 */
    private const val MAX_COORD = 1000f

    private class Pose(val poser: UUID, val pose: FloatArray)

    /** (持ち主, 揺れもの) → 掴んでいる人 */
    private val grabs = HashMap<Pair<UUID, Int>, UUID>()

    /** 持ち主 → 揺れもの → ポーズ（持ち主が今着ているアバターのもの） */
    private val poses = HashMap<UUID, HashMap<Int, Pose>>()

    fun onGrab(player: ServerPlayer, p: SpringGrabC2S) {
        val server = AvatarServerService.server ?: return
        if (p.action !in GrabAction.GRAB..GrabAction.POSE || p.spring !in 0 until 1024 || p.point !in 0 until 256) return
        if (!p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite() || maxOf(Math.abs(p.x), Math.abs(p.y), Math.abs(p.z)) > MAX_COORD) return
        if (p.pose.any { !it.isFinite() }) return
        val owner = server.playerList.getPlayer(p.owner) ?: return
        if (AvatarServerService.avatarOf(p.owner) != p.hash) return
        if (owner.level() !== player.level() || owner.distanceTo(player) > MAX_DISTANCE) return
        val key = p.owner to p.spring
        val holder = grabs[key]
        when (p.action) {
            GrabAction.GRAB -> {
                if (holder != null && holder != player.uuid) {
                    AvatarServerService.send(player, SpringGrabS2C(p.owner, holder, p.hash, p.spring, GrabAction.DENY, p.point, p.x, p.y, p.z, FloatArray(0)))
                    return
                }
                grabs[key] = player.uuid
            }
            GrabAction.MOVE -> if (holder != player.uuid) return
            GrabAction.RELEASE -> {
                if (holder != player.uuid) return
                grabs.remove(key)
                poses[p.owner]?.remove(p.spring)
            }
            GrabAction.POSE -> {
                if (holder != player.uuid || p.pose.isEmpty()) return
                grabs.remove(key)
                poses.getOrPut(p.owner) { HashMap() }[p.spring] = Pose(player.uuid, p.pose)
            }
        }
        val pose = if (p.action == GrabAction.POSE) p.pose else FloatArray(0)
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(owner, SpringGrabS2C(p.owner, player.uuid, p.hash, p.spring, p.action, p.point, p.x, p.y, p.z, pose))
    }

    /** [viewer] に [owner] が見えるようになった。覚えているポーズを送る */
    fun sendPoses(viewer: ServerPlayer, owner: UUID, hash: String) {
        val m = poses[owner] ?: return
        for ((spring, pose) in m) AvatarServerService.send(viewer, SpringGrabS2C(owner, pose.poser, hash, spring, GrabAction.POSE, 0, 0f, 0f, 0f, pose.pose))
    }

    /** 持ち主がアバターを変えたか外した、またはいなくなった。その人の揺れものの掴みとポーズを忘れる（クライアントは新しいアバターを読み直すので知らせない） */
    fun forgetOwner(owner: UUID) {
        poses.remove(owner)
        grabs.keys.removeIf { it.first == owner }
    }

    /** 掴んでいた人がいなくなった。その人が掴んでいた鎖を離したことにして知らせる */
    fun forgetGrabber(grabber: UUID) {
        val server = AvatarServerService.server
        val it = grabs.entries.iterator()
        while (it.hasNext()) {
            val (key, holder) = it.next()
            if (holder != grabber) continue
            it.remove()
            val (owner, spring) = key
            val hash = AvatarServerService.avatarOf(owner) ?: continue
            val ownerPlayer = server?.playerList?.getPlayer(owner) ?: continue
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(ownerPlayer, SpringGrabS2C(owner, grabber, hash, spring, GrabAction.RELEASE, 0, 0f, 0f, 0f, FloatArray(0)))
        }
    }

    fun clear() {
        grabs.clear()
        poses.clear()
    }
}

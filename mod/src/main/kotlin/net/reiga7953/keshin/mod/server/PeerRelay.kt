package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.mod.network.P2pStateC2S
import net.reiga7953.keshin.mod.network.PeerAnswerC2S
import net.reiga7953.keshin.mod.network.PeerAnswerS2C
import net.reiga7953.keshin.mod.network.PeerOfferC2S
import net.reiga7953.keshin.mod.network.PeerOfferS2C
import net.minecraft.server.level.ServerPlayer
import java.util.UUID

/**
 * P2P の申し込みと返事の中継。サーバーは中身（候補と公開鍵）を見ずに渡すだけ。
 *
 * 中継するのは、次をすべて満たすときだけ:
 * - 両方が P2P を有効にしている（[P2pStateC2S]）
 * - 同じワールドにいて、描画距離の範囲内にいる
 * - 申し込みが多すぎない（1 人 10 秒に 20 回まで）
 *
 * ホワイトリストは各クライアントが自分で判断する（サーバーに一覧を渡さない）。
 * 受ける側は、許可しない相手には自分の候補を返さない。
 */
object PeerRelay {
    private const val WINDOW_MS = 10_000L
    private const val MAX_PER_WINDOW = 20

    private val enabled = HashSet<UUID>()
    private val recent = HashMap<UUID, ArrayDeque<Long>>()

    fun onState(player: ServerPlayer, p: P2pStateC2S) {
        if (p.enabled) enabled += player.uuid else enabled -= player.uuid
    }

    fun onOffer(player: ServerPlayer, p: PeerOfferC2S) {
        val target = target(player, p.target) ?: return
        if (!withinRate(player.uuid)) return
        AvatarServerService.send(target, PeerOfferS2C(player.uuid, p.offer))
    }

    fun onAnswer(player: ServerPlayer, p: PeerAnswerC2S) {
        val target = target(player, p.target) ?: return
        if (!withinRate(player.uuid)) return
        // 断るときは中身を渡さない（自分の IP アドレスを相手に知らせない）
        AvatarServerService.send(target, PeerAnswerS2C(player.uuid, p.accept, if (p.accept) p.offer else ByteArray(0)))
    }

    private fun target(from: ServerPlayer, id: UUID): ServerPlayer? {
        if (id == from.uuid || from.uuid !in enabled || id !in enabled) return null
        val server = AvatarServerService.server ?: return null
        val t = server.playerList.getPlayer(id) ?: return null
        if (t.level() !== from.level()) return null
        val range = (server.playerList.viewDistance + 1) * 16.0
        if (t.distanceToSqr(from) > range * range) return null
        return t
    }

    private fun withinRate(id: UUID): Boolean {
        val now = System.currentTimeMillis()
        val q = recent.getOrPut(id) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > WINDOW_MS) q.removeFirst()
        if (q.size >= MAX_PER_WINDOW) return false
        q.addLast(now)
        return true
    }

    fun forget(id: UUID) {
        enabled -= id; recent -= id
    }

    fun clear() {
        enabled.clear(); recent.clear()
    }
}

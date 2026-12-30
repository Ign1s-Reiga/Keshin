package net.reiga7953.keshin.mod.client.sound

import net.minecraft.client.Minecraft
import net.minecraft.client.sounds.SoundEngine
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.KeshinClientConfig
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.mod.client.SpringGrabs
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import java.util.UUID

/**
 * アバターの音（sounds.json）を鳴らす。1 tick ごとに、読み込んだアバターの音を鳴らすか（[net.reiga7953.keshin.avatar.SoundPlayback]）を見て、
 * 鳴らし始め・止め・大きさと場所を決める。
 *
 * - 鳴らし始めた回数が増えたら始めから鳴らし直し、鳴らさなくなったら止める
 * - 大きさは Unity と同じく、聞く人（カメラ）までの距離で決める（[net.reiga7953.keshin.model.SoundSource.gain]）
 * - 場所から聞こえる音（spatialBlend が 0 より大きい）は鳴らすノードの場所から、そうでない音は聞く人の場所から鳴らす
 * - 同時に鳴らす数はクライアント設定の上限まで（Minecraft が流しながら鳴らせる数は 8 つまでで、音楽も使う）。上限を超えるときは大きく聞こえるものを選び、
 *   選ばれなかったループする音はあとで選ばれたら鳴らし、ループしない音は鳴らさない
 * - 描かれていない（画面の外にいる）アバターは、姿勢を作らずにギミックと音だけを進め、音はプレイヤーの目の高さから鳴らす
 */
object AvatarSounds {
    private data class Key(val owner: UUID, val avatar: LoadedAvatar, val sound: Int)

    private class Playing(val instance: AvatarSoundInstance)

    private val playing = HashMap<Key, Playing>()

    /** 音ごとに、最後に見た鳴らし始めた回数 */
    private val seen = HashMap<Key, Int>()

    /** この数のフレームより長く描かれていなければ、描かれていないとみなす */
    private const val STALE_FRAMES = 3

    private const val TICK_SECONDS = 0.05f

    fun tick() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        val volume = KeshinClientConfig.avatarSoundVolume()
        val max = KeshinClientConfig.maxAvatarSounds()
        if (level == null || volume <= 0f || max <= 0) {
            clear()
            return
        }
        val listener = mc.gameRenderer.mainCamera().position()
        class Want(val key: Key, val gain: Float, val x: Double, val y: Double, val z: Double, val relative: Boolean, val fresh: Boolean, val loop: Boolean)
        val wants = ArrayList<Want>()
        val visited = HashSet<Key>()
        for ((id, la) in ClientAvatarManager.loaded) {
            val sounds = la.avatar.sounds
            if (sounds.isEmpty) continue
            val player = level.getPlayerByUUID(id) ?: continue
            val driver = la.driver
            val posed = AvatarRenderHook.frame - la.posedFrame <= STALE_FRAMES
            if (!posed) {
                driver.updateGimmicks(AvatarRenderHook.builtins(player), TICK_SECONDS)
                // 描き始めたときに、描かなかったあいだの時間でもう一度ギミックを進めない
                la.lastFrameNanos = System.nanoTime()
            }
            val where = la.placement.takeIf { posed }
            val eye = player.getEyePosition(1f)
            for (i in sounds.sources.indices) {
                val key = Key(id, la, i)
                visited += key
                val s = sounds.sources[i]
                val started = driver.sounds.starts(i)
                val fresh = seen.put(key, started) != started
                if (!driver.sounds.playing(i)) continue
                val world = if (where != null) SpringGrabs.toWorld(where, driver.skinned.skinner.globals[s.node].translation()) else eye
                val distance = world.distanceTo(listener).toFloat()
                val gain = (s.volume * s.gain(distance) * volume).coerceIn(0f, 1f)
                val relative = s.spatialBlend <= 0f
                wants += if (relative) Want(key, gain, 0.0, 0.0, 0.0, true, fresh, s.loop) else Want(key, gain, world.x, world.y, world.z, false, fresh, s.loop)
            }
        }
        val manager = mc.soundManager
        // もう鳴らさないもの・鳴らし直すもの・鳴り終わったもの・ほかのアバターに替わったものを止める
        val wanted = wants.associateBy { it.key }
        playing.entries.removeIf { (key, p) ->
            val w = wanted[key]
            val done = w == null || w.fresh || !manager.isActive(p.instance)
            if (done) manager.stop(p.instance)
            done
        }
        seen.keys.retainAll(visited)
        // 大きく聞こえるものから上限まで選ぶ。鳴らしているループする音で選ばれなかったものは止める（ループしない音は鳴り終わるまで鳴らす）
        val chosen = wants.sortedByDescending { it.gain }.take(max).mapTo(HashSet()) { it.key }
        playing.entries.removeIf { (key, p) ->
            val w = wanted.getValue(key)
            val drop = w.loop && key !in chosen
            if (drop) manager.stop(p.instance)
            drop
        }
        for (w in wants) {
            val p = playing[w.key]
            if (p != null) {
                p.instance.set(w.x, w.y, w.z, w.gain)
                continue
            }
            // 鳴らし始めるのは、選ばれていて、鳴らし始めたばかりか、ループする音のとき
            if (w.key !in chosen || !(w.fresh || w.loop) || playing.size >= max) continue
            val s = w.key.avatar.avatar.sounds.sources[w.key.sound]
            val clip = w.key.avatar.avatar.sounds.clips[s.clip]
            val instance = AvatarSoundInstance(clip, s.loop, s.pitch, w.relative)
            instance.set(w.x, w.y, w.z, w.gain)
            if (manager.play(instance) != SoundEngine.PlayResult.NOT_STARTED) playing[w.key] = Playing(instance)
        }
    }

    /** すべての音を止める（ワールドを出るときと、設定で音を切ったとき） */
    fun clear() {
        val manager = Minecraft.getInstance().soundManager
        for (p in playing.values) manager.stop(p.instance)
        playing.clear()
        seen.clear()
    }
}

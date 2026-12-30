package net.reiga7953.keshin.avatar

import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.model.Avatar

/**
 * 音（sounds.json）を鳴らすか。Unity の AudioSource の Play On Awake と同じく、鳴らすノードとその祖先が表示中で部品が有効（[GimmickRuntime.soundEnabled]）に
 * なったときに始めから鳴らし、隠れるか無効になると止める。ループしない音が鳴り終わっても、次に隠れて出るまでは鳴らし直さない（鳴り終わりは鳴らす側が知る）。
 * Play On Awake の切れた音は鳴らさない。
 *
 * 鳴らす側（Mod）は [starts] が増えたら始めから鳴らし直し、[playing] が偽になったら止める。
 * 回数で知らせるので、鳴らす側が見ないうちに隠れて出ても、鳴らし直すことが分かる
 */
class SoundPlayback(avatar: Avatar) {
    private val sources = avatar.sounds.sources
    private val on = BooleanArray(sources.size)
    private val starts = IntArray(sources.size)

    val size: Int get() = sources.size

    /** ギミックを進めたあとに呼ぶ */
    fun update(gimmicks: GimmickRuntime) {
        for (i in sources.indices) {
            val s = sources[i]
            val now = s.playOnAwake && gimmicks.soundEnabled(i) && gimmicks.nodeShown(s.node)
            if (now && !on[i]) starts[i]++
            on[i] = now
        }
    }

    /** 鳴らしていてよいか（ループしない音は、鳴り終わっていても真のまま） */
    fun playing(sound: Int): Boolean = on[sound]

    /** 鳴らし始めた回数 */
    fun starts(sound: Int): Int = starts[sound]
}

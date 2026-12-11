package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import kotlin.math.PI

/**
 * 体のエモート（手を振る・拍手など）。どのアバターでも動くよう、Humanoid ボーンに対して書いてある。
 *
 * 腕は「向き」で指定する（アバターごとに T ポーズ・A ポーズが違っても同じ形になる）。
 * 体幹と頭は、モデル空間の回転（度、X: 前に倒す、Y: 左を向く、Z: 左に傾ける）で指定する。
 * 座標は X: アバターの左、Y: 上、Z: 前。
 */
enum class BodyEmote(val id: Int, val labelKey: String, val icon: String, val duration: Float) {
    WAVE(1, "emote.keshin.wave", "emote_wave", 2.6f),
    CLAP(2, "emote.keshin.clap", "emote_clap", 2.2f),
    BOW(3, "emote.keshin.bow", "emote_bow", 2.2f),
    POINT(4, "emote.keshin.point", "emote_point", 2.0f),
    CHEER(5, "emote.keshin.cheer", "emote_cheer", 2.0f),
    THINK(6, "emote.keshin.think", "emote_think", 3.0f),
    ;

    companion object {
        fun byId(id: Int): BodyEmote? = entries.firstOrNull { it.id == id }
    }
}

/** キー 1 つ。腕は向き（x, y, z）、体幹と頭は回転（度）。 */
private class Key(val time: Float, val x: Float, val y: Float, val z: Float)

private class Channel(val bone: HumanBone, val direction: Boolean, val keys: List<Key>) {
    fun sample(t: Float): Vec3 {
        if (t <= keys.first().time) return keys.first().let { Vec3(it.x, it.y, it.z) }
        if (t >= keys.last().time) return keys.last().let { Vec3(it.x, it.y, it.z) }
        val i = keys.indexOfLast { it.time <= t }
        val a = keys[i]; val b = keys[i + 1]
        val s0 = ((t - a.time) / (b.time - a.time)).coerceIn(0f, 1f)
        val s = s0 * s0 * (3 - 2 * s0) // なめらかに
        return Vec3(a.x + (b.x - a.x) * s, a.y + (b.y - a.y) * s, a.z + (b.z - a.z) * s)
    }
}

private fun dir(bone: HumanBone, vararg keys: Key) = Channel(bone, true, keys.toList())
private fun rot(bone: HumanBone, vararg keys: Key) = Channel(bone, false, keys.toList())
private fun k(t: Float, x: Float, y: Float, z: Float) = Key(t, x, y, z)

/** 左右反転（アバターの左右を入れ替える） */
private fun mirror(c: Channel): Channel {
    val other = when (c.bone) {
        HumanBone.RIGHT_UPPER_ARM -> HumanBone.LEFT_UPPER_ARM
        HumanBone.RIGHT_LOWER_ARM -> HumanBone.LEFT_LOWER_ARM
        else -> c.bone
    }
    return Channel(other, c.direction, c.keys.map { Key(it.time, -it.x, it.y, it.z) })
}

private val CLIPS: Map<BodyEmote, List<Channel>> = run {
    val wave = buildList {
        add(dir(HumanBone.RIGHT_UPPER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.35f, -0.75f, 0.45f, 0.25f), k(2.2f, -0.75f, 0.45f, 0.25f), k(2.6f, -0.2f, -1f, 0.1f)))
        val lower = mutableListOf(k(0f, -0.2f, -1f, 0.1f), k(0.35f, -0.3f, 1f, 0.15f))
        var t = 0.55f
        var right = true
        while (t < 2.1f) {
            lower += k(t, if (right) -0.55f else 0.15f, 1f, 0.15f)
            right = !right; t += 0.28f
        }
        lower += k(2.2f, -0.3f, 1f, 0.15f); lower += k(2.6f, -0.2f, -1f, 0.1f)
        add(dir(HumanBone.RIGHT_LOWER_ARM, *lower.toTypedArray()))
        add(rot(HumanBone.HEAD, k(0f, 0f, 0f, 0f), k(0.4f, 0f, -8f, -6f), k(2.2f, 0f, -8f, -6f), k(2.6f, 0f, 0f, 0f)))
    }
    val clap = run {
        val upper = dir(HumanBone.RIGHT_UPPER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.3f, -0.15f, -0.55f, 1f), k(1.9f, -0.15f, -0.55f, 1f), k(2.2f, -0.2f, -1f, 0.1f))
        val lowerKeys = mutableListOf(k(0f, -0.2f, -1f, 0.1f), k(0.3f, 0.2f, 0.15f, 1f))
        var t = 0.45f
        var closed = true
        while (t < 1.8f) {
            lowerKeys += k(t, if (closed) 0.75f else 0.15f, 0.2f, 1f)
            closed = !closed; t += 0.14f
        }
        lowerKeys += k(1.9f, 0.2f, 0.15f, 1f); lowerKeys += k(2.2f, -0.2f, -1f, 0.1f)
        val lower = dir(HumanBone.RIGHT_LOWER_ARM, *lowerKeys.toTypedArray())
        listOf(upper, lower, mirror(upper), mirror(lower))
    }
    val bow = listOf(
        rot(HumanBone.SPINE, k(0f, 0f, 0f, 0f), k(0.6f, 30f, 0f, 0f), k(1.5f, 30f, 0f, 0f), k(2.2f, 0f, 0f, 0f)),
        rot(HumanBone.CHEST, k(0f, 0f, 0f, 0f), k(0.6f, 12f, 0f, 0f), k(1.5f, 12f, 0f, 0f), k(2.2f, 0f, 0f, 0f)),
        rot(HumanBone.HEAD, k(0f, 0f, 0f, 0f), k(0.6f, 15f, 0f, 0f), k(1.5f, 15f, 0f, 0f), k(2.2f, 0f, 0f, 0f)),
    )
    val point = run {
        val d = k(0f, -0.12f, 0.15f, 1f)
        listOf(
            dir(HumanBone.RIGHT_UPPER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.3f, d.x, d.y, d.z), k(1.7f, d.x, d.y, d.z), k(2f, -0.2f, -1f, 0.1f)),
            dir(HumanBone.RIGHT_LOWER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.3f, d.x, d.y, d.z), k(1.7f, d.x, d.y, d.z), k(2f, -0.2f, -1f, 0.1f)),
        )
    }
    val cheer = run {
        val upper = dir(HumanBone.RIGHT_UPPER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.25f, -0.4f, 1f, 0.05f), k(0.55f, -0.5f, 0.75f, 0.05f), k(0.85f, -0.4f, 1f, 0.05f), k(1.15f, -0.5f, 0.75f, 0.05f), k(1.5f, -0.4f, 1f, 0.05f), k(2f, -0.2f, -1f, 0.1f))
        val lower = dir(HumanBone.RIGHT_LOWER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.25f, -0.3f, 1f, 0f), k(1.5f, -0.3f, 1f, 0f), k(2f, -0.2f, -1f, 0.1f))
        listOf(upper, lower, mirror(upper), mirror(lower), rot(HumanBone.HEAD, k(0f, 0f, 0f, 0f), k(0.3f, -12f, 0f, 0f), k(1.5f, -12f, 0f, 0f), k(2f, 0f, 0f, 0f)))
    }
    val think = listOf(
        dir(HumanBone.RIGHT_UPPER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.4f, -0.25f, -0.7f, 0.6f), k(2.6f, -0.25f, -0.7f, 0.6f), k(3f, -0.2f, -1f, 0.1f)),
        dir(HumanBone.RIGHT_LOWER_ARM, k(0f, -0.2f, -1f, 0.1f), k(0.4f, 0.35f, 1f, 0.35f), k(2.6f, 0.35f, 1f, 0.35f), k(3f, -0.2f, -1f, 0.1f)),
        dir(HumanBone.LEFT_UPPER_ARM, k(0f, 0.2f, -1f, 0.1f), k(0.4f, 0.1f, -0.8f, 0.6f), k(2.6f, 0.1f, -0.8f, 0.6f), k(3f, 0.2f, -1f, 0.1f)),
        dir(HumanBone.LEFT_LOWER_ARM, k(0f, 0.2f, -1f, 0.1f), k(0.4f, -0.9f, 0.1f, 0.4f), k(2.6f, -0.9f, 0.1f, 0.4f), k(3f, 0.2f, -1f, 0.1f)),
        rot(HumanBone.HEAD, k(0f, 0f, 0f, 0f), k(0.5f, -10f, 0f, 10f), k(2.6f, -10f, 0f, 10f), k(3f, 0f, 0f, 0f)),
    )
    mapOf(BodyEmote.WAVE to wave, BodyEmote.CLAP to clap, BodyEmote.BOW to bow, BodyEmote.POINT to point, BodyEmote.CHEER to cheer, BodyEmote.THINK to think)
}

/**
 * エモートを 1 回再生する。手続きアニメーション（歩きなど）の後に呼び、決めたボーンだけ上書きする。
 * 始めと終わりの 0.2 秒は、今の姿勢から滑らかに出入りする。
 */
class EmotePlayer(private val rig: HumanoidRig) {
    private var current: BodyEmote? = null
    private var elapsed = 0f

    val playing: BodyEmote? get() = current

    fun play(emote: BodyEmote) {
        current = emote; elapsed = 0f
    }

    fun stop() {
        current = null
    }

    fun update(dt: Float) {
        val e = current ?: return
        elapsed += dt
        if (elapsed >= e.duration) current = null
    }

    fun apply() {
        val e = current ?: return
        val fade = 0.2f
        val weight = minOf(1f, elapsed / fade, (e.duration - elapsed) / fade).coerceIn(0f, 1f)
        val applied = HashMap<HumanBone, Quat>()
        for (ch in CLIPS.getValue(e)) {
            val v = ch.sample(elapsed)
            val r = if (ch.direction) {
                val child = when (ch.bone) {
                    HumanBone.LEFT_UPPER_ARM -> HumanBone.LEFT_LOWER_ARM
                    HumanBone.RIGHT_UPPER_ARM -> HumanBone.RIGHT_LOWER_ARM
                    HumanBone.LEFT_LOWER_ARM -> HumanBone.LEFT_HAND
                    else -> HumanBone.RIGHT_HAND
                }
                val restDir = rig.restDirection(ch.bone, child) ?: continue
                // 子の回転は親の回転の後に掛かるので、親で回した分を戻してから向きを合わせる
                val parentRot = when (ch.bone) {
                    HumanBone.LEFT_LOWER_ARM -> applied[HumanBone.LEFT_UPPER_ARM]
                    HumanBone.RIGHT_LOWER_ARM -> applied[HumanBone.RIGHT_UPPER_ARM]
                    else -> null
                } ?: Quat.IDENTITY
                val target = parentRot.conjugate().rotate(v.normalized())
                Quat.fromTo(restDir, target)
            } else {
                val d = (PI / 180).toFloat()
                Quat.axisAngle(Vec3(0f, 1f, 0f), v.y * d) * Quat.axisAngle(Vec3(1f, 0f, 0f), v.x * d) * Quat.axisAngle(Vec3(0f, 0f, 1f), v.z * d)
            }
            applied[ch.bone] = r
            rig.rotateBlend(ch.bone, r, weight)
        }
    }
}

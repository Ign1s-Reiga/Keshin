package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.AvatarMotion
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.Humanoid

/**
 * `motions.json` を読む（設計書「motions.json」）。書けるのは manifest.json の humanoid にある骨だけ。
 * 知らない欄・知らない状態の名前・重なった名前・数の合わない配列を拒む。手の形（`hand.*`）はその手の指の骨だけで、hips は書けない。
 */
internal object MotionsReader {
    const val SOURCE = "motions.json"

    private val FIELDS = setOf("fps", "motions")
    private val MOTION_FIELDS = setOf("name", "frames", "loop", "bones", "hips")

    fun read(bytes: ByteArray, humanoid: Humanoid, limits: KeshinLimits): AvatarMotions {
        val o = StrictJson.parse(bytes, SOURCE)
        o.onlyKnown(FIELDS)
        val fps = o.int("fps", AvatarMotions.MIN_FPS..AvatarMotions.MAX_FPS)
        val list = o.array("motions")
        if (list.size == 0) reject("${list.path} が空です")
        val seen = HashSet<String>()
        val motions = list.limit(limits.maxMotions, "モーション").objects().map { m ->
            m.onlyKnown(MOTION_FIELDS)
            val name = m.string("name")
            if (!AvatarMotions.isName(name)) reject("${m.at("name")} の \"$name\" は状態の名前ではありません")
            if (!seen.add(name)) reject("${m.at("name")} の \"$name\" がほかのモーションと重なっています")
            val hand = AvatarMotions.handOf(name)
            val frames = m.intOrNull("frames", 1..Int.MAX_VALUE) ?: reject("${m.at("frames")} がありません")
            if (frames > limits.maxMotionFrames) reject("${m.at("frames")} のフレームが多すぎます（$frames 個。${limits.maxMotionFrames} 個まで）")
            if (name in AvatarMotions.CYCLES) m.forbid(listOf("loop"), "cycle のモーションは足の運びで繰り返します")
            val loop = m.bool("loop", false)
            val bones = m.obj("bones")
            val rotations = arrayOfNulls<FloatArray>(HumanBone.entries.size)
            for (k in bones.keys) {
                val bone = ManifestReader.BONE_NAMES[k] ?: reject("${bones.at(k)} は Humanoid の骨の名前ではありません")
                if (humanoid[bone] < 0) reject("${bones.at(k)} は manifest.json の humanoid に無い骨です")
                if (hand != null && !AvatarMotions.isFingerOf(bone, hand.first)) reject("${bones.at(k)} は${if (hand.first) "左" else "右"}手の指の骨ではありません（手の形に書けるのはその手の指だけ）")
                val a = bones.array(k)
                val n = count(a, frames)
                val out = FloatArray(n * 4)
                for (i in 0 until n) {
                    val q = a.items[i].asArray(a.at(i)).unitQuat()
                    out[i * 4] = q.x
                    out[i * 4 + 1] = q.y
                    out[i * 4 + 2] = q.z
                    out[i * 4 + 3] = q.w
                }
                rotations[bone.ordinal] = out
            }
            if (hand != null) m.forbid(listOf("hips"), "手の形には書けません")
            val hips = m.arrayOrNull("hips")?.let { a ->
                val n = count(a, frames)
                val out = FloatArray(n * 3)
                for (i in 0 until n) a.items[i].asArray(a.at(i)).fixedFloats(3, -AvatarMotions.MAX_HIPS..AvatarMotions.MAX_HIPS).copyInto(out, i * 3)
                out
            }
            AvatarMotion(name, frames, loop, rotations, hips)
        }
        return AvatarMotions(fps, motions)
    }

    /** フレームの数だけ、またはずっと同じなら 1 つ */
    private fun count(a: JsonArray, frames: Int): Int {
        if (a.size != frames && a.size != 1) reject("${a.path} の数（${a.size}）がフレームの数（$frames）でも 1 でもありません")
        return a.size
    }

    private fun JsonObject.onlyKnown(fields: Set<String>) {
        for (k in keys) if (k !in fields) reject("${at(k)} は知らない欄です")
    }
}

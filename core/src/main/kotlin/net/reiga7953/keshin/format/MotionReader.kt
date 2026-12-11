package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.BodyMotion

/**
 * Keshin のモーション（`keshin-motion`、設計書「モーション」）を読む。Mod に同梱するモーションがこの形。
 * 自分たちで書くファイルなので、知らない欄も拒んで書き間違いに気付けるようにする。
 */
internal object MotionReader {
    const val FORMAT = "keshin-motion"
    const val VERSION = 1
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_KEYS = 1024
    const val MAX_NAME_BYTES = 64

    /** 角度（度）と腰のずれ（脚の長さを 1 とする）の上限 */
    const val MAX_DEGREES = 360f
    const val MAX_HIPS = 2f

    private val FIELDS = setOf("format", "version", "name", "cycle", "cadence", "length", "loop", "keys", "bones", "hips")

    fun read(bytes: ByteArray, source: String): BodyMotion {
        if (bytes.size > MAX_BYTES) reject("$source が大きすぎます（${MAX_BYTES} バイトまで）")
        val o = StrictJson.parse(bytes, source)
        for (k in o.keys) if (k !in FIELDS) reject("${o.at(k)} は知らない欄です")
        val format = o.string("format")
        if (format != FORMAT) reject("${o.at("format")} が \"$FORMAT\" ではありません（\"$format\"）")
        o.int("version", VERSION..VERSION)
        val name = o.text("name", MAX_NAME_BYTES, allowEmpty = false)
        val cycle = o.bool("cycle", false)
        val cadence: Float
        val length: Float
        val loop: Boolean
        if (cycle) {
            o.forbid(listOf("length", "loop"), "cycle のモーションは足の運びで繰り返します")
            cadence = o.float("cadence", 0.01f..10f)
            length = 0f
            loop = true
        } else {
            o.forbid(listOf("cadence"), "cadence は cycle のモーションにだけ書きます")
            cadence = 0f
            length = o.float("length", 0.01f..600f)
            loop = o.bool("loop", false)
        }
        val period = if (cycle) 1f else length
        val keyArray = o.array("keys").limit(MAX_KEYS, "キー")
        if (keyArray.size == 0) reject("${keyArray.path} が空です")
        val keys = keyArray.floats(0f..period)
        for (i in keys.indices) {
            if (loop && keys[i] >= period) reject("${keyArray.at(i)} は 1 周期（$period）より前でなければなりません")
            if (i > 0 && keys[i] <= keys[i - 1]) reject("${keyArray.at(i)} が前のキーより後ではありません")
        }
        val bonesObj = o.obj("bones")
        val bones = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        for (k in bonesObj.keys) {
            val bone = ManifestReader.BONE_NAMES[k] ?: reject("${bonesObj.at(k)} は Humanoid の骨の名前ではありません")
            bones[bone.ordinal] = triples(bonesObj.array(k), keys.size, MAX_DEGREES)
        }
        val hips = o.arrayOrNull("hips")?.let { triples(it, keys.size, MAX_HIPS) }
        return BodyMotion(name, cycle, cadence, length, loop, keys, bones, hips)
    }

    /** キーの数だけ並んだ [x, y, z] */
    private fun triples(a: JsonArray, n: Int, max: Float): FloatArray {
        if (a.size != n) reject("${a.path} の数（${a.size}）がキーの数（$n）と違います")
        val out = FloatArray(n * 3)
        for (i in 0 until n) a.items[i].asArray(a.at(i)).fixedFloats(3, -max..max).copyInto(out, i * 3)
        return out
    }
}

package net.reiga7953.keshin.anim

import net.reiga7953.keshin.format.MotionReader
import net.reiga7953.keshin.model.BodyMotion

/** プレイヤーの状態ごとに使うモーション（設計書「モーション」の「状態とモーション」）。[file] は同梱するファイルの名前 */
enum class MotionSlot(val file: String) {
    IDLE("idle"),
    WALK("walk"),
    RUN("run"),
    CROUCH_IDLE("crouch-idle"),
    CROUCH_WALK("crouch-walk"),
    JUMP("jump"),
    FALL("fall"),
    SIT("sit"),
}

/**
 * Mod に同梱するモーション。core の resources の `keshin/motions/` に置く。
 * ファイルは tools/motions/make_motions.py で作る（手で直さない）。
 */
class MotionLibrary(private val motions: List<BodyMotion>) {
    init {
        require(motions.size == MotionSlot.entries.size) { "モーションの数が状態の数と違います" }
    }

    operator fun get(slot: MotionSlot): BodyMotion = motions[slot.ordinal]

    companion object {
        const val DIR = "keshin/motions/"

        /** 同梱のモーション。最初に使うときに読む */
        val builtIn: MotionLibrary by lazy { load() }

        fun load(): MotionLibrary = MotionLibrary(
            MotionSlot.entries.map { slot ->
                val path = DIR + slot.file + ".json"
                val bytes = MotionLibrary::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes() }
                    ?: throw IllegalStateException("$path が見つかりません")
                val motion = MotionReader.read(bytes, path)
                check(motion.name == slot.file) { "$path の name が ${slot.file} ではありません（${motion.name}）" }
                motion
            },
        )
    }
}

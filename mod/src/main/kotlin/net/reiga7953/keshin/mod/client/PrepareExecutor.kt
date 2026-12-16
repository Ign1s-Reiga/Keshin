package net.reiga7953.keshin.mod.client

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * アバターの用意を裏で行うスレッド（テクスチャの展開とミップマップ、変換シェーダーの書き換えの元作り・GLSL の書き換え・include の展開）。
 * 数は CPU の数の 4 分の 1（1〜4 本）。ゲームのほかの仕事（チャンクの組み立て・内蔵サーバー）の邪魔をしないよう、優先度を 1 つ下げる
 */
object PrepareExecutor {
    val threads: Int = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)

    private val counter = AtomicInteger()

    val executor: ExecutorService = Executors.newFixedThreadPool(threads) { r ->
        Thread(r, "keshin-prepare-" + counter.incrementAndGet()).apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
}

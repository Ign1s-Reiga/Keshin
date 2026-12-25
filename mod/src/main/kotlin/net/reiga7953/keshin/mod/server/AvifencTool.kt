package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.sticker.AvifEnc
import net.reiga7953.keshin.sticker.StickerException
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration

/** avifenc を使えない（OS が対象外・取ってこられない・設定の場所に無い） */
class AvifencUnavailableException(reason: String) : Exception(reason)

/**
 * ステッカーを AVIF に変える avifenc を用意する（設計書「ステッカー」）。変換のスレッドから呼ぶ（取ってくるのに時間がかかるため）。
 *
 * 1. 設定の avifencPath があれば、それを使う（中身は確かめない。置いた人の責任）
 * 2. なければゲームのフォルダ（専用サーバーならサーバーのフォルダ）の `keshin/bin/libavif-1.4.2/<OS>/` にあるものを、決め打ちの SHA-256 と照らして使う
 * 3. 無ければ（downloadAvifenc がオンなら）GitHub の libavif のリリースからその OS の zip を取ってきて、zip と avifenc を照らしてから置く
 */
object AvifencTool {
    /** zip の大きさの上限（v1.4.2 の zip は 10〜16 MB） */
    private const val MAX_ZIP_BYTES = 64 * 1024 * 1024

    @Volatile
    private var ready: Path? = null

    /** 今のサーバーの OS で使えるか（設定で場所を決めていれば使えるとみなす） */
    fun supported(): Boolean = configured() != null || AvifEnc.platform(System.getProperty("os.name"), System.getProperty("os.arch")) != null

    private fun configured(): String? = runCatching { KeshinConfig.AVIFENC_PATH.get().trim() }.getOrDefault("").takeIf { it.isNotEmpty() }

    fun locate(serverDir: Path): Path {
        configured()?.let { path ->
            val p = Path.of(path)
            if (!Files.isRegularFile(p)) throw AvifencUnavailableException("avifencPath not found: $path")
            return p
        }
        ready?.let { if (Files.isRegularFile(it)) return it }
        val platform = AvifEnc.platform(System.getProperty("os.name"), System.getProperty("os.arch"))
            ?: throw AvifencUnavailableException("no avifenc for ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
        val dir = serverDir.resolve("keshin").resolve("bin").resolve("libavif-${AvifEnc.VERSION}").resolve(platform.key)
        val exe = dir.resolve(platform.exeName)
        if (AvifEnc.verify(exe, platform)) return exe.also { ready = it }
        if (!KeshinConfig.DOWNLOAD_AVIFENC.get()) throw AvifencUnavailableException("avifenc not found and downloadAvifenc is off")
        val url = AvifEnc.downloadUrl(platform)
        KeshinMod.LOGGER.info("ステッカーの変換に使う avifenc を取ってきます: {}", url)
        val bytes = try {
            AvifEnc.extract(download(url), platform)
        } catch (e: StickerException) {
            throw AvifencUnavailableException(e.reason)
        }
        Files.createDirectories(dir)
        val part = dir.resolve(platform.exeName + ".part")
        Files.write(part, bytes)
        Files.move(part, exe, StandardCopyOption.REPLACE_EXISTING)
        if (!platform.exeName.endsWith(".exe")) exe.toFile().setExecutable(true, false)
        KeshinMod.LOGGER.info("avifenc を置きました: {}", exe)
        return exe.also { ready = it }
    }

    private fun download(url: String): ByteArray {
        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()
        // 遅い回線でも落とし切れるよう、長めに待つ（zip は 10〜16 MB）
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).header("User-Agent", "Keshin").GET().build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: Exception) {
            throw AvifencUnavailableException("download failed: ${e.message ?: e.javaClass.simpleName}")
        }
        if (response.statusCode() != 200) {
            response.body().close()
            throw AvifencUnavailableException("download failed (HTTP ${response.statusCode()})")
        }
        response.body().use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_ZIP_BYTES) throw AvifencUnavailableException("download too large")
            }
            return out.toByteArray()
        }
    }
}

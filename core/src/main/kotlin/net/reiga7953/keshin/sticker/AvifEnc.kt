package net.reiga7953.keshin.sticker

import net.reiga7953.keshin.format.KeshinHash
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO

/**
 * libavif 公式の avifenc（設計書「ステッカー」）。サーバーがステッカーを AVIF にするのに使う。
 * 版と、GitHub のリリースの zip・中の avifenc の SHA-256 は決め打ち（2026-12-25 に取ってきて確かめた値）。
 * 取ってきたものはこの値と照らしてから使い、違えば使わない
 */
object AvifEnc {
    const val VERSION = "1.4.2"

    /** 使える OS と CPU。それぞれのリリースの zip と、その中の avifenc */
    enum class Platform(val key: String, val zipName: String, val zipSha256: String, val exeName: String, val exeSha256: String) {
        WINDOWS_X64("windows-x64", "windows-artifacts.zip", "cb2d9fea43dcbab1d0707e3b37eb7b08070ad2fb60a2c188c39ec12382c0484a", "avifenc.exe", "42312321ed9f715987cb3623292eaedc778970b45efb9b1de62ce795f61991a0"),
        LINUX_X64("linux-x64", "linux-artifacts.zip", "faf58a670ffbfdc0e3559e6d37592cff277c447dd39453f1cd1d7d7f5a20b8ef", "avifenc", "bfa76fdb43b4903972ed2baedbff889d4f1e0b19efe7fe934044cf83e4b709a5"),
        MACOS_ARM64("macos-arm64", "macOS-artifacts.zip", "41f9a3db7b7697aa4f9c83d5e07a1b2e00f28f23676d3f27698eef766689a6b6", "avifenc", "62db50a6fb559acdf1f16ecd6820fe742af12a836fef4a80955c98a5f4395eb1"),
    }

    /** zip の中の avifenc の大きさの上限（壊れた zip 対策） */
    private const val MAX_EXE_BYTES = 64 * 1024 * 1024

    /** その OS・CPU（System の os.name と os.arch）で使えるもの。無ければ null */
    fun platform(osName: String, osArch: String): Platform? {
        val os = osName.lowercase()
        val arch = osArch.lowercase()
        val x64 = arch == "amd64" || arch == "x86_64"
        val arm64 = arch == "aarch64" || arch == "arm64"
        return when {
            os.startsWith("windows") && x64 -> Platform.WINDOWS_X64
            os.startsWith("linux") && x64 -> Platform.LINUX_X64
            (os.startsWith("mac") || os.startsWith("darwin")) && arm64 -> Platform.MACOS_ARM64
            else -> null
        }
    }

    fun downloadUrl(platform: Platform): String = "https://github.com/AOMediaCodec/libavif/releases/download/v$VERSION/${platform.zipName}"

    /** 取ってきた zip を確かめ、中の avifenc を取り出す（中身も確かめる）。合わなければ例外 */
    fun extract(zip: ByteArray, platform: Platform): ByteArray {
        val zipHash = KeshinHash.of(zip)
        if (zipHash != platform.zipSha256) throw StickerException("avifenc zip hash mismatch ($zipHash)")
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory || entry.name.substringAfterLast('/') != platform.exeName) continue
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_EXE_BYTES) throw StickerException("avifenc in the zip is too large")
                }
                val exe = out.toByteArray()
                val exeHash = KeshinHash.of(exe)
                if (exeHash != platform.exeSha256) throw StickerException("avifenc hash mismatch ($exeHash)")
                return exe
            }
        }
        throw StickerException("${platform.exeName} not found in the zip")
    }

    /** 置いてある avifenc が決め打ちの中身と同じか */
    fun verify(exe: Path, platform: Platform): Boolean = Files.isRegularFile(exe) && KeshinHash.of(Files.readAllBytes(exe)) == platform.exeSha256

    /** 品質など（avifenc の -q・--qalpha・-s・-j） */
    data class Options(val quality: Int = 60, val alphaQuality: Int = 80, val speed: Int = 6, val jobs: Int = 2)

    /**
     * avifenc の引数。[frameFiles] は作業フォルダの中のコマの PNG（順番どおり）、[durationsMs] はコマの長さ（止まった絵なら null）。
     * 動く絵は時間の単位を 1/1000 秒にして、コマごとに --duration を前に置く（avifenc の --duration は後ろの入力に効く）
     */
    fun arguments(frameFiles: List<String>, durationsMs: IntArray?, output: String, options: Options): List<String> {
        require(frameFiles.isNotEmpty()) { "no frames" }
        val args = mutableListOf(
            "-q", options.quality.toString(),
            "--qalpha", options.alphaQuality.toString(),
            "-s", options.speed.toString(),
            "-j", options.jobs.toString(),
            "--ignore-exif", "--ignore-xmp",
        )
        if (durationsMs == null || frameFiles.size == 1) {
            args += frameFiles.first()
        } else {
            require(durationsMs.size == frameFiles.size) { "durations do not match frames" }
            args += listOf("--timescale", "1000")
            for (i in frameFiles.indices) {
                args += listOf("--duration", durationsMs[i].coerceAtLeast(1).toString(), frameFiles[i])
            }
        }
        args += output
        return args
    }

    /**
     * [frames] を AVIF にする。作業フォルダ [workDir] にコマを PNG で書き、[exe] を動かして出来たものを読む（作業フォルダは最後に消す）。
     * 出来た AVIF が [maxBytes] を超えたら品質を [retryQuality] に下げてもう一度、それでも超えたら例外。[timeoutSeconds] で打ち切る
     */
    fun encode(frames: StickerFrames, exe: Path, workDir: Path, maxBytes: Int, options: Options = Options(), retryQuality: Int = 40, timeoutSeconds: Long = 60): ByteArray {
        Files.createDirectories(workDir)
        try {
            val files = frames.frames.mapIndexed { i, image ->
                val name = "f%03d.png".format(i)
                if (!ImageIO.write(image, "png", workDir.resolve(name).toFile())) throw StickerException("cannot write PNG")
                name
            }
            val durations = if (frames.animated) frames.durationsMs else null
            var bytes = run(exe, workDir, arguments(files, durations, "out.avif", options), timeoutSeconds)
            if (bytes.size > maxBytes && retryQuality < options.quality) {
                bytes = run(exe, workDir, arguments(files, durations, "out.avif", options.copy(quality = retryQuality, alphaQuality = retryQuality)), timeoutSeconds)
            }
            if (bytes.size > maxBytes) throw StickerException("AVIF too large (${bytes.size} bytes)")
            return bytes
        } finally {
            workDir.toFile().deleteRecursively()
        }
    }

    private fun run(exe: Path, workDir: Path, args: List<String>, timeoutSeconds: Long): ByteArray {
        val output = workDir.resolve("out.avif")
        Files.deleteIfExists(output)
        val log = workDir.resolve("avifenc.log").toFile()
        val process = ProcessBuilder(listOf(exe.toAbsolutePath().toString()) + args)
            .directory(workDir.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw StickerException("avifenc timed out")
        }
        if (process.exitValue() != 0 || !Files.isRegularFile(output)) {
            val tail = runCatching { log.readText().takeLast(300).trim() }.getOrDefault("")
            throw StickerException("avifenc failed (${process.exitValue()}): $tail")
        }
        return Files.readAllBytes(output)
    }
}

package net.reiga7953.keshin.store

import net.reiga7953.keshin.format.KeshinHash
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.extension
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readBytes
import kotlin.io.path.setLastModifiedTime

/**
 * ハッシュ名で `.keshin` を保存する置き場。サーバーの保管庫とクライアントのキャッシュの両方で使う。
 *
 * ファイル名は `<sha256>.keshin`。中身のハッシュと名前が合わないファイルは読まない。
 * 容量を超えたら、最後に使ったのが古いものから消す。
 */
class HashStore(private val dir: Path, private val maxTotalBytes: Long) {

    init {
        Files.createDirectories(dir)
    }

    fun path(hash: String): Path {
        require(KeshinHash.isValid(hash)) { "invalid hash: $hash" }
        return dir.resolve("$hash.keshin")
    }

    fun contains(hash: String): Boolean = KeshinHash.isValid(hash) && path(hash).isRegularFile()

    /** 読み込み。名前とハッシュが合わなければ消して null。 */
    fun read(hash: String): ByteArray? {
        if (!contains(hash)) return null
        val p = path(hash)
        val bytes = p.readBytes()
        if (KeshinHash.of(bytes) != hash) {
            Files.deleteIfExists(p)
            return null
        }
        touch(p)
        return bytes
    }

    /** 保存してハッシュを返す。一時ファイルに書いてから置き換えるので、途中で落ちても壊れない。 */
    fun write(bytes: ByteArray): String {
        val hash = KeshinHash.of(bytes)
        val target = path(hash)
        if (!target.isRegularFile()) {
            val tmp = Files.createTempFile(dir, hash, ".tmp")
            Files.write(tmp, bytes)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } else {
            touch(target)
        }
        evict()
        return hash
    }

    fun totalBytes(): Long = entries().sumOf { it.fileSize() }

    private fun entries(): List<Path> =
        dir.listDirectoryEntries("*.keshin").filter { it.isRegularFile() && KeshinHash.isValid(it.nameWithoutExtension) }

    private fun touch(p: Path) {
        runCatching { p.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis())) }
    }

    private fun evict() {
        val files = entries().sortedBy { it.getLastModifiedTime().toMillis() }
        var total = files.sumOf { it.fileSize() }
        for (f in files) {
            if (total <= maxTotalBytes) break
            total -= f.fileSize()
            Files.deleteIfExists(f)
        }
    }
}

/**
 * クライアントの `avatars` フォルダ。変換ツールで作った `.keshin` を人が置く場所。
 * 名前は自由なので、一覧はファイル名で出し、選んだときにハッシュを計算する。
 */
class LocalAvatarFolder(val dir: Path) {
    data class Entry(val path: Path, val displayName: String, val sizeBytes: Long)

    init {
        Files.createDirectories(dir)
    }

    fun list(): List<Entry> =
        dir.listDirectoryEntries()
            .filter { it.isRegularFile() && it.extension.equals("keshin", ignoreCase = true) }
            .sortedBy { it.fileName.toString().lowercase() }
            .map { Entry(it, it.nameWithoutExtension, it.fileSize()) }
}

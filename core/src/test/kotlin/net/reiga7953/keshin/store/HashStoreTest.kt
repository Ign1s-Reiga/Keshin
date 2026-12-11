package net.reiga7953.keshin.store

import net.reiga7953.keshin.format.KeshinHash
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.io.path.writeBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HashStoreTest {

    @Test
    fun writesReadsAndVerifies() {
        val dir = Files.createTempDirectory("keshin-store")
        val store = HashStore(dir, maxTotalBytes = 1_000_000)
        val bytes = Random(3).nextBytes(5000)
        val h = store.write(bytes)
        assertEquals(KeshinHash.of(bytes), h)
        assertTrue(store.contains(h))
        assertContentEquals(bytes, store.read(h))
        // 中身を書き換えられたら読まずに消す
        store.path(h).writeBytes(ByteArray(10))
        assertNull(store.read(h))
        assertFalse(store.contains(h))
    }

    @Test
    fun evictsLeastRecentlyUsed() {
        val dir = Files.createTempDirectory("keshin-store")
        val store = HashStore(dir, maxTotalBytes = 25_000)
        val a = store.write(Random(1).nextBytes(10_000))
        Files.setLastModifiedTime(store.path(a), FileTime.fromMillis(1_000))
        val b = store.write(Random(2).nextBytes(10_000))
        Files.setLastModifiedTime(store.path(b), FileTime.fromMillis(2_000))
        val c = store.write(Random(3).nextBytes(10_000))
        assertFalse(store.contains(a), "oldest should be evicted")
        assertTrue(store.contains(b))
        assertTrue(store.contains(c))
        assertTrue(store.totalBytes() <= 25_000)
    }

    @Test
    fun localFolderListsOnlyKeshin() {
        val dir = Files.createTempDirectory("keshin-avatars")
        dir.resolve("b.keshin").writeBytes(ByteArray(3))
        dir.resolve("A.KESHIN").writeBytes(ByteArray(3))
        dir.resolve("notes.txt").writeBytes(ByteArray(3))
        val names = LocalAvatarFolder(dir).list().map { it.displayName }
        assertEquals(listOf("A", "b"), names)
    }
}

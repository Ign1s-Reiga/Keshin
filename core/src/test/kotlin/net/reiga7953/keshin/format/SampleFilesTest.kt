package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.Constraints
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.Springs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * C# の変換ツールが書いた見本（リポジトリの samples/）を読む。見本は C# の SampleFilesTest が作る。
 * full.keshin は [TestKeshin] と同じ中身なので、そのテストと同じ確かめを使う。
 */
class SampleFilesTest {
    private fun sample(name: String): ByteArray {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        val file = File(dir ?: error("リポジトリのフォルダが見つかりません"), "samples/$name.keshin")
        assertTrue(file.isFile, "$file がありません（C# の SampleFilesTest が作る）")
        return file.readBytes()
    }

    @Test
    fun readsTheFullSample() {
        val a = KeshinReader.read(sample("full"))
        // 書き出しは重みを合計 255 に丸めるので、全部 0 は (255, 0, 0, 0)、(0.5, 0.5) は (128, 127) になる
        val weights = floatArrayOf(1f, 0f, 0f, 0f, 128 / 255f, 127 / 255f, 0f, 0f, 1f, 0f, 0f, 0f, 128 / 255f, 127 / 255f, 0f, 0f)
        KeshinReaderTest().checkModel(a, weights)
        KeshinReaderTest().checkMaterialsImagesAndHumanoid(a)
        GimmickReaderTest().checkGimmick(a.gimmick)
        GimmickReaderTest().checkSprings(a.springs)
        ConstraintsReaderTest().checkConstraints(a.constraints)
        MotionsReaderTest().checkMotions(a.motions)
        ShadersReaderTest().checkShaders(a.shaders)
    }

    @Test
    fun readsTheMinimalSample() {
        val a = KeshinReader.read(sample("minimal"))
        assertEquals("minimal", a.meta.name)
        assertEquals("", a.meta.author)
        assertFalse(a.meta.licenseConfirmed)
        assertEquals(1f, a.meta.baseHeight)
        assertEquals(16, a.nodes.size)
        assertEquals(0, a.humanoid[HumanBone.HIPS])
        assertEquals(14, a.humanoid[HumanBone.RIGHT_FOOT])
        assertEquals(-1, a.humanoid[HumanBone.CHEST])
        assertContentEquals(intArrayOf(0), a.skins.single().joints)
        val p = a.meshes.single().primitives.single()
        assertEquals(-1, p.material)
        assertContentEquals(intArrayOf(0, 1, 2), p.indices)
        assertEquals(0, a.materials.size)
        assertEquals(0, a.images.size)
        assertEquals(0, a.icons.size)
        assertSame(Gimmick.EMPTY, a.gimmick)
        assertSame(Springs.EMPTY, a.springs)
        assertSame(Constraints.EMPTY, a.constraints)
        assertSame(AvatarMotions.EMPTY, a.motions)
    }
}

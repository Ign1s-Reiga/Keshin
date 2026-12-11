package net.reiga7953.keshin.format

import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 見本を [edit] で書き換えて読み、[contains] を含むメッセージで拒まれることを確かめる */
fun assertRejects(contains: String, limits: KeshinLimits = KeshinLimits.DEFAULT, edit: TestKeshin.() -> Unit) {
    assertRejectsFile(contains, TestKeshin().apply(edit).build(), limits)
}

/** 見本の tar の中身の並び（名前と中身）を [edit] で書き換えて読み、拒まれることを確かめる */
fun assertRejectsEntries(contains: String, limits: KeshinLimits = KeshinLimits.DEFAULT, edit: (MutableList<Pair<String, ByteArray>>) -> Unit) {
    assertRejectsFile(contains, TestKeshin.pack(TestKeshin().entries().also(edit)), limits)
}

fun assertRejectsFile(contains: String, file: ByteArray, limits: KeshinLimits = KeshinLimits.DEFAULT) {
    val e = assertFailsWith<KeshinFormatException> { KeshinReader.read(file, limits) }
    assertTrue(contains in e.message!!, "「$contains」を含むはずのメッセージ: ${e.message}")
}

/** 名前が [name] のものを [bytes] に替える */
fun MutableList<Pair<String, ByteArray>>.replace(name: String, bytes: ByteArray) {
    val i = indexOfFirst { it.first == name }
    require(i >= 0) { "$name がありません" }
    this[i] = name to bytes
}

fun MutableList<Pair<String, ByteArray>>.remove(name: String) {
    require(removeIf { it.first == name }) { "$name がありません" }
}

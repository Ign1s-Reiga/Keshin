package net.reiga7953.keshin.format

import java.security.MessageDigest

/** `.keshin` ファイルを見分けるハッシュ。キャッシュ・保管庫・分割転送で使う。 */
object KeshinHash {
    /** ファイル全体の SHA-256（小文字 16 進 64 文字） */
    fun of(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** [of] が返す形（小文字 16 進 64 文字）か */
    fun isValid(s: String): Boolean = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }
}

package net.reiga7953.keshin.converter

import net.reiga7953.keshin.converter.gltf.GltfDocument
import net.reiga7953.keshin.converter.gltf.GltfException
import net.reiga7953.keshin.format.KeshinCodec
import net.reiga7953.keshin.format.KeshinFormatException
import net.reiga7953.keshin.format.KeshinLimits
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.system.exitProcess

private const val USAGE = """Keshin アバター変換ツール

使い方:
  keshin-convert convert <入力.glb|.gltf> [-o 出力.keshin] [-c avatar.json] [--name 名前] [--author 作者] [--height 身長m] [--license-confirmed]
                        [--unity-project Unityプロジェクト --unity-avatar Assets/…/アバター.prefab [--unity-avatar-name ルートの名前]]
                        [--png | --jpeg-quality 0.1〜1]
  keshin-convert init-config <入力.glb|.gltf> [-o avatar.json]   推定したボーン対応入りの設定ファイルを作る
  keshin-convert inspect <ファイル.keshin>                       中身の概要を表示する

FBX は今のところ直接は読めません。Blender で開いて glTF 2.0（.glb）で書き出してください。
--unity-project を付けると、アバターの表情メニュー・パラメーター・FX レイヤー（ギミック）も取り込みます（Unity は起動しません）。
画像は初期設定で JPEG（非可逆、透明度は別の可逆画像）にして転送量を減らします。可逆のままにしたいときは --png を付けてください。
"""

fun main(args: Array<String>) {
    val code = runCli(args.toList())
    if (code != 0) exitProcess(code)
}

/** テストから呼べるよう、終了コードを返す。 */
fun runCli(args: List<String>, out: (String) -> Unit = ::println): Int {
    if (args.isEmpty() || args[0] in listOf("-h", "--help", "help")) {
        out(USAGE); return if (args.isEmpty()) 1 else 0
    }
    return try {
        when (args[0]) {
            "convert" -> convert(args.drop(1), out)
            "init-config" -> initConfig(args.drop(1), out)
            "inspect" -> inspect(args.drop(1), out)
            else -> { out("不明なコマンド: ${args[0]}\n\n$USAGE"); 1 }
        }
    } catch (e: GltfException) {
        out("エラー: ${e.message}"); 2
    } catch (e: KeshinFormatException) {
        out("エラー: ${e.message}"); 2
    } catch (e: IllegalArgumentException) {
        out("エラー: ${e.message}"); 2
    }
}

private class Options(args: List<String>) {
    val positional = ArrayList<String>()
    val named = HashMap<String, String>()
    val flags = HashSet<String>()

    init {
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--license-confirmed" || a == "--png" -> flags += a
                a.startsWith("-") -> {
                    require(i + 1 < args.size) { "$a の値がありません" }
                    named[a] = args[++i]
                }
                else -> positional += a
            }
            i++
        }
    }

    fun opt(vararg keys: String) = keys.firstNotNullOfOrNull { named[it] }
}

private fun loadInput(path: Path): GltfDocument {
    require(path.exists()) { "ファイルがありません: $path" }
    return when (path.extension.lowercase()) {
        "glb", "gltf" -> GltfDocument.read(path)
        "fbx" -> throw IllegalArgumentException("FBX は直接読めません。Blender で開いて glTF 2.0（.glb）で書き出してください")
        "vrm" -> GltfDocument.read(path) // VRM は glTF の拡張なので読める（VRM 固有の情報は使わない）
        else -> throw IllegalArgumentException("未対応の形式です: ${path.extension}")
    }
}

private fun convert(args: List<String>, out: (String) -> Unit): Int {
    val o = Options(args)
    val input = Paths.get(o.positional.firstOrNull() ?: throw IllegalArgumentException("入力ファイルを指定してください"))
    val output = o.opt("-o", "--output")?.let { Paths.get(it) } ?: input.resolveSibling(input.nameWithoutExtension + ".keshin")
    var config = o.opt("-c", "--config")?.let { AvatarConfig.load(Paths.get(it)) }
        ?: input.resolveSibling("avatar.json").takeIf { it.exists() }?.let { out("設定ファイル: $it"); AvatarConfig.load(it) }
        ?: AvatarConfig()
    o.opt("--name")?.let { config = config.copy(name = it) }
    o.opt("--author")?.let { config = config.copy(author = it) }
    o.opt("--height")?.let { config = config.copy(height = it.toFloatOrNull() ?: throw IllegalArgumentException("--height は数値です")) }
    if ("--license-confirmed" in o.flags) config = config.copy(licenseConfirmed = true)
    if ("--png" in o.flags) config = config.copy(textures = config.textures.copy(format = "png"))
    o.opt("--jpeg-quality")?.let { q ->
        config = config.copy(textures = config.textures.copy(quality = q.toFloatOrNull() ?: throw IllegalArgumentException("--jpeg-quality は 0.1〜1 の数値です")))
    }
    o.opt("--unity-project")?.let { proj ->
        val avatar = o.opt("--unity-avatar") ?: throw IllegalArgumentException("--unity-project を使うときは --unity-avatar でアバターのプレハブかシーンを指定してください")
        config = config.copy(unity = AvatarConfig.UnityConfig(proj, avatar, o.opt("--unity-avatar-name")))
    }

    val result = GltfToKeshin().convert(loadInput(input), config, input.nameWithoutExtension)
    result.warnings.forEach { out("注意: $it") }
    val bytes = KeshinCodec.write(result.avatar)
    KeshinCodec.read(bytes, KeshinLimits.DEFAULT) // 書いたものが読めることを確かめる
    Files.write(output, bytes)
    out("書き出しました: $output (${bytes.size / 1024} KiB)")
    val light = KeshinCodec.write(KeshinCodec.toLight(result.avatar))
    out("軽量版（サーバー経由で配る見た目）: ${light.size / 1024} KiB")
    if (light.size > KeshinLimits.DEFAULT.maxLightFileBytes) {
        out("注意: 軽量版が ${KeshinLimits.DEFAULT.maxLightFileBytes / (1024 * 1024)} MB を超えています。P2P でつながらない相手には表示されない場合があります。ポリゴンを減らすと小さくなります")
    }
    out(summary(result.avatar))
    if (!result.avatar.meta.licenseConfirmed) {
        out("メモ: 元アバターの利用規約を確認したら、--license-confirmed を付けて変換し直してください。サーバーによっては未確認のアバターを配布しません。")
    }
    return 0
}

private fun initConfig(args: List<String>, out: (String) -> Unit): Int {
    val o = Options(args)
    val input = Paths.get(o.positional.firstOrNull() ?: throw IllegalArgumentException("入力ファイルを指定してください"))
    val output = o.opt("-o", "--output")?.let { Paths.get(it) } ?: input.resolveSibling("avatar.json")
    require(!output.exists()) { "$output は既にあります。上書きしないので、別の名前を -o で指定してください" }
    val result = GltfToKeshin().convert(loadInput(input), AvatarConfig(), input.nameWithoutExtension)
    Files.writeString(output, AvatarConfig.template(input.nameWithoutExtension, result.humanoidNames))
    out("設定ファイルを作りました: $output")
    result.warnings.forEach { out("注意: $it") }
    return 0
}

private fun inspect(args: List<String>, out: (String) -> Unit): Int {
    val path = Paths.get(args.firstOrNull() ?: throw IllegalArgumentException(".keshin を指定してください"))
    val bytes = Files.readAllBytes(path)
    val avatar = KeshinCodec.read(bytes)
    out("ハッシュ: ${KeshinCodec.hash(bytes)}")
    out("識別子（目録の SHA-256）: ${net.reiga7953.keshin.p2p.AvatarManifest.build(bytes).id}")
    out(summary(avatar))
    return 0
}

private fun summary(a: net.reiga7953.keshin.format.KeshinAvatar): String = buildString {
    appendLine("名前: ${a.meta.name}  作者: ${a.meta.author.ifEmpty { "-" }}  身長: ${"%.2f".format(a.meta.baseHeight)} m  規約確認: ${if (a.meta.licenseConfirmed) "済" else "未"}")
    appendLine("ボーン ${a.bones.size} / メッシュ ${a.meshes.size} / ポリゴン ${a.triangleCount} / 頂点 ${a.vertexCount}")
    appendLine("マテリアル ${a.materials.size} / テクスチャ ${a.textures.size} / モーフ ${a.morphs.size} / 揺れもの ${a.springChains.size}")
    val mem = a.textures.sumOf { it.image.memoryBytes }
    val jpeg = a.textures.count { it.image.format == net.reiga7953.keshin.format.ImageFormat.JPEG }
    appendLine("画像: 展開後 ${mem / (1024 * 1024)} MB / JPEG ${jpeg} 枚・PNG ${a.textures.size - jpeg} 枚 / 保存 ${a.textures.sumOf { it.image.storedBytes } / 1024} KiB")
    val humans = a.bones.mapNotNull { b -> b.human?.let { "$it=${b.name}" } }
    appendLine("Humanoid (${humans.size}): ${humans.joinToString(", ")}")
    append("ギミック: パラメーター ${a.parameters.size} / レイヤー ${a.layers.size} / アニメーション ${a.clips.size} / メニュー ${a.menus.size} / 表情 ${a.expressions.size}")
    if (a.expressions.isNotEmpty()) append("（${a.expressions.joinToString { it.name }}）")
}

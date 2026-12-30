package net.reiga7953.keshin.format

import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.Constraints
import net.reiga7953.keshin.model.ConvertedShaders
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.Particles
import net.reiga7953.keshin.model.Sounds
import net.reiga7953.keshin.model.Springs

/**
 * `.keshin`（gzip で圧縮した tar）を読む（設計書「読む側の検査」）。
 *
 * 他人が作ったファイルを読む前提で、決まりに合わないところが 1 つでもあればファイル全体を
 * [KeshinFormatException] で拒む。一部だけ読んで使うことはしない。
 * 画像は見出しから大きさだけを確かめ、展開は描画のときに行う。
 */
object KeshinReader {
    fun read(file: ByteArray, limits: KeshinLimits = KeshinLimits.DEFAULT): Avatar {
        if (file.size > limits.maxFileBytes) reject("ファイルが大きすぎます（${file.size} バイト。${limits.maxFileBytes} バイトまで）")
        val entries = Entries()
        KeshinArchiveReader(file, limits.maxExtractedBytes).use { archive ->
            var last: EntryName? = null
            while (true) {
                var name: EntryName? = null
                val entry = archive.next { path, size ->
                    val n = EntryName.parse(path) ?: reject("$path は .keshin に入れられないファイルです")
                    if (last == null && n.group != EntryName.MANIFEST) reject("先頭のファイルが manifest.json ではありません（$path）")
                    last?.let { if (n <= it) reject("$path の並びが決まりと違います（${it.path} の後ろに置けません）") }
                    val max = when (n.group) {
                        EntryName.MANIFEST -> limits.maxManifestBytes
                        EntryName.MODEL -> limits.maxModelBytes
                        EntryName.GIMMICK -> limits.maxGimmickBytes
                        EntryName.SPRINGS -> limits.maxSpringsBytes
                        EntryName.CONSTRAINTS -> limits.maxConstraintsBytes
                        EntryName.MOTIONS -> limits.maxMotionsBytes
                        EntryName.SHADERS -> limits.maxShadersBytes
                        EntryName.SHADER_SOURCE -> limits.maxShaderSourceBytes
                        EntryName.SOUNDS -> limits.maxSoundsBytes
                        EntryName.SOUND_CLIP -> limits.maxSoundClipBytes
                        EntryName.PARTICLES -> limits.maxParticlesBytes
                        else -> limits.maxImageFileBytes
                    }
                    if (size > max) reject("$path が大きすぎます（$size バイト。$max バイトまで）")
                    name = n
                } ?: break
                val n = name!!
                last = n
                entries.add(n, entry.bytes, limits)
            }
        }
        return entries.build(limits)
    }

    /** tar の中のファイルを、決まった名前に分けて持つ */
    private class Entries {
        var manifest: ManifestData? = null
        var model: ByteArray? = null
        var gimmick: ByteArray? = null
        var springs: ByteArray? = null
        var constraints: ByteArray? = null
        var motions: ByteArray? = null
        var shaders: ByteArray? = null
        val shaderSources = ArrayList<ByteArray>()
        var shaderSourceBytes = 0L
        val textures = HashMap<Int, Pair<ImageFormat, ByteArray>>()
        val alphas = HashMap<Int, ByteArray>()
        val icons = ArrayList<ByteArray>()
        var sounds: ByteArray? = null
        val soundClips = ArrayList<ByteArray>()
        var soundClipBytes = 0L
        var particles: ByteArray? = null

        fun add(n: EntryName, bytes: ByteArray, limits: KeshinLimits) {
            when (n.group) {
                // 読めない版なら、残りを展開する前にここで止まる
                EntryName.MANIFEST -> manifest = ManifestReader.read(bytes, limits)
                EntryName.MODEL -> model = bytes
                EntryName.GIMMICK -> gimmick = bytes
                EntryName.SPRINGS -> springs = bytes
                EntryName.CONSTRAINTS -> constraints = bytes
                EntryName.MOTIONS -> motions = bytes
                EntryName.SHADERS -> shaders = bytes
                EntryName.SHADER_SOURCE -> {
                    if (n.number != shaderSources.size) reject("${n.path} の番号が飛んでいます（GLSL は 0 番から隙間なく並べる）")
                    if (shaderSources.size >= limits.maxShaderSources) reject("shaders/ の GLSL が多すぎます（${limits.maxShaderSources} 個まで）")
                    shaderSourceBytes += bytes.size
                    if (shaderSourceBytes > limits.maxShaderSourcesBytes) reject("shaders/ の GLSL の合計が大きすぎます（${limits.maxShaderSourcesBytes} バイトまで）")
                    shaderSources += bytes
                }
                EntryName.TEXTURE -> if (n.alpha) alphas[n.number] = bytes else textures[n.number] = n.format!! to bytes
                EntryName.ICON -> {
                    if (n.number != icons.size) reject("${n.path} の番号が飛んでいます（アイコンは 0 番から隙間なく並べる）")
                    if (icons.size >= limits.maxIcons) reject("アイコンが多すぎます（${limits.maxIcons} 枚まで）")
                    icons += bytes
                }
                EntryName.SOUNDS -> sounds = bytes
                EntryName.PARTICLES -> particles = bytes
                EntryName.SOUND_CLIP -> {
                    if (n.number != soundClips.size) reject("${n.path} の番号が飛んでいます（音のファイルは 0 番から隙間なく並べる）")
                    if (soundClips.size >= limits.maxSoundClips) reject("sounds/ の音のファイルが多すぎます（${limits.maxSoundClips} 個まで）")
                    soundClipBytes += bytes.size
                    if (soundClipBytes > limits.maxSoundClipsBytes) reject("sounds/ の音のファイルの合計が大きすぎます（${limits.maxSoundClipsBytes} バイトまで）")
                    soundClips += bytes
                }
            }
        }

        fun build(limits: KeshinLimits): Avatar {
            val manifest = manifest ?: reject("manifest.json がありません")
            val glb = GlbReader.read(model ?: reject("model.glb がありません"), limits)
            val images = readImages(glb, limits)
            val icons = icons.mapIndexed { i, bytes -> icon("icons/$i.png", bytes, limits) }
            val humanoid = ManifestReader.humanoid(manifest.humanoid, glb.nodeNames)
            // ギミックの曲線が揺れものとコンストレイントを指すので、それらを先に読む
            val springs = springs?.let { SpringsReader.read(it, glb.nodeNames, IntArray(glb.nodes.size) { i -> glb.nodes[i].parent }, limits) } ?: Springs.EMPTY
            val constraints = constraints?.let { ConstraintsReader.read(it, glb.nodeNames, limits) } ?: Constraints.EMPTY
            val sounds = when {
                sounds != null -> SoundsReader.read(sounds!!, soundClips, glb.nodeNames, limits)
                soundClips.isNotEmpty() -> reject("sounds/ の音のファイルがあるのに sounds.json がありません")
                else -> Sounds.EMPTY
            }
            val particles = particles?.let { ParticlesReader.read(it, glb.nodeNames, images.size, limits) } ?: Particles.EMPTY
            val gimmick = gimmick?.let { GimmickReader.read(it, glb, icons.size, springs, constraints.list, sounds, particles, limits) } ?: Gimmick.EMPTY
            val motions = motions?.let { MotionsReader.read(it, humanoid, limits) } ?: AvatarMotions.EMPTY
            gimmick.poses?.items?.forEach { if (motions[it.motion] == null) reject("gimmick.json の寝姿勢の値 ${it.value} が指すモーション \"${it.motion}\" が motions.json にありません") }
            val converted = when {
                shaders != null -> ShadersReader.read(shaders!!, shaderSources, glb.materials.size, images.size, limits)
                shaderSources.isNotEmpty() -> reject("shaders/ の GLSL があるのに shaders.json がありません")
                else -> ConvertedShaders.EMPTY
            }
            // パーティクルの画像も Mod 独自が使う
            checkTextureMemory(images, converted.onlyImages(glb.materials.flatMap { it.usedImages }.toSet() + particles.usedImages), limits)
            return Avatar(
                manifest.meta, glb.nodes, glb.nodeOrder, glb.skins, glb.meshes, glb.materials,
                images, icons, humanoid, gimmick, springs, constraints, motions, converted, sounds, particles,
            )
        }

        /** glTF の画像とファイルを 1 対 1 で照らし合わせ、見出しから大きさを確かめる */
        private fun readImages(glb: GlbModel, limits: KeshinLimits): List<Image> {
            for (n in textures.keys) if (n >= glb.images.size) reject("textures/$n.* を指す glTF の画像がありません")
            for (n in alphas.keys) {
                if (n >= glb.images.size || !glb.images[n].alpha) reject("textures/$n.alpha.png を指す glTF の画像がありません")
            }
            val images = glb.images.mapIndexed { i, decl ->
                val ext = if (decl.format == ImageFormat.PNG) "png" else "jpg"
                val path = "textures/$i.$ext"
                val (format, bytes) = textures[i] ?: reject("$path がありません")
                if (format != decl.format) reject("$path がありません（glTF の画像は $ext を指しています）")
                val size = (if (format == ImageFormat.PNG) PngInfo.size(bytes) else JpegInfo.size(bytes))
                    ?: reject("$path が ${if (format == ImageFormat.PNG) "PNG" else "JPEG"} として読めません")
                val (w, h) = size
                if (w !in 1..limits.maxTextureSize || h !in 1..limits.maxTextureSize) {
                    reject("$path の大きさ ${w}×${h} が上限を超えています（1 辺 ${limits.maxTextureSize} px まで）")
                }
                val alpha = if (decl.alpha) {
                    val alphaPath = "textures/$i.alpha.png"
                    val a = alphas[i] ?: reject("$alphaPath がありません")
                    val aSize = PngInfo.size(a) ?: reject("$alphaPath が PNG として読めません")
                    if (aSize != size) reject("$alphaPath の大きさ ${aSize.first}×${aSize.second} が本体の ${w}×${h} と違います")
                    if (PngInfo.colorType(a) != 0) reject("$alphaPath がグレースケールの PNG ではありません")
                    a
                } else {
                    null
                }
                Image(format, bytes, w, h, alpha)
            }
            return images
        }

        /** テクスチャを展開したときのメモリ。Mod 独自が使う画像と、変換シェーダーだけが使う画像（[shaderOnly]）とで、別々に上限を見る */
        private fun checkTextureMemory(images: List<Image>, shaderOnly: Set<Int>, limits: KeshinLimits) {
            var main = 0L
            var shader = 0L
            images.forEachIndexed { i, image -> if (i in shaderOnly) shader += image.memoryBytes else main += image.memoryBytes }
            val max = limits.maxTextureMemoryBytes / (1024 * 1024)
            if (main > limits.maxTextureMemoryBytes) reject("テクスチャを展開したときのメモリが上限を超えています（${main / (1024 * 1024)} MB。$max MB まで）")
            if (shader > limits.maxTextureMemoryBytes) reject("変換シェーダーだけが使うテクスチャを展開したときのメモリが上限を超えています（${shader / (1024 * 1024)} MB。$max MB まで）")
        }

        private fun icon(path: String, bytes: ByteArray, limits: KeshinLimits): Image {
            val (w, h) = PngInfo.size(bytes) ?: reject("$path が PNG として読めません")
            if (w !in 1..limits.maxIconSize || h !in 1..limits.maxIconSize) {
                reject("$path の大きさ ${w}×${h} が上限を超えています（1 辺 ${limits.maxIconSize} px まで）")
            }
            return Image(ImageFormat.PNG, bytes, w, h, null)
        }
    }

    /**
     * tar の中の名前（設計書「全体の形」の表）。並びは [group]・[number]・本体と透明度の順で比べる。
     * 番号は 0 から数える 10 進の数で、先頭に 0 を付けない。
     */
    private class EntryName(val path: String, val group: Int, val number: Int, val alpha: Boolean, val format: ImageFormat?) : Comparable<EntryName> {
        override fun compareTo(other: EntryName): Int =
            compareValuesBy(this, other, { it.group }, { it.number }, { if (it.alpha) 1 else 0 })

        companion object {
            const val MANIFEST = 0
            const val MODEL = 1
            const val GIMMICK = 2
            const val SPRINGS = 3
            const val CONSTRAINTS = 4
            const val MOTIONS = 5
            const val SHADERS = 6
            const val SHADER_SOURCE = 7
            const val TEXTURE = 8
            const val ICON = 9
            const val SOUNDS = 10
            const val SOUND_CLIP = 11
            const val PARTICLES = 12

            fun parse(path: String): EntryName? {
                when (path) {
                    "manifest.json" -> return EntryName(path, MANIFEST, 0, false, null)
                    "model.glb" -> return EntryName(path, MODEL, 0, false, null)
                    "gimmick.json" -> return EntryName(path, GIMMICK, 0, false, null)
                    "springs.json" -> return EntryName(path, SPRINGS, 0, false, null)
                    "constraints.json" -> return EntryName(path, CONSTRAINTS, 0, false, null)
                    "motions.json" -> return EntryName(path, MOTIONS, 0, false, null)
                    "shaders.json" -> return EntryName(path, SHADERS, 0, false, null)
                    "sounds.json" -> return EntryName(path, SOUNDS, 0, false, null)
                    "particles.json" -> return EntryName(path, PARTICLES, 0, false, null)
                }
                if (path.startsWith("shaders/") && path.endsWith(".glsl")) {
                    val number = number(path.removePrefix("shaders/").removeSuffix(".glsl")) ?: return null
                    return EntryName(path, SHADER_SOURCE, number, false, null)
                }
                if (path.startsWith("textures/")) {
                    val rest = path.removePrefix("textures/")
                    val dot = rest.indexOf('.')
                    if (dot < 0) return null
                    val number = number(rest.substring(0, dot)) ?: return null
                    return when (rest.substring(dot)) {
                        ".png" -> EntryName(path, TEXTURE, number, false, ImageFormat.PNG)
                        ".jpg" -> EntryName(path, TEXTURE, number, false, ImageFormat.JPEG)
                        ".alpha.png" -> EntryName(path, TEXTURE, number, true, ImageFormat.PNG)
                        else -> null
                    }
                }
                if (path.startsWith("icons/") && path.endsWith(".png")) {
                    val number = number(path.removePrefix("icons/").removeSuffix(".png")) ?: return null
                    return EntryName(path, ICON, number, false, ImageFormat.PNG)
                }
                if (path.startsWith("sounds/") && path.endsWith(".wav")) {
                    val number = number(path.removePrefix("sounds/").removeSuffix(".wav")) ?: return null
                    return EntryName(path, SOUND_CLIP, number, false, null)
                }
                return null
            }

            private fun number(s: String): Int? {
                if (s.isEmpty() || s.length > 9 || s.any { it !in '0'..'9' }) return null
                if (s.length > 1 && s[0] == '0') return null
                return s.toInt()
            }
        }
    }
}

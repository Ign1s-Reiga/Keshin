package net.reiga7953.keshin.format

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/**
 * テスト用の `.keshin` の見本。設計書の仕様どおりの正しいファイルを組み、テストは JSON や中身を少し書き換えてから [build] する。
 *
 * ノード（番号・名前・親）:
 * 0 Hat（親は Head。親より番号が小さい）、1 Root、2 Hips、3 Spine、4 Head、
 * 5〜7 左腕、8〜10 右腕、11〜13 左脚、14〜16 右脚、17 Body（スキン付きのメッシュ）
 */
class TestKeshin {
    val glb = TestGlb()
    val manifest: MutableMap<String, Any?>
    var gimmick: MutableMap<String, Any?>?
    var springs: MutableMap<String, Any?>?
    var constraints: MutableMap<String, Any?>?
    var motions: MutableMap<String, Any?>?
    var shaders: MutableMap<String, Any?>?

    /** shaders/<番号>.glsl の中身 */
    val shaderSources: MutableList<String> = mutableListOf()

    /** tar に入れる画像（名前と中身） */
    val images: MutableList<Pair<String, ByteArray>> = mutableListOf()

    /** sounds.json。初めは無く、[withSounds] で入れる */
    var sounds: MutableMap<String, Any?>? = null

    /** sounds/<番号>.wav の中身 */
    val soundClips: MutableList<ByteArray> = mutableListOf()

    /** particles.json。初めは無く、[withParticles] で入れる */
    var particles: MutableMap<String, Any?>? = null

    /** 体のメッシュの accessor の番号 */
    val bodyPositions: Int
    val bodyJoints: Int
    val bodyWeights: Int

    /** 帽子のシェイプキーの accessor の番号（Tilt の位置・法線は sparse、Flat は中身なし） */
    val hatTiltPositions: Int
    val hatTiltNormals: Int
    val hatFlat: Int

    init {
        val names = listOf(
            "Hat", "Root", "Hips", "Spine", "Head",
            "LeftUpperArm", "LeftLowerArm", "LeftHand", "RightUpperArm", "RightLowerArm", "RightHand",
            "LeftUpperLeg", "LeftLowerLeg", "LeftFoot", "RightUpperLeg", "RightLowerLeg", "RightFoot", "Body",
        )
        val parent = intArrayOf(4, -1, 1, 2, 3, 3, 5, 6, 3, 8, 9, 2, 11, 12, 2, 14, 15, 1)
        val nodes = names.mapIndexed { i, name ->
            val n = obj("name" to name)
            val children = parent.indices.filter { parent[it] == i }
            if (children.isNotEmpty()) n["children"] = arr(*children.toTypedArray())
            n["translation"] = arr(0f, if (i == 2) 0.9f else 0.1f, 0f)
            n
        }.toMutableList<Any?>()
        nodes.at(0)["rotation"] = arr(0f, 0.70710677f, 0f, 0.70710677f)
        nodes.at(0)["mesh"] = 1
        nodes.at(1)["scale"] = arr(2f, 2f, 2f)
        nodes.at(17)["mesh"] = 0
        nodes.at(17)["skin"] = 0

        // 体: 4 頂点の四角形。重みは (1,0)、(128,127)、全部 0、(100,100)
        bodyPositions = glb.floats("VEC3", -0.1f, 1f, 0f, 0.1f, 1f, 0f, 0.1f, 1.2f, 0f, -0.1f, 1.2f, 0f)
        val bodyNormals = glb.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val bodyUv = glb.floats("VEC2", 0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f)
        bodyJoints = glb.shorts4(0, 1, 0, 0, 1, 2, 0, 0, 0, 0, 0, 0, 3, 14, 0, 0)
        bodyWeights = glb.bytes4(true, 255, 0, 0, 0, 128, 127, 0, 0, 0, 0, 0, 0, 100, 100, 0, 0)
        val bodyIndices = glb.indices16(0, 1, 2, 0, 2, 3)
        val smile = glb.floats("VEC3", 0f, 0.01f, 0f, 0f, 0.01f, 0f, 0f, 0.01f, 0f, 0f, 0.01f, 0f)
        val bodyTangents = glb.floats("VEC4", *BODY_TANGENTS)
        val smileTangents = glb.floats("VEC3", *SMILE_TANGENTS)
        // 帽子: スキンのない三角形。2 つ目の UV と頂点カラー、unsigned int の三角形
        val hatPositions = glb.floats("VEC3", 0f, 0f, 0f, 0.1f, 0f, 0f, 0f, 0.1f, 0f)
        val hatNormals = glb.floats("VEC3", 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f)
        val hatUv = glb.floats("VEC2", 0f, 0f, 1f, 0f, 0f, 1f)
        val hatUv2 = glb.floats("VEC2", 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
        val hatColors = glb.bytes4(true, 255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 51)
        val hatIndices = glb.indices32(0, 1, 2)
        // 骨 15 本（Hips〜RightFoot）。逆バインド行列は j 番の骨の平行移動を (0, -j, 0) にしたもの
        val ibm = FloatArray(15 * 16)
        for (j in 0 until 15) {
            for (d in 0 until 4) ibm[j * 16 + d * 5] = 1f
            ibm[j * 16 + 13] = -j.toFloat()
        }
        val ibmAccessor = glb.floats("MAT4", *ibm)
        // 帽子のシェイプキー: Tilt は位置の差分が 1 番の頂点だけ、法線の差分が 1 番と 2 番だけ（どちらも sparse）。Flat は中身なし（全部 0）
        hatTiltPositions = glb.sparseVec3(3, 5121, intArrayOf(1), 0f, 0.02f, 0f)
        hatTiltNormals = glb.sparseVec3(3, 5123, intArrayOf(1, 2), 0f, -0.1f, 0.1f, 0f, 0f, 0.5f)
        hatFlat = glb.zeroVec3(3)

        glb.json["extensionsUsed"] = arr(GlbReader.EXT_UNLIT, GlbReader.EXT_TOON, GlbReader.EXT_ALPHA)
        glb.json["scene"] = 0
        glb.json["scenes"] = arr(obj("nodes" to arr(1)))
        glb.json["nodes"] = nodes
        glb.json["skins"] = arr(obj("joints" to arr(*(2..16).toList().toTypedArray()), "inverseBindMatrices" to ibmAccessor))
        glb.json["meshes"] = arr(
            obj(
                "primitives" to arr(
                    obj(
                        "attributes" to obj(
                            "POSITION" to bodyPositions, "NORMAL" to bodyNormals, "TANGENT" to bodyTangents, "TEXCOORD_0" to bodyUv,
                            "JOINTS_0" to bodyJoints, "WEIGHTS_0" to bodyWeights,
                        ),
                        "indices" to bodyIndices, "material" to 0, "mode" to 4,
                        "targets" to arr(obj("POSITION" to smile, "TANGENT" to smileTangents)),
                    ),
                ),
                "weights" to arr(0.25f),
                "extras" to obj("targetNames" to arr("Smile")),
            ),
            obj(
                "primitives" to arr(
                    obj(
                        "attributes" to obj(
                            "POSITION" to hatPositions, "NORMAL" to hatNormals, "TEXCOORD_0" to hatUv,
                            "TEXCOORD_1" to hatUv2, "COLOR_0" to hatColors,
                        ),
                        "indices" to hatIndices, "material" to 1,
                        "targets" to arr(obj("POSITION" to hatTiltPositions, "NORMAL" to hatTiltNormals), obj("POSITION" to hatFlat)),
                    ),
                ),
                "extras" to obj("targetNames" to arr("Tilt", "Flat")),
            ),
        )
        glb.json["materials"] = arr(
            obj(
                "name" to "Body",
                "pbrMetallicRoughness" to obj("baseColorTexture" to obj("index" to 0), "metallicFactor" to 0f),
                "alphaMode" to "MASK", "alphaCutoff" to 0.3f, "doubleSided" to true,
                "extensions" to obj(
                    GlbReader.EXT_TOON to obj(
                        "shadeColorFactor" to arr(0.5f, 0.4f, 0.6f), "shadeBorder" to 0.3f, "shadeBlur" to 0.2f, "shadeStrength" to 0.9f,
                        "shade2ndColorFactor" to arr(0.1f, 0.2f, 0.3f, 0.8f), "shade2ndBorder" to 0.05f, "shade2ndBlur" to 0.4f,
                        "shadeBorderColorFactor" to arr(0.7f, 0.8f, 0.9f), "shadeBorderRange" to 0.08f,
                    ),
                ),
            ),
            obj(
                "name" to "Hat",
                "pbrMetallicRoughness" to obj("baseColorFactor" to arr(1f, 0f, 0f, 1f)),
                "extensions" to obj(GlbReader.EXT_UNLIT to obj()),
            ),
            obj(
                "name" to "Hat-Blue",
                "pbrMetallicRoughness" to obj("baseColorTexture" to obj("index" to 1, "texCoord" to 0)),
                "emissiveFactor" to arr(0.1f, 0.2f, 0.3f), "alphaMode" to "BLEND",
            ),
        )
        glb.json["samplers"] = arr(obj("magFilter" to 9728, "minFilter" to 9984, "wrapS" to 33071))
        glb.json["textures"] = arr(obj("source" to 0, "sampler" to 0), obj("source" to 1))
        glb.json["images"] = arr(
            obj("uri" to "textures/0.png", "mimeType" to "image/png"),
            obj(
                "uri" to "textures/1.jpg", "mimeType" to "image/jpeg",
                "extensions" to obj(GlbReader.EXT_ALPHA to obj("uri" to "textures/1.alpha.png")),
            ),
        )
        images += "textures/0.png" to png(4, 2)
        images += "textures/1.jpg" to jpeg(8, 6)
        images += "textures/1.alpha.png" to grayPng(8, 6)
        images += "icons/0.png" to png(2, 2)

        val humanoid = obj()
        for (i in 2..16) humanoid[names[i].replaceFirstChar { it.lowercaseChar() }] = "$i-${names[i]}"
        humanoid["leftThumbIntermediate"] = "6-LeftLowerArm" // 知らない骨は読み飛ばす（Unity にだけある名前）
        manifest = obj(
            "format" to "keshin", "version" to 1, "name" to "テスト", "author" to "me", "source" to "unity",
            "licenseConfirmed" to true, "baseHeight" to 1.5f, "humanoid" to humanoid,
        )

        gimmick = obj(
            "hidden" to arr("0-Hat"),
            "disabled" to arr("0-Hat"),
            "disabledSprings" to arr(0),
            "parameters" to arr(
                obj("name" to "Hat", "type" to "bool", "saved" to true, "synced" to true),
                obj("name" to "Smile", "type" to "float", "default" to 0.5f),
                obj("name" to "Outfit", "type" to "int", "default" to 2),
            ),
            "clips" to arr(
                obj(
                    "name" to "HatOn", "length" to 0,
                    "tracks" to arr(
                        obj("kind" to "active", "node" to "0-Hat", "keys" to arr(0, 1, null, null)),
                        obj("kind" to "springEnabled", "node" to "3-Spine", "spring" to 0, "keys" to arr(0, 1, null, null)),
                    ),
                ),
                obj(
                    "name" to "HatBlue", "length" to 1,
                    "tracks" to arr(
                        obj(
                            "kind" to "material", "node" to "0-Hat", "slot" to 0, "materials" to arr("1-Hat", "2-Hat-Blue"),
                            "keys" to arr(0, 0, null, null, 0.5f, 1, null, null),
                        ),
                    ),
                ),
                obj(
                    "name" to "Smile", "length" to 1, "loop" to true,
                    "tracks" to arr(
                        obj("kind" to "morph", "node" to "17-Body", "morph" to "0-Smile", "keys" to arr(0, 0, 0, 0, 1, 1, 0, 0)),
                        obj("kind" to "rotation", "node" to "4-Head", "component" to 3, "keys" to arr(0, 1, 0, 0)),
                    ),
                ),
            ),
            "layers" to arr(
                obj(
                    "name" to "Hat", "defaultState" to 0,
                    "states" to arr(
                        obj("name" to "Off", "transitions" to arr(obj("destination" to 1, "conditions" to arr(obj("parameter" to 0, "mode" to "if"))))),
                        obj(
                            "name" to "On", "motion" to obj("type" to "clip", "clip" to 0),
                            "transitions" to arr(obj("conditions" to arr(obj("parameter" to 0, "mode" to "ifNot")))),
                        ),
                    ),
                ),
                obj(
                    "name" to "Face", "weight" to 0.5f,
                    "states" to arr(
                        obj(
                            "name" to "Blend", "speed" to 2, "writeDefaults" to false, "timeParameter" to 1,
                            "motion" to obj(
                                "type" to "blend1d", "parameter" to 1,
                                "children" to arr(obj("threshold" to 0, "clip" to 1), obj("threshold" to 1, "clip" to 2)),
                            ),
                        ),
                    ),
                    "anyState" to arr(
                        obj(
                            "destination" to 0, "duration" to 0.25f, "hasExitTime" to true, "exitTime" to 0.75f,
                            "conditions" to arr(obj("parameter" to 2, "mode" to "greater", "threshold" to 1)),
                        ),
                    ),
                ),
            ),
            "menus" to arr(
                obj(
                    "name" to "Root",
                    "controls" to arr(
                        obj("name" to "帽子", "type" to "toggle", "parameter" to 0, "icon" to 0),
                        obj("name" to "Face", "type" to "subMenu", "subMenu" to 1),
                    ),
                ),
                obj("name" to "Face", "controls" to arr(obj("name" to "Smile", "type" to "radial", "subParameters" to arr(1)))),
            ),
            "expressions" to arr(obj("name" to "Happy", "gesture" to 3, "clip" to 2), obj("name" to "Default")),
            "poses" to obj("parameter" to 2, "items" to arr(obj("value" to 1, "motion" to "pose.1", "timeParameter" to 1))),
        )

        springs = obj(
            "springs" to arr(
                obj(
                    "name" to "Hair", "version" to "1.1", "root" to "4-Head", "owner" to "3-Spine", "ignore" to arr("0-Hat"),
                    "integration" to "advanced", "pull" to 0.2f, "pullCurve" to arr(0, 1, 0, 0, 1, 0.5f, 0, 0),
                    "spring" to 0.8f, "gravity" to 0.1f, "radius" to 0.02f, "endpoint" to arr(0, 0.1f, 0),
                    "limit" to obj("type" to "angle", "maxAngle" to 45, "maxAngleCurve" to arr(0, 1, null, null), "rotation" to arr(0, 10, 0)),
                    "colliders" to arr(0), "allowGrabbing" to "self", "parameter" to "Hair", "allowCollision" to "others",
                ),
            ),
            "colliders" to arr(
                obj("name" to "Head", "node" to "4-Head", "shape" to "sphere", "radius" to 0.09f, "position" to arr(0, 0.07f, 0), "global" to true),
                obj("name" to "Floor", "node" to "1-Root", "shape" to "plane", "rotation" to arr(0, 0, 0, 1)),
            ),
            "handColliders" to arr(
                obj("name" to "handL", "node" to "7-LeftHand", "radius" to 0.05f, "height" to 0.15f, "position" to arr(0, 0.02f, 0), "rotation" to arr(0, 0, 0.70710677f, 0.70710677f)),
                obj("name" to "fingerIndexR", "node" to "10-RightHand", "radius" to 0.01f, "height" to 0.08f),
            ),
        )

        constraints = obj(
            "constraints" to arr(
                obj(
                    "name" to "Hat", "type" to "parent", "node" to "0-Hat", "weight" to 0.5f,
                    "sources" to arr(obj("node" to "7-LeftHand", "weight" to 1, "position" to arr(0, 0.05f, 0), "rotation" to arr(0, 0, 0.70710677f, 0.70710677f))),
                    "rotationAxes" to arr(true, false, true), "restPosition" to arr(0, 0.1f, 0),
                ),
                obj(
                    "name" to "Head", "type" to "lookAt", "node" to "4-Head", "weight" to 1,
                    "sources" to arr(obj("node" to "10-RightHand", "weight" to 0.25f), obj("node" to "7-LeftHand", "weight" to 0.75f)),
                    "roll" to 15, "upNode" to "3-Spine",
                ),
            ),
        )

        // C# の TestAvatars.SampleMotions と、Sample の寝姿勢 pose.1 と同じ中身
        motions = obj(
            "fps" to 30,
            "motions" to arr(
                obj(
                    "name" to "walk", "frames" to 2,
                    "bones" to obj("hips" to arr(arr(0, 0, 0, 1), arr(0, 0.6f, 0, 0.8f)), "leftUpperLeg" to arr(arr(0.6f, 0, 0, 0.8f))),
                    "hips" to arr(arr(0, 0.9f, 0), arr(0, 0.875f, 0.03125f)),
                ),
                obj("name" to "idle", "frames" to 3, "loop" to true, "bones" to obj()),
                obj("name" to "pose.1", "frames" to 1, "bones" to obj("spine" to arr(arr(0.6f, 0, 0, 0.8f)))),
            ),
        )

        // C# の TestAvatars.SampleShaders と同じ中身
        shaders = obj(
            "version" to 1,
            "notices" to arr("lilToon: MIT License, Copyright (c) 2020-present lilxyzw"),
            "programs" to arr(
                obj(
                    "shader" to "Hidden/lilToonMultiOutline",
                    "keywords" to arr("_NORMALMAP"),
                    "defaults" to obj("_MainTex" to "white", "_BumpMap" to "bump"),
                    "passes" to arr(obj("name" to "FORWARD", "source" to 0), obj("name" to "FORWARD_OUTLINE", "source" to 1)),
                ),
            ),
            "materials" to arr(
                obj(
                    "material" to 0, "program" to 0, "queue" to 2450, "uv" to arr(2, 1, 0.5f, 0),
                    "passes" to arr(obj("cull" to "back", "zWrite" to true), obj("cull" to "front", "blend" to arr("srcAlpha", "oneMinusSrcAlpha", "one", "oneMinusSrcAlpha"), "zWrite" to false)),
                    "values" to obj("_Color" to arr(1, 0.5f, 0.25f, 1), "_Cutoff" to 0.5f, "_MainTex_ST" to arr(1, 1, 0, 0)),
                    "textures" to obj("_MainTex" to obj("image" to 1, "srgb" to true, "wrap" to arr("repeat", "clamp"), "filter" to "bilinear", "mipmaps" to false)),
                ),
            ),
        )
        shaderSources += SHADER_FORWARD
        shaderSources += SHADER_OUTLINE
    }

    /** tar に入れる順の名前と中身。[model] を渡すと model.glb をそれに替える */
    fun entries(model: ByteArray = glb.build()): MutableList<Pair<String, ByteArray>> {
        val list = mutableListOf("manifest.json" to TestJson.bytes(manifest), "model.glb" to model)
        gimmick?.let { list += "gimmick.json" to TestJson.bytes(it) }
        springs?.let { list += "springs.json" to TestJson.bytes(it) }
        constraints?.let { list += "constraints.json" to TestJson.bytes(it) }
        motions?.let { list += "motions.json" to TestJson.bytes(it) }
        shaders?.let { list += "shaders.json" to TestJson.bytes(it) }
        shaderSources.forEachIndexed { i, s -> list += "shaders/$i.glsl" to s.toByteArray(Charsets.US_ASCII) }
        list += images
        sounds?.let { list += "sounds.json" to TestJson.bytes(it) }
        soundClips.forEachIndexed { i, w -> list += "sounds/$i.wav" to w }
        particles?.let { list += "particles.json" to TestJson.bytes(it) }
        return list
    }

    /**
     * C# の TestAvatars.Sample と同じ音を入れる。帽子（0 番）で鳴る場所から聞こえる音 HatSound と、頭（4 番）で鳴る最初は無効な音 Chime。
     * 帽子を出すクリップ（HatOn）が Chime も有効にする。音のファイルは 8000 Hz・1 チャンネルで 1100 サンプル（中身は C# の見本と違い、無音に近い）
     */
    fun withSounds(): TestKeshin {
        sounds = obj(
            "sources" to arr(
                obj(
                    "name" to "HatSound", "node" to "0-Hat", "clip" to 0, "volume" to 0.5f, "pitch" to 1.5f, "loop" to true,
                    "spatialBlend" to 1, "rolloff" to "linear", "minDistance" to 2, "maxDistance" to 20,
                ),
                obj("name" to "Chime", "node" to "4-Head", "clip" to 0),
            ),
            "clips" to arr(obj("name" to "tone")),
        )
        soundClips += wav(1100)
        gimmick!!["disabledSounds"] = arr(1)
        gimmick.a("clips").at(0).a("tracks") += obj("kind" to "soundEnabled", "node" to "4-Head", "sound" to 1, "keys" to arr(0, 1, null, null))
        return this
    }

    /**
     * C# の TestAvatars.Sample と同じパーティクルを入れる。帽子（0 番）から世界の空間で出すきらめき Sparkle（画像 0 番）と、
     * 頭（4 番）から出す最初は粒を出さないほこり Dust。帽子を出すクリップ（HatOn）が Dust を出し始める
     */
    fun withParticles(): TestKeshin {
        particles = obj(
            "systems" to arr(
                obj(
                    "name" to "Sparkle", "node" to "0-Hat", "duration" to 2, "lifetime" to arr(0.5f, 1), "speed" to arr(1, 2), "size" to arr(0.125f, 0.25f),
                    "color" to arr(arr(1, 0.5f, 0, 1), arr(1, 1, 0, 1)), "gravity" to 0.25f, "simulationSpace" to "world", "scalingMode" to "hierarchy", "maxParticles" to 200, "rate" to 20,
                    "bursts" to arr(obj("time" to 0, "count" to arr(5, 10), "cycles" to 2, "interval" to 0.5f, "probability" to 0.5f)),
                    "shape" to obj("type" to "cone", "radius" to 0.0625f, "angle" to 15, "rotation" to arr(0.5f, 0.5f, 0.5f, 0.5f)),
                    "colorOverLifetime" to obj("colors" to arr(arr(0, 1, 1, 1), arr(1, 1, 0, 0)), "alphas" to arr(arr(0, 1), arr(0.75f, 1), arr(1, 0))),
                    "sizeOverLifetime" to arr(0, 1, 0, -1, 1, 0, -1, 0), "image" to 0, "wrap" to "clamp", "blend" to "additive", "tint" to arr(1.25f, 1.25f, 1.25f, 2),
                ),
                obj(
                    "name" to "Dust", "node" to "4-Head", "duration" to 1, "loop" to false, "startDelay" to 0.25f, "simulationSpeed" to 1.5f, "scalingMode" to "shape",
                    "shape" to obj("type" to "sphere", "radius" to 0.25f, "radiusThickness" to 0),
                ),
            ),
        )
        gimmick!!["disabledParticleEmissions"] = arr(1)
        gimmick.a("clips").at(0).a("tracks") += obj("kind" to "particleEmission", "node" to "4-Head", "particle" to 1, "keys" to arr(0, 1, null, null))
        return this
    }

    fun build(): ByteArray = pack(entries())

    companion object {
        /** 体の接線（xyzw を 4 頂点）と、笑顔のシェイプキーの接線の差分（C# の TestAvatars.Sample と同じ） */
        val BODY_TANGENTS = floatArrayOf(1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 1f, 0f, -1f, 0f, 1f, 0f, -1f)
        val SMILE_TANGENTS = floatArrayOf(0f, 0.1f, 0f, 0f, 0.1f, 0f, 0f, 0f, 0.2f, 0f, 0f, 0.2f)

        const val SHADER_FORWARD = "#ifdef VERTEX\n#version 330\nvoid main() {}\n#endif\n#ifdef FRAGMENT\n#version 330\nvoid main() {}\n#endif\n"
        const val SHADER_OUTLINE = "#ifdef VERTEX\n#version 330\nvoid main() { gl_Position = vec4(0.0); }\n#endif\n#ifdef FRAGMENT\n#version 330\nvoid main() {}\n#endif\n"

        fun pack(entries: List<Pair<String, ByteArray>>): ByteArray = TestArchives.gzip(TestArchives.tar(entries))

        /**
         * IMA ADPCM の WAV（ブロックの大きさは C# の ImaAdpcm と同じ決め方）。ブロックの見出しは最初のサンプル [first] とステップの番号 [index]、
         * 4 ビットはどれも [nibbles]（1 バイトに 2 つ）
         */
        fun wav(frames: Int, rate: Int = 8000, channels: Int = 1, first: Short = 0, index: Int = 0, nibbles: Int = 0): ByteArray {
            val perChannel = if (rate <= 11025) 256 else if (rate <= 22050) 512 else 1024
            val blockAlign = perChannel * channels
            val spb = (perChannel - 4) * 2 + 1
            val blocks = (frames + spb - 1) / spb
            val out = java.nio.ByteBuffer.allocate(60 + blocks * blockAlign).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            fun tag(s: String) = out.put(s.toByteArray(Charsets.US_ASCII))
            tag("RIFF"); out.putInt(out.capacity() - 8); tag("WAVE")
            tag("fmt "); out.putInt(20); out.putShort(0x11); out.putShort(channels.toShort()); out.putInt(rate)
            out.putInt((blockAlign.toLong() * rate / spb).toInt()); out.putShort(blockAlign.toShort()); out.putShort(4); out.putShort(2); out.putShort(spb.toShort())
            tag("fact"); out.putInt(4); out.putInt(frames)
            tag("data"); out.putInt(blocks * blockAlign)
            repeat(blocks) {
                repeat(channels) { out.putShort(first); out.put(index.toByte()); out.put(0) }
                repeat(blockAlign - 4 * channels) { out.put((nibbles or (nibbles shl 4)).toByte()) }
            }
            return out.array()
        }

        fun png(w: Int, h: Int): ByteArray = PngWriter.rgba(w, h, IntArray(w * h) { 0xFF336699.toInt() })

        /** グレースケール（色の種類 0）の PNG */
        fun grayPng(w: Int, h: Int): ByteArray {
            val raw = ByteArrayOutputStream()
            repeat(h) { raw.write(0); raw.write(ByteArray(w) { 0x80.toByte() }) }
            val out = ByteArrayOutputStream()
            val d = DataOutputStream(out)
            d.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            fun chunk(type: String, data: ByteArray) {
                d.writeInt(data.size)
                val t = type.toByteArray(Charsets.US_ASCII)
                d.write(t); d.write(data)
                d.writeInt(CRC32().apply { update(t); update(data) }.value.toInt())
            }
            val ihdr = ByteArrayOutputStream().also { o -> DataOutputStream(o).apply { writeInt(w); writeInt(h); write(byteArrayOf(8, 0, 0, 0, 0)) } }
            chunk("IHDR", ihdr.toByteArray())
            chunk("IDAT", ByteArrayOutputStream().also { z -> DeflaterOutputStream(z).use { it.write(raw.toByteArray()) } }.toByteArray())
            chunk("IEND", ByteArray(0))
            return out.toByteArray()
        }

        /** 見出し（SOF0）だけの JPEG。読み込みは見出しから大きさを読むだけなので、これで足りる */
        fun jpeg(w: Int, h: Int): ByteArray = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(),
            3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1,
            0xFF.toByte(), 0xD9.toByte(),
        )
    }
}

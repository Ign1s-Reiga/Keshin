package net.reiga7953.keshin.format

/**
 * `.keshin` の上限。サーバー設定から上書きできる。
 * 既定値は設計書の「上限の案」。マテリアル枠の多さは上限ではなく変換時の注意で知らせる。
 */
data class KeshinLimits(
    val maxFileBytes: Int = 100 * 1024 * 1024,
    val maxTriangles: Int = 70_000,
    /** ギミックで出す衣装も含む（設計書「ギミックの作り方」） */
    val maxVertices: Int = 1_000_000,
    /** 差し替え用のマテリアルも含む */
    val maxMaterials: Int = 512,
    /** プリミティブ（物体×マテリアル枠）の数 */
    val maxMeshes: Int = 512,
    /** 骨にするノードの数。骨はノードなので、ギミックで出す衣装の骨も入るようノードの上限と同じにした */
    val maxBones: Int = 4096,
    val maxTextures: Int = 512,
    val maxTextureSize: Int = 2048,
    /** 全テクスチャを展開したときのメモリの合計（RGBA）。数ではなくこれで重さを縛る */
    val maxTextureMemoryBytes: Long = 256L * 1024 * 1024,
    val maxMorphs: Int = 2048,
    /**
     * シェイプキーの差分を持つ頂点の数（シェイプキーごとに数えた合計）。読み込んだ差分はこの数だけメモリに置く（1 頂点 最大 40 バイト）。
     * 全部入りの SELESTIA で約 107 万
     */
    val maxMorphVertices: Long = 4_000_000,
    val maxSpringChains: Int = 512,
    val maxParameters: Int = 256,
    val maxClips: Int = 512,
    val maxTracksPerClip: Int = 512,
    val maxKeysPerTrack: Int = 4096,
    val maxLayers: Int = 256,
    val maxStatesPerLayer: Int = 256,
    val maxTransitions: Int = 64,
    val maxMenus: Int = 128,
    val maxIcons: Int = 128,
    val maxIconSize: Int = 256,
    val maxStringBytes: Int = 256,
    // ---- 設計書「画像と大きさの上限」と「上限の案」
    /** ノード（骨と物体）の数 */
    val maxNodes: Int = 4096,
    /** 展開した tar 全体。展開しながら数え、超えた時点で止める */
    val maxExtractedBytes: Long = 1024L * 1024 * 1024,
    val maxManifestBytes: Int = 64 * 1024,
    /** シェイプキーの多いアバターは model.glb だけで 200 MB を超える */
    val maxModelBytes: Int = 512 * 1024 * 1024,
    val maxGimmickBytes: Int = 16 * 1024 * 1024,
    /** 設計書に値がないので、gimmick.json と同じにした */
    val maxSpringsBytes: Int = 16 * 1024 * 1024,
    /** 画像 1 枚のファイル（テクスチャ・透明度・アイコン） */
    val maxImageFileBytes: Int = 32 * 1024 * 1024,
    val maxExpressions: Int = 64,
    val maxMenuControls: Int = 16,
    val maxConditions: Int = 16,
    /** ブレンドツリー 1 つの子（VRCFury などがトグルをまとめたダイレクトのブレンドツリーは子が多い） */
    val maxBlendChildren: Int = 256,
    /** ブレンドツリーの入れ子の深さ（いちばん上のブレンドツリーが 1） */
    val maxBlendDepth: Int = 8,
    /** 状態 1 つの motion の中の、アニメーションとブレンドツリーの数 */
    val maxBlendMotions: Int = 1024,
    val maxSubParameters: Int = 4,
    val maxColliders: Int = 256,
    val maxGlobalColliders: Int = 4,
    val maxConstraints: Int = 256,
    val maxConstraintSources: Int = 16,
    /** 設計書「画像と大きさの上限」 */
    val maxConstraintsBytes: Int = 16 * 1024 * 1024,
    val maxMotionsBytes: Int = 16 * 1024 * 1024,
    /** motions.json の 1 つのモーションのフレームの数 */
    val maxMotionFrames: Int = 600,
    /** motions.json のモーションの数（状態・手の形・寝姿勢を合わせて） */
    val maxMotions: Int = 64,
    // ---- 変換シェーダー（設計書「変換シェーダー」）
    val maxShadersBytes: Int = 16 * 1024 * 1024,
    /** shaders/<番号>.glsl の 1 つの大きさ（SELESTIA の lilToon で 125〜180 KB） */
    val maxShaderSourceBytes: Int = 2 * 1024 * 1024,
    /** shaders/<番号>.glsl の合計の大きさ（SELESTIA で 7.9 MB） */
    val maxShaderSourcesBytes: Long = 64L * 1024 * 1024,
    /** shaders/<番号>.glsl の数 */
    val maxShaderSources: Int = 1024,
    val maxShaderPrograms: Int = 512,
    /** 1 つのプログラムのパスの数（lilToon は主なパス・輪郭線・2 パスの半透明の裏で、多くて 2） */
    val maxShaderPasses: Int = 4,
    /** 1 つのマテリアルの値の数（SELESTIA の lilToon で、1 つのパスの uniform は多くて 223 個） */
    val maxShaderValues: Int = 2048,
    /** 1 つのプログラムのテクスチャの欄の数（lilToonMultiOutline で 57 個） */
    val maxShaderTextures: Int = 256,
    /** sounds.json の大きさ */
    val maxSoundsBytes: Int = 1024 * 1024,
    /** 音を鳴らす場所（AudioSource）の数 */
    val maxSoundSources: Int = 128,
    /** sounds/<番号>.wav の数 */
    val maxSoundClips: Int = 128,
    /** sounds/<番号>.wav の 1 つの大きさ（44.1 kHz・1 チャンネルの IMA ADPCM は 1 秒 約 22 KB なので、12 分ほど） */
    val maxSoundClipBytes: Int = 16 * 1024 * 1024,
    /** sounds/<番号>.wav の合計の大きさ */
    val maxSoundClipsBytes: Long = 64L * 1024 * 1024,
    /** particles.json の大きさ */
    val maxParticlesBytes: Int = 1024 * 1024,
    /** パーティクル（ParticleSystem）の数 */
    val maxParticleSystems: Int = 128,
    /** 1 つのパーティクルの maxParticles（同時にある粒の数）。Mod はアバターごとの上限（設定）でさらに絞る */
    val maxParticlesPerSystem: Int = 100_000,
    /** 1 つのパーティクルのバーストの数 */
    val maxParticleBursts: Int = 64,
    /** パーティクルのグラデーションの色と透明度のキーの数（それぞれ。Unity と同じ） */
    val maxGradientKeys: Int = 8,
) {
    companion object {
        val DEFAULT = KeshinLimits()
    }
}

/** 形式違反や上限超えのときに投げる。メッセージはログやチャットにそのまま出せる。 */
class KeshinFormatException(message: String) : Exception(message)

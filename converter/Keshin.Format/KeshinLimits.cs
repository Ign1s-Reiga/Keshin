namespace Keshin.Format
{
    /// <summary>
    /// `.keshin` の上限（設計書「上限の案」と「画像と大きさの上限」）。既定値は読む側（Kotlin の KeshinLimits）と同じ。
    /// サーバー設定で変えられるので、書き出す前の検査では既定値を使う。
    /// </summary>
    public sealed class KeshinLimits
    {
        public static readonly KeshinLimits Default = new KeshinLimits();

        public int MaxFileBytes { get; set; } = 100 * 1024 * 1024;
        public int MaxTriangles { get; set; } = 70_000;

        /// <summary>ギミックで出す衣装も含む（設計書「ギミックの作り方」）</summary>
        public int MaxVertices { get; set; } = 1_000_000;

        /// <summary>差し替え用のマテリアルも含む</summary>
        public int MaxMaterials { get; set; } = 512;

        /// <summary>プリミティブ（物体×マテリアル枠）の数</summary>
        public int MaxMeshes { get; set; } = 512;

        /// <summary>骨にするノードの数（どれかのスキンの骨になっているノード）。骨はノードなので、ギミックで出す衣装の骨も入るようノードの上限と同じにした</summary>
        public int MaxBones { get; set; } = 4096;

        public int MaxTextures { get; set; } = 512;
        public int MaxTextureSize { get; set; } = 2048;

        /// <summary>全テクスチャを RGBA で展開したときのメモリの合計</summary>
        public long MaxTextureMemoryBytes { get; set; } = 256L * 1024 * 1024;

        public int MaxMorphs { get; set; } = 2048;

        /// <summary>シェイプキーの差分を持つ頂点（位置・法線・接線のどれかの差分がちょうど 0 でないもの）の数。シェイプキーごとに数えた合計</summary>
        public long MaxMorphVertices { get; set; } = 4_000_000;
        public int MaxSpringChains { get; set; } = 512;
        public int MaxParameters { get; set; } = 256;
        public int MaxClips { get; set; } = 512;
        public int MaxTracksPerClip { get; set; } = 512;
        public int MaxKeysPerTrack { get; set; } = 4096;
        public int MaxLayers { get; set; } = 256;
        public int MaxStatesPerLayer { get; set; } = 256;
        public int MaxTransitions { get; set; } = 64;
        public int MaxMenus { get; set; } = 128;
        public int MaxIcons { get; set; } = 128;
        public int MaxIconSize { get; set; } = 256;
        public int MaxStringBytes { get; set; } = 256;
        public int MaxNodes { get; set; } = 4096;

        /// <summary>展開した tar 全体</summary>
        public long MaxExtractedBytes { get; set; } = 1024L * 1024 * 1024;

        public int MaxManifestBytes { get; set; } = 64 * 1024;

        /// <summary>シェイプキーの多いアバターは model.glb だけで 200 MB を超える</summary>
        public int MaxModelBytes { get; set; } = 512 * 1024 * 1024;

        public int MaxGimmickBytes { get; set; } = 16 * 1024 * 1024;

        /// <summary>設計書に値がないので、gimmick.json と同じにした（読む側と同じ）</summary>
        public int MaxSpringsBytes { get; set; } = 16 * 1024 * 1024;

        public int MaxConstraintsBytes { get; set; } = 16 * 1024 * 1024;

        public int MaxMotionsBytes { get; set; } = 16 * 1024 * 1024;

        /// <summary>motions.json の 1 つのモーションのフレームの数</summary>
        public int MaxMotionFrames { get; set; } = 600;

        /// <summary>motions.json のモーションの数（状態・手の形・寝姿勢を合わせて）</summary>
        public int MaxMotions { get; set; } = 64;

        // ---- 変換シェーダー（設計書「変換シェーダー」。読む側と同じ）
        public int MaxShadersBytes { get; set; } = 16 * 1024 * 1024;

        /// <summary>shaders/&lt;番号&gt;.glsl の 1 つの大きさ（SELESTIA の lilToon で 125〜180 KB）</summary>
        public int MaxShaderSourceBytes { get; set; } = 2 * 1024 * 1024;

        /// <summary>shaders/&lt;番号&gt;.glsl の合計の大きさ（SELESTIA で 7.9 MB）</summary>
        public long MaxShaderSourcesBytes { get; set; } = 64L * 1024 * 1024;

        /// <summary>shaders/&lt;番号&gt;.glsl の数</summary>
        public int MaxShaderSources { get; set; } = 1024;

        public int MaxShaderPrograms { get; set; } = 512;

        /// <summary>1 つのプログラムのパスの数</summary>
        public int MaxShaderPasses { get; set; } = 4;

        /// <summary>1 つのマテリアルの値の数</summary>
        public int MaxShaderValues { get; set; } = 2048;

        /// <summary>1 つのプログラムのテクスチャの欄の数（lilToonMultiOutline で 57 個）</summary>
        public int MaxShaderTextures { get; set; } = 256;

        /// <summary>画像 1 枚のファイル（テクスチャ・透明度・アイコン）</summary>
        public int MaxImageFileBytes { get; set; } = 32 * 1024 * 1024;

        public int MaxExpressions { get; set; } = 64;
        public int MaxMenuControls { get; set; } = 16;
        public int MaxConditions { get; set; } = 16;
        /// <summary>ブレンドツリー 1 つの子（VRCFury などがトグルをまとめたダイレクトのブレンドツリーは子が多い）</summary>
        public int MaxBlendChildren { get; set; } = 256;

        /// <summary>ブレンドツリーの入れ子の深さ（いちばん上のブレンドツリーが 1）</summary>
        public int MaxBlendDepth { get; set; } = 8;

        /// <summary>状態 1 つの motion の中の、アニメーションとブレンドツリーの数</summary>
        public int MaxBlendMotions { get; set; } = 1024;
        public int MaxSubParameters { get; set; } = 4;
        public int MaxColliders { get; set; } = 256;
        public int MaxGlobalColliders { get; set; } = 4;
        public int MaxConstraints { get; set; } = 256;
        public int MaxConstraintSources { get; set; } = 16;

        /// <summary>sounds.json の大きさ</summary>
        public int MaxSoundsBytes { get; set; } = 1024 * 1024;

        /// <summary>音を鳴らす場所（AudioSource）の数</summary>
        public int MaxSoundSources { get; set; } = 128;

        /// <summary>sounds/&lt;番号&gt;.wav の数</summary>
        public int MaxSoundClips { get; set; } = 128;

        /// <summary>sounds/&lt;番号&gt;.wav の 1 つの大きさ（44.1 kHz・1 チャンネルの IMA ADPCM は 1 秒 約 22 KB なので、12 分ほど）</summary>
        public int MaxSoundClipBytes { get; set; } = 16 * 1024 * 1024;

        /// <summary>sounds/&lt;番号&gt;.wav の合計の大きさ</summary>
        public long MaxSoundClipsBytes { get; set; } = 64L * 1024 * 1024;

        /// <summary>particles.json の大きさ</summary>
        public int MaxParticlesBytes { get; set; } = 1024 * 1024;

        /// <summary>パーティクル（ParticleSystem）の数</summary>
        public int MaxParticleSystems { get; set; } = 128;

        /// <summary>1 つのパーティクルの maxParticles（同時にある粒の数）。Mod はアバターごとの上限（設定）でさらに絞る</summary>
        public int MaxParticlesPerSystem { get; set; } = 100_000;

        /// <summary>1 つのパーティクルのバーストの数</summary>
        public int MaxParticleBursts { get; set; } = 64;

        /// <summary>パーティクルのグラデーションの色と透明度のキーの数（それぞれ。Unity と同じ）</summary>
        public int MaxGradientKeys { get; set; } = 8;
    }
}

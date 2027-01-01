using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using Keshin.Format;
using Keshin.Format.Images;
using Keshin.Format.Import;
using Keshin.Format.Writing;
using UnityEngine;
using K = Keshin.Format.Model;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>書き出せないときに投げる。メッセージはそのまま利用者に見せる</summary>
    public sealed class ExportException : Exception
    {
        public ExportException(string message) : base(message)
        {
        }
    }

    public sealed class ExportSettings
    {
        public string Name { get; set; } = "";
        public string Author { get; set; } = "";

        /// <summary>元アバターの利用規約を確認したと申告したか</summary>
        public bool LicenseConfirmed { get; set; }

        /// <summary>基準身長（m）。null なら初期姿勢でのメッシュの高さ</summary>
        public float? Height { get; set; }

        /// <summary>真ならテクスチャを PNG で書く（大きくなるが劣化しない）。偽なら JPEG（透明度は別の PNG）</summary>
        public bool Png { get; set; }

        /// <summary>真なら、受け取る側で上げられる上限を超えても書き出す（超えたものは <see cref="ExportResult.OverLimits"/> に入る）</summary>
        public bool AllowOverLimits { get; set; }

        /// <summary>テクスチャを RGBA で展開したときのメモリの予算（MiB）。超えるなら大きい画像から縮める</summary>
        public int TextureMemoryMiB { get; set; } = (int)(KeshinLimits.Default.MaxTextureMemoryBytes / (1024 * 1024));

        /// <summary>真なら FX レイヤー・表情メニュー・パラメーターをギミックとして入れ、FX で出せる隠れた衣装も入れる</summary>
        public bool Gimmick { get; set; } = true;

        /// <summary>枠ごとのモーション（<see cref="MotionSlots"/> の番号）。null の枠は Mod に同梱したものを使う</summary>
        public AnimationClip?[] Motions { get; set; } = new AnimationClip?[MotionSlots.Count];

        /// <summary>真ならマテリアルのシェーダーを変換して入れる（設計書「変換シェーダー」。変換できないマテリアルは Mod 独自で描く）</summary>
        public bool ConvertShaders { get; set; } = true;
    }

    public sealed class ExportResult
    {
        public ExportResult(byte[] file, K.Avatar avatar, List<string> warnings, List<string> overLimits)
        {
            File = file;
            Avatar = avatar;
            Warnings = warnings;
            OverLimits = overLimits;
        }

        public byte[] File { get; }
        public K.Avatar Avatar { get; }
        public List<string> Warnings { get; }
        public List<string> OverLimits { get; }

        public int Triangles => Avatar.Meshes.Sum(m => m.Primitives.Sum(p => p.Indices.Length / 3));
        public int Vertices => Avatar.Meshes.Sum(m => m.Primitives.Sum(p => p.VertexCount));
    }

    /// <summary>
    /// アバターを `.keshin` にする（設計書「変換の流れ（Unity アドオン）」）。
    /// 複製を作り、NDMF が入っていれば組み立て処理を走らせ、複製から読んで書き、最後に複製を消す。元のアバターには触らない
    /// </summary>
    public static class KeshinExporter
    {
        public static ExportResult Export(GameObject avatar, ExportSettings settings)
        {
            var warnings = new List<string>();
            var clone = Object.Instantiate(avatar);
            clone.name = avatar.name;
            clone.SetActive(true);
            var ndmf = false;
            try
            {
                ndmf = Ndmf.Process(clone, warnings);
                var fx = settings.Gimmick ? new FxScan(clone) : null;
                var reader = new AvatarReader(clone, warnings, fx);
                reader.Read();
                var a = reader.Avatar;
                a.Meta.Name = settings.Name.Length > 0 ? settings.Name : avatar.name;
                a.Meta.Author = settings.Author;
                a.Meta.Source = "unity";
                a.Meta.LicenseConfirmed = settings.LicenseConfirmed;

                Func<GameObject, bool>? canShow = fx != null ? fx.CanShow : null;
                Func<Behaviour, bool>? canEnable = fx != null ? fx.CanEnable : null;
                var physBones = new List<MonoBehaviour>();
                var physBoneColliders = new List<MonoBehaviour>();
                var springOf = new Dictionary<Behaviour, int>();
                var colliderOf = new Dictionary<Behaviour, int>();
                Run(() =>
                {
                    var map = UnitySprings.Apply(UnitySprings.Parse(ComponentTrees.Springs(clone, canShow, canEnable, physBones, physBoneColliders), "PhysBone"), a, reader.Find, warnings, out var colliders);
                    for (var i = 0; i < map.Length; i++) if (map[i] >= 0) springOf[physBones[i]] = map[i];
                    for (var i = 0; i < colliders.Length; i++) if (colliders[i] >= 0) colliderOf[physBoneColliders[i]] = colliders[i];
                });
                var constraintComponents = new List<Behaviour>();
                var constraintOf = new Dictionary<Behaviour, UnityConstraints.Placed>();
                Run(() =>
                {
                    var placed = UnityConstraints.Apply(UnityConstraints.Parse(ComponentTrees.Constraints(clone, canShow, canEnable, constraintComponents), "コンストレイント"), a, reader.Find, warnings);
                    for (var i = 0; i < placed.Length; i++) constraintOf[constraintComponents[i]] = placed[i];
                });
                var soundOf = UnitySounds.Apply(clone, reader, canShow, canEnable, warnings);
                var particleOf = UnityParticles.Apply(clone, reader, fx, warnings);

                // FX のクリップが揺れもの・コンストレイント・音・パーティクルの有効を切り替えるので、それらを読んでから作る
                IReadOnlyList<PoseSource> poses = Array.Empty<PoseSource>();
                if (fx != null && (fx.Fx != null || fx.Menu != null)) poses = GimmickBuilder.Build(fx, reader, springOf, colliderOf, constraintOf, soundOf, particleOf, warnings);

                if (settings.Motions.Any(m => m != null)) MotionBaker.Bake(clone, reader, settings.Motions, warnings);
                if (fx != null) HandShapeBaker.Bake(clone, reader, fx, warnings);
                PoseBaker.Bake(clone, reader, poses, warnings);

                var shaders = settings.ConvertShaders ? ShaderConverter.Convert(reader, settings.Png, warnings) : null;
                KeepTangentsForConvertedShaders(a);
                Images(reader, settings.Png, settings.TextureMemoryMiB, warnings);
                shaders?.FillTexelSizes();
                var height = settings.Height ?? K.AvatarGeometry.RestHeight(a);
                if (!(height > 0f)) throw new ExportException("初期姿勢でのメッシュの高さが 0 なので、基準身長を決められません。基準身長を入れてください");
                a.Meta.BaseHeight = height;

                K.UnusedMorphs.Drop(a, warnings);
                var overLimits = new List<string>();
                var file = KeshinWriter.Write(a, overLimits: settings.AllowOverLimits ? overLimits : null);
                return new ExportResult(file, a, warnings, overLimits);
            }
            finally
            {
                Object.DestroyImmediate(clone);
                if (ndmf) Ndmf.Clean();
            }
        }

        private static void Run(Action read)
        {
            try
            {
                read();
            }
            catch (ImportException e)
            {
                throw new ExportException(e.Message);
            }
        }

        /// <summary>
        /// 接線は変換シェーダーだけが使う（lilToon の法線マップは Unity の接線で計算する）。変換シェーダーのマテリアルを使うことのある
        /// プリミティブ（最初のマテリアルか、ギミックで差し替えるマテリアルのどれかが変換シェーダー）にだけ残す
        /// </summary>
        private static void KeepTangentsForConvertedShaders(K.Avatar a)
        {
            var converted = new HashSet<int>(a.Shaders.Materials.Keys);
            var keep = new HashSet<(int Mesh, int Primitive)>();
            for (var m = 0; m < a.Meshes.Count; m++)
            {
                for (var p = 0; p < a.Meshes[m].Primitives.Count; p++) if (converted.Contains(a.Meshes[m].Primitives[p].Material)) keep.Add((m, p));
            }
            foreach (var clip in a.Gimmick.Clips)
            {
                foreach (var t in clip.Tracks)
                {
                    if (t.Kind != K.TrackKind.Material || t.Node < 0 || t.Node >= a.Nodes.Count || a.Nodes[t.Node].Mesh < 0) continue;
                    if (t.Materials.Any(converted.Contains)) keep.Add((a.Nodes[t.Node].Mesh, t.Slot));
                }
            }
            for (var m = 0; m < a.Meshes.Count; m++)
            {
                for (var p = 0; p < a.Meshes[m].Primitives.Count; p++)
                {
                    if (keep.Contains((m, p))) continue;
                    var prim = a.Meshes[m].Primitives[p];
                    prim.Tangents = null;
                    foreach (var t in prim.Morphs) t.Tangents = null;
                }
            }
        }

        /// <summary>
        /// テクスチャの画素を読み、1 辺の上限とメモリの予算に収めて符号化する（CLI の ImageProcessing と同じ決まり）。
        /// 衣装を全部入れると展開したテクスチャが数 GB になるので、大きさだけで縮め方を決め、画素は 1 枚ずつ読む。
        /// 予算は、Mod 独自が使う画像と変換シェーダーだけが使う画像とで別に数える（受け取る側の上限も別に数える）
        /// </summary>
        private static void Images(AvatarReader reader, bool png, int budgetMiB, List<string> warnings)
        {
            var codec = new UnityImageCodec();
            var limits = KeshinLimits.Default;
            var a = reader.Avatar;
            var shaderOnly = a.Shaders.OnlyImages(a.Materials.SelectMany(m => m.UsedImages));
            var fitted = new (int Width, int Height)[reader.Textures.Count];
            foreach (var group in new[] { false, true })
            {
                var indices = Enumerable.Range(0, reader.Textures.Count).Where(i => shaderOnly.Contains(i) == group).ToList();
                var sizes = indices.Select(i => (reader.Textures[i].Width, reader.Textures[i].Height)).ToList();
                var fit = ImageBudget.Fit(sizes, limits.MaxTextureSize, Math.Max(1, budgetMiB) * 1024L * 1024L);
                for (var k = 0; k < indices.Count; k++) fitted[indices[k]] = fit[k];
            }
            var resized = new List<string>();
            var resizedShader = new List<string>();
            for (var i = 0; i < reader.Textures.Count; i++)
            {
                var image = reader.Textures[i].Read();
                if (fitted[i] != (image.Width, image.Height))
                {
                    (shaderOnly.Contains(i) ? resizedShader : resized).Add($"「{reader.Textures[i].Name}」{image.Width}×{image.Height}→{fitted[i].Width}×{fitted[i].Height}");
                    image = ImageResize.Downscale(image, fitted[i].Width, fitted[i].Height);
                }
                reader.Avatar.Images.Add(ImageEncoder.Encode(codec, image, png || reader.PngImages.Contains(i) ? K.ImageFormat.Png : K.ImageFormat.Jpeg));
            }
            if (resized.Count > 0) warnings.Add($"テクスチャ {resized.Count} 枚を縮めました（{string.Join("、", resized.Take(3))}{(resized.Count > 3 ? " など" : "")}）");
            if (resizedShader.Count > 0) warnings.Add($"変換シェーダーだけが使うテクスチャ {resizedShader.Count} 枚を縮めました（{string.Join("、", resizedShader.Take(3))}{(resizedShader.Count > 3 ? " など" : "")}）");
        }
    }

    /// <summary>NDMF（Modular Avatar などの組み立て処理）が入っていれば、型を名前で探して呼ぶ</summary>
    internal static class Ndmf
    {
        private const string ProcessorType = "nadena.dev.ndmf.AvatarProcessor";

        private static Type? Processor() => AppDomain.CurrentDomain.GetAssemblies().Select(a => a.GetType(ProcessorType, false)).FirstOrDefault(t => t != null);

        /// <summary>組み立て処理を走らせたら真</summary>
        public static bool Process(GameObject clone, List<string> warnings)
        {
            var type = Processor();
            var method = type?.GetMethod("ProcessAvatar", BindingFlags.Public | BindingFlags.Static, null, new[] { typeof(GameObject) }, null);
            if (method == null) return false;
            try
            {
                method.Invoke(null, new object[] { clone });
                return true;
            }
            catch (TargetInvocationException e)
            {
                warnings.Add($"NDMF の組み立て処理で問題がありました（組み立て前の形で読みます）: {e.InnerException?.Message ?? e.Message}");
                return true;
            }
        }

        public static void Clean()
        {
            Processor()?.GetMethod("CleanTemporaryAssets", BindingFlags.Public | BindingFlags.Static, null, Type.EmptyTypes, null)?.Invoke(null, null);
        }
    }
}

using System;
using System.Collections.Generic;
using System.Linq;
using UnityEngine;
using K = Keshin.Format.Model;
using N = System.Numerics;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>
    /// アバター（書き出し用の複製）の Transform・メッシュ・スキン・マテリアル・Humanoid の対応を、Keshin.Format の <see cref="K.Avatar"/> にする
    /// （設計書「Unity アドオンが読むもの」）。テクスチャはここでは番号を振るだけで、画素は <see cref="KeshinExporter"/> が読む。
    /// <list type="bullet">
    /// <item>ノードは根の子から深さ優先。根そのものはノードにしない（根の向きと位置は使わない）。EditorOnly のタグの物体は下の階層ごと入れない（VRChat も入れない）</item>
    /// <item>無効か隠れている描画（Renderer）は、FX のクリップで出せるもの（<see cref="FxScan.CanDraw"/>）だけ入れる</item>
    /// <item>メッシュはサブメッシュごとに、使っている頂点だけを持つプリミティブにする。シェイプキーは最後のフレームを使う</item>
    /// </list>
    /// </summary>
    internal sealed class AvatarReader
    {
        private readonly Transform root;
        private readonly List<string> warnings;
        private readonly FxScan? fx;
        private readonly Dictionary<Material, (int Index, MaterialInfo Info)> materials = new Dictionary<Material, (int, MaterialInfo)>();
        private readonly Dictionary<string, int> textureIndex = new Dictionary<string, int>();

        public AvatarReader(GameObject root, List<string> warnings, FxScan? fx = null)
        {
            this.root = root.transform;
            this.warnings = warnings;
            this.fx = fx;
        }

        public K.Avatar Avatar { get; } = new K.Avatar();

        /// <summary>ノードの番号順の Transform</summary>
        public List<Transform> Transforms { get; } = new List<Transform>();

        public Dictionary<Transform, int> NodeOf { get; } = new Dictionary<Transform, int>();

        /// <summary>画像の番号順の、画像のもと（<see cref="K.Avatar.Images"/> はこの順に入れる）</summary>
        public List<TextureSource> Textures { get; } = new List<TextureSource>();

        /// <summary>設定によらず PNG で書く画像の番号（変換シェーダーの法線マップなど）</summary>
        public HashSet<int> PngImages { get; } = new HashSet<int>();

        /// <summary>入れたマテリアルの、番号順の Unity のマテリアルと読んだもの</summary>
        public List<(Material Unity, int Index, MaterialInfo Info)> MaterialList => materials.Select(e => (e.Key, e.Value.Index, e.Value.Info)).OrderBy(e => e.Index).ToList();

        /// <summary>骨の道筋（<see cref="TransformPaths"/>）からノードの番号</summary>
        public Dictionary<string, int> NodeByPath { get; } = new Dictionary<string, int>();

        /// <summary>入れたメッシュの描画ごとの、サブメッシュの番号からプリミティブの番号（そのメッシュの中の位置。入れなかったサブメッシュは -1）</summary>
        public Dictionary<Renderer, int[]> PrimitiveOfSubmesh { get; } = new Dictionary<Renderer, int[]>();

        /// <summary>入れたメッシュの描画ごとの、シェイプキーの最後のフレームの重み（Unity の値をこれで割ると 0～1 になる）</summary>
        public Dictionary<Renderer, float[]> MorphFrameWeights { get; } = new Dictionary<Renderer, float[]>();

        /// <summary>入れたメッシュのうち、最初は隠れているか無効だったもの（FX のクリップで出す）</summary>
        public List<Renderer> GimmickRenderers { get; } = new List<Renderer>();

        public void Read()
        {
            foreach (Transform c in root) Walk(c, -1);
            foreach (var t in Transforms)
            {
                var path = TransformPaths.Of(t, root);
                if (path != null) NodeByPath[path] = NodeOf[t];
            }
            Meshes();
            Humanoid();
        }

        /// <summary>道筋からノードの番号。見つからなければ -1（揺れもの・コンストレイントの読み込みに渡す）</summary>
        public int Find(string path) => NodeByPath.TryGetValue(path, out var i) ? i : -1;

        // ------------------------------------------------------------ ノード

        private void Walk(Transform t, int parent)
        {
            if (t.CompareTag("EditorOnly")) return;
            var i = Avatar.Nodes.Count;
            Avatar.Nodes.Add(new K.Node(t.name)
            {
                Translation = UnitySpace.Position(t.localPosition),
                Rotation = UnitySpace.Rotation(t.localRotation),
                Scale = UnitySpace.Scale(t.localScale),
            });
            Transforms.Add(t);
            NodeOf[t] = i;
            if (parent >= 0) Avatar.Nodes[parent].Children.Add(i);
            foreach (Transform c in t) Walk(c, i);
        }

        // ------------------------------------------------------------ メッシュ

        private void Meshes()
        {
            var hidden = new List<string>();
            foreach (var r in root.GetComponentsInChildren<Renderer>(true))
            {
                if (!(r is SkinnedMeshRenderer) && !(r is MeshRenderer)) continue;
                if (!NodeOf.TryGetValue(r.transform, out var node)) continue;
                var mesh = r is SkinnedMeshRenderer smr ? smr.sharedMesh : r.GetComponent<MeshFilter>()?.sharedMesh;
                if (mesh == null) continue;
                var shown = r.enabled && r.gameObject.activeInHierarchy;
                if (!shown && (fx == null || !fx.CanDraw(r)))
                {
                    hidden.Add(r.name);
                    continue;
                }
                if (ReadMesh(r, mesh, node) && !shown) GimmickRenderers.Add(r);
            }
            if (hidden.Count > 0) warnings.Add($"無効か隠れているメッシュ {hidden.Count} 個は、FX のクリップで出せないので入れませんでした（{Names(hidden)}）");
        }

        /// <summary>メッシュを入れたら真（三角形が 1 つも無ければ入れない）</summary>
        private bool ReadMesh(Renderer r, Mesh mesh, int node)
        {
            var n = mesh.vertexCount;
            var positions = mesh.vertices;
            var normals = mesh.normals;
            if (normals.Length != n)
            {
                var copy = Object.Instantiate(mesh);
                copy.RecalculateNormals();
                normals = copy.normals;
                Object.DestroyImmediate(copy);
            }
            var uv0 = mesh.uv;
            if (uv0.Length != n) uv0 = new Vector2[n];
            // 接線は変換シェーダーのためだけに読む（使わないプリミティブの分は書き出す前に外す。KeshinExporter）
            var tangents = mesh.tangents;
            var hasTangents = tangents.Length == n;
            var uv1 = mesh.uv2;
            var hasUv1 = uv1.Length == n;
            var colors = mesh.colors;
            var hasColors = colors.Length == n;

            // スキン（同じ骨が 2 回出てくれば 1 つにまとめる）
            var skinIndex = -1;
            BoneWeight[]? boneWeights = null;
            int[]? jointOf = null;
            var smr = r as SkinnedMeshRenderer;
            if (smr != null && smr.bones.Length > 0)
            {
                var bones = smr.bones;
                var bind = mesh.bindposes;
                if (bind.Length != bones.Length)
                {
                    warnings.Add($"メッシュ「{r.name}」の骨の数（{bones.Length}）と bindposes の数（{bind.Length}）が違うので、骨で動かしません");
                }
                else
                {
                    var skin = new K.Skin();
                    var joints = new Dictionary<int, int>();
                    jointOf = new int[bones.Length];
                    var missing = 0;
                    var outside = 0;
                    for (var b = 0; b < bones.Length; b++)
                    {
                        var t = bones[b];
                        if (t == null || !NodeOf.TryGetValue(t, out var boneNode))
                        {
                            if (t == null) missing++;
                            else outside++;
                            boneNode = node;
                        }
                        if (!joints.TryGetValue(boneNode, out var j))
                        {
                            j = skin.Joints.Count;
                            skin.Joints.Add(boneNode);
                            skin.InverseBindMatrices.Add(UnitySpace.Matrix(bind[b]));
                            joints[boneNode] = j;
                        }
                        jointOf[b] = j;
                    }
                    if (missing > 0) warnings.Add($"メッシュ「{r.name}」の骨のうち、参照が空の {missing} 本は、メッシュの物体に付けました");
                    if (outside > 0) warnings.Add($"メッシュ「{r.name}」の骨のうち、アバターの外か EditorOnly の下にある {outside} 本は、メッシュの物体に付けました");
                    Avatar.Skins.Add(skin);
                    skinIndex = Avatar.Skins.Count - 1;
                    boneWeights = mesh.boneWeights;
                    if (boneWeights.Length != n) throw new ExportException($"メッシュ「{r.name}」の骨の重みの数が頂点数と違います");
                }
            }

            // シェイプキー（最後のフレーム）
            var shapeCount = mesh.blendShapeCount;
            var shapePositions = new Vector3[shapeCount][];
            var shapeNormals = new Vector3[shapeCount][];
            var shapeTangents = new Vector3[shapeCount][];
            var frameWeights = new float[shapeCount];
            var k = new K.Mesh();
            var multiFrame = 0;
            for (var s = 0; s < shapeCount; s++)
            {
                var last = mesh.GetBlendShapeFrameCount(s) - 1;
                if (last > 0) multiFrame++;
                shapePositions[s] = new Vector3[n];
                shapeNormals[s] = new Vector3[n];
                shapeTangents[s] = new Vector3[n];
                mesh.GetBlendShapeFrameVertices(s, last, shapePositions[s], shapeNormals[s], shapeTangents[s]);
                k.MorphNames.Add(mesh.GetBlendShapeName(s));
                var frameWeight = mesh.GetBlendShapeFrameWeight(s, last);
                frameWeights[s] = frameWeight;
                k.MorphWeights.Add(smr != null && frameWeight > 0f ? Mathf.Clamp01(smr.GetBlendShapeWeight(s) / frameWeight) : 0f);
            }
            if (multiFrame > 0) warnings.Add($"メッシュ「{r.name}」のシェイプキー {multiFrame} 個は複数のフレームを持つので、最後のフレームだけを使います");
            var normalsUsed = new bool[shapeCount];
            var tangentsUsed = new bool[shapeCount];
            for (var s = 0; s < shapeCount; s++)
            {
                normalsUsed[s] = shapeNormals[s].Any(v => v != Vector3.zero);
                tangentsUsed[s] = hasTangents && shapeTangents[s].Any(v => v != Vector3.zero);
            }

            var mats = r.sharedMaterials;
            var skippedSubmeshes = 0;
            var primitiveOf = new int[mesh.subMeshCount];
            for (var sub = 0; sub < mesh.subMeshCount; sub++)
            {
                primitiveOf[sub] = -1;
                if (mesh.GetTopology(sub) != MeshTopology.Triangles || sub >= mats.Length)
                {
                    skippedSubmeshes++;
                    continue;
                }
                var tris = mesh.GetTriangles(sub);
                if (tris.Length == 0) continue;
                var material = MaterialOf(mats[sub]);

                // 使っている頂点だけに詰め、三角形の並びを逆にする（X を反転するので表裏を保つため）
                var local = new Dictionary<int, int>();
                var used = new List<int>();
                int Local(int v)
                {
                    if (local.TryGetValue(v, out var l)) return l;
                    l = used.Count;
                    used.Add(v);
                    local[v] = l;
                    return l;
                }
                var indices = new int[tris.Length];
                for (var i = 0; i < tris.Length; i += 3)
                {
                    indices[i] = Local(tris[i]);
                    indices[i + 1] = Local(tris[i + 2]);
                    indices[i + 2] = Local(tris[i + 1]);
                }

                var m = used.Count;
                var scale = material.Info?.Scale ?? Vector2.one;
                var offset = material.Info?.Offset ?? Vector2.zero;
                var p = new K.Primitive
                {
                    Material = material.Index,
                    Positions = new N.Vector3[m],
                    Normals = new N.Vector3[m],
                    Uv0 = new N.Vector2[m],
                    Uv1 = hasUv1 ? new N.Vector2[m] : null,
                    Colors = hasColors ? new N.Vector4[m] : null,
                    Tangents = hasTangents ? new N.Vector4[m] : null,
                    Indices = indices,
                };
                for (var i = 0; i < m; i++)
                {
                    var v = used[i];
                    p.Positions[i] = UnitySpace.Position(positions[v]);
                    p.Normals[i] = UnitySpace.Position(normals[v]);
                    var uv = Vector2.Scale(uv0[v], scale) + offset;
                    p.Uv0[i] = new N.Vector2(uv.x, 1f - uv.y);
                    if (p.Uv1 != null) p.Uv1[i] = new N.Vector2(uv1[v].x, 1f - uv1[v].y);
                    if (p.Colors != null) p.Colors[i] = new N.Vector4(colors[v].r, colors[v].g, colors[v].b, colors[v].a);
                    if (p.Tangents != null)
                    {
                        // X を反転し、V を (1 − v) にするので、glTF の決まり（従接線 = cross(法線, 接線) × w）では w はそのままになる
                        var t = UnitySpace.Position(tangents[v]);
                        p.Tangents[i] = new N.Vector4(t, tangents[v].w < 0f ? -1f : 1f);
                    }
                }
                if (boneWeights != null && jointOf != null)
                {
                    p.Joints = new int[m * 4];
                    p.Weights = new float[m * 4];
                    for (var i = 0; i < m; i++)
                    {
                        var w = boneWeights[used[i]];
                        p.Joints[i * 4] = jointOf[w.boneIndex0];
                        p.Joints[i * 4 + 1] = jointOf[w.boneIndex1];
                        p.Joints[i * 4 + 2] = jointOf[w.boneIndex2];
                        p.Joints[i * 4 + 3] = jointOf[w.boneIndex3];
                        p.Weights[i * 4] = w.weight0;
                        p.Weights[i * 4 + 1] = w.weight1;
                        p.Weights[i * 4 + 2] = w.weight2;
                        p.Weights[i * 4 + 3] = w.weight3;
                    }
                }
                for (var s = 0; s < shapeCount; s++)
                {
                    var dp = new N.Vector3[m];
                    var dn = normalsUsed[s] ? new N.Vector3[m] : null;
                    var dt = tangentsUsed[s] ? new N.Vector3[m] : null;
                    for (var i = 0; i < m; i++)
                    {
                        dp[i] = UnitySpace.Position(shapePositions[s][used[i]]);
                        if (dn != null) dn[i] = UnitySpace.Position(shapeNormals[s][used[i]]);
                        if (dt != null) dt[i] = UnitySpace.Position(shapeTangents[s][used[i]]);
                    }
                    p.Morphs.Add(new K.MorphTarget(dp, dn, dt));
                }
                primitiveOf[sub] = k.Primitives.Count;
                k.Primitives.Add(p);
            }
            if (skippedSubmeshes > 0) warnings.Add($"メッシュ「{r.name}」のサブメッシュのうち、三角形でないかマテリアルの無い {skippedSubmeshes} 個は入れませんでした");
            if (k.Primitives.Count == 0) return false;
            Avatar.Meshes.Add(k);
            Avatar.Nodes[node].Mesh = Avatar.Meshes.Count - 1;
            Avatar.Nodes[node].Skin = skinIndex;
            PrimitiveOfSubmesh[r] = primitiveOf;
            MorphFrameWeights[r] = frameWeights;
            return true;
        }

        /// <summary>マテリアルの番号。初めてなら足す（差し替え先のマテリアルもこれで足す）。null なら -1</summary>
        public int MaterialIndex(Material? m) => MaterialOf(m).Index;

        private (int Index, MaterialInfo? Info) MaterialOf(Material? m)
        {
            if (m == null) return (-1, null);
            if (materials.TryGetValue(m, out var known)) return known;
            var info = MaterialReader.Read(m);
            if (info.MainTexture != null || info.AlphaMask != null) info.Material.Image = ImageOf(new TextureSource(info.MainTexture, info.AlphaMaskTexture, info.AlphaMask));
            if (info.EmissionTexture != null) info.Material.EmissiveImage = ImageOf(new TextureSource(info.EmissionTexture));
            warnings.AddRange(info.Warnings);
            Avatar.Materials.Add(info.Material);
            var entry = (Avatar.Materials.Count - 1, info);
            materials[m] = entry;
            return entry;
        }

        /// <summary>画像の番号。同じ画像になるものは 1 つにまとめ、初めてなら足す</summary>
        public int ImageOf(TextureSource source)
        {
            if (!textureIndex.TryGetValue(source.Key, out var image))
            {
                image = Textures.Count;
                Textures.Add(source);
                textureIndex[source.Key] = image;
            }
            return image;
        }

        // ------------------------------------------------------------ Humanoid

        /// <summary>Animator の Avatar の設定から（名前からの推測は使わない）。親指は Unity と VRM で名前が 1 つずれる</summary>
        private void Humanoid()
        {
            var animator = root.GetComponent<Animator>();
            if (animator == null || animator.avatar == null || !animator.isHuman) throw new ExportException("アバターの根に、Humanoid の Avatar を設定した Animator がありません");
            foreach (HumanBodyBones bone in Enum.GetValues(typeof(HumanBodyBones)))
            {
                if (bone == HumanBodyBones.LastBone) continue;
                var t = animator.GetBoneTransform(bone);
                if (t == null || !NodeOf.TryGetValue(t, out var node)) continue;
                if (!K.HumanBones.TryParse(VrmName(bone), out var k)) continue;
                Avatar.Humanoid[k] = node;
            }
        }

        /// <summary>Unity の Humanoid の骨の、VRM 1.0 での名前</summary>
        public static string VrmName(HumanBodyBones bone)
        {
            var key = bone.ToString();
            if (key.Contains("Thumb")) key = key.Replace("ThumbProximal", "ThumbMetacarpal").Replace("ThumbIntermediate", "ThumbProximal");
            return char.ToLowerInvariant(key[0]) + key.Substring(1);
        }

        public static string Names(List<string> names) => string.Join("、", names.Take(5).Select(x => $"「{x}」")) + (names.Count > 5 ? " など" : "");
    }
}

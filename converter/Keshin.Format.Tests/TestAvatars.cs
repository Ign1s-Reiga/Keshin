using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Tests;

/// <summary>テスト用の小さなアバター</summary>
internal static class TestAvatars
{
    /// <summary>
    /// 2 本の骨（0 番 root と、その子の 1 番 tip）と、根に置いた板（2 番 plate、スキン付き）。
    /// シェイプキー stretch、2 つ目の UV、頂点カラー、マテリアル 2 つ（トゥーンと影なし）。
    /// </summary>
    public static Avatar TwoBone()
    {
        var a = new Avatar();
        a.Meta.Name = "two-bone";
        a.Meta.BaseHeight = 2f;
        var root = new Node("root");
        root.Children.Add(1);
        a.Nodes.Add(root);
        a.Nodes.Add(new Node("tip") { Translation = new Vector3(0, 1, 0) });
        a.Nodes.Add(new Node("plate") { Mesh = 0, Skin = 0 });

        var skin = new Skin();
        skin.Joints.AddRange(new[] { 0, 1 });
        skin.InverseBindMatrices.Add(Matrix4x4.Identity);
        skin.InverseBindMatrices.Add(Matrix4x4.CreateTranslation(0, -1, 0));
        a.Skins.Add(skin);

        var prim = new Primitive
        {
            Material = 0,
            Positions = new[] { new Vector3(0, 0, 0), new Vector3(0, 2, 0), new Vector3(1, 0, 0) },
            Normals = new[] { Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitZ },
            Uv0 = new[] { new Vector2(0, 0), new Vector2(0, 1), new Vector2(1, 0) },
            Uv1 = new[] { new Vector2(0.5f, 0.5f), new Vector2(0.5f, 0.5f), new Vector2(0.5f, 0.5f) },
            Colors = new[] { new Vector4(1, 0, 0, 1), new Vector4(0, 1, 0, 1), new Vector4(0, 0, 1, 0.2f) },
            Joints = new[] { 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0 },
            Weights = new[] { 1f, 0, 0, 0, 1f, 0, 0, 0, 0.5f, 0.5f, 0, 0 },
            Indices = new[] { 0, 1, 2 },
        };
        prim.Morphs.Add(new MorphTarget(new[] { Vector3.Zero, new Vector3(0, 0.5f, 0), Vector3.Zero }));
        var mesh = new Mesh();
        mesh.Primitives.Add(prim);
        mesh.MorphNames.Add("stretch");
        mesh.MorphWeights.Add(0.25f);
        a.Meshes.Add(mesh);

        a.Materials.Add(new Material("body") { ShadeColor = new Vector3(0.5f, 0.4f, 0.6f), DoubleSided = true, AlphaMode = AlphaMode.Mask, AlphaCutoff = 0.3f });
        a.Materials.Add(new Material("unlit") { Shading = Shading.Unlit, BaseColor = new Vector4(1, 0, 0, 1) });
        return a;
    }
}

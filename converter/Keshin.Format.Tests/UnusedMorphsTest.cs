using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Tests;

public class UnusedMorphsTest
{
    /// <summary>
    /// 体（メッシュ 0 番。ノード 0 番と 1 番が同じメッシュを使う）にシェイプキー a・b・c、帽子（メッシュ 1 番、ノード 2 番）にシェイプキー x。
    /// 体は頂点 2 つで、接線を持つ。シェイプキーはどれも、頂点 1 番だけを動かす
    /// </summary>
    private static Avatar Build(float[] bodyWeights)
    {
        var a = new Avatar();
        a.Nodes.Add(new Node("body") { Mesh = 0 });
        a.Nodes.Add(new Node("body-copy") { Mesh = 0 });
        a.Nodes.Add(new Node("hat") { Mesh = 1 });

        var body = new Primitive
        {
            Positions = new[] { Vector3.Zero, new Vector3(1, 0, 0) },
            Normals = new[] { Vector3.UnitZ, Vector3.UnitZ },
            Tangents = new[] { new Vector4(1, 0, 0, -1), new Vector4(1, 0, 0, -1) },
            Uv0 = new Vector2[2],
            Indices = new[] { 0, 1, 0 },
        };
        foreach (var d in new[] { 1f, 2f, 3f })
        {
            body.Morphs.Add(new MorphTarget(new[] { Vector3.Zero, new Vector3(0, d, 0) }, new[] { Vector3.Zero, new Vector3(d, 0, 0) }) { Tangents = new[] { Vector3.Zero, new Vector3(0, 0, d) } });
        }
        var bodyMesh = new Mesh();
        bodyMesh.Primitives.Add(body);
        bodyMesh.MorphNames.AddRange(new[] { "a", "b", "c" });
        bodyMesh.MorphWeights.AddRange(bodyWeights);
        a.Meshes.Add(bodyMesh);

        var hat = new Primitive
        {
            Positions = new[] { Vector3.Zero },
            Normals = new[] { Vector3.UnitY },
            Uv0 = new Vector2[1],
            Indices = new[] { 0, 0, 0 },
        };
        hat.Morphs.Add(new MorphTarget(new[] { Vector3.UnitY }));
        var hatMesh = new Mesh();
        hatMesh.Primitives.Add(hat);
        hatMesh.MorphNames.Add("x");
        a.Meshes.Add(hatMesh);
        return a;
    }

    private static Track Morph(int node, int morph) => new Track(TrackKind.Morph, node, new[] { 0f, 1f, 0f, 0f }) { Morph = morph };

    [Fact]
    public void DropsShapeKeysThatNoAnimationMovesAndRenumbersTheRest()
    {
        var a = Build(new[] { 0f, 0f, 0f });
        var clip = new AnimClip("smile", 1f);
        var c = Morph(0, 2);
        var x = Morph(2, 0);
        clip.Tracks.Add(c);
        clip.Tracks.Add(x);
        a.Gimmick.Clips.Add(clip);

        var r = UnusedMorphs.Drop(a);

        Assert.Equal((2, 0), (r.Dropped, r.Baked));
        Assert.Equal(new[] { "c" }, a.Meshes[0].MorphNames);
        Assert.Equal(new[] { 0f }, a.Meshes[0].MorphWeights);
        var body = a.Meshes[0].Primitives[0];
        Assert.Single(body.Morphs);
        Assert.Equal(new Vector3(0, 3, 0), body.Morphs[0].Positions[1]);
        Assert.Equal(0, c.Morph);
        // 帽子のシェイプキーは使われているので、そのまま
        Assert.Equal(new[] { "x" }, a.Meshes[1].MorphNames);
        Assert.Equal(0, x.Morph);
        // 重みが 0 のものは焼き込まないので、頂点は変わらない
        Assert.Equal(new Vector3(1, 0, 0), body.Positions[1]);
    }

    [Fact]
    public void BakesTheStartingWeightOfADroppedShapeKeyIntoTheVertices()
    {
        var a = Build(new[] { 0.5f, 0.25f, 0f });
        var clip = new AnimClip("b", 1f);
        clip.Tracks.Add(Morph(0, 1));
        a.Gimmick.Clips.Add(clip);
        var before = a.Meshes[0].Primitives[0].Positions;

        var r = UnusedMorphs.Drop(a);

        // a（重み 0.5）は焼き込み、c（重み 0）は捨てるだけ、b は残す。帽子の x は使われないので落とす
        Assert.Equal((3, 1), (r.Dropped, r.Baked));
        Assert.Equal(new[] { "b" }, a.Meshes[0].MorphNames);
        Assert.Equal(new[] { 0.25f }, a.Meshes[0].MorphWeights);
        Assert.Empty(a.Meshes[1].MorphNames);
        Assert.Empty(a.Meshes[1].Primitives[0].Morphs);
        var body = a.Meshes[0].Primitives[0];
        Assert.Equal(new Vector3(1, 0.5f, 0), body.Positions[1]);
        Assert.Equal(new Vector3(0.5f, 0, 1), body.Normals[1]);
        Assert.Equal(new Vector4(1, 0, 0.5f, -1), body.Tangents![1]);
        Assert.Equal(Vector3.Zero, body.Positions[0]);
        // 元の配列はほかと共有しているかもしれないので書き換えない
        Assert.Equal(new Vector3(1, 0, 0), before[1]);
    }

    [Fact]
    public void KeepsShapeKeysThatAnyNodeOfTheSameMeshMoves()
    {
        var a = Build(new[] { 0f, 0f, 0f });
        var clip = new AnimClip("both", 1f);
        var first = Morph(0, 0);
        var second = Morph(1, 2);
        clip.Tracks.Add(first);
        clip.Tracks.Add(second);
        clip.Tracks.Add(Morph(2, 0));
        a.Gimmick.Clips.Add(clip);

        UnusedMorphs.Drop(a);

        Assert.Equal(new[] { "a", "c" }, a.Meshes[0].MorphNames);
        Assert.Equal((0, 1), (first.Morph, second.Morph));
    }

    [Fact]
    public void LeavesMeshesAloneWhenEveryShapeKeyIsUsed()
    {
        var a = Build(new[] { 0.5f, 0f, 0f });
        var clip = new AnimClip("all", 1f);
        for (var k = 0; k < 3; k++) clip.Tracks.Add(Morph(0, k));
        clip.Tracks.Add(Morph(2, 0));
        a.Gimmick.Clips.Add(clip);
        var positions = a.Meshes[0].Primitives[0].Positions;
        var warnings = new List<string>();

        var r = UnusedMorphs.Drop(a, warnings);

        Assert.Equal((0, 0), (r.Dropped, r.Baked));
        Assert.Empty(warnings);
        Assert.Equal(3, a.Meshes[0].MorphNames.Count);
        Assert.Same(positions, a.Meshes[0].Primitives[0].Positions);
    }

    [Fact]
    public void TellsHowManyShapeKeysWereDroppedAndBaked()
    {
        var a = Build(new[] { 0.5f, 0f, 0f });
        var warnings = new List<string>();

        UnusedMorphs.Drop(a, warnings);

        Assert.Equal(new[] { "表情にもギミックにも使わないシェイプキー 4 個を入れませんでした（最初の重みが 0 でない 1 個は、その形をメッシュに焼き込みました）" }, warnings);
    }

    [Fact]
    public void LeavesBrokenMeshesForTheWriterToReport()
    {
        var a = Build(new[] { 0f, 0f });
        a.Meshes[1].MorphNames.Add("y");

        var r = UnusedMorphs.Drop(a);

        // 体は重みの数が、帽子はシェイプキーの数がそろっていないので、どちらも触らない
        Assert.Equal((0, 0), (r.Dropped, r.Baked));
        Assert.Equal(3, a.Meshes[0].MorphNames.Count);
        Assert.Equal(2, a.Meshes[1].MorphNames.Count);
    }
}

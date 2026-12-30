using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

/// <summary>shaders.json と shaders/&lt;番号&gt;.glsl（中身の読み取りは Kotlin の SampleFilesTest が見本で確かめる）</summary>
public class ShadersWriterTest
{
    [Fact]
    public void WritesShadersJson()
    {
        var a = TestAvatars.Sample();
        var json = Encoding.UTF8.GetString(ShadersWriter.Write(a));
        Assert.Contains("\"version\":1", json);
        Assert.Contains("\"passes\":[{\"name\":\"FORWARD\",\"source\":0},{\"name\":\"FORWARD_OUTLINE\",\"source\":1}]", json);
        Assert.Contains("\"defaults\":{\"_MainTex\":\"white\",\"_BumpMap\":\"bump\"}", json);
        Assert.Contains("\"material\":0,\"program\":0,\"queue\":2450,\"uv\":[2,1,0.5,0],\"passes\"", json);
        Assert.Contains("{\"cull\":\"front\",\"blend\":[\"srcAlpha\",\"oneMinusSrcAlpha\",\"one\",\"oneMinusSrcAlpha\"],\"zWrite\":false}", json);
        Assert.Contains("\"_Cutoff\":0.5", json);
        Assert.Contains("\"wrap\":[\"repeat\",\"clamp\"],\"filter\":\"bilinear\",\"mipmaps\":false}", json);
    }

    [Fact]
    public void WritesSourcesAfterShadersJsonAndBeforeTextures()
    {
        var names = KeshinWriter.Entries(TestAvatars.Sample()).ConvertAll(e => e.Key);
        var json = names.IndexOf("shaders.json");
        Assert.True(json > names.IndexOf("motions.json"));
        Assert.Equal(json + 1, names.IndexOf("shaders/0.glsl"));
        Assert.Equal(json + 2, names.IndexOf("shaders/1.glsl"));
        Assert.Equal(json + 3, names.IndexOf("textures/0.png"));
    }

    [Fact]
    public void NoShadersMeansNoFiles()
    {
        var names = KeshinWriter.Entries(TestAvatars.Minimal()).ConvertAll(e => e.Key);
        Assert.DoesNotContain("shaders.json", names);
    }

    [Fact]
    public void CountsShaderOnlyTextureMemorySeparately()
    {
        // 画像 1（8×6。192 バイト）を変換シェーダーだけが使うようにする。Mod 独自が使うのは画像 0（4×2。32 バイト）
        var a = TestAvatars.Sample();
        foreach (var m in a.Materials) if (m.Image == 1) m.Image = 0;
        Assert.Equal(new[] { 1 }, a.Shaders.OnlyImages(a.Materials.Select(m => m.Image)));
        Assert.DoesNotContain(KeshinValidator.Inspect(a, new KeshinLimits { MaxTextureMemoryBytes = 200 }).OverLimits, o => o.Contains("メモリ"));
        Assert.Contains(KeshinValidator.Inspect(a, new KeshinLimits { MaxTextureMemoryBytes = 100 }).OverLimits, o => o.StartsWith("変換シェーダーだけが使うテクスチャを展開したときのメモリが上限を超えています"));
    }

    [Fact]
    public void CountsTheParticleImagesAsImagesTheModUses()
    {
        // 変換シェーダーだけが使う画像 1 も、パーティクルが貼れば Mod 独自の側で数える（32 + 192 バイト）
        var a = TestAvatars.Sample();
        foreach (var m in a.Materials) if (m.Image == 1) m.Image = 0;
        a.Particles.Systems[0].Image = 1;
        var over = KeshinValidator.Inspect(a, new KeshinLimits { MaxTextureMemoryBytes = 200 }).OverLimits;
        Assert.Contains(over, o => o.StartsWith("テクスチャを展開したときのメモリが上限を超えています"));
        Assert.DoesNotContain(over, o => o.StartsWith("変換シェーダーだけが"));
    }

    [Fact]
    public void RejectsBrokenShaders()
    {
        static IReadOnlyList<string> Problems(Action<Avatar> edit)
        {
            var a = TestAvatars.Sample();
            edit(a);
            return KeshinValidator.Check(a);
        }

        Assert.Contains(Problems(a => a.Shaders.Materials[0] = new MaterialShader(1, 2000)), p => p.Contains("プログラム 1 番がありません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0] = new MaterialShader(0, 5001)), p => p.Contains("描く順番 5001 が 0〜5000 ではありません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Uv = new[] { 1f, 0f, 0f, 0f }), p => p.Contains("UV の焼き込みの拡大が 0 です"));
        Assert.Contains(Problems(a => a.Shaders.Materials[5] = a.Shaders.Materials[0]), p => p.Contains("マテリアル 5 番の変換シェーダーのマテリアルがありません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Passes.RemoveAt(1)), p => p.Contains("描き方の数（1）がプログラムのパスの数（2）と違います"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Values.Add(new KeyValuePair<string, float[]>("bad name", new[] { 1f }))), p => p.Contains("「bad name」は名前として使えません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Values.Add(new KeyValuePair<string, float[]>("_Nan", new[] { float.NaN }))), p => p.Contains("実数ではありません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Textures.Add(new KeyValuePair<string, ShaderTexture>("_EmissionMap", new ShaderTexture(0)))), p => p.Contains("「_EmissionMap」がプログラムの 2D テクスチャの欄にありません"));
        Assert.Contains(Problems(a => a.Shaders.Materials[0].Textures[0] = new KeyValuePair<string, ShaderTexture>("_MainTex", new ShaderTexture(9))), p => p.Contains("画像 9 番がありません"));
        Assert.Contains(Problems(a => a.Shaders.Programs[0].Passes[0] = new ShaderPassSource("FORWARD", "void main() {}é")), p => p.Contains("U+00E9"));
    }
}

using Keshin.Format.Shaders;

namespace Keshin.Format.Tests;

/// <summary>Unity が OpenGL 向けに変換した GLSL の宣言（書き方は SELESTIA の lilToon を変換したものに合わせた）</summary>
public class GlslDeclarationsTest
{
    private const string Source =
        "#ifdef VERTEX\n" +
        "#version 330\n" +
        "#extension GL_ARB_explicit_attrib_location : require\n" +
        "#define UNITY_LOCATION(x) layout(location = x)\n" +
        "uniform \tvec4 hlslcc_mtx4x4unity_ObjectToWorld[4];\n" +
        "uniform \tvec4 _MainTex_ST;\n" +
        "uniform \tfloat _Cutoff;\n" +
        "UNITY_BINDING(0) uniform LightVolumeUniforms {\n" +
        "\tvec4 _UdonLightVolumeUvw[32];\n" +
        "};\n" +
        "in  vec4 in_POSITION0;\n" +
        "void main() {}\n" +
        "#endif\n" +
        "#ifdef FRAGMENT\n" +
        "#version 330\n" +
        "uniform \tvec4 _Color;\n" +
        "uniform \tfloat _Cutoff;\n" +
        "uniform \tint _Cull;\n" +
        "uniform \tmat4x4 _Matrix;\n" +
        "UNITY_LOCATION(0) uniform  sampler2D _MainTex;\n" +
        "UNITY_LOCATION(1) uniform  samplerCube unity_SpecCube0;\n" +
        "UNITY_LOCATION(2) uniform  sampler3D _UdonLightVolume;\n" +
        "UNITY_LOCATION(3) uniform  isampler2D _UdonClusterMask;\n" +
        "uniform  sampler2D _MainTex;\n" +
        "void main() {}\n" +
        "#endif\n";

    [Fact]
    public void ReadsLooseUniformsAndSamplers()
    {
        var d = GlslDeclarations.Read(Source);
        Assert.Equal(new[] { "hlslcc_mtx4x4unity_ObjectToWorld", "_MainTex_ST", "_Cutoff", "_Color", "_Cull", "_Matrix" }, d.Uniforms.Select(u => u.Name));
        Assert.Equal(new[] { "vec4", "vec4", "float", "vec4", "int", "mat4x4" }, d.Uniforms.Select(u => u.Type));
        Assert.Equal(new[] { 4, 0, 0, 0, 0, 0 }, d.Uniforms.Select(u => u.ArrayLength));
        Assert.Equal(new[] { 4, 4, 1, 4, 1, 0 }, d.Uniforms.Select(u => u.Components));
        Assert.Equal(new[] { "_MainTex", "unity_SpecCube0", "_UdonLightVolume", "_UdonClusterMask" }, d.Samplers.Select(s => s.Name));
        Assert.Equal(new[] { "sampler2D", "samplerCube", "sampler3D", "isampler2D" }, d.Samplers.Select(s => s.Type));
        Assert.True(d.OnlyVertexAndFragment);
    }

    [Fact]
    public void FindsOtherStages()
    {
        var d = GlslDeclarations.Read("#ifdef VERTEX\n#endif\n#ifdef GEOMETRY\n#endif\n#ifdef FRAGMENT\n#endif\n");
        Assert.Equal(new[] { "VERTEX", "GEOMETRY", "FRAGMENT" }, d.Stages);
        Assert.False(d.OnlyVertexAndFragment);
        Assert.False(GlslDeclarations.Read("#ifdef VERTEX\n#endif\n").OnlyVertexAndFragment);
    }
}

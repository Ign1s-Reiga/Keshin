using System.Numerics;
using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class ParticlesWriterTest
{
    [Fact]
    public void WritesOnlyTheValuesThatDifferFromTheDefaults()
    {
        var a = TestAvatars.TwoBone();
        var p = a.Particles.Systems;
        p.Add(new ParticleSystemDef("Plain", 0));
        var sparks = new ParticleSystemDef("Sparks", 1)
        {
            Duration = 2f, Loop = false, StartDelay = 0.5f, Lifetime = new FloatRange(0.5f, 1.5f), Speed = new FloatRange(1f, 2f), Size = new FloatRange(0.25f, 0.5f),
            ColorMin = new Vector4(1f, 0f, 0f, 1f), ColorMax = new Vector4(0f, 0f, 1f, 0.5f), Gravity = 0.5f, Space = ParticleSpace.World, SimulationSpeed = 2f,
            Scaling = ParticleScaling.Hierarchy, MaxParticles = 50, Rate = 0f,
            Shape = new ParticleShape(ParticleShapeType.Cone)
            {
                Radius = 0.5f, RadiusThickness = 0.25f, Angle = 30f, Length = 3f, Position = new Vector3(0f, 1f, 0f), Rotation = new Quaternion(0.5f, 0.5f, 0.5f, 0.5f), Scale = new Vector3(2f, 1f, 1f),
            },
            ColorOverLifetime = new ParticleGradient { Mode = ParticleGradientMode.Fixed },
            SizeOverLifetime = new[] { 0f, 0f, 0f, 2f, 1f, 1f, 0f, 0f },
            Image = 0, Wrap = ParticleWrap.Clamp, Blend = ParticleBlend.Additive, Tint = new Vector4(0.5f, 0.5f, 0.5f, 1f),
        };
        sparks.Bursts.Add(new ParticleBurst(0.25f, 5, 10) { Cycles = 3, Interval = 0.5f, Probability = 0.75f });
        sparks.ColorOverLifetime.Colors.Add((0f, new Vector3(1f, 1f, 1f)));
        sparks.ColorOverLifetime.Colors.Add((1f, new Vector3(0f, 0f, 0f)));
        sparks.ColorOverLifetime.Alphas.Add((0f, 1f));
        sparks.ColorOverLifetime.Alphas.Add((0.5f, 0f));
        p.Add(sparks);
        // 箱は半径と厚みを使わないので書かない。円錐の中から出す形だけが長さを書く
        p.Add(new ParticleSystemDef("Box", 0) { Shape = new ParticleShape(ParticleShapeType.Box) { Radius = 3f, RadiusThickness = 0f, Angle = 10f, Length = 1f, Scale = new Vector3(1f, 2f, 3f) } });
        p.Add(new ParticleSystemDef("Volume", 0) { Shape = new ParticleShape(ParticleShapeType.ConeVolume) { Length = 2f } });
        Assert.Equal(
            "{\"systems\":[{\"name\":\"Plain\",\"node\":\"0-root\"},"
            + "{\"name\":\"Sparks\",\"node\":\"1-tip\",\"duration\":2,\"loop\":false,\"startDelay\":0.5,\"lifetime\":[0.5,1.5],\"speed\":[1,2],\"size\":[0.25,0.5],"
            + "\"color\":[[1,0,0,1],[0,0,1,0.5]],\"gravity\":0.5,\"simulationSpace\":\"world\",\"simulationSpeed\":2,\"scalingMode\":\"hierarchy\",\"maxParticles\":50,\"rate\":0,"
            + "\"bursts\":[{\"time\":0.25,\"count\":[5,10],\"cycles\":3,\"interval\":0.5,\"probability\":0.75}],"
            + "\"shape\":{\"type\":\"cone\",\"radius\":0.5,\"radiusThickness\":0.25,\"angle\":30,\"position\":[0,1,0],\"rotation\":[0.5,0.5,0.5,0.5],\"scale\":[2,1,1]},"
            + "\"colorOverLifetime\":{\"mode\":\"fixed\",\"colors\":[[0,1,1,1],[1,0,0,0]],\"alphas\":[[0,1],[0.5,0]]},\"sizeOverLifetime\":[0,0,0,2,1,1,0,0],"
            + "\"image\":0,\"wrap\":\"clamp\",\"blend\":\"additive\",\"tint\":[0.5,0.5,0.5,1]},"
            + "{\"name\":\"Box\",\"node\":\"0-root\",\"shape\":{\"type\":\"box\",\"scale\":[1,2,3]}},"
            + "{\"name\":\"Volume\",\"node\":\"0-root\",\"shape\":{\"type\":\"coneVolume\",\"length\":2}}]}",
            Encoding.UTF8.GetString(ParticlesWriter.Write(a)));
    }

    [Fact]
    public void WritesTheStepsOfTheSizeCurveAsNull()
    {
        var a = TestAvatars.TwoBone();
        a.Particles.Systems.Add(new ParticleSystemDef("Step", 0) { SizeOverLifetime = new[] { 0f, 1f, float.PositiveInfinity, float.PositiveInfinity, 0.5f, 2f, 0f, 0f } });
        Assert.Equal("{\"systems\":[{\"name\":\"Step\",\"node\":\"0-root\",\"sizeOverLifetime\":[0,1,null,null,0.5,2,0,0]}]}", Encoding.UTF8.GetString(ParticlesWriter.Write(a)));
    }

    [Fact]
    public void NamesTheEnumValues()
    {
        Assert.Equal(new[] { "local", "world" }, Enum.GetValues<ParticleSpace>().Select(ParticlesWriter.SpaceName));
        Assert.Equal(new[] { "hierarchy", "local", "shape" }, Enum.GetValues<ParticleScaling>().Select(ParticlesWriter.ScalingName));
        Assert.Equal(new[] { "cone", "coneVolume", "sphere", "hemisphere", "box", "boxShell", "circle" }, Enum.GetValues<ParticleShapeType>().Select(ParticlesWriter.ShapeName));
        Assert.Equal(new[] { "alpha", "additive" }, Enum.GetValues<ParticleBlend>().Select(ParticlesWriter.BlendName));
        Assert.Equal(new[] { "repeat", "clamp" }, Enum.GetValues<ParticleWrap>().Select(ParticlesWriter.WrapName));
    }
}

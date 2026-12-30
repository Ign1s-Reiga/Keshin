using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class GimmickWriterTest
{
    private const float Inf = float.PositiveInfinity;

    /// <summary>キーの順と、既定値を書かないことを 1 つの文字列で確かめる</summary>
    [Fact]
    public void WritesKeysInTheOrderOfTheSpecAndSkipsDefaults()
    {
        var a = TestAvatars.TwoBone();
        var g = a.Gimmick;
        g.Hidden.Add(1);
        g.Parameters.Add(new AvatarParameter("On", ParamType.Bool) { Saved = true });
        g.Parameters.Add(new AvatarParameter("Level", ParamType.Int) { Default = 3, Synced = true });

        var show = new AnimClip("Show", 0.5f) { Loop = true };
        show.Tracks.Add(new Track(TrackKind.Active, 1, new[] { 0f, 1f, Inf, Inf }));
        show.Tracks.Add(new Track(TrackKind.Morph, 2, new[] { 0f, 0f, 0f, 0f, 0.5f, 1f, 2f, float.NegativeInfinity }) { Morph = 0 });
        var swap = new Track(TrackKind.Material, 2, new[] { 0f, 1f, Inf, Inf }) { Slot = 0 };
        swap.Materials.AddRange(new[] { 1, 0 });
        show.Tracks.Add(swap);
        show.Tracks.Add(new Track(TrackKind.Rotation, 1, new[] { 0f, 1f, 0f, 0f }) { Component = 3 });
        g.Clips.Add(show);

        var layer = new AnimLayer("Base") { Weight = 0.5f, DefaultState = 1 };
        layer.States.Add(new AnimState("Idle"));
        var blend = new BlendTreeMotion(BlendType.Simple1D) { Parameter = 1 };
        blend.Children.Add(new BlendChild(new ClipMotion(0)) { Threshold = 0f });
        blend.Children.Add(new BlendChild(new ClipMotion(0)) { Threshold = 1f });
        var run = new AnimState("Run") { Speed = 2f, WriteDefaults = false, TimeParameter = 1, Motion = blend };
        var back = new Transition { Destination = 0, HasExitTime = true, ExitTime = 0.75f, Duration = 0.25f };
        back.Conditions.Add(new Condition(0, ConditionMode.IfNot));
        back.Conditions.Add(new Condition(1, ConditionMode.Greater, 2f));
        run.Transitions.Add(back);
        layer.States.Add(run);
        layer.AnyState.Add(new Transition());
        g.Layers.Add(layer);
        g.Layers.Add(new AnimLayer("Empty"));

        var root = new ExpressionMenu("Root");
        root.Controls.Add(new MenuControl("On", ControlType.Toggle) { Parameter = 0 });
        var level = new MenuControl("Level", ControlType.Radial);
        level.SubParameters.Add(1);
        root.Controls.Add(level);
        g.Menus.Add(root);
        g.Menus.Add(new ExpressionMenu("Sub"));
        g.Expressions.Add(new Expression("Joy") { Gesture = 2, Clip = 0 });
        g.Expressions.Add(new Expression("Plain"));

        Assert.Equal(
            """{"hidden":["1-tip"],"parameters":[{"name":"On","type":"bool","saved":true},{"name":"Level","type":"int","default":3,"synced":true}],"clips":[{"name":"Show","length":0.5,"loop":true,"tracks":[{"kind":"active","node":"1-tip","keys":[0,1,null,null]},{"kind":"morph","node":"2-plate","morph":"0-stretch","keys":[0,0,0,0,0.5,1,2,null]},{"kind":"material","node":"2-plate","slot":0,"materials":["1-unlit","0-body"],"keys":[0,1,null,null]},{"kind":"rotation","node":"1-tip","component":3,"keys":[0,1,0,0]}]}],"layers":[{"name":"Base","weight":0.5,"defaultState":1,"states":[{"name":"Idle"},{"name":"Run","speed":2,"writeDefaults":false,"timeParameter":1,"motion":{"type":"blend1d","parameter":1,"children":[{"threshold":0,"clip":0},{"threshold":1,"clip":0}]},"transitions":[{"destination":0,"hasExitTime":true,"exitTime":0.75,"duration":0.25,"conditions":[{"parameter":0,"mode":"ifNot"},{"parameter":1,"mode":"greater","threshold":2}]}]}],"anyState":[{}]},{"name":"Empty"}],"menus":[{"name":"Root","controls":[{"name":"On","type":"toggle","parameter":0},{"name":"Level","type":"radial","subParameters":[1]}]},{"name":"Sub"}],"expressions":[{"name":"Joy","gesture":2,"clip":0},{"name":"Plain"}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesTheNamesOfEveryKind()
    {
        Assert.Equal(new[] { "active", "rendererEnabled", "morph", "material", "position", "rotation", "euler", "scale", "springEnabled", "constraintEnabled", "constraintWeight", "constraintSourceWeight", "colliderEnabled", "springCollision", "soundEnabled", "particleEmission", "particleRenderer" },
            Enum.GetValues<TrackKind>().Select(GimmickWriter.KindName));
        Assert.Equal(new[] { "if", "ifNot", "greater", "less", "equals", "notEqual" }, Enum.GetValues<ConditionMode>().Select(GimmickWriter.ModeName));
        Assert.Equal(new[] { "button", "toggle", "subMenu", "twoAxis", "fourAxis", "radial" }, Enum.GetValues<ControlType>().Select(GimmickWriter.ControlName));
        Assert.Equal(new[] { "bool", "int", "float", "trigger" }, Enum.GetValues<ParamType>().Select(GimmickWriter.TypeName));
        Assert.Equal(new[] { "none", "source", "destination", "sourceThenDestination", "destinationThenSource" }, Enum.GetValues<InterruptionSource>().Select(GimmickWriter.InterruptionName));
    }

    [Fact]
    public void WritesDisabledAfterHiddenAndPosesLast()
    {
        var a = TestAvatars.TwoBone();
        var g = a.Gimmick;
        g.Hidden.Add(1);
        g.Disabled.Add(2);
        g.Parameters.Add(new AvatarParameter("Lie", ParamType.Int));
        g.Parameters.Add(new AvatarParameter("Adjust", ParamType.Float));
        g.Poses = new Poses(0);
        g.Poses.Items.Add(new PoseItem(1, "pose.1"));
        g.Poses.Items.Add(new PoseItem(5, "pose.5") { TimeParameter = 1 });
        Assert.Equal(
            """{"hidden":["1-tip"],"disabled":["2-plate"],"parameters":[{"name":"Lie","type":"int"},{"name":"Adjust","type":"float"}],"poses":{"parameter":0,"items":[{"value":1,"motion":"pose.1"},{"value":5,"motion":"pose.5","timeParameter":1}]}}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesDisabledConstraintsAfterDisabledSpringsAndTheConstraintOfATrack()
    {
        var a = TestAvatars.TwoBone();
        var follow = new Constraint("Follow", ConstraintType.Parent, 1);
        follow.Sources.Add(new ConstraintSource(0, 1f));
        a.Constraints.Constraints.Add(follow);
        var g = a.Gimmick;
        g.DisabledConstraints.Add(0);
        var on = new AnimClip("On", 0f);
        on.Tracks.Add(new Track(TrackKind.ConstraintEnabled, 1, new[] { 0f, 1f, Inf, Inf }) { Constraint = 0 });
        on.Tracks.Add(new Track(TrackKind.ConstraintWeight, 1, new[] { 0f, 0.5f, 0f, 0f }) { Constraint = 0 });
        on.Tracks.Add(new Track(TrackKind.ConstraintSourceWeight, 1, new[] { 0f, 2f, 0f, 0f }) { Constraint = 0, Component = 0 });
        g.Clips.Add(on);
        Assert.Equal(
            """{"disabledConstraints":[0],"clips":[{"name":"On","length":0,"tracks":[{"kind":"constraintEnabled","node":"1-tip","constraint":0,"keys":[0,1,null,null]},{"kind":"constraintWeight","node":"1-tip","constraint":0,"keys":[0,0.5,0,0]},{"kind":"constraintSourceWeight","node":"1-tip","constraint":0,"component":0,"keys":[0,2,0,0]}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesDisabledSpringsAfterDisabledAndTheSpringOfATrack()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.Springs.Add(new Spring("Hair", PhysBoneVersion.V1_1, 0) { Owner = 1 });
        var g = a.Gimmick;
        g.Disabled.Add(2);
        g.DisabledSprings.Add(0);
        var on = new AnimClip("On", 0f);
        on.Tracks.Add(new Track(TrackKind.SpringEnabled, 1, new[] { 0f, 1f, Inf, Inf }) { Spring = 0 });
        g.Clips.Add(on);
        Assert.Equal(
            """{"disabled":["2-plate"],"disabledSprings":[0],"clips":[{"name":"On","length":0,"tracks":[{"kind":"springEnabled","node":"1-tip","spring":0,"keys":[0,1,null,null]}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesDisabledSoundsAfterDisabledCollidersAndTheSoundOfATrack()
    {
        var a = TestAvatars.TwoBone();
        a.Sounds.Clips.Add(new SoundClip("beep", TestAvatars.Tone()));
        a.Sounds.Sources.Add(new SoundSource("Beep", 1, 0));
        var g = a.Gimmick;
        g.DisabledSounds.Add(0);
        var on = new AnimClip("On", 0f);
        on.Tracks.Add(new Track(TrackKind.SoundEnabled, 1, new[] { 0f, 1f, Inf, Inf }) { Sound = 0 });
        g.Clips.Add(on);
        Assert.Equal(
            """{"disabledSounds":[0],"clips":[{"name":"On","length":0,"tracks":[{"kind":"soundEnabled","node":"1-tip","sound":0,"keys":[0,1,null,null]}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesDisabledParticlesAfterDisabledSoundsAndTheParticleOfATrack()
    {
        var a = TestAvatars.TwoBone();
        a.Particles.Systems.Add(new ParticleSystemDef("Dust", 1));
        var g = a.Gimmick;
        g.DisabledSounds.Add(0);
        g.DisabledParticleEmissions.Add(0);
        g.DisabledParticleRenderers.Add(0);
        var on = new AnimClip("On", 0f);
        on.Tracks.Add(new Track(TrackKind.ParticleEmission, 1, new[] { 0f, 1f, Inf, Inf }) { Particle = 0 });
        on.Tracks.Add(new Track(TrackKind.ParticleRenderer, 1, new[] { 0f, 1f, Inf, Inf }) { Particle = 0 });
        g.Clips.Add(on);
        Assert.Equal(
            "{\"disabledSounds\":[0],\"disabledParticleEmissions\":[0],\"disabledParticleRenderers\":[0],\"clips\":[{\"name\":\"On\",\"length\":0,\"tracks\":["
            + "{\"kind\":\"particleEmission\",\"node\":\"1-tip\",\"particle\":0,\"keys\":[0,1,null,null]},"
            + "{\"kind\":\"particleRenderer\",\"node\":\"1-tip\",\"particle\":0,\"keys\":[0,1,null,null]}]}]}",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void WritesDisabledCollidersAfterDisabledSpringsAndTheColliderOrSpringOfATrack()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.Springs.Add(new Spring("Hair", PhysBoneVersion.V1_1, 0) { Owner = 1 });
        a.Springs.Colliders.Add(new SpringCollider("Grab", 2, ColliderShape.Sphere));
        var g = a.Gimmick;
        g.DisabledSprings.Add(0);
        g.DisabledColliders.Add(0);
        var on = new AnimClip("On", 0f);
        on.Tracks.Add(new Track(TrackKind.ColliderEnabled, 2, new[] { 0f, 1f, Inf, Inf }) { Collider = 0 });
        on.Tracks.Add(new Track(TrackKind.SpringCollision, 1, new[] { 0f, 0f, Inf, Inf }) { Spring = 0 });
        g.Clips.Add(on);
        Assert.Equal(
            """{"disabledSprings":[0],"disabledColliders":[0],"clips":[{"name":"On","length":0,"tracks":[{"kind":"colliderEnabled","node":"2-plate","collider":0,"keys":[0,1,null,null]},{"kind":"springCollision","node":"1-tip","spring":0,"keys":[0,0,null,null]}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    [Fact]
    public void RejectsMorphsOutOfRange()
    {
        var a = TestAvatars.TwoBone();
        var clip = new AnimClip("c", 1f);
        clip.Tracks.Add(new Track(TrackKind.Morph, 2, new[] { 0f, 0f, 0f, 0f }) { Morph = 3 });
        a.Gimmick.Clips.Add(clip);
        Assert.Contains("シェイプキーの番号 3 が範囲外です", Assert.Throws<KeshinWriteException>(() => GimmickWriter.Write(a)).Message);
    }

    /// <summary>トリガー・FX での型・入口の遷移・速さのパラメーター・割り込み・オフセット・自分への遷移・行き先の分かれ</summary>
    [Fact]
    public void WritesTheStateMachinePlayback()
    {
        var a = TestAvatars.TwoBone();
        var g = a.Gimmick;
        g.Parameters.Add(new AvatarParameter("Go", ParamType.Trigger));
        g.Parameters.Add(new AvatarParameter("Level", ParamType.Float) { AnimatorType = ParamType.Int });
        var layer = new AnimLayer("FX");
        var entry = new TransitionBranch(1);
        entry.Conditions.Add(new Condition(1, ConditionMode.Equal, 2f));
        layer.Entry.Add(entry);
        var idle = new AnimState("Idle") { SpeedParameter = -1 };
        var go = new Transition { Destination = -1, Duration = 0.5f, DurationRelative = true, Offset = 0.25f, Interruption = InterruptionSource.DestinationThenSource, OrderedInterruption = true, CanTransitionToSelf = true };
        go.Conditions.Add(new Condition(0, ConditionMode.If));
        var branch = new TransitionBranch(1);
        branch.Conditions.Add(new Condition(1, ConditionMode.Greater, 0.5f));
        go.Branches.Add(branch);
        idle.Transitions.Add(go);
        layer.States.Add(idle);
        layer.States.Add(new AnimState("S/Run"));
        var any = new Transition { Destination = 0, CanTransitionToSelf = true };
        any.Conditions.Add(new Condition(0, ConditionMode.If));
        layer.AnyState.Add(any);
        g.Layers.Add(layer);
        Assert.Equal(
            """{"parameters":[{"name":"Go","type":"trigger"},{"name":"Level","type":"float","animatorType":"int"}],"layers":[{"name":"FX","entry":[{"destination":1,"conditions":[{"parameter":1,"mode":"equals","threshold":2}]}],"states":[{"name":"Idle","transitions":[{"duration":0.5,"durationRelative":true,"offset":0.25,"interruption":"destinationThenSource","orderedInterruption":true,"conditions":[{"parameter":0,"mode":"if"}],"branches":[{"destination":1,"conditions":[{"parameter":1,"mode":"greater","threshold":0.5}]}]}]},{"name":"S/Run"}],"anyState":[{"destination":0,"canTransitionToSelf":true,"conditions":[{"parameter":0,"mode":"if"}]}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    /// <summary>入れ子のブレンドツリー: ダイレクト（和で割る）の中に、2 次元と 1 次元。子の速さと周期のずれ</summary>
    [Fact]
    public void WritesBlendTrees()
    {
        var a = TestAvatars.TwoBone();
        var g = a.Gimmick;
        g.Parameters.Add(new AvatarParameter("X", ParamType.Float));
        g.Parameters.Add(new AvatarParameter("Y", ParamType.Float));
        var plane = new BlendTreeMotion(BlendType.FreeformCartesian2D) { Parameter = 0, ParameterY = 1 };
        plane.Children.Add(new BlendChild(new ClipMotion(0)));
        plane.Children.Add(new BlendChild(new ClipMotion(0)) { X = 1f, Y = 0.5f, CycleOffset = 0.25f });
        var line = new BlendTreeMotion(BlendType.Simple1D) { Parameter = 1 };
        line.Children.Add(new BlendChild(new ClipMotion(0)) { Threshold = -1f });
        var direct = new BlendTreeMotion(BlendType.Direct) { Normalized = true };
        direct.Children.Add(new BlendChild(new ClipMotion(0)) { Parameter = 0, TimeScale = 2f });
        direct.Children.Add(new BlendChild(plane) { Parameter = 1 });
        direct.Children.Add(new BlendChild(line) { Parameter = 0 });
        var layer = new AnimLayer("FX");
        layer.States.Add(new AnimState("Tree") { Motion = direct });
        g.Layers.Add(layer);
        Assert.Equal(
            """{"parameters":[{"name":"X","type":"float"},{"name":"Y","type":"float"}],"layers":[{"name":"FX","states":[{"name":"Tree","motion":{"type":"direct","normalized":true,"children":[{"parameter":0,"clip":0,"timeScale":2},{"parameter":1,"motion":{"type":"blend2d","blend":"freeformCartesian","parameter":0,"parameterY":1,"children":[{"position":[0,0],"clip":0},{"position":[1,0.5],"clip":0,"cycleOffset":0.25}]}},{"parameter":0,"motion":{"type":"blend1d","parameter":1,"children":[{"threshold":-1,"clip":0}]}}]}}]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }

    /// <summary>加算のレイヤー・マスク・加算の基準</summary>
    [Fact]
    public void WritesMasksAdditiveLayersAndReferences()
    {
        var a = TestAvatars.TwoBone();
        var g = a.Gimmick;
        g.Clips.Add(new AnimClip("Pose", 1f) { AdditiveReference = new AdditiveReference(1, 0.5f) });
        g.Clips.Add(new AnimClip("Ref", 1f));
        g.Layers.Add(new AnimLayer("Add") { Blending = LayerBlending.Additive, Mask = new List<int> { 2, 1 } });
        g.Layers.Add(new AnimLayer("None") { Mask = new List<int>() });
        Assert.Equal(
            """{"clips":[{"name":"Pose","length":1,"additiveReference":{"clip":1,"time":0.5}},{"name":"Ref","length":1}],"layers":[{"name":"Add","blending":"additive","mask":["2-plate","1-tip"]},{"name":"None","mask":[]}]}""",
            Encoding.UTF8.GetString(GimmickWriter.Write(a)));
    }
}

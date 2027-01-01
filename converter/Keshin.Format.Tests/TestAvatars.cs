using System.Numerics;
using Keshin.Format.Audio;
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

        a.Materials.Add(new Material("body")
        {
            ShadeColor = new Vector3(0.5f, 0.4f, 0.6f), ShadeBorder = 0.3f, Shade2ndColor = new Vector4(0.2f, 0.3f, 0.4f, 0.5f), DoubleSided = true, AlphaMode = AlphaMode.Mask, AlphaCutoff = 0.3f,
        });
        a.Materials.Add(new Material("unlit") { Shading = Shading.Unlit, BaseColor = new Vector4(1, 0, 0, 1) });
        return a;
    }

    private const float Inf = float.PositiveInfinity;

    /// <summary>
    /// 見本 samples/full.keshin の中身。Kotlin の TestKeshin と同じアバター（ノード 18 個、スキンとシェイプキー付きの体、
    /// 帽子、マテリアル 3 つ、PNG と透明度付き JPEG、アイコン、ギミック、揺れもの）。
    /// 違うのは骨の重みだけで、書き出しは合計 255 に丸めるので (100, 100) ではなく (128, 127) になる。
    /// </summary>
    public static Avatar Sample()
    {
        var a = new Avatar();
        a.Meta.Name = "テスト";
        a.Meta.Author = "me";
        a.Meta.Source = "unity";
        a.Meta.LicenseConfirmed = true;
        a.Meta.BaseHeight = 1.5f;

        string[] names =
        {
            "Hat", "Root", "Hips", "Spine", "Head",
            "LeftUpperArm", "LeftLowerArm", "LeftHand", "RightUpperArm", "RightLowerArm", "RightHand",
            "LeftUpperLeg", "LeftLowerLeg", "LeftFoot", "RightUpperLeg", "RightLowerLeg", "RightFoot", "Body",
        };
        int[] parent = { 4, -1, 1, 2, 3, 3, 5, 6, 3, 8, 9, 2, 11, 12, 2, 14, 15, 1 };
        for (var i = 0; i < names.Length; i++)
        {
            var node = new Node(names[i]) { Translation = new Vector3(0, i == 2 ? 0.9f : 0.1f, 0) };
            for (var c = 0; c < parent.Length; c++) if (parent[c] == i) node.Children.Add(c);
            a.Nodes.Add(node);
        }
        a.Nodes[0].Rotation = new Quaternion(0, 0.70710677f, 0, 0.70710677f);
        a.Nodes[0].Mesh = 1;
        a.Nodes[1].Scale = new Vector3(2, 2, 2);
        a.Nodes[17].Mesh = 0;
        a.Nodes[17].Skin = 0;
        for (var i = 2; i <= 16; i++) a.Humanoid[Enum.Parse<HumanBone>(names[i])] = i;

        // 骨 15 本（Hips～RightFoot）。逆バインド行列は j 番の骨の平行移動を (0, -j, 0) にしたもの
        var skin = new Skin();
        for (var j = 0; j < 15; j++)
        {
            skin.Joints.Add(2 + j);
            skin.InverseBindMatrices.Add(Matrix4x4.CreateTranslation(0, -j, 0));
        }
        a.Skins.Add(skin);

        // 体: 4 頂点の四角形
        var body = new Primitive
        {
            Material = 0,
            Positions = new[] { new Vector3(-0.1f, 1f, 0), new Vector3(0.1f, 1f, 0), new Vector3(0.1f, 1.2f, 0), new Vector3(-0.1f, 1.2f, 0) },
            Normals = new[] { Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitZ },
            Uv0 = new[] { new Vector2(0, 1), new Vector2(1, 1), new Vector2(1, 0), new Vector2(0, 0) },
            Joints = new[] { 0, 1, 0, 0, 1, 2, 0, 0, 0, 0, 0, 0, 3, 14, 0, 0 },
            Weights = new[] { 1f, 0, 0, 0, 128 / 255f, 127 / 255f, 0, 0, 0, 0, 0, 0, 0.5f, 0.5f, 0, 0 },
            Indices = new[] { 0, 1, 2, 0, 2, 3 },
        };
        var smile = new Vector3(0, 0.01f, 0);
        // 接線（Kotlin の TestKeshin.BODY_TANGENTS・SMILE_TANGENTS と同じ）
        body.Tangents = new[] { new Vector4(1, 0, 0, 1), new Vector4(1, 0, 0, 1), new Vector4(0, 1, 0, -1), new Vector4(0, 1, 0, -1) };
        body.Morphs.Add(new MorphTarget(new[] { smile, smile, smile, smile }, tangents: new[] { new Vector3(0, 0.1f, 0), new Vector3(0, 0.1f, 0), new Vector3(0, 0, 0.2f), new Vector3(0, 0, 0.2f) }));
        var bodyMesh = new Mesh();
        bodyMesh.Primitives.Add(body);
        bodyMesh.MorphNames.Add("Smile");
        bodyMesh.MorphWeights.Add(0.25f);
        a.Meshes.Add(bodyMesh);

        // 帽子: スキンのない三角形。2 つ目の UV と頂点カラー
        var hat = new Primitive
        {
            Material = 1,
            Positions = new[] { new Vector3(0, 0, 0), new Vector3(0.1f, 0, 0), new Vector3(0, 0.1f, 0) },
            Normals = new[] { Vector3.UnitY, Vector3.UnitY, Vector3.UnitY },
            Uv0 = new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(0, 1) },
            Uv1 = new[] { new Vector2(0.5f, 0.5f), new Vector2(0.5f, 0.5f), new Vector2(0.5f, 0.5f) },
            Colors = new[] { new Vector4(1, 0, 0, 1), new Vector4(0, 1, 0, 1), new Vector4(0, 0, 1, 51 / 255f) },
            Indices = new[] { 0, 1, 2 },
        };
        // 帽子のシェイプキー: Tilt は位置の差分が 1 番の頂点だけ、法線の差分が 1 番と 2 番だけ。Flat は全部 0
        hat.Morphs.Add(new MorphTarget(new[] { Vector3.Zero, new Vector3(0, 0.02f, 0), Vector3.Zero }, new[] { Vector3.Zero, new Vector3(0, -0.1f, 0.1f), new Vector3(0, 0, 0.5f) }));
        hat.Morphs.Add(new MorphTarget(new[] { Vector3.Zero, Vector3.Zero, Vector3.Zero }));
        var hatMesh = new Mesh();
        hatMesh.Primitives.Add(hat);
        hatMesh.MorphNames.Add("Tilt");
        hatMesh.MorphNames.Add("Flat");
        a.Meshes.Add(hatMesh);

        a.Materials.Add(new Material("Body")
        {
            Image = 0, Sampler = new Sampler(Sampler.Nearest, 9984, Sampler.ClampToEdge, Sampler.Repeat),
            AlphaMode = AlphaMode.Mask, AlphaCutoff = 0.3f, DoubleSided = true, ShadeColor = new Vector3(0.5f, 0.4f, 0.6f),
            ShadeBorder = 0.3f, ShadeBlur = 0.2f, ShadeStrength = 0.9f, Shade2ndColor = new Vector4(0.1f, 0.2f, 0.3f, 0.8f), Shade2ndBorder = 0.05f, Shade2ndBlur = 0.4f,
            ShadeBorderColor = new Vector3(0.7f, 0.8f, 0.9f), ShadeBorderRange = 0.08f,
        });
        a.Materials.Add(new Material("Hat") { Shading = Shading.Unlit, BaseColor = new Vector4(1, 0, 0, 1) });
        a.Materials.Add(new Material("Hat-Blue") { Image = 1, Emissive = new Vector3(0.1f, 0.2f, 0.3f), AlphaMode = AlphaMode.Blend });

        a.Images.Add(new Image(ImageFormat.Png, TestImages.Png(4, 2), 4, 2));
        a.Images.Add(new Image(ImageFormat.Jpeg, TestImages.FakeJpeg(8, 6), 8, 6, TestImages.Png(8, 6, 0)));
        a.Icons.Add(new Image(ImageFormat.Png, TestImages.Png(2, 2), 2, 2));

        SampleGimmick(a.Gimmick);
        SampleSprings(a.Springs);
        SampleConstraints(a.Constraints);
        SampleMotions(a.Motions);
        // 寝姿勢（ギミックの poses が指す）
        var pose = new AvatarMotion("pose.1", 1);
        pose.Rotations[HumanBone.Spine] = new[] { new Quaternion(0.6f, 0, 0, 0.8f) };
        a.Motions.Motions.Add(pose);
        SampleShaders(a.Shaders);
        SampleSounds(a.Sounds, a.Gimmick);
        SampleParticles(a.Particles, a.Gimmick);
        return a;
    }

    /// <summary>
    /// 帽子（0 番）から世界の空間で横へ出すきらめき（画像 0 番）と、頭（4 番）から出す最初は粒を出さないほこり。帽子を出すクリップ（HatOn）がほこりを出し始める。
    /// Kotlin の TestKeshin の particles.json と同じ中身
    /// </summary>
    private static void SampleParticles(ParticleSet p, Gimmick g)
    {
        var sparkle = new ParticleSystemDef("Sparkle", 0)
        {
            Duration = 2f, Lifetime = new FloatRange(0.5f, 1f), Speed = new FloatRange(1f, 2f), Size = new FloatRange(0.125f, 0.25f),
            ColorMin = new Vector4(1f, 0.5f, 0f, 1f), ColorMax = new Vector4(1f, 1f, 0f, 1f), Gravity = 0.25f, Space = ParticleSpace.World, Scaling = ParticleScaling.Hierarchy,
            MaxParticles = 200, Rate = 20f,
            Shape = new ParticleShape(ParticleShapeType.Cone) { Radius = 0.0625f, Angle = 15f, Rotation = new Quaternion(0.5f, 0.5f, 0.5f, 0.5f) },
            ColorOverLifetime = new ParticleGradient(),
            SizeOverLifetime = new[] { 0f, 1f, 0f, -1f, 1f, 0f, -1f, 0f },
            Image = 0, Wrap = ParticleWrap.Clamp, Blend = ParticleBlend.Additive, Tint = new Vector4(1.25f, 1.25f, 1.25f, 2f),
        };
        sparkle.Bursts.Add(new ParticleBurst(0f, 5, 10) { Cycles = 2, Interval = 0.5f, Probability = 0.5f });
        sparkle.ColorOverLifetime.Colors.Add((0f, new Vector3(1f, 1f, 1f)));
        sparkle.ColorOverLifetime.Colors.Add((1f, new Vector3(1f, 0f, 0f)));
        sparkle.ColorOverLifetime.Alphas.Add((0f, 1f));
        sparkle.ColorOverLifetime.Alphas.Add((0.75f, 1f));
        sparkle.ColorOverLifetime.Alphas.Add((1f, 0f));
        p.Systems.Add(sparkle);
        p.Systems.Add(new ParticleSystemDef("Dust", 4)
        {
            Duration = 1f, Loop = false, StartDelay = 0.25f, SimulationSpeed = 1.5f, Scaling = ParticleScaling.Shape,
            Shape = new ParticleShape(ParticleShapeType.Sphere) { Radius = 0.25f, RadiusThickness = 0f },
        });
        g.DisabledParticleEmissions.Add(1);
        g.Clips[0].Tracks.Add(new Track(TrackKind.ParticleEmission, 4, new[] { 0f, 1f, Inf, Inf }) { Particle = 1 });
    }

    /// <summary>
    /// 帽子（0 番）で鳴る場所から聞こえる音と、頭（4 番）で鳴る最初は無効な音。帽子を出すクリップ（HatOn）が頭の音も有効にする。
    /// Kotlin の TestKeshin の sounds.json と同じ中身
    /// </summary>
    private static void SampleSounds(SoundSet s, Gimmick g)
    {
        s.Clips.Add(new SoundClip("tone", Tone()));
        s.Sources.Add(new SoundSource("HatSound", 0, 0)
        {
            Volume = 0.5f, Pitch = 1.5f, Loop = true, SpatialBlend = 1f, Rolloff = SoundRolloff.Linear, MinDistance = 2f, MaxDistance = 20f,
        });
        s.Sources.Add(new SoundSource("Chime", 4, 0));
        g.DisabledSounds.Add(1);
        g.Clips[0].Tracks.Add(new Track(TrackKind.SoundEnabled, 4, new[] { 0f, 1f, Inf, Inf }) { Sound = 1 });
    }

    /// <summary>
    /// 見本の音。8000 Hz・1 チャンネルで 1100 サンプル（3 ブロック）の三角波（周期 18 サンプル、振幅 16000）。
    /// 整数だけで作るので、どの環境でも同じファイルになる（Kotlin の SampleFilesTest がこの波を確かめる）
    /// </summary>
    public static byte[] Tone() => ImaAdpcm.Encode(new[] { Triangle(1100, 18, 16000) }, 8000);

    public static short[] Triangle(int frames, int period, int amplitude)
    {
        var s = new short[frames];
        for (var i = 0; i < frames; i++)
        {
            var x = i % period * 4 * amplitude / period;
            s[i] = (short)(x < amplitude ? x : x < 3 * amplitude ? 2 * amplitude - x : x - 4 * amplitude);
        }
        return s;
    }

    /// <summary>settings.gradle.kts のあるフォルダ</summary>
    public static string RepositoryRoot()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            if (File.Exists(Path.Combine(dir.FullName, "settings.gradle.kts"))) return dir.FullName;
        }
        throw new InvalidOperationException("リポジトリのフォルダが見つかりません");
    }

    /// <summary>
    /// 歩き（2 フレーム。hips と leftUpperLeg の回転、腰の位置）と、骨を書かない待機（3 フレームのループ）。
    /// Kotlin の TestKeshin の motions.json と同じ中身。値は小数 5 桁で書いても変わらないもの
    /// </summary>
    public static void SampleMotions(MotionSet s)
    {
        s.Fps = 30;
        var walk = new AvatarMotion("walk", 2) { Hips = new[] { new Vector3(0, 0.9f, 0), new Vector3(0, 0.875f, 0.03125f) } };
        walk.Rotations[HumanBone.Hips] = new[] { Quaternion.Identity, new Quaternion(0, 0.6f, 0, 0.8f) };
        walk.Rotations[HumanBone.LeftUpperLeg] = new[] { new Quaternion(0.6f, 0, 0, 0.8f) };
        s.Motions.Add(walk);
        s.Motions.Add(new AvatarMotion("idle", 3) { Loop = true });
    }

    private static void SampleGimmick(Gimmick g)
    {
        g.Hidden.Add(0);
        g.Disabled.Add(0);
        g.DisabledSprings.Add(0);
        g.Parameters.Add(new AvatarParameter("Hat", ParamType.Bool) { Saved = true, Synced = true });
        g.Parameters.Add(new AvatarParameter("Smile", ParamType.Float) { Default = 0.5f });
        g.Parameters.Add(new AvatarParameter("Outfit", ParamType.Int) { Default = 2 });

        var hatOn = new AnimClip("HatOn", 0f);
        hatOn.Tracks.Add(new Track(TrackKind.Active, 0, new[] { 0f, 1f, Inf, Inf }));
        // 帽子を出すと髪の揺れものも動き出す（揺れものの部品は 3 番 Spine にある）
        hatOn.Tracks.Add(new Track(TrackKind.SpringEnabled, 3, new[] { 0f, 1f, Inf, Inf }) { Spring = 0 });
        g.Clips.Add(hatOn);
        var hatBlue = new AnimClip("HatBlue", 1f);
        var swap = new Track(TrackKind.Material, 0, new[] { 0f, 0f, Inf, Inf, 0.5f, 1f, Inf, Inf }) { Slot = 0 };
        swap.Materials.AddRange(new[] { 1, 2 });
        hatBlue.Tracks.Add(swap);
        g.Clips.Add(hatBlue);
        var smile = new AnimClip("Smile", 1f) { Loop = true };
        smile.Tracks.Add(new Track(TrackKind.Morph, 17, new[] { 0f, 0f, 0f, 0f, 1f, 1f, 0f, 0f }) { Morph = 0 });
        smile.Tracks.Add(new Track(TrackKind.Rotation, 4, new[] { 0f, 1f, 0f, 0f }) { Component = 3 });
        g.Clips.Add(smile);

        var hat = new AnimLayer("Hat");
        var off = new AnimState("Off");
        var toOn = new Transition { Destination = 1 };
        toOn.Conditions.Add(new Condition(0, ConditionMode.If));
        off.Transitions.Add(toOn);
        var on = new AnimState("On") { Motion = new ClipMotion(0) };
        var exit = new Transition();
        exit.Conditions.Add(new Condition(0, ConditionMode.IfNot));
        on.Transitions.Add(exit);
        hat.States.Add(off);
        hat.States.Add(on);
        g.Layers.Add(hat);

        var face = new AnimLayer("Face") { Weight = 0.5f };
        var blend = new BlendTreeMotion(BlendType.Simple1D) { Parameter = 1 };
        blend.Children.Add(new BlendChild(new ClipMotion(1)) { Threshold = 0f });
        blend.Children.Add(new BlendChild(new ClipMotion(2)) { Threshold = 1f });
        face.States.Add(new AnimState("Blend") { Speed = 2f, WriteDefaults = false, TimeParameter = 1, Motion = blend });
        var any = new Transition { Destination = 0, Duration = 0.25f, HasExitTime = true, ExitTime = 0.75f };
        any.Conditions.Add(new Condition(2, ConditionMode.Greater, 1f));
        face.AnyState.Add(any);
        g.Layers.Add(face);

        var root = new ExpressionMenu("Root");
        root.Controls.Add(new MenuControl("帽子", ControlType.Toggle) { Parameter = 0, Icon = 0 });
        root.Controls.Add(new MenuControl("Face", ControlType.SubMenu) { SubMenu = 1 });
        g.Menus.Add(root);
        var faceMenu = new ExpressionMenu("Face");
        var radial = new MenuControl("Smile", ControlType.Radial);
        radial.SubParameters.Add(1);
        faceMenu.Controls.Add(radial);
        g.Menus.Add(faceMenu);
        g.Expressions.Add(new Expression("Happy") { Gesture = 3, Clip = 2 });
        g.Expressions.Add(new Expression("Default"));
        g.Poses = new Poses(2);
        g.Poses.Items.Add(new PoseItem(1, "pose.1") { TimeParameter = 1 });
    }

    private static void SampleSprings(SpringSet s)
    {
        var hair = new Spring("Hair", PhysBoneVersion.V1_1, 4)
        {
            Owner = 3,
            Integration = Integration.Advanced,
            Pull = new SpringValue(0.2f, new[] { 0f, 1f, 0f, 0f, 1f, 0.5f, 0f, 0f }),
            SpringForce = 0.8f,
            Gravity = 0.1f,
            Radius = 0.02f,
            Endpoint = new Vector3(0, 0.1f, 0),
            Limit = new SpringLimit(LimitType.Angle) { MaxAngle = new SpringValue(45f, new[] { 0f, 1f, Inf, Inf }), Rotation = new Vector3(0, 10, 0) },
            AllowGrabbing = Permission.Self,
            Parameter = "Hair",
            AllowCollision = Permission.Others,
        };
        hair.Ignore.Add(0);
        hair.Colliders.Add(0);
        s.Springs.Add(hair);
        s.Colliders.Add(new SpringCollider("Head", 4, ColliderShape.Sphere) { Radius = 0.09f, Position = new Vector3(0, 0.07f, 0), Global = true });
        s.Colliders.Add(new SpringCollider("Floor", 1, ColliderShape.Plane));
        s.HandColliders.Add(new HandCollider("handL", 7) { Radius = 0.05f, Height = 0.15f, Position = new Vector3(0, 0.02f, 0), Rotation = new Quaternion(0, 0, 0.70710677f, 0.70710677f) });
        s.HandColliders.Add(new HandCollider("fingerIndexR", 10) { Radius = 0.01f, Height = 0.08f });
    }

    private static void SampleConstraints(ConstraintSet s)
    {
        var hat = new Constraint("Hat", ConstraintType.Parent, 0)
        {
            Weight = 0.5f,
            RotationAxes = new[] { true, false, true },
            RestPosition = new Vector3(0, 0.1f, 0),
        };
        hat.Sources.Add(new ConstraintSource(7, 1f) { Position = new Vector3(0, 0.05f, 0), Rotation = new Quaternion(0, 0, 0.70710677f, 0.70710677f) });
        s.Constraints.Add(hat);
        var head = new Constraint("Head", ConstraintType.LookAt, 4) { Roll = 15f, UpNode = 3 };
        head.Sources.Add(new ConstraintSource(10, 0.25f));
        head.Sources.Add(new ConstraintSource(7, 0.75f));
        s.Constraints.Add(head);
    }

    /// <summary>
    /// 見本 samples/minimal.keshin の中身。Humanoid の必須の骨 15 個と体のノード、骨 1 本のスキン、三角形 1 枚。
    /// マテリアル・画像・ギミック・揺れものはない（必須の骨はノードが要るので、ノードはこれより減らせない）。
    /// </summary>
    public static Avatar Minimal()
    {
        var a = new Avatar();
        a.Meta.Name = "minimal";
        a.Meta.BaseHeight = 1f;
        string[] names =
        {
            "Hips", "Spine", "Head", "LeftUpperArm", "LeftLowerArm", "LeftHand", "RightUpperArm", "RightLowerArm", "RightHand",
            "LeftUpperLeg", "LeftLowerLeg", "LeftFoot", "RightUpperLeg", "RightLowerLeg", "RightFoot", "Body",
        };
        int[] parent = { -1, 0, 1, 1, 3, 4, 1, 6, 7, 0, 9, 10, 0, 12, 13, 0 };
        for (var i = 0; i < names.Length; i++)
        {
            var node = new Node(names[i]);
            for (var c = 0; c < parent.Length; c++) if (parent[c] == i) node.Children.Add(c);
            a.Nodes.Add(node);
            if (i < 15) a.Humanoid[Enum.Parse<HumanBone>(names[i])] = i;
        }
        a.Nodes[15].Mesh = 0;
        a.Nodes[15].Skin = 0;
        var skin = new Skin();
        skin.Joints.Add(0);
        skin.InverseBindMatrices.Add(Matrix4x4.Identity);
        a.Skins.Add(skin);
        var mesh = new Mesh();
        mesh.Primitives.Add(new Primitive
        {
            Positions = new[] { new Vector3(0, 0, 0), new Vector3(1, 0, 0), new Vector3(0, 1, 0) },
            Normals = new[] { Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitZ },
            Uv0 = new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(0, 1) },
            Joints = new int[12],
            Weights = new[] { 1f, 0, 0, 0, 1f, 0, 0, 0, 1f, 0, 0, 0 },
            Indices = new[] { 0, 1, 2 },
        });
        a.Meshes.Add(mesh);
        return a;
    }

    /// <summary>
    /// 書き出す前の検査を通る、ひととおりそろったアバター。
    /// ノードは 22 個（Armature の下に Humanoid の骨、頭に帽子 Hat と髪 Hair_Root・Hair_Tip、根に体 Body）。
    /// 体はスキンとシェイプキー付き、帽子はスキンなし。マテリアル 3 つ、PNG と透明度付き JPEG、アイコン 1 枚、ギミック、揺れもの。
    /// </summary>
    public static Avatar Full()
    {
        var a = new Avatar();
        a.Meta.Name = "full";
        a.Meta.Source = "test";
        a.Meta.LicenseConfirmed = true;
        a.Meta.BaseHeight = 1.5f;

        string[] names =
        {
            "Armature", "Hips", "Spine", "Chest", "Neck", "Head", "Hat", "Hair_Root", "Hair_Tip",
            "LeftUpperLeg", "LeftLowerLeg", "LeftFoot", "RightUpperLeg", "RightLowerLeg", "RightFoot",
            "LeftUpperArm", "LeftLowerArm", "LeftHand", "RightUpperArm", "RightLowerArm", "RightHand", "Body",
        };
        foreach (var n in names) a.Nodes.Add(new Node(n));
        void Children(int parent, params int[] children) => a.Nodes[parent].Children.AddRange(children);
        Children(0, 1, 21);
        Children(1, 2, 9, 12);
        Children(2, 3);
        Children(3, 4, 15, 18);
        Children(4, 5);
        Children(5, 6, 7);
        Children(7, 8);
        Children(9, 10);
        Children(10, 11);
        Children(12, 13);
        Children(13, 14);
        Children(15, 16);
        Children(16, 17);
        Children(18, 19);
        Children(19, 20);
        a.Nodes[1].Translation = new Vector3(0, 0.75f, 0);
        a.Nodes[2].Translation = new Vector3(0, 0.125f, 0);
        a.Nodes[8].Translation = new Vector3(0, -0.25f, 0);
        a.Nodes[6].Mesh = 1;
        a.Nodes[21].Mesh = 0;
        a.Nodes[21].Skin = 0;

        var bones = new (HumanBone Bone, int Node)[]
        {
            (HumanBone.Hips, 1), (HumanBone.Spine, 2), (HumanBone.Chest, 3), (HumanBone.Neck, 4), (HumanBone.Head, 5),
            (HumanBone.LeftUpperLeg, 9), (HumanBone.LeftLowerLeg, 10), (HumanBone.LeftFoot, 11),
            (HumanBone.RightUpperLeg, 12), (HumanBone.RightLowerLeg, 13), (HumanBone.RightFoot, 14),
            (HumanBone.LeftUpperArm, 15), (HumanBone.LeftLowerArm, 16), (HumanBone.LeftHand, 17),
            (HumanBone.RightUpperArm, 18), (HumanBone.RightLowerArm, 19), (HumanBone.RightHand, 20),
        };
        foreach (var (bone, node) in bones) a.Humanoid[bone] = node;

        var skin = new Skin();
        skin.Joints.AddRange(new[] { 1, 2 });
        skin.InverseBindMatrices.Add(Matrix4x4.CreateTranslation(0, -0.75f, 0));
        skin.InverseBindMatrices.Add(Matrix4x4.CreateTranslation(0, -0.875f, 0));
        a.Skins.Add(skin);

        var body = Triangle(0, skinned: true);
        body.Morphs.Add(new MorphTarget(new[] { Vector3.Zero, new Vector3(0, 0.125f, 0), Vector3.Zero }));
        var bodyMesh = new Mesh();
        bodyMesh.Primitives.Add(body);
        bodyMesh.MorphNames.Add("vrc.blink");
        a.Meshes.Add(bodyMesh);
        var hatMesh = new Mesh();
        hatMesh.Primitives.Add(Triangle(1, skinned: false));
        a.Meshes.Add(hatMesh);

        a.Materials.Add(new Material("Body") { Image = 0, ShadeColor = new Vector3(0.5f, 0.25f, 0.75f) });
        a.Materials.Add(new Material("Hat")
        {
            Image = 1, AlphaMode = AlphaMode.Blend,
            Sampler = new Sampler(Sampler.Nearest, Sampler.Nearest, Sampler.ClampToEdge, Sampler.Repeat),
        });
        a.Materials.Add(new Material("Hat-Blue") { Shading = Shading.Unlit, BaseColor = new Vector4(0, 0, 1, 1) });

        a.Images.Add(new Image(ImageFormat.Png, TestImages.Png(4, 4), 4, 4));
        a.Images.Add(new Image(ImageFormat.Jpeg, TestImages.Jpeg4x2, 4, 2, TestImages.Png(4, 2, 0)));
        a.Icons.Add(new Image(ImageFormat.Png, TestImages.Png(8, 8), 8, 8));

        FullGimmick(a.Gimmick);
        FullSprings(a.Springs);
        FullConstraints(a.Constraints);
        SampleMotions(a.Motions);
        return a;
    }

    private static Primitive Triangle(int material, bool skinned) => new Primitive
    {
        Material = material,
        Positions = new[] { new Vector3(0, 0, 0), new Vector3(0, 1, 0), new Vector3(1, 0, 0) },
        Normals = new[] { Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitZ },
        Uv0 = new[] { new Vector2(0, 0), new Vector2(0, 1), new Vector2(1, 0) },
        Joints = skinned ? new[] { 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0 } : null,
        Weights = skinned ? new[] { 1f, 0, 0, 0, 1f, 0, 0, 0, 0.5f, 0.5f, 0, 0 } : null,
        Indices = new[] { 0, 1, 2 },
    };

    private static void FullGimmick(Gimmick g)
    {
        g.Hidden.Add(6);
        g.Parameters.Add(new AvatarParameter("Hat", ParamType.Bool) { Saved = true, Synced = true });
        g.Parameters.Add(new AvatarParameter("HatColor", ParamType.Int) { Synced = true });
        g.Parameters.Add(new AvatarParameter("Blink", ParamType.Float) { Default = 0.5f });

        var hatOn = new AnimClip("HatOn", 0f);
        hatOn.Tracks.Add(new Track(TrackKind.Active, 6, new[] { 0f, 1f, Inf, Inf }));
        g.Clips.Add(hatOn);
        var hatBlue = new AnimClip("HatBlue", 0f);
        var swap = new Track(TrackKind.Material, 6, new[] { 0f, 0f, Inf, Inf }) { Slot = 0 };
        swap.Materials.Add(2);
        hatBlue.Tracks.Add(swap);
        g.Clips.Add(hatBlue);
        var blink = new AnimClip("Blink", 1f) { Loop = true };
        blink.Tracks.Add(new Track(TrackKind.Morph, 21, new[] { 0f, 0f, 0f, 0f, 1f, 1f, 0f, 0f }) { Morph = 0 });
        blink.Tracks.Add(new Track(TrackKind.Euler, 5, new[] { 0f, 0f, 0f, 0f, 1f, 30f, 0f, 0f }) { Component = 1 });
        g.Clips.Add(blink);

        var hat = new AnimLayer("Hat");
        var off = new AnimState("Off");
        var toOn = new Transition { Destination = 1 };
        toOn.Conditions.Add(new Condition(0, ConditionMode.If));
        off.Transitions.Add(toOn);
        var on = new AnimState("On") { Motion = new ClipMotion(0) };
        var toOff = new Transition { Destination = 0 };
        toOff.Conditions.Add(new Condition(0, ConditionMode.IfNot));
        on.Transitions.Add(toOff);
        hat.States.Add(off);
        hat.States.Add(on);
        g.Layers.Add(hat);

        var face = new AnimLayer("Face") { Weight = 0.5f };
        var blend = new BlendTreeMotion(BlendType.Simple1D) { Parameter = 2 };
        blend.Children.Add(new BlendChild(new ClipMotion(2)) { Threshold = 0f });
        blend.Children.Add(new BlendChild(new ClipMotion(2)) { Threshold = 1f });
        face.States.Add(new AnimState("Blink") { Motion = blend, Speed = 2f, WriteDefaults = false, TimeParameter = 2 });
        var reset = new Transition { Destination = 0, HasExitTime = true, ExitTime = 0.75f, Duration = 0.25f };
        reset.Conditions.Add(new Condition(1, ConditionMode.Greater, 0.5f));
        face.AnyState.Add(reset);
        g.Layers.Add(face);

        var root = new ExpressionMenu("Root");
        root.Controls.Add(new MenuControl("帽子", ControlType.Toggle) { Parameter = 0, Icon = 0 });
        root.Controls.Add(new MenuControl("More", ControlType.SubMenu) { SubMenu = 1 });
        var radial = new MenuControl("Blink", ControlType.Radial);
        radial.SubParameters.Add(2);
        root.Controls.Add(radial);
        g.Menus.Add(root);
        var more = new ExpressionMenu("More");
        more.Controls.Add(new MenuControl("Blue", ControlType.Button) { Parameter = 1 });
        g.Menus.Add(more);
        g.Expressions.Add(new Expression("Happy") { Gesture = 3, Clip = 2 });
    }

    private static void FullSprings(SpringSet s)
    {
        s.Colliders.Add(new SpringCollider("Head", 5, ColliderShape.Sphere) { Radius = 0.0625f, Position = new Vector3(0, 0.125f, 0), Global = true });
        s.Colliders.Add(new SpringCollider("Floor", 0, ColliderShape.Plane));
        var hair = new Spring("Hair", PhysBoneVersion.V1_1, 7)
        {
            Endpoint = new Vector3(0, -0.125f, 0),
            Pull = 0.25f,
            SpringForce = 0.75f,
            Gravity = 0.125f,
            Radius = new SpringValue(0.03125f, new[] { 0f, 1f, 0f, 0f, 1f, 0.5f, 0f, 0f }),
            Limit = new SpringLimit(LimitType.Angle) { MaxAngle = 45f },
            Parameter = "Hair",
        };
        hair.Colliders.Add(0);
        hair.Colliders.Add(1);
        s.Springs.Add(hair);
    }

    /// <summary>6 種類を 1 つずつ</summary>
    private static void FullConstraints(ConstraintSet s)
    {
        var position = new Constraint("HatPosition", ConstraintType.Position, 6) { PositionAxes = new[] { true, false, true }, PositionOffset = new Vector3(0, 0, 0.25f) };
        position.Sources.Add(new ConstraintSource(20, 1f));
        s.Constraints.Add(position);
        var rotation = new Constraint("HairRotation", ConstraintType.Rotation, 7) { Weight = 0.5f, RestRotation = new Quaternion(0, 0.70710677f, 0, 0.70710677f) };
        rotation.Sources.Add(new ConstraintSource(5, 1f));
        s.Constraints.Add(rotation);
        var scale = new Constraint("HatScale", ConstraintType.Scale, 6) { ScaleOffset = new Vector3(2, 2, 2) };
        scale.Sources.Add(new ConstraintSource(3, 1f));
        s.Constraints.Add(scale);
        var parent = new Constraint("HatParent", ConstraintType.Parent, 6);
        parent.Sources.Add(new ConstraintSource(17, 0.5f) { Position = new Vector3(0, 0.125f, 0) });
        parent.Sources.Add(new ConstraintSource(20, 0.5f));
        s.Constraints.Add(parent);
        var aim = new Constraint("NeckAim", ConstraintType.Aim, 4) { AimAxis = Vector3.UnitY, UpAxis = Vector3.UnitZ, WorldUp = WorldUp.NodeRotation, WorldUpVector = Vector3.UnitX, UpNode = 3 };
        aim.Sources.Add(new ConstraintSource(17, 1f));
        s.Constraints.Add(aim);
        var lookAt = new Constraint("HeadLookAt", ConstraintType.LookAt, 5) { Roll = 30f };
        lookAt.Sources.Add(new ConstraintSource(20, 1f));
        s.Constraints.Add(lookAt);
    }

    public const string ShaderForward = "#ifdef VERTEX\n#version 330\nvoid main() {}\n#endif\n#ifdef FRAGMENT\n#version 330\nvoid main() {}\n#endif\n";
    public const string ShaderOutline = "#ifdef VERTEX\n#version 330\nvoid main() { gl_Position = vec4(0.0); }\n#endif\n#ifdef FRAGMENT\n#version 330\nvoid main() {}\n#endif\n";

    /// <summary>Kotlin の TestKeshin の shaders.json と同じ中身（マテリアル 0 番に、画像 1 番を貼る）</summary>
    public static void SampleShaders(ConvertedShaderSet s)
    {
        s.Notices.Add("lilToon: MIT License, Copyright (c) 2020-present lilxyzw");
        var p = new ShaderProgram("Hidden/lilToonMultiOutline");
        p.Keywords.Add("_NORMALMAP");
        p.Defaults.Add(new KeyValuePair<string, DefaultTexture>("_MainTex", DefaultTexture.White));
        p.Defaults.Add(new KeyValuePair<string, DefaultTexture>("_BumpMap", DefaultTexture.Bump));
        p.Passes.Add(new ShaderPassSource("FORWARD", ShaderForward));
        p.Passes.Add(new ShaderPassSource("FORWARD_OUTLINE", ShaderOutline));
        s.Programs.Add(p);
        var m = new MaterialShader(0, 2450) { Uv = new[] { 2f, 1f, 0.5f, 0f } };
        m.Passes.Add(new PassState { Cull = CullMode.Back, ZWrite = true });
        m.Passes.Add(new PassState { Cull = CullMode.Front, Blend = new BlendState(BlendFactor.SrcAlpha, BlendFactor.OneMinusSrcAlpha, BlendFactor.One, BlendFactor.OneMinusSrcAlpha), ZWrite = false });
        m.Values.Add(new KeyValuePair<string, float[]>("_Color", new[] { 1f, 0.5f, 0.25f, 1f }));
        m.Values.Add(new KeyValuePair<string, float[]>("_Cutoff", new[] { 0.5f }));
        m.Values.Add(new KeyValuePair<string, float[]>("_MainTex_ST", new[] { 1f, 1f, 0f, 0f }));
        m.Textures.Add(new KeyValuePair<string, ShaderTexture>("_MainTex", new ShaderTexture(1) { Srgb = true, WrapU = TextureWrap.Repeat, WrapV = TextureWrap.Clamp, Filter = TextureFilter.Bilinear, Mipmaps = false }));
        s.Materials[0] = m;
    }
}

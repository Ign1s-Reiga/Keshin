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

    private const float Inf = float.PositiveInfinity;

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
        var blend = new Blend1DMotion(2);
        blend.Children.Add(new BlendChild(0f, 2));
        blend.Children.Add(new BlendChild(1f, 2));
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
}

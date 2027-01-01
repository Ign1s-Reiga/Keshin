using System.Numerics;
using Keshin.Format.Audio;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class KeshinValidatorTest
{
    /// <summary>Full() を直して検査し、どれかの問題に <paramref name="expected"/> が含まれることを確かめる</summary>
    private static void Rejects(string expected, Action<Avatar> edit, KeshinLimits? limits = null)
    {
        var a = TestAvatars.Full();
        edit(a);
        var problems = KeshinValidator.Check(a, limits);
        Assert.True(problems.Any(p => p.Contains(expected)), $"「{expected}」がありません:\n{string.Join("\n", problems)}");
    }

    [Fact]
    public void ChecksVrmConstraints()
    {
        Constraint Add(Avatar a, ConstraintType type, Vector3 axis, params int[] sources)
        {
            var c = new Constraint("V", type, 6) { VrmAxis = axis };
            foreach (var s in sources) c.Sources.Add(new ConstraintSource(s, 1f));
            a.Constraints.Constraints.Add(c);
            return c;
        }
        Rejects("の source は 1 つにします（2 個あります）", a => Add(a, ConstraintType.VrmRotation, Vector3.UnitX, 1, 2));
        Rejects("の source が自分のノードを指しています", a => Add(a, ConstraintType.VrmRotation, Vector3.UnitX, 6));
        Rejects("の軸が +X・+Y・+Z のどれかではありません", a => Add(a, ConstraintType.VrmRoll, -Vector3.UnitX, 1));
        Rejects("の軸が ±X・±Y・±Z のどれかではありません", a => Add(a, ConstraintType.VrmAim, Vector3.One, 1));
        Rejects("localSpace・freezeToWorld・smoothing を使えません", a => Add(a, ConstraintType.VrmAim, Vector3.UnitY, 1).Smoothing = 1f);
    }

    /// <summary>Full() を直して検査し、問題が無いことを確かめる</summary>
    private static void Accepts(Action<Avatar> edit)
    {
        var a = TestAvatars.Full();
        edit(a);
        var problems = KeshinValidator.Check(a, null);
        Assert.True(problems.Count == 0, string.Join("\n", problems));
    }

    [Fact]
    public void TheFullAvatarHasNoProblems()
    {
        Assert.Empty(KeshinValidator.Check(TestAvatars.Full()));
    }

    /// <summary>VRM のスプリングボーン: 関節の並び（子孫・重なり・数・tail）、center、値の範囲、コライダーの番号</summary>
    [Fact]
    public void ChecksVrmSpringBones()
    {
        // Full() のノード: 5 Head → 6 Hat・7 Hair_Root → 8 Hair_Tip
        static void Vrm(Avatar a)
        {
            a.Springs.VrmColliders.Add(new VrmCollider(5, VrmColliderShape.Sphere) { Radius = 0.1f });
            var s = new VrmSpring("Hair") { Center = 5 };
            s.Joints.Add(new VrmJoint(7));
            s.Joints.Add(new VrmJoint(8) { Tail = new Vector3(0, -0.07f, 0) });
            s.Colliders.Add(0);
            a.Springs.VrmSprings.Add(s);
        }
        Accepts(Vrm);
        Rejects("VRM の揺れもの 0 番「Hair」の関節 1 番が、関節 0 番の子孫ではありません", a => { Vrm(a); a.Springs.VrmSprings[0].Joints[1].Node = 6; });
        Rejects("VRM の揺れもの 0 番「Hair」に回る関節がありません", a => { Vrm(a); a.Springs.VrmSprings[0].Joints.RemoveAt(1); });
        // 関節が 1 つでも、tail があれば回る
        Accepts(a => { Vrm(a); a.Springs.VrmSprings[0].Joints.RemoveAt(0); });
        Rejects("の関節 0 番のノードが、ほかの関節と重なっています", a =>
        {
            Vrm(a);
            var again = new VrmSpring("Again");
            again.Joints.Add(new VrmJoint(7));
            again.Joints.Add(new VrmJoint(8));
            a.Springs.VrmSprings.Add(again);
        });
        Rejects("の関節 0 番は最後の関節でないので tail を持てません", a => { Vrm(a); a.Springs.VrmSprings[0].Joints[0].Tail = Vector3.UnitY; });
        Rejects("の center が、最初の関節かその祖先ではありません", a => { Vrm(a); a.Springs.VrmSprings[0].Center = 8; });
        Rejects("の関節 0 番の dragForce 2 が範囲外です", a => { Vrm(a); a.Springs.VrmSprings[0].Joints[0].DragForce = 2f; });
        Rejects("colliders の 0 番目", a => { Vrm(a); a.Springs.VrmSprings[0].Colliders[0] = 3; });
        Rejects("VRM の揺れもののコライダーが多すぎます", Vrm, new KeshinLimits { MaxColliders = 0 });
    }

    [Fact]
    public void RequireListsEveryProblem()
    {
        var a = TestAvatars.Full();
        a.Meta.BaseHeight = 0f;
        a.Nodes[6].Name = "";
        var message = Assert.Throws<KeshinWriteException>(() => KeshinValidator.Require(a)).Message;
        Assert.StartsWith("書き出せません（問題が 2 件あります）\n- ", message);
        Assert.Contains("基準身長 0 m が範囲外です（0.05～20 m）", message);
        Assert.Contains("ノード 6 番の名前が空です", message);
    }

    [Fact]
    public void ChecksNamesMetaAndHumanoid()
    {
        Rejects("ノード 6 番の名前が長すぎます（257 バイト。256 バイトまで）", a => a.Nodes[6].Name = new string('a', 257));
        Rejects("マテリアル 0 番の名前に UTF-8 にできない文字", a => a.Materials[0].Name = "\ud800");
        Rejects("メッシュ 0 番のシェイプキー 0 番の名前が空です", a => a.Meshes[0].MorphNames[0] = "");
        Rejects("表示名が長すぎます", a => a.Meta.Name = new string('名', 100));
        Rejects("Humanoid の必須の骨 hips がありません", a => a.Humanoid.Remove(HumanBone.Hips));
        Rejects("Humanoid の骨 spine と chest が同じノード（2 番）を使っています", a => a.Humanoid[HumanBone.Chest] = 2);
        Rejects("Humanoid の骨 head のノードの番号 99 が範囲外です（ノードは 22 個）", a => a.Humanoid[HumanBone.Head] = 99);
    }

    [Fact]
    public void ChecksCountsAgainstTheLimits()
    {
        Rejects("ノードが多すぎます（22 個。10 個まで）", _ => { }, new KeshinLimits { MaxNodes = 10 });
        Rejects("ポリゴンが多すぎます（2 枚。1 枚まで）", _ => { }, new KeshinLimits { MaxTriangles = 1 });
        Rejects("頂点が多すぎます（6 個。5 個まで）", _ => { }, new KeshinLimits { MaxVertices = 5 });
        Rejects("プリミティブ（マテリアル枠）が多すぎます", _ => { }, new KeshinLimits { MaxMeshes = 1 });
        Rejects("シェイプキーが多すぎます", _ => { }, new KeshinLimits { MaxMorphs = 0 });
        // 差分を持つ頂点は、位置・法線・接線のどれかの差分がちょうど 0 でないもの
        Rejects("シェイプキーの差分を持つ頂点が多すぎます（1 個。0 個まで）", a => a.Meshes[0].Primitives[0].Morphs[0] = new MorphTarget(new Vector3[a.Meshes[0].Primitives[0].Positions.Length], normals: Enumerable.Range(0, a.Meshes[0].Primitives[0].Positions.Length).Select(v => v == 1 ? Vector3.UnitX : Vector3.Zero).ToArray()), new KeshinLimits { MaxMorphVertices = 0 });
        Rejects("骨にするノードが多すぎます（2 本。1 本まで）", _ => { }, new KeshinLimits { MaxBones = 1 });
        Rejects("マテリアルが多すぎます", _ => { }, new KeshinLimits { MaxMaterials = 2 });
        Rejects("パラメーターが多すぎます", _ => { }, new KeshinLimits { MaxParameters = 2 });
        Rejects("揺れもののコライダーが多すぎます", _ => { }, new KeshinLimits { MaxColliders = 1 });
    }

    [Fact]
    public void ChecksMaterialValues()
    {
        Rejects("マテリアル 0 番「Body」の基本の色に範囲外の値 2 があります（0～1）", a => a.Materials[0].BaseColor = new Vector4(2, 0, 0, 1));
        Rejects("マテリアル 0 番「Body」の影の色に範囲外の値 -0.5 があります", a => a.Materials[0].ShadeColor = new Vector3(-0.5f, 0, 0));
        Rejects("マテリアル 0 番「Body」の影のぼかしに範囲外の値 1.5 があります", a => a.Materials[0].ShadeBlur = 1.5f);
        Rejects("マテリアル 0 番「Body」の 2 段目の影の色に範囲外の値 2 があります", a => a.Materials[0].Shade2ndColor = new Vector4(0, 0, 0, 2));
        Rejects("マテリアル 2 番「Hat-Blue」に影の色が無いのに、影の境目などがあります", a => a.Materials[2].ShadeBorder = 0.4f);
        Rejects("マテリアル 0 番「Body」の切り抜きのしきい値 -1 が範囲外です（0 以上）", a => a.Materials[0].AlphaCutoff = -1f);
        Rejects("マテリアル 1 番「Hat」の拡大の方法 1 は使えません", a => a.Materials[1].Sampler = new Sampler(1, null, Sampler.Repeat, Sampler.Repeat));
        Rejects("マテリアル 1 番「Hat」の繰り返しの方法（0, 10497）は使えません", a => a.Materials[1].Sampler = new Sampler(null, null, 0, Sampler.Repeat));
        Rejects("マテリアル 2 番「Hat-Blue」に影の色が無いのに、影の画像があります", a => a.Materials[2].ShadeImage = 0);
        Rejects("マテリアル 0 番「Body」の影の画像の拡大の方法 1 は使えません", a => a.Materials[0].ShadeSampler = new Sampler(1, null, Sampler.Repeat, Sampler.Repeat));
        Rejects("マテリアル 0 番「Body」の発光の画像の縮小の方法 2 は使えません", a => a.Materials[0].EmissiveSampler = new Sampler(null, 2, Sampler.Repeat, Sampler.Repeat));
        Rejects("メッシュ 0 番のシェイプキー 0 番の最初の重み 1.5 が範囲外です（0～1）", a => a.Meshes[0].MorphWeights.Add(1.5f));
        Rejects("ノード 1 番の回転が正しいクォータニオンではありません", a => a.Nodes[1].Rotation = new Quaternion(0, 0, 0, 0));
    }

    [Fact]
    public void ChecksImagesFromTheirHeaders()
    {
        Rejects("textures/0.png の見出しの大きさ 4×4 が、指定の 8×8 と違います", a => a.Images[0] = new Image(ImageFormat.Png, TestImages.Png(4, 4), 8, 8));
        Rejects("textures/0.png の大きさ 4×4 が上限を超えています（1 辺 2 px まで）", _ => { }, new KeshinLimits { MaxTextureSize = 2 });
        Rejects("textures/1.png が PNG として読めません", a => a.Images[1] = new Image(ImageFormat.Png, TestImages.Jpeg4x2, 4, 2));
        Rejects("textures/1.jpg が JPEG として読めません", a => a.Images[1] = new Image(ImageFormat.Jpeg, TestImages.Png(4, 2), 4, 2));
        Rejects("textures/1.alpha.png がグレースケールの PNG（色の種類 0）ではありません",
            a => a.Images[1] = new Image(ImageFormat.Jpeg, TestImages.Jpeg4x2, 4, 2, TestImages.Png(4, 2, 6)));
        Rejects("textures/1.alpha.png の大きさ 2×2 が本体の 4×2 と違います",
            a => a.Images[1] = new Image(ImageFormat.Jpeg, TestImages.Jpeg4x2, 4, 2, TestImages.Png(2, 2, 0)));
        Rejects("textures/0.png は PNG なので、透明度の画像（textures/0.alpha.png）は付けられません",
            a => a.Images[0] = new Image(ImageFormat.Png, TestImages.Png(4, 4), 4, 4, TestImages.Png(4, 4, 0)));
        Rejects("テクスチャを展開したときのメモリが上限を超えています", _ => { }, new KeshinLimits { MaxTextureMemoryBytes = 10 });
        Rejects("textures/0.png が大きすぎます", _ => { }, new KeshinLimits { MaxImageFileBytes = 10 });
        Rejects("icons/0.png は PNG にします", a => a.Icons[0] = new Image(ImageFormat.Jpeg, TestImages.Jpeg4x2, 4, 2));
        Rejects("icons/0.png の大きさ 8×8 が上限を超えています（1 辺 4 px まで）", _ => { }, new KeshinLimits { MaxIconSize = 4 });
    }

    [Fact]
    public void ChecksParametersAndHidden()
    {
        Rejects("パラメーター 1 番の名前「Hat」は、ほかのパラメーターと同じです", a => a.Gimmick.Parameters[1].Name = "Hat");
        Rejects("パラメーター 0 番の名前が空です", a => a.Gimmick.Parameters[0].Name = "");
        Rejects("パラメーター 0 番「Hat」の初期値 0.5 は bool の値として範囲外です", a => a.Gimmick.Parameters[0].Default = 0.5f);
        Rejects("パラメーター 1 番「HatColor」の初期値 1.5 は int の値として範囲外です", a => a.Gimmick.Parameters[1].Default = 1.5f);
        Rejects("パラメーター 2 番「Blink」の初期値 2 は float の値として範囲外です", a => a.Gimmick.Parameters[2].Default = 2f);
        Rejects("ギミックの hidden に同じノード（6 番）が 2 回あります", a => a.Gimmick.Hidden.Add(6));
        Rejects("ギミックの hidden の 0 番目の番号 99 が範囲外です（ノードは 22 個）", a => a.Gimmick.Hidden[0] = 99);
    }

    [Fact]
    public void ChecksDisabledAndPoses()
    {
        Rejects("ギミックの disabled の 0 番目のノード 5 番にはメッシュがありません", a => a.Gimmick.Disabled.Add(5));
        Rejects("ギミックの disabled に同じノード（21 番）が 2 回あります", a => a.Gimmick.Disabled.AddRange(new[] { 21, 21 }));
        Rejects("ギミックの disabled の 0 番目の番号 99 が範囲外です（ノードは 22 個）", a => a.Gimmick.Disabled.Add(99));

        void Pose(Avatar a, int parameter, params PoseItem[] items)
        {
            a.Motions.Motions.Add(new AvatarMotion("pose.1", 1));
            a.Gimmick.Poses = new Poses(parameter);
            a.Gimmick.Poses.Items.AddRange(items);
        }
        var full = TestAvatars.Full();
        Pose(full, 1, new PoseItem(1, "pose.1") { TimeParameter = 2 });
        Assert.Empty(KeshinValidator.Check(full));

        Rejects("寝姿勢のパラメーター 0 番「Hat」が int ではありません", a => Pose(a, 0, new PoseItem(1, "pose.1")));
        Rejects("寝姿勢のパラメーターの番号 9 が範囲外です（パラメーターは 3 個）", a => Pose(a, 9, new PoseItem(1, "pose.1")));
        Rejects("寝姿勢の items が空です", a => Pose(a, 1));
        Rejects("寝姿勢の items の 0 番目の値 0 が範囲外です（1～255）", a => Pose(a, 1, new PoseItem(0, "pose.1")));
        Rejects("寝姿勢の items の 1 番目の値 1 がほかの寝姿勢と同じです", a => Pose(a, 1, new PoseItem(1, "pose.1"), new PoseItem(1, "pose.1")));
        Rejects("寝姿勢の items の 0 番目のモーション「walk」は寝姿勢の名前（pose.1～pose.255）ではありません", a => Pose(a, 1, new PoseItem(1, "walk")));
        Rejects("寝姿勢の items の 0 番目のモーション「pose.2」が motions.json にありません", a => Pose(a, 1, new PoseItem(2, "pose.2")));
        Rejects("寝姿勢の items の 0 番目の timeParameter の番号 7 が範囲外です（パラメーターは 3 個）", a => Pose(a, 1, new PoseItem(1, "pose.1") { TimeParameter = 7 }));
    }

    [Fact]
    public void ChecksSpringEnabledAndDisabledSprings()
    {
        void Toggle(Avatar a, int node, int spring)
        {
            a.Springs.Springs[0].Owner = 5;
            a.Gimmick.Clips[0].Tracks.Add(new Track(TrackKind.SpringEnabled, node, new[] { 0f, 1f, float.PositiveInfinity, float.PositiveInfinity }) { Spring = spring });
        }
        var full = TestAvatars.Full();
        full.Gimmick.DisabledSprings.Add(0);
        Toggle(full, 5, 0);
        Assert.Empty(KeshinValidator.Check(full));

        Rejects("ギミックの disabledSprings の 0 番目の番号 1 が範囲外です（揺れものは 1 個）", a => a.Gimmick.DisabledSprings.Add(1));
        Rejects("ギミックの disabledSprings に同じ揺れもの（0 番）が 2 回あります", a => a.Gimmick.DisabledSprings.AddRange(new[] { 0, 0 }));
        Rejects("揺れもの 0 番「Hair」の owner のノードの番号 40 が範囲外です", a => a.Springs.Springs[0].Owner = 40);
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番の揺れものの番号 2 が範囲外です（揺れものは 1 個）", a => Toggle(a, 5, 2));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番のノード 7 番は、揺れもの 0 番「Hair」の部品を持つノード（5 番）ではありません", a => Toggle(a, 7, 0));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番の 0 番目のキーの値 0.5 は 0 か 1 にします", a =>
        {
            Toggle(a, 5, 0);
            a.Gimmick.Clips[0].Tracks[1].Keys[1] = 0.5f;
        });
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番は kind が active なので spring は書けません", a => a.Gimmick.Clips[0].Tracks[0].Spring = 0);
    }

    [Fact]
    public void ChecksSoundsAndSoundTracks()
    {
        // 音 0 番「Hat」はノード 6 番で鳴る場所から聞こえる音、1 番「Head」はノード 5 番で鳴る音。どちらも音のファイル 0 番（1 チャンネル）
        static void Add(Avatar a)
        {
            a.Sounds.Clips.Add(new SoundClip("tone", TestAvatars.Tone()));
            a.Sounds.Sources.Add(new SoundSource("Hat", 6, 0) { SpatialBlend = 1f, Rolloff = SoundRolloff.Linear, MinDistance = 0f, MaxDistance = 0f });
            a.Sounds.Sources.Add(new SoundSource("Head", 5, 0));
        }
        Track On(int node, float value, int sound = 1) => new Track(TrackKind.SoundEnabled, node, new[] { 0f, value, float.PositiveInfinity, float.PositiveInfinity }) { Sound = sound };
        var full = TestAvatars.Full();
        Add(full);
        full.Gimmick.DisabledSounds.Add(1);
        full.Gimmick.Clips[0].Tracks.Add(On(5, 1f));
        Assert.Empty(KeshinValidator.Check(full));

        void Bad(string expected, Action<Avatar> edit) => Rejects(expected, a =>
        {
            Add(a);
            edit(a);
        });
        Bad("音 0 番「Hat」の音のファイルの番号 1 が範囲外です（音のファイルは 1 個）", a => a.Sounds.Sources[0].Clip = 1);
        Bad("音 0 番「Hat」のノードの番号 99 が範囲外です（ノードは 22 個）", a => a.Sounds.Sources[0].Node = 99);
        Bad("音 0 番「Hat」の volume 1.5 が範囲外です（0～1）", a => a.Sounds.Sources[0].Volume = 1.5f);
        Bad("音 0 番「Hat」の pitch 3 が範囲外です（0.5～2）", a => a.Sounds.Sources[0].Pitch = 3f);
        Bad("音 0 番「Hat」の pitch 0.25 が範囲外です（0.5～2）", a => a.Sounds.Sources[0].Pitch = 0.25f);
        Bad("音 0 番「Hat」の spatialBlend -0.5 が範囲外です（0～1）", a => a.Sounds.Sources[0].SpatialBlend = -0.5f);
        Bad("音 0 番「Hat」の minDistance NaN が範囲外です", a => a.Sounds.Sources[0].MinDistance = float.NaN);
        Bad("音 0 番「Hat」の maxDistance 1 が minDistance 2 より小さいです", a =>
        {
            a.Sounds.Sources[0].MinDistance = 2f;
            a.Sounds.Sources[0].MaxDistance = 1f;
        });
        Bad("音のファイル 0 番「tone」が決まりどおりの IMA ADPCM の WAV ではありません（1 か 2 チャンネル、8,000～96,000 Hz）", a => a.Sounds.Clips[0].Wav = TestImages.Png(2, 2));
        Bad("音 0 番「Hat」は場所から聞こえる音（spatialBlend が 0 より大きい）なので、音のファイルを 1 チャンネルにします", a =>
            a.Sounds.Clips[0].Wav = ImaAdpcm.Encode(new[] { new short[100], new short[100] }, 8000));
        Bad("音のファイル 1 番「spare」をどの音も使っていません", a => a.Sounds.Clips.Add(new SoundClip("spare", TestAvatars.Tone())));
        Bad("ギミックの disabledSounds の 0 番目の番号 2 が範囲外です（音は 2 個）", a => a.Gimmick.DisabledSounds.Add(2));
        Bad("ギミックの disabledSounds に同じ音（1 番）が 2 回あります", a => a.Gimmick.DisabledSounds.AddRange(new[] { 1, 1 }));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番の音の番号 2 が範囲外です（音は 2 個）", a => a.Gimmick.Clips[0].Tracks.Add(On(5, 1f, 2)));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番のノード 6 番は、音 1 番「Head」を鳴らすノード（5 番）ではありません", a => a.Gimmick.Clips[0].Tracks.Add(On(6, 1f)));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番の 0 番目のキーの値 0.5 は 0 か 1 にします", a => a.Gimmick.Clips[0].Tracks.Add(On(5, 0.5f)));
        Bad("アニメーション 0 番「HatOn」の曲線 0 番は kind が active なので sound は書けません", a => a.Gimmick.Clips[0].Tracks[0].Sound = 0);

        var limits = new KeshinLimits { MaxSoundSources = 1, MaxSoundClips = 0, MaxSoundClipBytes = 10, MaxSoundClipsBytes = 10 };
        var b = TestAvatars.Full();
        Add(b);
        var (problems, over) = KeshinValidator.Inspect(b, limits);
        Assert.Empty(problems);
        Assert.Contains("音を鳴らす場所が多すぎます（2 個。1 個まで）", over);
        Assert.Contains("音のファイルが多すぎます（1 個。0 個まで）", over);
        Assert.Contains(over, m => m.StartsWith("音のファイル 0 番「tone」が大きすぎます（") && m.EndsWith("10 バイトまで）"));
        Assert.Contains(over, m => m.StartsWith("音のファイルの合計が大きすぎます（"));
    }

    [Fact]
    public void ChecksParticlesAndParticleTracks()
    {
        // パーティクル 0 番「Sparks」はノード 6 番で画像 1 番を貼り、1 番「Dust」はノード 5 番
        static void Add(Avatar a)
        {
            var sparks = new ParticleSystemDef("Sparks", 6)
            {
                Image = 1, Shape = new ParticleShape(ParticleShapeType.Cone), ColorOverLifetime = new ParticleGradient(), SizeOverLifetime = new[] { 0f, 1f, 0f, 0f, 1f, 0f, 0f, 0f },
            };
            sparks.Bursts.Add(new ParticleBurst(0f, 1, 2));
            sparks.ColorOverLifetime.Colors.Add((0f, Vector3.One));
            sparks.ColorOverLifetime.Alphas.Add((0f, 1f));
            a.Particles.Systems.Add(sparks);
            a.Particles.Systems.Add(new ParticleSystemDef("Dust", 5));
        }
        const float inf = float.PositiveInfinity;
        Track On(int node, float value, int particle = 1, TrackKind kind = TrackKind.ParticleEmission) => new Track(kind, node, new[] { 0f, value, inf, inf }) { Particle = particle };
        var full = TestAvatars.Full();
        Add(full);
        full.Gimmick.DisabledParticleEmissions.Add(1);
        full.Gimmick.DisabledParticleRenderers.Add(0);
        full.Gimmick.Clips[0].Tracks.Add(On(5, 1f));
        full.Gimmick.Clips[0].Tracks.Add(On(6, 0f, 0, TrackKind.ParticleRenderer));
        Assert.Empty(KeshinValidator.Check(full));

        void Bad(string expected, Action<Avatar> edit) => Rejects(expected, a =>
        {
            Add(a);
            edit(a);
        });
        ParticleSystemDef S(Avatar a) => a.Particles.Systems[0];
        Bad("パーティクル 0 番「Sparks」のノードの番号 99 が範囲外です（ノードは 22 個）", a => S(a).Node = 99);
        Bad("パーティクル 0 番「Sparks」の duration 0 が範囲外です（0 より大きく 100000 まで）", a => S(a).Duration = 0f);
        Bad("パーティクル 0 番「Sparks」の startDelay -1 が範囲外です（0～100000）", a => S(a).StartDelay = -1f);
        Bad("パーティクル 0 番「Sparks」の lifetime の最小 0 が範囲外です（0 より大きく 100000 まで）", a => S(a).Lifetime = new FloatRange(0f, 1f));
        Bad("パーティクル 0 番「Sparks」の lifetime の最大 1 が最小 2 より小さいです", a => S(a).Lifetime = new FloatRange(2f, 1f));
        Bad("パーティクル 0 番「Sparks」の speed の最大 NaN が範囲外です（-100000～100000）", a => S(a).Speed = new FloatRange(0f, float.NaN));
        Bad("パーティクル 0 番「Sparks」の size の最小 -1 が範囲外です（0～100000）", a => S(a).Size = new FloatRange(-1f, 1f));
        Bad("パーティクル 0 番「Sparks」の color の 2 つ目の値が範囲外です（どれも 0～1）", a => S(a).ColorMax = new Vector4(1f, 1f, 1.5f, 1f));
        Bad("パーティクル 0 番「Sparks」の gravity 2000 が範囲外です（-1000～1000）", a => S(a).Gravity = 2000f);
        Bad("パーティクル 0 番「Sparks」の simulationSpeed 0 が範囲外です（0 より大きく 100 まで）", a => S(a).SimulationSpeed = 0f);
        Bad("パーティクル 0 番「Sparks」の maxParticles -1 が負です", a => S(a).MaxParticles = -1);
        Bad("パーティクル 0 番「Sparks」の rate -1 が範囲外です（0～100000）", a => S(a).Rate = -1f);
        Bad("パーティクル 0 番「Sparks」のバースト 0 番の time -1 が範囲外です（0～100000）", a => S(a).Bursts[0].Time = -1f);
        Bad("パーティクル 0 番「Sparks」のバースト 0 番の count 3～2 が範囲外です（0～32,767 で、最小が最大以下）", a => S(a).Bursts[0].MinCount = 3);
        Bad("パーティクル 0 番「Sparks」のバースト 0 番の cycles 0 が範囲外です（1～100,000）", a => S(a).Bursts[0].Cycles = 0);
        Bad("パーティクル 0 番「Sparks」のバースト 0 番の interval 0 が範囲外です（0 より大きく 100000 まで）", a => S(a).Bursts[0].Interval = 0f);
        Bad("パーティクル 0 番「Sparks」のバースト 0 番の probability 2 が範囲外です（0～1）", a => S(a).Bursts[0].Probability = 2f);
        Bad("パーティクル 0 番「Sparks」の shape の radiusThickness 2 が範囲外です（0～1）", a => S(a).Shape!.RadiusThickness = 2f);
        Bad("パーティクル 0 番「Sparks」の shape の angle 95 が範囲外です（0～90）", a => S(a).Shape!.Angle = 95f);
        Bad("パーティクル 0 番「Sparks」の shape の rotation が単位クォータニオンではありません", a => S(a).Shape!.Rotation = new Quaternion(0f, 0f, 0f, 2f));
        Bad("パーティクル 0 番「Sparks」の shape の scale に実数でない値があります", a => S(a).Shape!.Scale = new Vector3(float.NaN, 1f, 1f));
        Bad("パーティクル 0 番「Sparks」の colorOverLifetime の色のキーの数 0 が範囲外です（1～8 個）", a => S(a).ColorOverLifetime!.Colors.Clear());
        Bad("パーティクル 0 番「Sparks」の colorOverLifetime の透明度の 1 番目のキーの時刻 0.5 が前のキーの時刻 0.75 より前です", a =>
        {
            var g = S(a).ColorOverLifetime!;
            g.Alphas[0] = (0.75f, 1f);
            g.Alphas.Add((0.5f, 0f));
        });
        Bad("パーティクル 0 番「Sparks」の colorOverLifetime の透明度の 0 番目のキーの値 -0.5 が範囲外です（0～1）", a => S(a).ColorOverLifetime!.Alphas[0] = (0f, -0.5f));
        Bad("パーティクル 0 番「Sparks」の sizeOverLifetime の 1 番目のキーの時刻 2 が範囲外です（0～1）", a => S(a).SizeOverLifetime![4] = 2f);
        Bad("パーティクル 0 番「Sparks」の画像の番号 2 が範囲外です（画像は 2 個）", a => S(a).Image = 2);
        Bad("パーティクル 0 番「Sparks」の tint の値が範囲外です（どれも 0～16）", a => S(a).Tint = new Vector4(-1f, 1f, 1f, 1f));
        Bad("ギミックの disabledParticleEmissions の 0 番目の番号 2 が範囲外です（パーティクルは 2 個）", a => a.Gimmick.DisabledParticleEmissions.Add(2));
        Bad("ギミックの disabledParticleRenderers に同じパーティクル（1 番）が 2 回あります", a => a.Gimmick.DisabledParticleRenderers.AddRange(new[] { 1, 1 }));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番のパーティクルの番号 2 が範囲外です（パーティクルは 2 個）", a => a.Gimmick.Clips[0].Tracks.Add(On(5, 1f, 2)));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番のノード 6 番は、パーティクル 1 番「Dust」を出すノード（5 番）ではありません", a => a.Gimmick.Clips[0].Tracks.Add(On(6, 1f)));
        Bad("アニメーション 0 番「HatOn」の曲線 1 番の 0 番目のキーの値 0.5 は 0 か 1 にします", a => a.Gimmick.Clips[0].Tracks.Add(On(5, 0.5f, 1, TrackKind.ParticleRenderer)));
        Bad("アニメーション 0 番「HatOn」の曲線 0 番は kind が active なので particle は書けません", a => a.Gimmick.Clips[0].Tracks[0].Particle = 0);

        var limits = new KeshinLimits { MaxParticleSystems = 1, MaxParticlesPerSystem = 999, MaxParticleBursts = 0 };
        var b = TestAvatars.Full();
        Add(b);
        var (problems, over) = KeshinValidator.Inspect(b, limits);
        Assert.Empty(problems);
        Assert.Contains("パーティクルが多すぎます（2 個。1 個まで）", over);
        Assert.Contains("パーティクル 0 番「Sparks」の maxParticles が多すぎます（1,000 個。999 個まで）", over);
        Assert.Contains("パーティクル 0 番「Sparks」のバーストが多すぎます（1 個。0 個まで）", over);
    }

    [Fact]
    public void ChecksColliderAndCollisionTracksAndDisabledColliders()
    {
        // コライダー 0 番「Head」はノード 5 番に付け、揺れもの 0 番「Hair」の部品はノード 5 番が持つ
        Track Collider(int node, float value, int collider = 0) => new Track(TrackKind.ColliderEnabled, node, new[] { 0f, value, float.PositiveInfinity, float.PositiveInfinity }) { Collider = collider };
        Track Collision(int node, float value) => new Track(TrackKind.SpringCollision, node, new[] { 0f, value, float.PositiveInfinity, float.PositiveInfinity }) { Spring = 0 };
        var full = TestAvatars.Full();
        full.Springs.Springs[0].Owner = 5;
        full.Gimmick.DisabledColliders.Add(0);
        full.Gimmick.Clips[0].Tracks.Add(Collider(5, 1f));
        for (var v = 0; v <= 3; v++) full.Gimmick.Clips[0].Tracks.Add(Collision(5, v));
        Assert.Empty(KeshinValidator.Check(full));

        Rejects("ギミックの disabledColliders の 0 番目の番号 2 が範囲外です（コライダーは 2 個）", a => a.Gimmick.DisabledColliders.Add(2));
        Rejects("ギミックの disabledColliders に同じコライダー（1 番）が 2 回あります", a => a.Gimmick.DisabledColliders.AddRange(new[] { 1, 1 }));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番のコライダーの番号 2 が範囲外です（コライダーは 2 個）", a => a.Gimmick.Clips[0].Tracks.Add(Collider(5, 1f, 2)));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番のノード 6 番は、コライダー 0 番「Head」を付けるノード（5 番）ではありません", a => a.Gimmick.Clips[0].Tracks.Add(Collider(6, 1f)));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番の 0 番目のキーの値 0.5 は 0 か 1 にします", a => a.Gimmick.Clips[0].Tracks.Add(Collider(5, 0.5f)));
        Rejects("アニメーション 0 番「HatOn」の曲線 1 番の 0 番目のキーの値 4 は 0〜3（0 が none、1 が all、2 が self、3 が others）にします", a =>
        {
            a.Springs.Springs[0].Owner = 5;
            a.Gimmick.Clips[0].Tracks.Add(Collision(5, 4f));
        });
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番は kind が active なので collider は書けません", a => a.Gimmick.Clips[0].Tracks[0].Collider = 0);
        Rejects("kind が colliderEnabled なので spring は書けません", a =>
        {
            var t = Collider(5, 1f);
            t.Spring = 0;
            a.Gimmick.Clips[0].Tracks.Add(t);
        });
    }

    [Fact]
    public void ChecksConstraintTracksAndDisabledConstraints()
    {
        // コンストレイント 0 番「HatPosition」は、ノード 6 番の部品で source が 1 つ
        Track On(TrackKind kind, int node, float value, int component = -1) => new Track(kind, node, new[] { 0f, value, 0f, 0f }) { Constraint = 0, Component = component };
        var full = TestAvatars.Full();
        full.Gimmick.DisabledConstraints.Add(0);
        full.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintEnabled, 6, 1f));
        full.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintWeight, 6, 0.5f));
        full.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintSourceWeight, 6, -2f, 0));
        Assert.Empty(KeshinValidator.Check(full));

        Rejects("ギミックの disabledConstraints の 0 番目の番号 6 が範囲外です（コンストレイントは 6 個）", a => a.Gimmick.DisabledConstraints.Add(6));
        Rejects("ギミックの disabledConstraints に同じコンストレイント（0 番）が 2 回あります", a => a.Gimmick.DisabledConstraints.AddRange(new[] { 0, 0 }));
        Rejects("のノード 5 番は、コンストレイント 0 番「HatPosition」の部品を持つノード（6 番）ではありません", a => a.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintEnabled, 5, 1f)));
        Rejects("の source の番号 1 が範囲外です（source は 1 個）", a => a.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintSourceWeight, 6, 1f, 1)));
        Rejects("kind が constraintEnabled なので component は書けません", a => a.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintEnabled, 6, 1f, 0)));
        Rejects("0 か 1 にします", a => a.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintEnabled, 6, 0.5f)));
        Rejects("0～1 にします", a => a.Gimmick.Clips[0].Tracks.Add(On(TrackKind.ConstraintWeight, 6, 1.5f)));
        Rejects("kind が active なので constraint は書けません", a => a.Gimmick.Clips[0].Tracks.Add(new Track(TrackKind.Active, 6, new[] { 0f, 1f, 0f, 0f }) { Constraint = 0 }));
    }

    [Fact]
    public void ChecksTracks()
    {
        Rejects("アニメーション 0 番「HatOn」の長さ（秒） -1 が範囲外です（0～3600）", a => a.Gimmick.Clips[0].Length = -1f);
        Rejects("アニメーション 2 番「Blink」の曲線 0 番のシェイプキーの番号 0 が範囲外です（シェイプキーは 0 個）", a => a.Gimmick.Clips[2].Tracks[0].Node = 6);
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番は kind が active なので component は書けません", a => a.Gimmick.Clips[0].Tracks[0].Component = 0);
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番のノード 1 番にはメッシュがありません（表示を切り替えるメッシュ）", a =>
        {
            a.Gimmick.Clips[0].Tracks[0].Kind = TrackKind.RendererEnabled;
            a.Gimmick.Clips[0].Tracks[0].Node = 1;
        });
        Rejects("アニメーション 1 番「HatBlue」の曲線 0 番のマテリアル枠の番号 1 が範囲外です（マテリアル枠は 1 個）", a => a.Gimmick.Clips[1].Tracks[0].Slot = 1);
        Rejects("アニメーション 1 番「HatBlue」の曲線 0 番の materials が空です", a => a.Gimmick.Clips[1].Tracks[0].Materials.Clear());
        Rejects("アニメーション 2 番「Blink」の曲線 1 番の component 4 が範囲外です（0～3）", a =>
        {
            a.Gimmick.Clips[2].Tracks[1].Kind = TrackKind.Rotation;
            a.Gimmick.Clips[2].Tracks[1].Component = 4;
        });
        Rejects("アニメーション 2 番「Blink」の曲線 0 番の時刻が増えていく順ではありません（1 番目のキー）",
            a => a.Gimmick.Clips[2].Tracks[0].Keys = new[] { 1f, 0f, 0f, 0f, 1f, 1f, 0f, 0f });
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番のキーの並びの長さが 4 の倍数ではありません", a => a.Gimmick.Clips[0].Tracks[0].Keys = new[] { 0f, 1f, 0f });
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番にキーがありません", a => a.Gimmick.Clips[0].Tracks[0].Keys = Array.Empty<float>());
        Rejects("アニメーション 0 番「HatOn」の曲線 0 番の 0 番目のキーの値 0.5 は 0 か 1 にします", a => a.Gimmick.Clips[0].Tracks[0].Keys[1] = 0.5f);
        Rejects("アニメーション 2 番「Blink」の曲線 0 番の 1 番目のキーの値 2 は 0～1 にします", a => a.Gimmick.Clips[2].Tracks[0].Keys[5] = 2f);
        Rejects("アニメーション 1 番「HatBlue」の曲線 0 番の 0 番目のキーの値 1 は materials の中の位置（0～0）にします", a => a.Gimmick.Clips[1].Tracks[0].Keys[1] = 1f);
        Rejects("アニメーション 2 番「Blink」の曲線 0 番の 0 番目のキーの傾きに NaN があります", a => a.Gimmick.Clips[2].Tracks[0].Keys[2] = float.NaN);
        Rejects("アニメーション 2 番「Blink」の曲線 0 番のキーが多すぎます（2 個。1 個まで）", _ => { }, new KeshinLimits { MaxKeysPerTrack = 1 });
    }

    [Fact]
    public void ChecksLayersMenusAndExpressions()
    {
        Rejects("レイヤー 0 番「Hat」の最初の状態の番号 5 が範囲外です（状態は 2 個）", a => a.Gimmick.Layers[0].DefaultState = 5);
        Rejects("レイヤー 1 番「Face」の重み 2 が範囲外です（0～1）", a => a.Gimmick.Layers[1].Weight = 2f);
        Rejects("レイヤー 1 番「Face」の anyState 0 番の切り替えの秒数 61 が範囲外です（0～60）", a => a.Gimmick.Layers[1].AnyState[0].Duration = 61f);
        Rejects("レイヤー 1 番「Face」の anyState 0 番の行き先の番号 1 が範囲外です（状態は 1 個）", a => a.Gimmick.Layers[1].AnyState[0].Destination = 1);
        Rejects("レイヤー 0 番「Hat」の状態 0 番「Off」の遷移 0 番の条件 0 番のパラメーターの番号 9 が範囲外です（パラメーターは 3 個）",
            a => a.Gimmick.Layers[0].States[0].Transitions[0].Conditions[0].Parameter = 9);
        Rejects("レイヤー 0 番「Hat」の状態 1 番「On」の motion のアニメーションの番号 7 が範囲外です（アニメーションは 3 個）",
            a => a.Gimmick.Layers[0].States[1].Motion = new ClipMotion(7));
        Rejects("レイヤー 1 番「Face」の状態 0 番「Blink」の timeParameter の番号 3 が範囲外です（パラメーターは 3 個）",
            a => a.Gimmick.Layers[1].States[0].TimeParameter = 3);
        Rejects("表情メニュー 0 番「Root」の項目 0 番「帽子」のアイコンの番号 3 が範囲外です（アイコンは 1 個）", a => a.Gimmick.Menus[0].Controls[0].Icon = 3);
        Rejects("表情メニュー 0 番「Root」の項目 1 番「More」のサブメニューの番号 9 が範囲外です（表情メニューは 2 個）", a => a.Gimmick.Menus[0].Controls[1].SubMenu = 9);
        Rejects("表情メニュー 0 番「Root」の項目 2 番「Blink」のつまみのパラメーターが多すぎます（5 個。4 個まで）",
            a => a.Gimmick.Menus[0].Controls[2].SubParameters.AddRange(new[] { 0, 1, 2, 0 }));
        Rejects("表情 0 番「Happy」のハンドジェスチャーの番号 8 が範囲外です（0～7）", a => a.Gimmick.Expressions[0].Gesture = 8);
        Rejects("表情 0 番「Happy」のアニメーションの番号 5 が範囲外です（アニメーションは 3 個）", a => a.Gimmick.Expressions[0].Clip = 5);
    }

    [Fact]
    public void ChecksStateMachinePlayback()
    {
        const string off = "レイヤー 0 番「Hat」の状態 0 番「Off」";
        Rejects("パラメーター 3 番「Go」はトリガーなので、覚えておくことも同期することもできません", a => a.Gimmick.Parameters.Add(new AvatarParameter("Go", ParamType.Trigger) { Saved = true }));
        Rejects("パラメーター 2 番「Blink」の FX での型 float は使えません（型と違い、どちらもトリガーでないこと）", a => a.Gimmick.Parameters[2].AnimatorType = ParamType.Float);
        Rejects("レイヤー 0 番「Hat」の入口の遷移 0 番の行き先の番号 5 が範囲外です（状態は 2 個）", a => a.Gimmick.Layers[0].Entry.Add(new TransitionBranch(5)));
        Rejects($"{off}の遷移 0 番の行き先の分かれ 0 番の行き先の番号 7 が範囲外です（状態は 2 個）", a => a.Gimmick.Layers[0].States[0].Transitions[0].Branches.Add(new TransitionBranch(7)));
        Rejects($"{off}の遷移 0 番のオフセット 2 が範囲外です（0～1）", a => a.Gimmick.Layers[0].States[0].Transitions[0].Offset = 2f);
        Rejects($"{off}の speedParameter 1 番「HatColor」が FX で float ではありません", a => a.Gimmick.Layers[0].States[0].SpeedParameter = 1);
        Rejects($"{off}の遷移 0 番の条件 0 番はトリガーのパラメーターなので、if だけが使えます", a =>
        {
            a.Gimmick.Parameters.Add(new AvatarParameter("Go", ParamType.Trigger));
            a.Gimmick.Layers[0].States[0].Transitions[0].Conditions[0] = new Condition(3, ConditionMode.IfNot);
        });
    }

    [Fact]
    public void ChecksBlendTrees()
    {
        const string blink = "レイヤー 1 番「Face」の状態 0 番「Blink」の motion ";
        static BlendTreeMotion Tree(Avatar a) => (BlendTreeMotion)a.Gimmick.Layers[1].States[0].Motion!;
        Rejects($"{blink}のパラメーターの番号 9 が範囲外です（パラメーターは 3 個）", a => Tree(a).Parameter = 9);
        Rejects($"{blink}の縦のパラメーターの番号 -1 が範囲外です（パラメーターは 3 個）", a => Tree(a).Type = BlendType.FreeformCartesian2D);
        Rejects($"{blink}の子 0 番のパラメーターの番号 -1 が範囲外です（パラメーターは 3 個）", a => Tree(a).Type = BlendType.Direct);
        Rejects($"{blink}の子 1 番の速さ 0 が範囲外です（0.001～1000）", a => Tree(a).Children[1].TimeScale = 0f);
        Rejects($"{blink}の子 0 番のしきい値が実数ではありません（NaN）", a => Tree(a).Children[0].Threshold = float.NaN);
        Rejects($"{blink}の子 0 番のアニメーションの番号 7 が範囲外です（アニメーションは 3 個）", a => Tree(a).Children[0].Motion = new ClipMotion(7));
        Rejects($"{blink}の子 1 番の子 0 番のアニメーションの番号 8 が範囲外です（アニメーションは 3 個）", a => Tree(a).Children[1].Motion = Nested(8));
        Rejects($"{blink}の子 1 番のブレンドツリーの入れ子が深すぎます（1 段まで）", a => Tree(a).Children[1].Motion = Nested(0), new KeshinLimits { MaxBlendDepth = 1 });
        Rejects($"{blink}の子が多すぎます（2 個。1 個まで）", _ => { }, new KeshinLimits { MaxBlendChildren = 1 });
        Rejects($"{blink}の中のアニメーションとブレンドツリーが多すぎます（3 個。2 個まで）", _ => { }, new KeshinLimits { MaxBlendMotions = 2 });

        static BlendTreeMotion Nested(int clip)
        {
            var inner = new BlendTreeMotion(BlendType.Simple1D) { Parameter = 2 };
            inner.Children.Add(new BlendChild(new ClipMotion(clip)));
            return inner;
        }
    }

    [Fact]
    public void ChecksMasksAndAdditiveReferences()
    {
        Rejects("レイヤー 0 番「Hat」のマスクの 0 番目の番号 99 が範囲外です", a => a.Gimmick.Layers[0].Mask = new List<int> { 99 });
        Rejects("レイヤー 0 番「Hat」のマスクに同じノード（1 番）が 2 回あります", a => a.Gimmick.Layers[0].Mask = new List<int> { 1, 1 });
        Rejects("アニメーション 0 番「HatOn」の加算の基準のアニメーションの番号 9 が範囲外です（アニメーションは 3 個）", a => a.Gimmick.Clips[0].AdditiveReference = new AdditiveReference(9, 0f));
        Rejects("アニメーション 0 番「HatOn」の加算の基準の時刻（秒） -1 が範囲外です（0～3600）", a => a.Gimmick.Clips[0].AdditiveReference = new AdditiveReference(1, -1f));
    }

    [Fact]
    public void ChecksSprings()
    {
        Rejects("コライダー 1 番「Floor」は平面なので global にできません", a => a.Springs.Colliders[1].Global = true);
        Rejects("global のコライダーが多すぎます（1 個。0 個まで）", _ => { }, new KeshinLimits { MaxGlobalColliders = 0 });
        Rejects("コライダー 0 番「Head」の回転が正しいクォータニオンではありません", a => a.Springs.Colliders[0].Rotation = new Quaternion(0, 0, 0, 0));
        Rejects("揺れもの 0 番「Hair」の ignore に同じノード（8 番）が 2 回あります", a => a.Springs.Springs[0].Ignore.AddRange(new[] { 8, 8 }));
        Rejects("揺れもの 0 番「Hair」の colliders の 2 番目の番号 5 が範囲外です（コライダーは 2 個）", a => a.Springs.Springs[0].Colliders.Add(5));
        Rejects("揺れもの 0 番「Hair」の colliders に同じコライダー（0 番）が 2 回あります", a => a.Springs.Springs[0].Colliders.Add(0));
        Rejects("揺れもの 0 番「Hair」の根元のノードの番号 30 が範囲外です", a => a.Springs.Springs[0].Root = 30);
        Rejects("揺れもの 0 番「Hair」の radiusCurve の 1 番目のキーの位置 1.5 が範囲外です（0～1）",
            a => a.Springs.Springs[0].Radius = new SpringValue(0.03125f, new[] { 0f, 1f, 0f, 0f, 1.5f, 0.5f, 0f, 0f }));
        Rejects("揺れもの 0 番「Hair」の parameter が空です", a => a.Springs.Springs[0].Parameter = "");
        Rejects("手のコライダー 0 番「footL」の名前が handL・handR", a => a.Springs.HandColliders.Add(new HandCollider("footL", 1)));
        Rejects("手のコライダー 1 番「handL」が重なっています", a => a.Springs.HandColliders.AddRange(new[] { new HandCollider("handL", 1), new HandCollider("handL", 1) }));
        Rejects("手のコライダー 0 番「fingerIndexR」の半径か長さが負です", a => a.Springs.HandColliders.Add(new HandCollider("fingerIndexR", 1) { Height = -1f }));
        Rejects("手のコライダー 0 番「handL」のノードの番号 30 が範囲外です", a => a.Springs.HandColliders.Add(new HandCollider("handL", 30)));
        Rejects("手のコライダー 0 番「handL」の回転が正しいクォータニオンではありません", a => a.Springs.HandColliders.Add(new HandCollider("handL", 1) { Rotation = new Quaternion(0, 0, 0, 0) }));
        Rejects("揺れもの 0 番「Hair」の pull が実数ではありません（NaN）", a => a.Springs.Springs[0].Pull = float.NaN);
        Rejects("揺れもの 0 番「Hair」の endpoint に実数でない値があります", a => a.Springs.Springs[0].Endpoint = new Vector3(float.PositiveInfinity, 0, 0));
        Rejects("揺れもの 0 番「Hair」の limit.maxAngle が実数ではありません", a => a.Springs.Springs[0].Limit!.MaxAngle = float.NaN);
    }

    [Fact]
    public void ChecksConstraints()
    {
        Rejects("コンストレイントが多すぎます（6 個。5 個まで）", _ => { }, new KeshinLimits { MaxConstraints = 5 });
        Rejects("コンストレイント 0 番の名前が空です", a => a.Constraints.Constraints[0].Name = "");
        Rejects("コンストレイント 0 番「HatPosition」のノードの番号 40 が範囲外です", a => a.Constraints.Constraints[0].Node = 40);
        Rejects("コンストレイント 0 番「HatPosition」の部品を持つノードの番号 40 が範囲外です", a => a.Constraints.Constraints[0].Owner = 40);
        Rejects("コンストレイント 0 番「HatPosition」の weight 1.5 が範囲外です（0～1）", a => a.Constraints.Constraints[0].Weight = 1.5f);
        Rejects("コンストレイント 0 番「HatPosition」の smoothing -1 が範囲外です（0～3600）", a => a.Constraints.Constraints[0].Smoothing = -1f);
        Rejects("コンストレイント 0 番「HatPosition」に source がありません", a => a.Constraints.Constraints[0].Sources.Clear());
        Accepts(a =>
        {
            a.Constraints.Constraints[0].Sources.Clear();
            a.Constraints.Constraints[0].FreezeToWorld = true;
        });
        Rejects("コンストレイント 0 番「HatPosition」の source が多すぎます（2 個。1 個まで）",
            a => a.Constraints.Constraints[0].Sources.Add(new ConstraintSource(3, 1f)), new KeshinLimits { MaxConstraintSources = 1 });
        Accepts(a => a.Constraints.Constraints[0].Sources[0].Node = a.Constraints.Constraints[0].Node);
        Rejects("コンストレイント 0 番「HatPosition」の source の 0 番目の weight が実数ではありません", a => a.Constraints.Constraints[0].Sources[0].Weight = float.PositiveInfinity);
        Rejects("コンストレイント 0 番「HatPosition」の位置の成分が 3 つの真偽ではありません", a => a.Constraints.Constraints[0].PositionAxes = new[] { true });
        Rejects("コンストレイント 1 番「HairRotation」の rest の回転が正しいクォータニオンではありません", a => a.Constraints.Constraints[1].RestRotation = new Quaternion(0, 0, 0, 0));
        Rejects("コンストレイント 3 番「HatParent」の source の 0 番目の位置のずれに実数でない値があります",
            a => a.Constraints.Constraints[3].Sources[0].Position = new Vector3(float.NaN, 0, 0));
        Rejects("コンストレイント 4 番「NeckAim」の aim の長さが 0 です", a => a.Constraints.Constraints[4].AimAxis = Vector3.Zero);
        Rejects("コンストレイント 4 番「NeckAim」の worldUpVector の長さが 0 です", a => a.Constraints.Constraints[4].WorldUpVector = Vector3.Zero);
        Rejects("コンストレイント 4 番「NeckAim」の upNode の番号 -1 が範囲外です", a => a.Constraints.Constraints[4].UpNode = -1);
        Rejects("コンストレイント 5 番「HeadLookAt」の upNode が自分のノードを指しています", a => a.Constraints.Constraints[5].UpNode = 5);
        Rejects("コンストレイント 5 番「HeadLookAt」の roll が実数ではありません", a => a.Constraints.Constraints[5].Roll = float.NaN);
        Rejects("コンストレイント 4 番「NeckAim」は worldUp が none なので localSpace にできません", a =>
        {
            a.Constraints.Constraints[4].WorldUp = WorldUp.None;
            a.Constraints.Constraints[4].LocalSpace = true;
        });
    }
}

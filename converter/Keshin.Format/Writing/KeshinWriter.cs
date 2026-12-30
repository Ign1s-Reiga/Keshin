using System.Collections.Generic;
using System.IO.Compression;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// `.keshin` を書く（設計書「.keshin 形式の仕様」）。書き出す前の検査（<see cref="KeshinValidator"/>）を通してから、
    /// manifest.json・model.glb・gimmick.json・springs.json・constraints.json・motions.json・shaders.json・shaders/・画像・sounds.json・sounds/ を「全体の形」の表の順に並べ、
    /// ファイルごとの大きさと全体の大きさを確かめて tar.gz にする。
    /// <c>overLimits</c> を渡すと、サーバー設定で上げられる上限を超えても止めずにそこへ書き足す
    /// （受け取る側のサーバーが limits を上げていれば読める）。
    /// </summary>
    public static class KeshinWriter
    {
        public static byte[] Write(Avatar avatar, KeshinLimits? limits = null, CompressionLevel level = CompressionLevel.Optimal, List<string>? overLimits = null)
        {
            var l = limits ?? KeshinLimits.Default;
            var tar = KeshinArchiveWriter.Tar(Entries(avatar, l, overLimits));
            if (tar.LongLength > l.MaxExtractedBytes)
            {
                Over(overLimits, $"展開した大きさが上限を超えています（{tar.LongLength} バイト。{l.MaxExtractedBytes} バイトまで）");
            }
            var file = KeshinArchiveWriter.Gzip(tar, level);
            if (file.Length > l.MaxFileBytes) Over(overLimits, $"ファイルが大きすぎます（{file.Length} バイト。{l.MaxFileBytes} バイトまで）");
            return file;
        }

        /// <summary>tar に入れるファイルを、決まった並びで作る</summary>
        public static List<KeyValuePair<string, byte[]>> Entries(Avatar avatar, KeshinLimits? limits = null, List<string>? overLimits = null)
        {
            var l = limits ?? KeshinLimits.Default;
            KeshinValidator.Require(avatar, l, overLimits);
            var list = new List<KeyValuePair<string, byte[]>>();
            void Add(string name, byte[] bytes, int max)
            {
                if (bytes.Length > max) Over(overLimits, $"{name} が大きすぎます（{bytes.Length} バイト。{max} バイトまで）");
                list.Add(new KeyValuePair<string, byte[]>(name, bytes));
            }

            Add(ManifestWriter.FileName, ManifestWriter.Write(avatar), l.MaxManifestBytes);
            Add("model.glb", GlbWriter.Write(avatar), l.MaxModelBytes);
            if (!avatar.Gimmick.IsEmpty) Add(GimmickWriter.FileName, GimmickWriter.Write(avatar), l.MaxGimmickBytes);
            if (!avatar.Springs.IsEmpty) Add(SpringsWriter.FileName, SpringsWriter.Write(avatar), l.MaxSpringsBytes);
            if (!avatar.Constraints.IsEmpty) Add(ConstraintsWriter.FileName, ConstraintsWriter.Write(avatar), l.MaxConstraintsBytes);
            if (!avatar.Motions.IsEmpty) Add(MotionsWriter.FileName, MotionsWriter.Write(avatar), l.MaxMotionsBytes);
            if (!avatar.Shaders.IsEmpty)
            {
                Add(ShadersWriter.FileName, ShadersWriter.Write(avatar), l.MaxShadersBytes);
                var sources = ShadersWriter.Sources(avatar);
                for (var i = 0; i < sources.Count; i++) Add(ShadersWriter.SourceName(i), sources[i], l.MaxShaderSourceBytes);
            }
            for (var i = 0; i < avatar.Images.Count; i++)
            {
                var im = avatar.Images[i];
                Add($"textures/{i}.{(im.Format == ImageFormat.Png ? "png" : "jpg")}", im.Bytes, l.MaxImageFileBytes);
                if (im.Alpha != null) Add($"textures/{i}.alpha.png", im.Alpha, l.MaxImageFileBytes);
            }
            for (var i = 0; i < avatar.Icons.Count; i++) Add($"icons/{i}.png", avatar.Icons[i].Bytes, l.MaxImageFileBytes);
            if (!avatar.Sounds.IsEmpty)
            {
                Add(SoundsWriter.FileName, SoundsWriter.Write(avatar), l.MaxSoundsBytes);
                for (var i = 0; i < avatar.Sounds.Clips.Count; i++) Add(SoundsWriter.ClipName(i), avatar.Sounds.Clips[i].Wav, l.MaxSoundClipBytes);
            }
            if (!avatar.Particles.IsEmpty) Add(ParticlesWriter.FileName, ParticlesWriter.Write(avatar), l.MaxParticlesBytes);
            CheckOrder(list);
            return list;
        }

        /// <summary>上限超え。<paramref name="overLimits"/> があればそこへ足し、なければ止める</summary>
        private static void Over(List<string>? overLimits, string message)
        {
            if (overLimits == null) throw new KeshinWriteException(message);
            overLimits.Add(message);
        }

        /// <summary>中身の一覧が「全体の形」の表の名前だけで、決まった並びになっていることを確かめる</summary>
        public static void CheckOrder(IReadOnlyList<KeyValuePair<string, byte[]>> entries)
        {
            (int Group, int Number, int Alpha)? last = null;
            string lastName = "";
            for (var i = 0; i < entries.Count; i++)
            {
                var name = entries[i].Key;
                var key = SortKey(name) ?? throw new KeshinWriteException($"{name} は .keshin に入れられないファイルです");
                if (i == 0 && key.Group != 0) throw new KeshinWriteException($"先頭のファイルが manifest.json ではありません（{name}）");
                if (last is { } prev && key.CompareTo(prev) <= 0) throw new KeshinWriteException($"{name} の並びが決まりと違います（{lastName} の後ろに置けません）");
                last = key;
                lastName = name;
            }
        }

        /// <summary>並びのキー（種類・番号・本体と透明度）。表にない名前なら null</summary>
        private static (int Group, int Number, int Alpha)? SortKey(string name)
        {
            switch (name)
            {
                case "manifest.json": return (0, 0, 0);
                case "model.glb": return (1, 0, 0);
                case "gimmick.json": return (2, 0, 0);
                case "springs.json": return (3, 0, 0);
                case "constraints.json": return (4, 0, 0);
                case "motions.json": return (5, 0, 0);
                case "shaders.json": return (6, 0, 0);
            }
            if (name.StartsWith("shaders/") && name.EndsWith(".glsl"))
            {
                var digits = name.Substring("shaders/".Length, name.Length - "shaders/".Length - ".glsl".Length);
                return Number(digits) is int n ? (7, n, 0) : ((int, int, int)?)null;
            }
            if (name.StartsWith("textures/"))
            {
                var rest = name.Substring("textures/".Length);
                var dot = rest.IndexOf('.');
                if (dot < 0 || !(Number(rest.Substring(0, dot)) is int n)) return null;
                switch (rest.Substring(dot))
                {
                    case ".png":
                    case ".jpg":
                        return (8, n, 0);
                    case ".alpha.png":
                        return (8, n, 1);
                    default:
                        return null;
                }
            }
            if (name.StartsWith("icons/") && name.EndsWith(".png"))
            {
                var digits = name.Substring("icons/".Length, name.Length - "icons/".Length - ".png".Length);
                return Number(digits) is int n ? (9, n, 0) : ((int, int, int)?)null;
            }
            if (name == SoundsWriter.FileName) return (10, 0, 0);
            if (name.StartsWith("sounds/") && name.EndsWith(".wav"))
            {
                var digits = name.Substring("sounds/".Length, name.Length - "sounds/".Length - ".wav".Length);
                return Number(digits) is int n ? (11, n, 0) : ((int, int, int)?)null;
            }
            if (name == ParticlesWriter.FileName) return (12, 0, 0);
            return null;
        }

        /// <summary>0 から数える 10 進の番号（先頭に 0 を付けない）</summary>
        private static int? Number(string s)
        {
            if (s.Length == 0 || s.Length > 9) return null;
            foreach (var c in s) if (c < '0' || c > '9') return null;
            if (s.Length > 1 && s[0] == '0') return null;
            return int.Parse(s, System.Globalization.CultureInfo.InvariantCulture);
        }
    }
}

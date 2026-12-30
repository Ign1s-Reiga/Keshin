using System.Collections.Generic;

namespace Keshin.Format.Model
{
    /// <summary>音（sounds.json と sounds/）。Unity の AudioSource を写したもの</summary>
    public sealed class SoundSet
    {
        public List<SoundSource> Sources { get; } = new List<SoundSource>();

        /// <summary>番号 i の音は <c>sounds/&lt;i&gt;.wav</c> に書く</summary>
        public List<SoundClip> Clips { get; } = new List<SoundClip>();

        public bool IsEmpty => Sources.Count == 0 && Clips.Count == 0;
    }

    /// <summary>IMA ADPCM の WAV にした音 1 つ（<see cref="Audio.ImaAdpcm"/>）</summary>
    public sealed class SoundClip
    {
        public SoundClip(string name, byte[] wav)
        {
            Name = name;
            Wav = wav;
        }

        public string Name { get; set; }

        /// <summary>IMA ADPCM の WAV のファイル（1 か 2 チャンネル）</summary>
        public byte[] Wav { get; set; }
    }

    /// <summary>距離による小さくなり方（Unity の AudioRolloffMode）</summary>
    public enum SoundRolloff
    {
        /// <summary>最小距離より遠いと 最小距離 ÷ 距離。最大距離より遠くでは最大距離での大きさのまま</summary>
        Logarithmic,

        /// <summary>最小距離から最大距離までまっすぐ小さくなり、最大距離で 0</summary>
        Linear,
    }

    /// <summary>
    /// 鳴らす場所 1 つ（Unity の AudioSource）。ノードが表示され、部品が有効になったときに、<see cref="PlayOnAwake"/> なら始めから鳴らす。
    /// 隠れるか無効になると止める（Unity と同じ）
    /// </summary>
    public sealed class SoundSource
    {
        public SoundSource(string name, int node, int clip)
        {
            Name = name;
            Node = node;
            Clip = clip;
        }

        public string Name { get; set; }

        /// <summary>AudioSource を持つノード</summary>
        public int Node { get; set; }

        /// <summary>鳴らす音（<see cref="SoundSet.Clips"/> の中の位置）</summary>
        public int Clip { get; set; }

        /// <summary>0～1</summary>
        public float Volume { get; set; } = 1f;

        /// <summary>再生の速さと音の高さ（0.5～2）</summary>
        public float Pitch { get; set; } = 1f;

        public bool Loop { get; set; }

        public bool PlayOnAwake { get; set; } = true;

        /// <summary>0 なら距離と向きによらない音、1 なら場所から聞こえる音（0～1）</summary>
        public float SpatialBlend { get; set; }

        public SoundRolloff Rolloff { get; set; } = SoundRolloff.Logarithmic;

        /// <summary>m（0 より大きい）</summary>
        public float MinDistance { get; set; } = 1f;

        /// <summary>m（<see cref="MinDistance"/> より大きい）</summary>
        public float MaxDistance { get; set; } = 500f;
    }
}

using System;
using System.Text;

namespace Keshin.Format.Audio
{
    /// <summary>
    /// IMA ADPCM の WAV（設計書「sounds/&lt;番号&gt;.wav」）。.keshin の音はこの形で入れる。
    /// <list type="bullet">
    /// <item>ファイルは RIFF の見出し・fmt（20 バイト）・fact（4 バイト。1 チャンネルあたりのサンプルの数）・data の順で、ほかのチャンクは置かない</item>
    /// <item>fmt は WAVE_FORMAT_IMA_ADPCM（0x0011）、1 サンプル 4 ビット。ブロックは Microsoft の決まりの形（チャンネルごとに 4 バイトの見出し、
    /// そのあとチャンネルごとに 4 バイト（8 サンプル）ずつ交互に並べる）。ブロックの大きさはチャンネルあたり 4 × (k + 1) バイト（k は 1～2047）で、
    /// 1 ブロックのサンプルの数は 8k + 1</item>
    /// <item>最後のブロックも同じ大きさで、fact より後ろのサンプルは捨てる</item>
    /// </list>
    /// 書くときのブロックの大きさは、チャンネルあたり 11025 Hz 以下で 256、22050 Hz 以下で 512、それより上で 1024 バイト（Microsoft の決まりの値）。
    /// ステップの番号は前のブロックから引き継ぐ。最初のブロックだけは、0～88 のどれから始めると元の波との差（2 乗の和）がいちばん小さいかを試して決める
    /// （0 から始めると、ステップが育つまでの始めの数十サンプルが大きくずれる）
    /// </summary>
    public static class ImaAdpcm
    {
        public const int MinSampleRate = 8000;
        public const int MaxSampleRate = 96000;

        private const int FormatImaAdpcm = 0x0011;
        private const int HeaderBytes = 12 + 8 + 20 + 8 + 4 + 8;

        private static readonly int[] IndexTable = { -1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8 };

        private static readonly int[] StepTable =
        {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878,
            2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289,
            16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
        };

        /// <summary>チャンネルごとのサンプル（-1～1）を 16 ビットに丸めてから符号化する</summary>
        public static byte[] Encode(float[][] channels, int sampleRate)
        {
            var pcm = new short[channels.Length][];
            for (var c = 0; c < channels.Length; c++)
            {
                var src = channels[c];
                var dst = pcm[c] = new short[src.Length];
                for (var i = 0; i < src.Length; i++)
                {
                    var v = src[i];
                    dst[i] = float.IsNaN(v) ? (short)0 : (short)Math.Round(Math.Max(-1f, Math.Min(1f, v)) * 32767f);
                }
            }
            return Encode(pcm, sampleRate);
        }

        /// <summary>チャンネルごとの 16 ビットのサンプルを符号化する。チャンネルは 1 か 2、サンプルは 1 個以上</summary>
        public static byte[] Encode(short[][] channels, int sampleRate)
        {
            var ch = channels.Length;
            if (ch < 1 || ch > 2) throw new ArgumentException("チャンネルは 1 か 2 にします", nameof(channels));
            var frames = channels[0].Length;
            foreach (var c in channels) if (c.Length != frames) throw new ArgumentException("チャンネルごとのサンプルの数が違います", nameof(channels));
            if (frames == 0) throw new ArgumentException("サンプルがありません", nameof(channels));
            if (sampleRate < MinSampleRate || sampleRate > MaxSampleRate) throw new ArgumentException($"サンプリング周波数は {MinSampleRate}～{MaxSampleRate} Hz にします", nameof(sampleRate));
            var perChannel = sampleRate <= 11025 ? 256 : sampleRate <= 22050 ? 512 : 1024;
            var blockAlign = perChannel * ch;
            var samplesPerBlock = (perChannel - 4) * 2 + 1;
            var blocks = (frames + samplesPerBlock - 1) / samplesPerBlock;
            var data = (long)blocks * blockAlign;
            if (HeaderBytes + data > int.MaxValue) throw new ArgumentException("音が長すぎます", nameof(channels));
            var output = new byte[HeaderBytes + (int)data];
            var w = 0;
            void Tag(string s)
            {
                Encoding.ASCII.GetBytes(s, 0, 4, output, w);
                w += 4;
            }
            void U16(int v)
            {
                output[w++] = (byte)v;
                output[w++] = (byte)(v >> 8);
            }
            void U32(long v)
            {
                U16((int)(v & 0xFFFF));
                U16((int)((v >> 16) & 0xFFFF));
            }
            Tag("RIFF");
            U32(output.Length - 8);
            Tag("WAVE");
            Tag("fmt ");
            U32(20);
            U16(FormatImaAdpcm);
            U16(ch);
            U32(sampleRate);
            U32(ByteRate(blockAlign, sampleRate, samplesPerBlock));
            U16(blockAlign);
            U16(4);
            U16(2);
            U16(samplesPerBlock);
            Tag("fact");
            U32(4);
            U32(frames);
            Tag("data");
            U32(data);

            var predictor = new int[ch];
            var index = new int[ch];
            for (var c = 0; c < ch; c++) index[c] = BestFirstIndex(channels[c], samplesPerBlock);
            var groups = (samplesPerBlock - 1) / 8;
            for (var b = 0; b < blocks; b++)
            {
                var first = b * samplesPerBlock;
                short Sample(int c, int i)
                {
                    var src = channels[c];
                    return first + i < frames ? src[first + i] : src[frames - 1];
                }
                for (var c = 0; c < ch; c++)
                {
                    // ブロックの最初のサンプルは見出しにそのまま書く
                    predictor[c] = Sample(c, 0);
                    U16(predictor[c] & 0xFFFF);
                    output[w++] = (byte)index[c];
                    output[w++] = 0;
                }
                for (var g = 0; g < groups; g++)
                {
                    for (var c = 0; c < ch; c++)
                    {
                        for (var k = 0; k < 8; k += 2)
                        {
                            var lo = EncodeNibble(Sample(c, 1 + g * 8 + k), ref predictor[c], ref index[c]);
                            var hi = EncodeNibble(Sample(c, 2 + g * 8 + k), ref predictor[c], ref index[c]);
                            output[w++] = (byte)(lo | (hi << 4));
                        }
                    }
                }
            }
            return output;
        }

        private static long ByteRate(int blockAlign, int sampleRate, int samplesPerBlock) => (long)blockAlign * sampleRate / samplesPerBlock;

        /// <summary>最初のブロックを、どのステップの番号から始めるといちばん元の波に近いか</summary>
        private static int BestFirstIndex(short[] samples, int samplesPerBlock)
        {
            var n = Math.Min(samples.Length, samplesPerBlock);
            var best = 0;
            var bestError = long.MaxValue;
            for (var start = 0; start <= 88; start++)
            {
                int predictor = samples[0], index = start;
                long error = 0;
                for (var i = 1; i < n && error < bestError; i++)
                {
                    EncodeNibble(samples[i], ref predictor, ref index);
                    long d = samples[i] - predictor;
                    error += d * d;
                }
                if (error < bestError)
                {
                    bestError = error;
                    best = start;
                }
            }
            return best;
        }

        /// <summary>1 サンプルを 4 ビットにし、復号したときと同じ値で予測とステップを進める</summary>
        private static int EncodeNibble(int sample, ref int predictor, ref int index)
        {
            var step = StepTable[index];
            var delta = sample - predictor;
            var nibble = 0;
            if (delta < 0)
            {
                nibble = 8;
                delta = -delta;
            }
            if (delta >= step)
            {
                nibble |= 4;
                delta -= step;
            }
            if (delta >= step >> 1)
            {
                nibble |= 2;
                delta -= step >> 1;
            }
            if (delta >= step >> 2) nibble |= 1;
            DecodeNibble(nibble, ref predictor, ref index);
            return nibble;
        }

        private static void DecodeNibble(int nibble, ref int predictor, ref int index)
        {
            var step = StepTable[index];
            var diff = step >> 3;
            if ((nibble & 1) != 0) diff += step >> 2;
            if ((nibble & 2) != 0) diff += step >> 1;
            if ((nibble & 4) != 0) diff += step;
            predictor += (nibble & 8) != 0 ? -diff : diff;
            if (predictor > 32767) predictor = 32767;
            else if (predictor < -32768) predictor = -32768;
            index += IndexTable[nibble];
            if (index < 0) index = 0;
            else if (index > 88) index = 88;
        }

        /// <summary>
        /// 決まりどおりの IMA ADPCM の WAV なら、その形。そうでなければ null。
        /// 見出しとチャンクの並び・大きさに加えて、どのブロックの見出しもステップの番号が 0～88 で、予備のバイトが 0 であることを見る
        /// </summary>
        public static ImaAdpcmInfo? Info(byte[] wav)
        {
            if (wav.Length < HeaderBytes) return null;
            int U16(int at) => wav[at] | (wav[at + 1] << 8);
            long U32(int at) => (uint)(U16(at) | (U16(at + 2) << 16));
            bool Tag(int at, string s) => wav[at] == s[0] && wav[at + 1] == s[1] && wav[at + 2] == s[2] && wav[at + 3] == s[3];
            if (!Tag(0, "RIFF") || U32(4) != wav.Length - 8 || !Tag(8, "WAVE")) return null;
            if (!Tag(12, "fmt ") || U32(16) != 20 || U16(20) != FormatImaAdpcm) return null;
            var ch = U16(22);
            var rate = U32(24);
            var blockAlign = U16(32);
            var samplesPerBlock = U16(38);
            if (ch < 1 || ch > 2 || rate < MinSampleRate || rate > MaxSampleRate || U16(34) != 4 || U16(36) != 2) return null;
            if (blockAlign % (4 * ch) != 0) return null;
            var k = blockAlign / (4 * ch) - 1;
            if (k < 1 || k > 2047 || samplesPerBlock != 8 * k + 1) return null;
            if (U32(28) != ByteRate(blockAlign, (int)rate, samplesPerBlock)) return null;
            if (!Tag(40, "fact") || U32(44) != 4) return null;
            var frames = U32(48);
            if (frames < 1) return null;
            if (!Tag(52, "data")) return null;
            var blocks = (frames + samplesPerBlock - 1) / samplesPerBlock;
            if (U32(56) != blocks * blockAlign || HeaderBytes + blocks * blockAlign != wav.Length) return null;
            for (var b = 0; b < blocks; b++)
            {
                for (var c = 0; c < ch; c++)
                {
                    var at = HeaderBytes + (int)b * blockAlign + c * 4;
                    if (wav[at + 2] > 88 || wav[at + 3] != 0) return null;
                }
            }
            return new ImaAdpcmInfo(ch, (int)rate, (int)frames, blockAlign, samplesPerBlock);
        }

        /// <summary>チャンネルを交互に並べた 16 ビットのサンプル（fact の数まで）。決まりどおりでなければ例外</summary>
        public static short[] Decode(byte[] wav)
        {
            var info = Info(wav) ?? throw new ArgumentException("IMA ADPCM の WAV ではありません", nameof(wav));
            var ch = info.Channels;
            var output = new short[info.Frames * ch];
            var block = new short[info.SamplesPerBlock * ch];
            var blocks = (info.Frames + info.SamplesPerBlock - 1) / info.SamplesPerBlock;
            for (var b = 0; b < blocks; b++)
            {
                DecodeBlock(wav, HeaderBytes + b * info.BlockAlign, ch, info.SamplesPerBlock, block);
                var count = Math.Min(info.SamplesPerBlock, info.Frames - b * info.SamplesPerBlock);
                Array.Copy(block, 0, output, b * info.SamplesPerBlock * ch, count * ch);
            }
            return output;
        }

        private static void DecodeBlock(byte[] wav, int at, int ch, int samplesPerBlock, short[] output)
        {
            var predictor = new int[ch];
            var index = new int[ch];
            for (var c = 0; c < ch; c++)
            {
                predictor[c] = (short)(wav[at + c * 4] | (wav[at + c * 4 + 1] << 8));
                index[c] = wav[at + c * 4 + 2];
                output[c] = (short)predictor[c];
            }
            var p = at + 4 * ch;
            for (var g = 0; g < (samplesPerBlock - 1) / 8; g++)
            {
                for (var c = 0; c < ch; c++)
                {
                    for (var k = 0; k < 4; k++)
                    {
                        var v = wav[p++];
                        var i = 1 + g * 8 + k * 2;
                        DecodeNibble(v & 0x0F, ref predictor[c], ref index[c]);
                        output[i * ch + c] = (short)predictor[c];
                        DecodeNibble(v >> 4, ref predictor[c], ref index[c]);
                        output[(i + 1) * ch + c] = (short)predictor[c];
                    }
                }
            }
        }
    }

    /// <summary>IMA ADPCM の WAV の形。<see cref="Frames"/> は 1 チャンネルあたりのサンプルの数</summary>
    public sealed class ImaAdpcmInfo
    {
        public ImaAdpcmInfo(int channels, int sampleRate, int frames, int blockAlign, int samplesPerBlock)
        {
            Channels = channels;
            SampleRate = sampleRate;
            Frames = frames;
            BlockAlign = blockAlign;
            SamplesPerBlock = samplesPerBlock;
        }

        public int Channels { get; }
        public int SampleRate { get; }
        public int Frames { get; }
        public int BlockAlign { get; }
        public int SamplesPerBlock { get; }

        /// <summary>秒</summary>
        public double Seconds => (double)Frames / SampleRate;
    }
}

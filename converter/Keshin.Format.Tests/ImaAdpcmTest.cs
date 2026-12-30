using Keshin.Format.Audio;

namespace Keshin.Format.Tests;

public class ImaAdpcmTest
{
    private static short[] Sine(int frames, int rate, float hz) =>
        Enumerable.Range(0, frames).Select(i => (short)Math.Round(16000 * Math.Sin(2 * Math.PI * hz * i / rate))).ToArray();

    private static double Snr(short[] reference, short[] decoded, int channels, int channel)
    {
        double signal = 0, noise = 0;
        for (var i = channel; i < decoded.Length; i += channels)
        {
            signal += (double)reference[i / channels] * reference[i / channels];
            var e = decoded[i] - reference[i / channels];
            noise += (double)e * e;
        }
        return 10 * Math.Log10(signal / noise);
    }

    [Theory]
    [InlineData(1, 8000, 1, 256)]
    [InlineData(1, 11025, 505, 256)]
    [InlineData(1, 22050, 506, 512)]
    [InlineData(2, 44100, 44100, 2048)]
    [InlineData(1, 48000, 2041 * 3, 1024)]
    [InlineData(2, 96000, 7, 2048)]
    public void WritesTheBlocksOfTheRateAndReadsThemBack(int channels, int rate, int frames, int blockAlign)
    {
        var data = Enumerable.Range(0, channels).Select(c => Sine(frames, rate, 440f * (c + 1))).ToArray();
        var wav = ImaAdpcm.Encode(data, rate);
        var info = ImaAdpcm.Info(wav)!;
        Assert.Equal(channels, info.Channels);
        Assert.Equal(rate, info.SampleRate);
        Assert.Equal(frames, info.Frames);
        Assert.Equal(blockAlign, info.BlockAlign);
        Assert.Equal((blockAlign / channels - 4) * 2 + 1, info.SamplesPerBlock);
        Assert.Equal(60 + (frames + info.SamplesPerBlock - 1) / info.SamplesPerBlock * blockAlign, wav.Length);
        var decoded = ImaAdpcm.Decode(wav);
        Assert.Equal(frames * channels, decoded.Length);
        for (var c = 0; c < channels; c++)
        {
            // ブロックの最初のサンプルは見出しにそのまま入る
            Assert.Equal(data[c][0], decoded[c]);
            if (frames > 100) Assert.True(Snr(data[c], decoded, channels, c) > 25, $"チャンネル {c} の SN 比 {Snr(data[c], decoded, channels, c)}");
        }
    }

    [Fact]
    public void RoundsFloatSamplesTo16Bits()
    {
        var wav = ImaAdpcm.Encode(new[] { new[] { 1f, -1f, 2f, float.NaN } }, 8000);
        Assert.Equal(ImaAdpcm.Encode(new[] { new short[] { 32767, -32767, 32767, 0 } }, 8000), wav);
    }

    [Fact]
    public void TheSameSamplesGiveTheSameFile()
    {
        Assert.Equal(TestAvatars.Tone(), TestAvatars.Tone());
        var info = ImaAdpcm.Info(TestAvatars.Tone())!;
        Assert.Equal((1, 8000, 1100, 3), (info.Channels, info.SampleRate, info.Frames, (info.Frames + info.SamplesPerBlock - 1) / info.SamplesPerBlock));
    }

    [Fact]
    public void ReadsNothingFromBrokenFiles()
    {
        var wav = TestAvatars.Tone();
        byte[] With(int at, params byte[] bytes)
        {
            var copy = (byte[])wav.Clone();
            bytes.CopyTo(copy, at);
            return copy;
        }
        Assert.Null(ImaAdpcm.Info(Array.Empty<byte>()));
        Assert.Null(ImaAdpcm.Info(TestImages.Png(2, 2)));
        Assert.Null(ImaAdpcm.Info(wav.Take(wav.Length - 1).ToArray()));
        Assert.Null(ImaAdpcm.Info(wav.Append((byte)0).ToArray()));
        Assert.Null(ImaAdpcm.Info(With(20, 1, 0)));                 // PCM
        Assert.Null(ImaAdpcm.Info(With(22, 3, 0)));                 // 3 チャンネル
        Assert.Null(ImaAdpcm.Info(With(24, 0x3F, 0x1F, 0, 0)));     // 7999 Hz（8000 Hz 未満）
        Assert.Null(ImaAdpcm.Info(With(38, 0, 1)));                 // 1 ブロックのサンプルの数が合わない
        Assert.Null(ImaAdpcm.Info(With(48, 0, 0, 0, 0)));           // サンプルが 0 個
        Assert.Null(ImaAdpcm.Info(With(48, 0xF2, 0x03, 0, 0)));     // 1010 サンプルなら 2 ブロックで、data の 3 ブロックと合わない
        Assert.Null(ImaAdpcm.Info(With(60 + 2, 89)));               // ステップの番号が 88 を超える
        Assert.Null(ImaAdpcm.Info(With(60 + 256 + 3, 1)));          // 2 つ目のブロックの見出しの予備のバイト
        Assert.NotNull(ImaAdpcm.Info(With(48, 0xF3, 0x03, 0, 0)));  // 1011 サンプルは 3 ブロック（最後のブロックの残りは捨てる）
    }

    [Fact]
    public void RejectsWhatItCannotWrite()
    {
        Assert.Throws<ArgumentException>(() => ImaAdpcm.Encode(new[] { new short[1], new short[1], new short[1] }, 8000));
        Assert.Throws<ArgumentException>(() => ImaAdpcm.Encode(new[] { new short[1], new short[2] }, 8000));
        Assert.Throws<ArgumentException>(() => ImaAdpcm.Encode(new[] { new short[0] }, 8000));
        Assert.Throws<ArgumentException>(() => ImaAdpcm.Encode(new[] { new short[1] }, 7999));
        Assert.Throws<ArgumentException>(() => ImaAdpcm.Encode(new[] { new short[1] }, 96001));
    }
}

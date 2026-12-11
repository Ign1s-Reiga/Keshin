using Keshin.Format;
using Keshin.Format.Images;
using Keshin.Format.Model;

namespace Keshin.Cli;

/// <summary>
/// テクスチャを 1 辺の上限とメモリの予算に収め、形式を選ぶ（設計書「CLI の読み込み」の画像の行）。
/// 縮めない画像で形式も変えないものは、元のバイト列のまま使う。
/// 既定では縮めた画像を PNG にし、<c>jpeg</c> ならすべて JPEG（透明度があれば透明度の PNG を付ける）にする
/// </summary>
public static class ImageProcessing
{
    public static void Apply(Avatar avatar, IImageCodec codec, bool jpeg, KeshinLimits limits, List<string> warnings)
    {
        var sizes = avatar.Images.Select(i => (i.Width, i.Height)).ToList();
        var fitted = ImageBudget.Fit(sizes, limits.MaxTextureSize, limits.MaxTextureMemoryBytes);
        for (var i = 0; i < avatar.Images.Count; i++)
        {
            var source = avatar.Images[i];
            var resize = fitted[i] != (source.Width, source.Height);
            var format = jpeg ? ImageFormat.Jpeg : resize ? ImageFormat.Png : source.Format;
            if (!resize && format == source.Format) continue;
            var rgba = codec.Decode(source.Bytes) ?? throw new ConvertException($"テクスチャの画像 {i} 番を展開できません");
            if (rgba.Width != source.Width || rgba.Height != source.Height)
            {
                throw new ConvertException($"テクスチャの画像 {i} 番の大きさが見出し（{source.Width}×{source.Height}）と展開したもの（{rgba.Width}×{rgba.Height}）で違います");
            }
            if (resize)
            {
                rgba = ImageResize.Downscale(rgba, fitted[i].Width, fitted[i].Height);
                warnings.Add($"テクスチャの画像 {i} 番を {source.Width}×{source.Height} から {rgba.Width}×{rgba.Height} に縮めました");
            }
            avatar.Images[i] = ImageEncoder.Encode(codec, rgba, format);
        }
    }
}

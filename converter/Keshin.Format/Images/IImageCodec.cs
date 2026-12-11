namespace Keshin.Format.Images
{
    /// <summary>
    /// 画像の展開と書き出しの差し替え口（設計書「変換ツール（C#）の作り方」）。
    /// 共通部分は外部のライブラリに依存しないので、CLI は SkiaSharp、Unity アドオンは Unity の機能で中身を書く
    /// </summary>
    public interface IImageCodec
    {
        /// <summary>PNG・JPEG などを展開する。読めなければ null</summary>
        RgbaImage? Decode(byte[] bytes);

        /// <summary>PNG にする。透明な画素がなければ RGB で書いてよい</summary>
        byte[] EncodePng(RgbaImage image);

        /// <summary>JPEG にする。透明度は捨てる</summary>
        byte[] EncodeJpeg(RgbaImage image, int quality);

        /// <summary>1 画素 1 バイトのグレースケール（色の種類 0）の PNG にする</summary>
        byte[] EncodeGrayPng(byte[] gray, int width, int height);
    }
}

using System;
using System.Collections;
using System.Globalization;
using System.Text;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// JSON の書き出し（設計書「共通の決まり」の JSON の書き方）。
    /// 書けるのは null・文字列・真偽・int・long・float・<see cref="JsonObject"/>・配列やリスト。
    /// 実数は f32 に戻して同じ値になる書き方（G9）にし、NaN と無限大は拒む。double は受け付けない。
    /// </summary>
    public static class JsonWriter
    {
        private static readonly UTF8Encoding StrictUtf8 = new UTF8Encoding(false, true);

        public static string Write(object? value)
        {
            var sb = new StringBuilder();
            Append(sb, value);
            return sb.ToString();
        }

        /// <summary>BOM なしの UTF-8。対になっていないサロゲートがあれば拒む</summary>
        public static byte[] WriteUtf8(object? value)
        {
            var text = Write(value);
            try
            {
                return StrictUtf8.GetBytes(text);
            }
            catch (EncoderFallbackException)
            {
                throw new KeshinWriteException("JSON の文字列に UTF-8 にできない文字（対になっていないサロゲート）があります");
            }
        }

        public static string Number(float f)
        {
            if (float.IsNaN(f) || float.IsInfinity(f)) throw new KeshinWriteException("NaN や無限大は JSON に書けません");
            return f.ToString("G9", CultureInfo.InvariantCulture);
        }

        private static void Append(StringBuilder sb, object? v)
        {
            switch (v)
            {
                case null:
                    sb.Append("null");
                    break;
                case string s:
                    Quote(sb, s);
                    break;
                case bool b:
                    sb.Append(b ? "true" : "false");
                    break;
                case int i:
                    sb.Append(i.ToString(CultureInfo.InvariantCulture));
                    break;
                case long l:
                    sb.Append(l.ToString(CultureInfo.InvariantCulture));
                    break;
                case float f:
                    sb.Append(Number(f));
                    break;
                case JsonObject o:
                    sb.Append('{');
                    var first = true;
                    foreach (var kv in o)
                    {
                        if (!first) sb.Append(',');
                        first = false;
                        Quote(sb, kv.Key);
                        sb.Append(':');
                        Append(sb, kv.Value);
                    }
                    sb.Append('}');
                    break;
                case IEnumerable e:
                    sb.Append('[');
                    var firstItem = true;
                    foreach (var item in e)
                    {
                        if (!firstItem) sb.Append(',');
                        firstItem = false;
                        Append(sb, item);
                    }
                    sb.Append(']');
                    break;
                default:
                    throw new ArgumentException($"JSON に書けない値です: {v.GetType().Name}");
            }
        }

        private static void Quote(StringBuilder sb, string s)
        {
            sb.Append('"');
            foreach (var c in s)
            {
                switch (c)
                {
                    case '"': sb.Append("\\\""); break;
                    case '\\': sb.Append("\\\\"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    case '\b': sb.Append("\\b"); break;
                    case '\f': sb.Append("\\f"); break;
                    default:
                        if (c < ' ') sb.Append("\\u").Append(((int)c).ToString("x4", CultureInfo.InvariantCulture));
                        else sb.Append(c);
                        break;
                }
            }
            sb.Append('"');
        }
    }
}

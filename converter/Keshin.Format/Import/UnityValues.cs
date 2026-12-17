using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Import
{
    /// <summary>
    /// Unity の部品から読んだ値の木を読む。オブジェクトは文字列をキーにした辞書、配列はリスト、数は int・long・float・double、
    /// ほかに文字列・真偽・null。CLI は書き出しスクリプトの JSON から、Unity アドオンは部品のシリアライズされた欄から、この木を作る
    /// </summary>
    internal static class UnityValues
    {
        public static object? Get(IDictionary<string, object?> o, string key, string what)
        {
            if (!o.TryGetValue(key, out var v)) throw new ImportException($"{what} に {key} がありません");
            return v;
        }

        private static ImportException WrongType(string key, string what) => new ImportException($"{what} の {key} の型が違います");

        public static string Str(IDictionary<string, object?> o, string key, string what) => Get(o, key, what) as string ?? throw WrongType(key, what);

        public static string? OptStr(IDictionary<string, object?> o, string key) => o.TryGetValue(key, out var v) ? v as string : null;

        public static bool Bool(IDictionary<string, object?> o, string key, string what) => Get(o, key, what) is bool b ? b : throw WrongType(key, what);

        /// <summary>無ければ偽</summary>
        public static bool OptBool(IDictionary<string, object?> o, string key, string what) => o.TryGetValue(key, out var v) && (v is bool b ? b : throw WrongType(key, what));

        public static IList<object?> Arr(IDictionary<string, object?> o, string key, string what) => Get(o, key, what) as IList<object?> ?? throw WrongType(key, what);

        public static IDictionary<string, object?>? OptObj(IDictionary<string, object?> o, string key) => o.TryGetValue(key, out var v) ? v as IDictionary<string, object?> : null;

        public static bool IsNumber(object? v) => v is int || v is long || v is float || v is double;

        /// <summary>数を float に。数でなければ NaN</summary>
        public static float Number(object? v)
        {
            switch (v)
            {
                case int i: return i;
                case long l: return l;
                case float f: return f;
                case double d: return (float)d;
                default: return float.NaN;
            }
        }

        public static bool Finite(float f) => !float.IsNaN(f) && !float.IsInfinity(f);

        public static int Int(IDictionary<string, object?> o, string key, string what)
        {
            var v = Get(o, key, what);
            if (!IsNumber(v)) throw WrongType(key, what);
            switch (v)
            {
                case int i:
                    return i;
                case long l when l >= int.MinValue && l <= int.MaxValue:
                    return (int)l;
                default:
                    throw new ImportException($"{what} の {key} が整数ではありません");
            }
        }

        public static float Float(IDictionary<string, object?> o, string key, string what)
        {
            var v = Get(o, key, what);
            if (!IsNumber(v)) throw WrongType(key, what);
            var f = Number(v);
            if (!Finite(f)) throw new ImportException($"{what} の {key} が実数ではありません");
            return f;
        }

        /// <summary>無ければ <paramref name="fallback"/></summary>
        public static float OptFloat(IDictionary<string, object?> o, string key, string what, float fallback) => o.ContainsKey(key) ? Float(o, key, what) : fallback;

        public static float[] Floats(IDictionary<string, object?> o, string key, int count, string what)
        {
            var a = Arr(o, key, what);
            if (a.Count != count) throw new ImportException($"{what} の {key} は数 {count} 個にします");
            var result = new float[count];
            for (var i = 0; i < count; i++)
            {
                var f = Number(a[i]);
                if (!IsNumber(a[i]) || !Finite(f)) throw new ImportException($"{what} の {key} に実数ではない値があります");
                result[i] = f;
            }
            return result;
        }

        public static Vector3 Vec(IDictionary<string, object?> o, string key, string what)
        {
            var f = Floats(o, key, 3, what);
            return new Vector3(f[0], f[1], f[2]);
        }

        /// <summary>配列の要素の [x, y, z]</summary>
        public static Vector3 Vec(object? a, string what)
        {
            if (!(a is IList<object?> list) || list.Count != 3) throw new ImportException($"{what} は数 3 個にします");
            var f = new float[3];
            for (var i = 0; i < 3; i++)
            {
                f[i] = Number(list[i]);
                if (!IsNumber(list[i]) || !Finite(f[i])) throw new ImportException($"{what} に実数ではない値があります");
            }
            return new Vector3(f[0], f[1], f[2]);
        }

        /// <summary>名前を「」でくくって 5 個まで並べる</summary>
        public static string Names(List<string> names)
        {
            var parts = new List<string>();
            for (var i = 0; i < names.Count && i < 5; i++) parts.Add($"「{names[i]}」");
            return string.Join("、", parts) + (names.Count > 5 ? " など" : "");
        }
    }
}

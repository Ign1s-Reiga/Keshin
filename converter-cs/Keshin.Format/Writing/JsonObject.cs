using System;
using System.Collections;
using System.Collections.Generic;

namespace Keshin.Format.Writing
{
    /// <summary>書き出す JSON のオブジェクト。キーは足した順に並ぶ。同じキーは 2 回足せない</summary>
    public sealed class JsonObject : IEnumerable<KeyValuePair<string, object?>>
    {
        private readonly List<KeyValuePair<string, object?>> members = new List<KeyValuePair<string, object?>>();
        private readonly HashSet<string> keys = new HashSet<string>(StringComparer.Ordinal);

        public int Count => members.Count;

        public JsonObject Add(string key, object? value)
        {
            if (!keys.Add(key)) throw new ArgumentException($"同じキーが 2 回あります: {key}");
            members.Add(new KeyValuePair<string, object?>(key, value));
            return this;
        }

        public IEnumerator<KeyValuePair<string, object?>> GetEnumerator() => members.GetEnumerator();

        IEnumerator IEnumerable.GetEnumerator() => GetEnumerator();
    }
}

using System;

namespace Keshin.Format.Import
{
    /// <summary>Unity から読んだ値が想定と違うときに投げる。メッセージはそのまま利用者に見せる</summary>
    public sealed class ImportException : Exception
    {
        public ImportException(string message) : base(message)
        {
        }
    }
}

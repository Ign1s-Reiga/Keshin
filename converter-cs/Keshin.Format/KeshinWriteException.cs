using System;

namespace Keshin.Format
{
    /// <summary>決まりに合わないものを書き出そうとしたときに投げる。メッセージはそのまま利用者に見せられる</summary>
    public sealed class KeshinWriteException : Exception
    {
        public KeshinWriteException(string message) : base(message)
        {
        }
    }
}

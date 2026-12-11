namespace Keshin.Cli;

/// <summary>入力を `.keshin` に直せないときに投げる。メッセージはそのまま利用者に見せる</summary>
public sealed class ConvertException : Exception
{
    public ConvertException(string message) : base(message)
    {
    }
}

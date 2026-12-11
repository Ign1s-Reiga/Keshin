using System.Globalization;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class JsonWriterTest
{
    [Fact]
    public void WritesMembersInOrder()
    {
        var o = new JsonObject
        {
            { "b", 1 },
            { "a", new JsonObject { { "x", true }, { "y", 2L } } },
            { "c", new List<object?> { null, "s", new[] { 1, 2 } } },
        };
        Assert.Equal("{\"b\":1,\"a\":{\"x\":true,\"y\":2},\"c\":[null,\"s\",[1,2]]}", JsonWriter.Write(o));
    }

    [Fact]
    public void EscapesStrings()
    {
        Assert.Equal("\"a\\\"b\\\\c\\n\\u0001éあ\"", JsonWriter.Write("a\"b\\c\n\u0001éあ"));
    }

    [Fact]
    public void FloatsRoundTripAsF32()
    {
        Assert.Equal("1", JsonWriter.Number(1f));
        Assert.Equal("0.5", JsonWriter.Number(0.5f));
        Assert.Equal("-0", JsonWriter.Number(-0f));
        var rnd = new Random(7953);
        for (var i = 0; i < 10000; i++)
        {
            var f = BitConverter.Int32BitsToSingle(rnd.Next());
            if (float.IsNaN(f) || float.IsInfinity(f)) continue;
            var back = float.Parse(JsonWriter.Number(f), CultureInfo.InvariantCulture);
            Assert.Equal(BitConverter.SingleToInt32Bits(f), BitConverter.SingleToInt32Bits(back));
        }
    }

    [Fact]
    public void RejectsWhatJsonCannotHold()
    {
        Assert.Throws<KeshinWriteException>(() => JsonWriter.Fixed(float.PositiveInfinity, 5));
        Assert.Throws<KeshinWriteException>(() => JsonWriter.Write(float.NaN));
        Assert.Throws<KeshinWriteException>(() => JsonWriter.Write(float.PositiveInfinity));
        Assert.Throws<KeshinWriteException>(() => JsonWriter.WriteUtf8("\ud800"));
        Assert.Throws<ArgumentException>(() => JsonWriter.Write(1.0));
        Assert.Throws<ArgumentException>(() => new JsonObject { { "a", 1 }, { "a", 2 } });
    }

    [Fact]
    public void FixedDecimalsAreShortAndTheSameEverywhere()
    {
        Assert.Equal("0", JsonWriter.Fixed(0f, 5));
        Assert.Equal("0", JsonWriter.Fixed(-0.000004f, 5));
        Assert.Equal("1", JsonWriter.Fixed(1f, 5));
        Assert.Equal("-1.5", JsonWriter.Fixed(-1.5f, 5));
        Assert.Equal("0.6", JsonWriter.Fixed(0.6f, 5));
        Assert.Equal("0.12346", JsonWriter.Fixed(0.123456f, 5));
        Assert.Equal("-0.00001", JsonWriter.Fixed(-0.000006f, 5));
        Assert.Equal("99.99999", JsonWriter.Fixed(99.99999f, 5));
        Assert.Equal("[0.5,1]", JsonWriter.Write(new object[] { new JsonFixed(0.5f, 3), new JsonFixed(0.99999f, 3) }));
    }
}

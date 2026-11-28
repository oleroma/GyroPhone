namespace GyroPhone.Host.Perf;

/// <summary>
/// The one grid of whole seconds the 60 s graphs (FPS, Connection, System overlays; docs/spec/pc-overlays.md) are
/// drawn on, on the engine's clock (<see cref="Abstractions.StopwatchClock"/>), so stacked one under another a
/// second sits at the same place in each and they all step on at the same moment. The game's frames are counted in
/// whole seconds, the PC's load is read just after each one, and the input programs (C# and Rust) roll the link's
/// seconds with their 1 Hz STATUS on each whole second of the same clock (within a watchdog tick, 50 ms). The game's
/// frames come in batches every 100 ms, so a second is shown once <see cref="SettleUs"/> have passed after it ended.
/// </summary>
public static class SecondGrid
{
    /// <summary>Seconds each graph shows.</summary>
    public const int Span = 60;
    /// <summary>How long after a second ended it is shown: the frames' batches and the readings are in by then.</summary>
    public const long SettleUs = 250_000;

    /// <summary>The newest second shown at <paramref name="nowUs"/> (seconds of the clock, the graphs' right edge).</summary>
    public static long Newest(long nowUs) => (nowUs - SettleUs) / 1_000_000 - 1;

    /// <summary>The second a reading made just after it ended (a link second rolled, a load read at <paramref name="atUs"/>) covers.</summary>
    public static long EndedBefore(long atUs) => atUs / 1_000_000 - 1;

    /// <summary>Where second <paramref name="second"/> goes on a graph ending at <paramref name="newest"/>: 0 oldest .. Span − 1 newest, −1 off it.</summary>
    public static int Slot(long second, long newest)
    {
        long i = second - (newest - Span + 1);
        return i is >= 0 and < Span ? (int)i : -1;
    }
}

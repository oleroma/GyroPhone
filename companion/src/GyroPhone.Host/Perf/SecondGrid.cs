namespace GyroPhone.Host.Perf;

/// <summary>
/// The one grid of whole seconds the 60 s graphs (FPS, Connection, System overlays; docs/spec/pc-overlays.md) are
/// drawn on, on the engine's clock (<see cref="Abstractions.StopwatchClock"/>), so stacked one under another a
/// second sits at the same place in each and they all step on at the same moment. The game's frames are counted in
/// whole seconds and the PC's load is read just after each one, so those two line up exactly. The link's seconds roll
/// with the input program's 1 Hz STATUS, a second after the last one, at their own phase: each goes in the whole
/// second it overlaps most (<see cref="Nearest"/>), so it sits at most half a second off. The game's frames come in
/// batches every 100 ms, so a second is shown once <see cref="SettleUs"/> have passed after it ended.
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

    /// <summary>The whole second a second ending at <paramref name="endUs"/> (at any phase, as the link's) overlaps most.</summary>
    public static long Nearest(long endUs) => (endUs - 500_000) / 1_000_000;

    /// <summary>Where second <paramref name="second"/> goes on a graph ending at <paramref name="newest"/>: 0 oldest .. Span − 1 newest, −1 off it.</summary>
    public static int Slot(long second, long newest)
    {
        long i = second - (newest - Span + 1);
        return i is >= 0 and < Span ? (int)i : -1;
    }
}

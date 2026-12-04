using GyroPhone.Host.Perf;

namespace GyroPhone.Tests;

/// <summary>
/// A Diagnostics record's text and the results page come out exactly as before: three fixed records (one with
/// everything: frames, busy programs, graphics cards, the phone's numbers, trouble bursts and play tags; one plain;
/// one without link seconds) are finished and reported, and compared with golden/perf-records.txt and
/// golden/perf-report.html. On a difference the new output is written next to the test's output for diffing. With
/// GP_RECORD_GOLDEN=1 the golden files are written instead: only when the output was meant to change.
/// </summary>
public class PerfGoldenTests
{
    private static readonly DateTime Start = new(2026, 11, 28, 21, 30, 15);

    [Fact]
    public void RecordTextAndReportAreAsBefore()
    {
        var runs = new[] { Rich(), Plain(), Empty() };
        string text = string.Join("\n=====\n", runs.Select(r => r.Text));
        var shown = runs.Select((r, i) => i == 0 ? r with { Setup = "pc wifi ch 100", FloorWarning = "floor 1.20 ms here, 0.80 ms before" } : r).ToList();
        string html = PerfReport.Html(shown);
        Check("perf-records.txt", text);
        Check("perf-report.html", html);
        Assert.Contains("No tests yet.", PerfReport.Html([]));
    }

    private static void Check(string file, string actual)
    {
        var golden = Path.Combine(AppContext.BaseDirectory, "golden", file);
        if (Environment.GetEnvironmentVariable("GP_RECORD_GOLDEN") == "1")
        {
            // Into the source folder: the test runs from bin/<config>/<tfm>.
            File.WriteAllText(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "golden", file), actual);
            return;
        }
        string expected = File.ReadAllText(golden).ReplaceLineEndings("\n");
        if (expected == actual.ReplaceLineEndings("\n")) return;
        File.WriteAllText(Path.Combine(AppContext.BaseDirectory, "new-" + file), actual);
        Assert.Fail($"{file} differs from before: the new one is {Path.Combine(AppContext.BaseDirectory, "new-" + file)}");
    }

    private static int[] Over(params (int Bucket, int Count)[] counts)
    {
        var o = new int[OverFloor.Buckets];
        foreach (var (b, n) in counts) o[b] = n;
        return o;
    }

    /// <summary>12 s with everything: the game's frames, busy programs, two graphics cards, the phone, two bursts, play tags.</summary>
    private static PerfRun Rich()
    {
        var r = new PerfRecording("Router evening", "Wi-Fi 5 GHz", 0, Start, 0) { Self = "GyroPhoneCompanion" };
        r.NotePath("Router Wi-Fi");
        r.NotePath("Router Wi-Fi");
        r.NotePath("Phone hotspot");
        string[] front = ["Game", "Game", "Game", "chrome", "Game", "Game", "explorer", "Game", "Game", "Game", "Game", "Game"];
        for (int s = 0; s < 12; s++)
        {
            long at = s * 1_000_000L;
            ProgramLoad[] top = s is 4 or 5 ? [new("java", 35), new("dotnet", 8), new("Game", 40)] : [new("Game", 30), new("chrome", 3)];
            r.AddLoad(new LoadSample(40 + s * 5 + (s == 8 ? 20 : 0), 1.5, 0.5 + s * 0.1, 6 + s, top), at + 500_000, front[s]);
            r.AddSystem(new SystemSample(40, 9e9 + s * 1e8, 16e9,
                [new GpuStat(11, "AMD Radeon 780M Graphics", true, 20 + s, 1e9, 4e9), new GpuStat(22, "NVIDIA GeForce RTX 4070 Laptop GPU", false, 60 + s, 5e9, 8e9)]), at);
            if (front[s] == "Game")
                for (int f = 0; f < 50; f++)
                    r.Add(new Frame(at + f * 20_000, f == 7 && s == 4 ? 48f : 7f + (f % 5) * 0.5f, f == 7 && s == 4));
        }
        var link = new List<LinkSecond>();
        var phone = new List<PhoneSecond>();
        for (int s = 0; s < 12; s++)
        {
            bool bad = s is 2 or 3 or 8;
            link.Add(new LinkSecond((s + 1) * 1_000_000L, 900 - s * 10, s == 3 ? 2 : 0, bad ? 4 + s : 0, bad ? 20 + s * 3 : 0, s == 8 ? 1 : 0, s == 3 ? 1 : 0,
                2.5f + s * 0.1f, 6f + s, 0.8f + s * 0.05f)
            {
                FloorMs = 1.1f + (s % 3) * 0.05f, RttTypMs = 3.2f + s * 0.02f, OverP50Ms = 0.4f, OverP99Ms = 2f + s * 0.3f, Late3 = s % 4,
                HandOffMaxMs = 0.3f + s * 0.2f, SlowHandOffs = s == 9 ? 2 : 0, LockWaitMs = 0.05f * s, StallMaxMs = 1f + s * 0.1f, Stalls = s == 8 ? 3 : 0,
                NegLat = s == 5 ? 1 : 0, Air = bad ? 3 : 0, Pc = bad ? 1 : 0, Phone = bad && s == 3 ? 2 : 0, Moving = s is 6 or 7 ? 0 : 700,
                Over = Over((2, 300), (5, 400), (9, 150 + s), (12, s)),
            });
            phone.Add(new PhoneSecond((s + 1) * 1_000_000L + 20_000, 1000, 900 - s * 10, s == 3 ? 1 : 0, s % 3, 1.5f + s * 0.1f, 0.4f + s * 0.05f, s == 3 ? 40 : 8, 120_000 + s * 1000));
        }
        var (run, text) = r.Finish(12_400_000, link, phone);
        return run with { Text = text };
    }

    /// <summary>Two seconds, no game frames, phone or system numbers, the game named by the FPS overlay.</summary>
    private static PerfRun Plain()
    {
        var r = new PerfRecording("Cable", "USB", 5_000_000, Start.AddMinutes(20), 0) { Game = "RealGame" };
        r.AddLoad(new LoadSample(98, 1, 1, 5), 5_500_000, "RealGame");
        r.AddLoad(new LoadSample(30, 1, 1, 5), 6_500_000, "RealGame");
        var link = new List<LinkSecond>
        {
            new(6_000_000, 400, 0, 30, 40, 0, 0) { Air = 30, Moving = 400 },
            new(7_000_000, 400, 1, 4, 20, 2, 0) { Air = 3, Phone = 1, Moving = 10 },
        };
        var (run, text) = r.Finish(7_000_000, link);
        return run with { Text = text };
    }

    /// <summary>No link seconds at all, nothing found.</summary>
    private static PerfRun Empty()
    {
        var r = new PerfRecording("Nothing", "Wi-Fi", 0, Start.AddHours(1), 0);
        var (run, text) = r.Finish(1_000_000, []);
        return run with { Text = text };
    }
}

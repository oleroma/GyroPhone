using GyroPhone.Host;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;

namespace GyroPhone.Ui;

/// <summary>Something wrong that stops the phone or the gamepad from working, with the button that fixes it.</summary>
public sealed record Problem(string Text, string? FixLabel = null, Action? Fix = null);

/// <summary>What the USB cable needs from the user, besides turning it on.</summary>
public enum UsbHelp
{
    None,
    /// <summary>adb holds the phone: offer to stop adb and use the cable.</summary>
    AdbBusy,
    /// <summary>The accessory interface has no WinUSB driver: offer the how-to.</summary>
    NeedsDriver,
}

/// <summary>Everything the windows show besides the overlay settings; the tray app builds it on each refresh.</summary>
public sealed record CompanionView(
    HostSnapshot Status,
    string Version,
    string StatusLine,
    // A newer build next to this one, in a few words ("restarting into …", "update to … waits"), or null.
    string? UpdatePending,
    bool AutoStart,
    TrayClickAction TrayClick,
    bool UsbDirect,
    string UsbDirectText,
    UsbHelp UsbHelp,
    // Null until first checked.
    FirewallState? Firewall,
    bool? UsbRuleOk,
    bool Elevated,
    string ServerText,
    string? PadError,
    string HostKey,
    string KeysFolder,
    string LogPath,
    IReadOnlyList<Problem> Problems,
    bool MeasureButtons = false,
    ButtonLatency? Buttons = null,
    bool Diagnostics = false,
    int CatchUpMs = 16,
    bool PressKeyNotice = true,
    bool PressKeyListen = true,
    int DiagnosticsMinutes = 3,
    int DiagnosticsSaved = 0,
    bool UseInputDriver = false,
    InputDriverState InputDriver = InputDriverState.NotInstalled,
    RustInputState RustInput = RustInputState.NotInBuild,
    // Which input program runs now ("Rust" or "Original"), or null while none is attached.
    string? InputProgram = null,
    // Why the Rust input program was switched off by GP itself, until the switch is used again.
    string? RustInputNote = null,
    // Diagnostics' A/B test now ("Phase 3, B: input program C#, 1:20 left"), or null when none runs.
    string? AbTest = null,
    // "Graphics card" on Performance › Overlays, and the card the overlays draw on now (null: none the choice allows).
    OverlayGpu OverlayGpu = OverlayGpu.Windows,
    string? OverlayGpuInUse = "",
    // What Diagnostics records besides the link: the PC's load with memory and graphics cards, the game's frames.
    bool RecordLoad = true,
    bool RecordFrames = true,
    // "Hold keys through gaps" (ms) and "Pause Wi-Fi scans while playing" on Performance › Link gaps.
    int HoldThroughGapMs = 1000,
    bool PauseWifiScans = true,
    // "Colour" on App: the windows' accent, or null while GP's own is followed.
    int? Accent = null);

/// <summary>"Use the Rust input program" on Performance › Input program.</summary>
public enum RustInputState
{
    /// <summary>This build was made without the Rust input program: the switch can't be used.</summary>
    NotInBuild,
    Off,
    On,
}

/// <summary>The optional input driver (a virtual USB mouse and keyboard), for Performance › Keyboard and mouse.</summary>
public enum InputDriverState
{
    NotInstalled,
    /// <summary>Installed, but its mouse and keyboard aren't plugged (another program has them, or it failed: see the log).</summary>
    NotPlugged,
    Ready,
}

/// <summary>
/// The tray app as the windows see it. Every setter saves the setting and refreshes the open windows,
/// so controls never change themselves: they ask, and the next refresh shows what is saved.
/// All calls are on the UI thread.
/// </summary>
public interface ICompanion
{
    CompanionView View();

    /// <summary>The full status text (Home's "Details").</summary>
    string DetailsText();

    // Latency
    void ToggleMeasureButtons();
    /// <summary>A line in the companion's log.</summary>
    void Log(string message);

    // Gamepad and input
    void SetOutputMode(OutputMode mode);
    void TogglePaused();
    void OpenDriverDownload();
    void RetryDriver();

    // Phones
    void PairNewPhone();
    void Forget(PairedPhoneInfo phone);
    void OpenKeysFolder();

    // Connection
    void OpenNetworkSettings();
    void AllowThroughFirewall();
    void AllowUsb();
    void ToggleUsbDirect();
    void TakeUsbFromAdb();
    void ShowUsbDriverHelp();
    void RestartAsAdmin();

    // App
    void ToggleAutoStart();
    void SetTrayClick(TrayClickAction action);
    /// <summary>"Colour": the windows' accent, or null for GP's own. Open windows change at once.</summary>
    void SetAccent(int? argb);
    void OpenLogFolder();
    /// <summary>"Diagnostics" (Performance): everything logs into a ring of the last Keep minutes, here and on the phone.</summary>
    void ToggleDiagnostics();
    /// <summary>Diagnostics records the PC's load (CPU, memory, graphics cards) or not.</summary>
    void ToggleRecordLoad();
    /// <summary>Diagnostics records the game's frames or not.</summary>
    void ToggleRecordFrames();
    /// <summary>Diagnostics' "Keep" slider, 1 to 30 minutes.</summary>
    void SetDiagnosticsMinutes(int minutes);
    /// <summary>Diagnostics' "Save": both sides' kept minutes; the PC's side also becomes a record in Results.</summary>
    void SaveDiagnostics();
    void OpenDebugFolder();
    /// <summary>"Use this PC's keys for Press a key".</summary>
    void TogglePressKeyListen();
    /// <summary>"Notify when the phone listens for a key".</summary>
    void TogglePressKeyNotice();
    /// <summary>"Catch-up time", ms (0 = off).</summary>
    void SetCatchUpMs(int ms);
    /// <summary>"Hold keys through gaps", ms.</summary>
    void SetHoldThroughGapMs(int ms);
    /// <summary>"Pause Wi-Fi scans while playing".</summary>
    void TogglePauseWifiScans();
    /// <summary>"Use input driver" (Performance › Keyboard and mouse): the input driver instead of SendInput, when it is installed.</summary>
    void ToggleUseInputDriver();
    /// <summary>"Graphics card" (Performance › Overlays): which card draws the overlays; they move to it at once.</summary>
    void SetOverlayGpu(OverlayGpu gpu);
    /// <summary>
    /// "Use the Rust input program" (Performance › Input program): the input process runs as the Rust program instead
    /// of the original one. Switching restarts the input process: everything held is let go and the phone reconnects.
    /// </summary>
    void ToggleRustInput();
    /// <summary>
    /// "Delivery test" (Performance › Keyboard and mouse): opens a window that reads raw mouse input in front, like a
    /// game, next to Diagnostics' background delivery probe, while it is open.
    /// </summary>
    void OpenDeliveryTest();
    /// <summary>
    /// Diagnostics' "A/B test": switches <paramref name="thing"/> back and forth every <paramref name="minutes"/> and marks
    /// each phase in the log, for tools/diag/gpdiag.py ab. Only while Diagnostics is on.
    /// </summary>
    void StartAbTest(GyroPhone.Host.Perf.AbTest.Thing thing, int minutes);
    /// <summary>Stops the A/B test and puts the switched thing back as it was.</summary>
    void StopAbTest();

    // Performance
    /// <summary>The Performance page's frame watcher, link seconds and test records.</summary>
    GyroPhone.Host.Perf.PerfMonitor Perf { get; }
    /// <summary>
    /// Sets up the FPS helper (one admin prompt): it reads the game's frames as administrator, started by Windows at
    /// sign-in, so the companion never needs admin for them. True when set up.
    /// </summary>
    bool SetUpFpsHelper();
    /// <summary>The way the phone's packets go now ("Phone hotspot · PC Wi-Fi") and which Record Setup that is, or null without a phone.</summary>
    (string Text, string? Setup)? LinkPath();
    void OpenPerfFolder();
    /// <summary>Writes the link tests' results.html afresh and opens it in the default browser.</summary>
    void OpenPerfResults();
    /// <summary>Opens a file in its default program.</summary>
    void OpenFile(string path);

    // Overlays
    IReadOnlyList<OverlaySettings> Overlays { get; }
    OverlaySettings? OverlayOf(string id);
    string OverlayName(OverlaySettings o);
    /// <summary>Overlays saved as presets, named by their <see cref="OverlaySettings.Label"/>.</summary>
    IReadOnlyList<OverlaySettings> OverlayPresets { get; }
    void SaveOverlayPreset(string id, string name);
    /// <summary>Adds a new overlay window from a preset; returns its id (null: the preset is gone).</summary>
    string? AddOverlayFromPreset(string presetId);
    void RenameOverlayPreset(string presetId, string name);
    void RemoveOverlayPreset(string presetId);
    string? SelectedOverlay { get; }
    void SelectOverlay(string? id);
    void SetOverlayShown(string id, bool shown);
    bool OverlaysHidden { get; }
    void SetOverlaysHidden(bool hidden);
    bool OverlayEdit { get; }
    void SetOverlayEdit(bool on);
    void ChangeOverlay(string id, Action<OverlaySettings> change);
    /// <summary>"All behind" is on: the overlays that follow it are kept behind the other windows.</summary>
    bool AllBehind { get; }
    /// <summary>"All behind" on or off: the overlays that follow it move; those with their own setting stay.</summary>
    void SwitchAllBehind();
    /// <summary>How many overlays have their own Behind other windows instead of following "All behind".</summary>
    int OwnBehindCount { get; }
    /// <summary>Every overlay's Behind other windows follows "All behind" again.</summary>
    void FollowAllBehind();
    string AddOverlay(OverlayKind kind);
    void RemoveOverlay(string id);
    void LevelOverlay(string id);
    /// <summary>Clears laser pointer overlay <paramref name="id"/>'s paint and trail.</summary>
    void ClearOverlay(string id);
    void LevelAll();
    /// <summary>"Fade when phone rests", for every overlay.</summary>
    OverlayRestFade RestFade { get; }
    void ChangeRestFade(Action<OverlayRestFade> change);
    /// <summary>The phone's turning speed now (deg/s) from its overlay data, or null without any lately.</summary>
    float? StillnessDps { get; }

    // Overlay shortcuts
    OverlayShortcuts Shortcuts { get; }
    bool ShortcutTaken(OverlayAction a);
    void SetShortcut(OverlayAction a, string keys);
    /// <summary>A shortcut field is taking keys: the shortcuts let go meanwhile, so the press reaches it.</summary>
    void PauseShortcuts(bool paused);
    /// <summary>"Ctrl+Alt+R" for a key press (Win is read from the keyboard), or null when it can't be a shortcut.</summary>
    string? FormatShortcut(int virtualKey, bool ctrl, bool alt, bool shift);

    /// <summary>Windows' colour picker, owned by <paramref name="owner"/>; the picked colour (alpha kept), or null.</summary>
    int? PickColor(int argb, IntPtr owner);
}

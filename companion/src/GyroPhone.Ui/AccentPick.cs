using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using GyroPhone.Host.Settings;

namespace GyroPhone.Ui;

/// <summary>"Colour" on App: the phone's swatches, a field for a hex code and Windows' colour picker for any other.</summary>
internal sealed class AccentPick
{
    private readonly ICompanion _app;
    private readonly List<(int Argb, RadioButton Button)> _swatches = [];
    private readonly TextBox _hex;
    private readonly Button _default;
    private int _now = AccentColour.Default;
    private bool _setting;

    public StackPanel View { get; } = new();

    public AccentPick(ICompanion app)
    {
        _app = app;
        var row = new WrapPanel { Margin = new Thickness(-5, 0, 0, 6) };
        string group = Guid.NewGuid().ToString("N");
        foreach (var (name, argb) in AccentColour.Choices)
        {
            var fill = new SolidColorBrush(Theme.ToColor((uint)argb));
            fill.Freeze();
            var swatch = new RadioButton { Style = Parts.Style("Swatch"), Background = fill, GroupName = group, ToolTip = name };
            AutomationProperties.SetName(swatch, name);
            swatch.Click += (_, _) => Pick(argb);
            _swatches.Add((argb, swatch));
            row.Children.Add(swatch);
        }
        View.Children.Add(row);

        _hex = new TextBox { Width = 96, MaxLength = 7, FontFamily = (FontFamily)Application.Current.FindResource("MonoFont") };
        AutomationProperties.SetName(_hex, "Hex code");
        _hex.ToolTip = "A colour's hex code, such as #63C7DC. It changes as soon as the code is complete.";
        _hex.TextChanged += (_, _) =>
        {
            if (!_setting && AccentColour.TryParse(_hex.Text, out int argb)) Pick(argb);
        };
        // A code left unfinished goes back to the colour in use.
        _hex.LostKeyboardFocus += (_, _) => ShowHex();
        _hex.KeyDown += (_, e) =>
        {
            if (e.Key is Key.Enter or Key.Escape) ShowHex();
        };
        _default = Parts.Button("Use the default", () => _app.SetAccent(null), "Quiet");
        var more = Parts.Row(_hex, Parts.Button("Any colour…", PickAny), _default);
        View.Children.Add(more);
        View.Children.Add(Parts.Text("The colour of these windows. One too dark to read is drawn lighter. The phone app has its own Colour in its App settings.", "Hint"));
    }

    /// <summary>Shows the saved colour; null: the default is followed.</summary>
    public void Set(int? accent)
    {
        _now = accent ?? AccentColour.Default;
        foreach (var (argb, button) in _swatches) Parts.SetChecked(button, argb == _now);
        _default.Visibility = accent == null ? Visibility.Hidden : Visibility.Visible; // hidden, so nothing moves
        if (!_hex.IsKeyboardFocused) ShowHex();
    }

    private void Pick(int argb)
    {
        if (argb != _now) _app.SetAccent(argb == AccentColour.Default ? null : argb);
    }

    private void PickAny()
    {
        var owner = Window.GetWindow(View);
        if (_app.PickColor(_now, owner == null ? IntPtr.Zero : new WindowInteropHelper(owner).Handle) is { } argb) Pick(argb);
    }

    private void ShowHex()
    {
        var text = AccentColour.Hex(_now);
        if (_hex.Text == text) return;
        _setting = true;
        try
        {
            _hex.Text = text;
        }
        finally
        {
            _setting = false;
        }
    }
}

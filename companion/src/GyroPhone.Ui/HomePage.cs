using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shapes;
using GyroPhone.Protocol;

namespace GyroPhone.Ui;

/// <summary>
/// Home: what's wrong (a warning bar per problem, with its fix); the link's state, the phone, its delay and the next
/// step while something is missing; the signal path from phone to game, each part with its own state; the link's
/// readings; the output and pause; and the full status text folded away under "Details". It shows only what the
/// companion already knows: nothing is measured for it. Graphs and tests are on Performance.
/// </summary>
internal sealed class HomePage : Page
{
    private const double BigNumber = 32;
    private const double MarkSize = 8;
    /// <summary>The ends of the readings' scales, and from where each is a warning.</summary>
    private const double SlowScaleMs = 40, SlowWarnMs = 25, LossScalePct = 5, LossWarnPct = 1, JitterScaleMs = 10, JitterWarnMs = 5;

    private readonly ICompanion _app;
    private readonly StackPanel _root = new();
    private readonly StackPanel _problems = new();
    private string _problemsKey = "\0";
    private readonly Ellipse _mark;
    private readonly TextBlock _state, _name, _next, _delay;
    private readonly Grid _delayBox;
    private readonly DelayDial _dial = new();
    private readonly Button _pair, _pairFirst, _check, _resume;
    private readonly Node _phoneNode, _linkNode, _inputNode, _outputNode;
    private readonly Border _readings;
    private readonly Reading _slow, _loss, _jitter, _rate;
    private readonly TextBlock _padSub, _pcSub;
    private readonly Seg<OutputMode> _output;
    private readonly CheckBox _pause;
    private readonly ToggleButton _detailsFold;
    private readonly Border _detailsCard;
    private readonly TextBox _details;

    public override FrameworkElement View => _root;

    public HomePage(ICompanion app, Action<MainPage> go)
    {
        _app = app;
        _root.Children.Add(Parts.PageTitle("Home"));
        _root.Children.Add(_problems);

        // State, phone, next step; the delay on the right
        var (hero, hb) = Parts.Card();
        hero.Padding = new Thickness(20, 18, 20, 18);
        var top = Columns(new GridLength(1, GridUnitType.Star), GridLength.Auto);
        _mark = new Ellipse { Width = MarkSize, Height = MarkSize, Margin = new Thickness(0, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center };
        _state = Parts.Text("", "Tag");
        _state.Margin = default;
        var stateRow = new StackPanel { Orientation = Orientation.Horizontal };
        stateRow.Children.Add(_mark);
        stateRow.Children.Add(_state);
        _name = Parts.Text("", "H1", 24);
        _name.Margin = new Thickness(0, 6, 0, 0);
        _next = Parts.Text("", "Sub");
        _pairFirst = Parts.Button("Pair new phone", app.PairNewPhone, "Accent", "\uE710");
        _pair = Parts.Button("Pair new phone", app.PairNewPhone, glyph: "\uE710");
        _check = Parts.Button("Check the connection", () => go(MainPage.Connection));
        _resume = Parts.Button("Resume input", app.TogglePaused, "Accent");
        var buttons = Parts.Row(_resume, _pairFirst, _check, _pair);
        buttons.Margin = new Thickness(0, 12, 0, 0);
        top.Children.Add(Parts.Column(stateRow, _name, _next, buttons));

        _delay = Parts.Text("", "Value", BigNumber);
        _delay.HorizontalAlignment = HorizontalAlignment.Center;
        var unit = Parts.Text("ms", "Value", 12);
        unit.SetResourceReference(TextBlock.ForegroundProperty, "DimBrush");
        unit.HorizontalAlignment = HorizontalAlignment.Center;
        var number = Parts.Column(_delay, unit);
        number.VerticalAlignment = VerticalAlignment.Center;
        var delayTag = Parts.Text("Delay", "Tag");
        delayTag.HorizontalAlignment = HorizontalAlignment.Center;
        delayTag.VerticalAlignment = VerticalAlignment.Bottom; // in the dial's open end, between the scale's ends
        delayTag.Margin = default;
        _delayBox = new Grid { Margin = new Thickness(24, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center, Background = Brushes.Transparent };
        _delayBox.Children.Add(_dial);
        _delayBox.Children.Add(number);
        _delayBox.Children.Add(delayTag);
        _delayBox.Children.Add(ScaleEnd("0", HorizontalAlignment.Left));
        _delayBox.Children.Add(ScaleEnd($"{DelayDial.ScaleMs:0}", HorizontalAlignment.Right));
        _delayBox.ToolTip = "From the phone sending to this PC receiving: the middle of the last packets, on a dial up to 20 ms. Its graph is on Performance.";
        Grid.SetColumn(_delayBox, 1);
        top.Children.Add(_delayBox);
        hb.Children.Add(top);
        _root.Children.Add(hero);

        // Signal path
        var (path, sb) = Parts.Card("Signal path");
        var nodes = new UniformGrid { Rows = 1, Margin = new Thickness(-9, 0, -9, -4) };
        _phoneNode = new Node("Phone", "Open Phones", () => go(MainPage.Phones), false);
        _linkNode = new Node("Link", "Open Connection", () => go(MainPage.Connection), false);
        _inputNode = new Node("Input", "Open Gamepad", () => go(MainPage.Gamepad), false);
        _outputNode = new Node("Game sees", "Open Gamepad", () => go(MainPage.Gamepad), true);
        foreach (var n in new[] { _phoneNode, _linkNode, _inputNode, _outputNode }) nodes.Children.Add(n.View);
        sb.Children.Add(nodes);
        _root.Children.Add(path);

        // Readings, while a phone is connected
        _slow = new Reading("Slowest 1%", "How long the slowest of every hundred packets take.");
        _loss = new Reading("Lost", "Packets that never arrived.");
        _jitter = new Reading("Jitter", "How much the delay varies.");
        _rate = new Reading("Packets", "Received each second, out of what the phone is set to send.");
        var row = new UniformGrid { Rows = 1, Margin = new Thickness(0, 0, -20, 0) };
        foreach (var r in new[] { _slow, _loss, _jitter, _rate }) row.Children.Add(r.View);
        _readings = new Border { Style = Parts.Style("Card"), Child = row };
        _root.Children.Add(_readings);

        // Output and pause
        var (pad, gb) = Parts.Card("Gamepad");
        _output = new Seg<OutputMode>(app.SetOutputMode, false,
            ("Xbox 360", OutputMode.Xbox360), ("DualShock 4", OutputMode.DualShock4), ("DualSense", OutputMode.DualSense),
            ("Off", OutputMode.None));
        gb.Children.Add(_output.View);
        _padSub = Parts.Text("", "Sub");
        _padSub.Margin = new Thickness(0, 0, 0, 6);
        gb.Children.Add(_padSub);
        _pause = Parts.Toggle("Pause input", app.TogglePaused, "Stops everything from the phone.");
        gb.Children.Add(_pause);
        _pcSub = Parts.Text("", "Sub");
        _pcSub.Margin = new Thickness(0, 6, 0, 0);
        gb.Children.Add(_pcSub);
        _root.Children.Add(pad);

        // Details
        _detailsFold = new ToggleButton { Content = "Details", Style = Parts.Style("Fold"), Margin = new Thickness(2, 4, 0, 10) };
        _detailsFold.Click += (_, _) =>
        {
            Parts.Show(_detailsCard!, _detailsFold.IsChecked == true);
            if (_detailsFold.IsChecked == true) _details!.Text = _app.DetailsText();
        };
        _root.Children.Add(_detailsFold);
        _details = new TextBox
        {
            IsReadOnly = true,
            TextWrapping = TextWrapping.Wrap,
            BorderThickness = new Thickness(0),
            Background = Brushes.Transparent,
            Padding = new Thickness(0),
            FontFamily = (FontFamily)Application.Current.FindResource("MonoFont"),
            FontSize = 12.5,
        };
        _details.SetResourceReference(Control.ForegroundProperty, "MonoBrush");
        var (details, db) = Parts.Card();
        db.Children.Add(_details);
        _detailsCard = details;
        _detailsCard.Visibility = Visibility.Collapsed;
        _root.Children.Add(_detailsCard);
    }

    private static Grid Columns(params GridLength[] widths)
    {
        var g = new Grid();
        foreach (var w in widths) g.ColumnDefinitions.Add(new ColumnDefinition { Width = w });
        return g;
    }

    public override void Refresh(CompanionView v)
    {
        var s = v.Status;
        ShowProblems(v.Problems);
        ShowState(v);
        ShowPath(v);
        ShowReadings(v);

        _output.Set(s.OutputMode);
        _output.Show(OutputMode.DualSense, s.DualSenseOk || s.OutputMode == OutputMode.DualSense);
        Parts.SetChecked(_pause, s.Paused);
        _padSub.Text = PadText(v);
        // "Use PC controller for gyro ratchet" on the phone.
        Parts.Show(_pcSub, s.PcController != null);
        _pcSub.Text = s.PcController is { Length: > 0 } name
            ? $"Gyro ratchet from the PC controller: {name}."
            : "Gyro ratchet from the PC controller: no controller found. Plug one in.";

        // Not while the user selects or copies it: setting the text clears the selection.
        if (_detailsFold.IsChecked == true && !_details.IsKeyboardFocusWithin && _details.SelectionLength == 0)
        {
            var t = _app.DetailsText();
            if (t != _details.Text) _details.Text = t;
        }
    }

    /// <summary>The state in a word, whose phone, and what to do next.</summary>
    private void ShowState(CompanionView v)
    {
        var s = v.Status;
        bool noneYet = s.PairedPhones.Count == 0;
        var (state, brush, next) = s switch
        {
            { Paused: true } => ("Paused", "WarnBrush", "Nothing from the phone reaches the PC until you resume."),
            { Connected: true, Silent: true } => ("No signal", "WarnBrush", "Connected, but nothing arrives right now. Is GyroPhone open on the phone?"),
            { Connected: true } => ("Connected", "OkBrush", s.OutputMode == OutputMode.None ? "Keyboard and mouse only." : "Ready to play."),
            _ when s.PairingWindowS > 0 => ("Pairing", "AccentBrush", $"Pairing is open for {s.PairingWindowS / 60}:{s.PairingWindowS % 60:00}. On the phone, choose this PC on Connect."),
            _ when noneYet => ("Not paired", "FaintBrush", "First pair your phone: press Pair new phone and scan the code with GyroPhone."),
            _ => ("Waiting", "FaintBrush", v.UsbDirect ? $"Open GyroPhone on the phone. USB cable: {v.UsbDirectText}" : "Open GyroPhone on the phone, on the same Wi‑Fi: it connects by itself."),
        };
        _state.Text = state;
        _mark.SetResourceReference(Shape.FillProperty, brush);
        _name.Text = s.Connected ? s.PhoneName ?? "Phone" : "No phone connected";
        _next.Text = next;
        Parts.Show(_resume, s.Paused);
        Parts.Show(_pairFirst, !s.Connected && noneYet);
        Parts.Show(_pair, !s.Connected && !noneYet);
        Parts.Show(_check, !s.Connected && !noneYet || s.Connected && s.Silent);
        Parts.Show((FrameworkElement)_resume.Parent, s.Paused || !s.Connected || s.Silent);

        Parts.Show(_delayBox, s.Connected);
        _delay.Text = s.LatP50Us == HostStatus.Unknown ? "–" : $"{s.LatP50Us / 1000.0:0.0}";
        _dial.Set(s.LatP50Us == HostStatus.Unknown ? null : s.LatP50Us / 1000.0);
    }

    /// <summary>An end of the dial's scale, under that end of its track.</summary>
    private static TextBlock ScaleEnd(string text, HorizontalAlignment side)
    {
        var t = Parts.Text(text, "Tag");
        t.Width = 40;
        t.TextAlignment = TextAlignment.Center;
        t.HorizontalAlignment = side;
        t.VerticalAlignment = VerticalAlignment.Bottom;
        t.Margin = new Thickness(8, 0, 8, 0);
        return t;
    }

    private void ShowPath(CompanionView v)
    {
        var s = v.Status;
        int paired = s.PairedPhones.Count;
        string signal = !s.Connected ? "FaintBrush" : s.Silent ? "WarnBrush" : "OkBrush";
        _phoneNode.Set(s.Connected ? "Connected" : "Not connected", paired == 0 ? "none paired" : $"{paired} paired", signal);
        _linkNode.Set(s.Connected ? _app.LinkPath()?.Text ?? "Connected" : v.UsbDirect ? "USB cable or Wi‑Fi" : "Wi‑Fi",
            !s.Connected ? "waiting" : s.Silent ? "no signal" : "receiving", signal);
        if (s.Paused) _inputNode.Set("Paused", "nothing gets through", "WarnBrush");
        else if (s.ElevatedForeground && !v.Elevated) _inputNode.Set("Blocked", "by an administrator app", "WarnBrush");
        else _inputNode.Set("On", "keyboard and mouse", s.Connected ? "OkBrush" : "FaintBrush");
        ShowOutput(s);
    }

    private void ShowOutput(GyroPhone.Host.HostSnapshot s)
    {
        if (s.OutputMode == OutputMode.None)
        {
            _outputNode.Set("No gamepad", "turned off", "FaintBrush");
            return;
        }
        string pad = s.OutputMode switch
        {
            OutputMode.DualShock4 => "DualShock 4",
            OutputMode.DualSense => "DualSense",
            _ => "Xbox 360",
        };
        if (!s.OutputDriverOk) _outputNode.Set(pad, "driver missing", "WarnBrush");
        else if (s.PadPlugged) _outputNode.Set(pad, "plugged in", "OkBrush");
        else _outputNode.Set(pad, "plugs in with the phone", "FaintBrush");
    }

    private void ShowReadings(CompanionView v)
    {
        var s = v.Status;
        Parts.Show(_readings, s.Connected);
        if (!s.Connected) return;
        bool known = s.LatP50Us != HostStatus.Unknown;
        _slow.Set(s.LatP99Us == HostStatus.Unknown ? null : s.LatP99Us / 1000.0, "0.0", "ms", SlowScaleMs, SlowWarnMs);
        _loss.Set(s.LossPermille / 10.0, "0.0", "%", LossScalePct, LossWarnPct);
        _jitter.Set(known ? s.JitterUs / 1000.0 : null, "0.0", "ms", JitterScaleMs, JitterWarnMs);
        double full = s.PhoneLink is { SendRateHz: > 0 } link ? link.SendRateHz : Math.Max(1, (double)s.RxPerSec);
        _rate.Set(s.RxPerSec, "N0", "/s", full, double.PositiveInfinity);
    }

    private static string PadText(CompanionView v)
    {
        var s = v.Status;
        return s.OutputMode switch
        {
            OutputMode.None => "No gamepad: the phone sends keyboard and mouse only.",
            OutputMode.DualSense when !s.DualSenseOk =>
                "No gamepad: the GyroPhone pad driver isn't installed (driver\\install.cmd), or GyroPhone needs a restart after installing it.",
            OutputMode.DualSense => s.PadPlugged ? "Virtual DualSense plugged in · GyroPhone pad driver ok." : "Virtual DualSense plugs in when the phone connects · GyroPhone pad driver ok.",
            _ when !s.DriverOk => $"No gamepad: {v.PadError ?? "the ViGEmBus driver is missing"}.",
            _ => s.PadPlugged ? "Virtual pad plugged in · ViGEmBus ok." : "Virtual pad plugs in when the phone connects · ViGEmBus ok.",
        };
    }

    private void ShowProblems(IReadOnlyList<Problem> problems)
    {
        var key = string.Join("\n", problems.Select(p => p.Text + "\t" + p.FixLabel));
        if (key == _problemsKey) return;
        _problemsKey = key;
        _problems.Children.Clear();
        foreach (var p in problems)
        {
            var g = Columns(GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto);
            var icon = Parts.Glyph("\uE7BA", "WarnBrush", 15);
            icon.Margin = new Thickness(0, 0, 10, 0);
            g.Children.Add(icon);
            var text = Parts.Text(p.Text);
            text.SetResourceReference(TextBlock.ForegroundProperty, "WarnTextBrush");
            text.VerticalAlignment = VerticalAlignment.Center;
            text.FontSize = 13.5;
            Grid.SetColumn(text, 1);
            g.Children.Add(text);
            if (p.Fix is { } fix && p.FixLabel is { } label)
            {
                var b = Parts.Button(label, fix, "WarnButton");
                b.Margin = new Thickness(12, 0, 0, 0);
                b.VerticalAlignment = VerticalAlignment.Center;
                Grid.SetColumn(b, 2);
                g.Children.Add(b);
            }
            _problems.Children.Add(new Border { Style = Parts.Style("Banner"), Child = g, MinHeight = 44 });
        }
        if (_problems.Children.Count > 0) ((FrameworkElement)_problems.Children[^1]).Margin = new Thickness(0, 0, 0, 14);
    }

    /// <summary>One part of the signal path: a mark on the line, its name, its state; a click opens its page.</summary>
    private sealed class Node
    {
        private readonly Ellipse _dot = new() { Width = MarkSize, Height = MarkSize, HorizontalAlignment = HorizontalAlignment.Left };
        private readonly TextBlock _text = Parts.Text("", null, 13.5), _sub = Parts.Text("", "Sub", 12);

        public Button View { get; }

        public Node(string name, string tip, Action open, bool last)
        {
            var line = new Grid { Height = MarkSize, Margin = new Thickness(0, 0, last ? 0 : -18, 8) };
            if (!last)
            {
                var wire = new Border { Height = 1, Margin = new Thickness(16, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center };
                wire.SetResourceReference(Border.BackgroundProperty, "LineBrush");
                line.Children.Add(wire);
            }
            line.Children.Add(_dot);
            var tag = Parts.Text(name, "Tag");
            tag.Margin = new Thickness(0, 0, 0, 2);
            _text.FontWeight = FontWeights.SemiBold;
            _sub.Margin = default;
            View = Parts.Button("", open, "Block");
            View.Content = Parts.Column(line, tag, _text, _sub);
            View.ToolTip = tip;
            System.Windows.Automation.AutomationProperties.SetName(View, name);
        }

        public void Set(string text, string sub, string brush)
        {
            _text.Text = text;
            _sub.Text = sub;
            _dot.SetResourceReference(Shape.FillProperty, brush);
        }
    }

    /// <summary>A number with its unit and its place on a scale.</summary>
    private sealed class Reading
    {
        private readonly TextBlock _value = Parts.Text("", "Value", 18), _unit = Parts.Text("", "Value", 12);
        private readonly Gauge _gauge = new() { Margin = new Thickness(0, 8, 0, 2) };

        public StackPanel View { get; }

        public Reading(string name, string tip)
        {
            var tag = Parts.Text(name, "Tag");
            tag.Margin = new Thickness(0, 0, 0, 2);
            _unit.SetResourceReference(TextBlock.ForegroundProperty, "DimBrush");
            _unit.Margin = new Thickness(5, 0, 0, 2);
            _unit.VerticalAlignment = VerticalAlignment.Bottom;
            var row = new StackPanel { Orientation = Orientation.Horizontal };
            row.Children.Add(_value);
            row.Children.Add(_unit);
            View = Parts.Column(tag, row, _gauge);
            View.Margin = new Thickness(0, 0, 20, 0);
            View.Background = Brushes.Transparent; // the tip shows between the parts too
            View.ToolTip = tip;
        }

        public void Set(double? value, string format, string unit, double scale, double warnFrom)
        {
            bool warn = value >= warnFrom;
            _value.Text = value is { } v ? v.ToString(format, System.Globalization.CultureInfo.CurrentCulture) : "–";
            _value.SetResourceReference(TextBlock.ForegroundProperty, warn ? "WarnBrush" : "TextBrush");
            _unit.Text = unit;
            _gauge.Set(value / scale, warn);
        }
    }
}

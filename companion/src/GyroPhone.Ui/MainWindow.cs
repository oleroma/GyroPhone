using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Threading;

namespace GyroPhone.Ui;

/// <summary>The main window's pages, in sidebar order.</summary>
public enum MainPage
{
    Home,
    Phones,
    Gamepad,
    Overlays,
    Connection,
    Performance,
    App,
}

/// <summary>
/// The main window: a sidebar of pages on the left, the picked page on the right. Each page scrolls
/// as a whole (nothing scrolls inside it). A page is built the first time it is shown (Home at once,
/// for its latency graph), so opening the window builds one or two. Refreshed twice a second and
/// whenever the tray app says something changed.
/// </summary>
public sealed class MainWindow : Window
{
    private const double PageMaxWidth = 960;

    private static MainPage _lastPage = MainPage.Home;

    private readonly ICompanion _app;
    private readonly Dictionary<MainPage, PageSlot> _pages = [];

    /// <summary>A sidebar entry and its page, which is made by <see cref="Make"/> when first shown.</summary>
    private sealed class PageSlot(RadioButton nav, ScrollViewer scroll, Func<Page> make)
    {
        public RadioButton Nav { get; } = nav;
        public ScrollViewer Scroll { get; } = scroll;
        public Func<Page> Make { get; } = make;
        public Page? Page { get; set; }
    }
    private readonly TextBlock _version;
    private readonly DispatcherTimer _timer;
    private bool _refreshing, _closed;

    public MainWindow(ICompanion app, string title, ImageSource? icon)
    {
        _app = app;
        Title = title;
        Icon = icon;
        Width = 1040;
        Height = 700;
        MinWidth = 820;
        MinHeight = 520;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        FontFamily = (FontFamily)FindResource("UiFont");
        FontSize = 14;
        SetResourceReference(BackgroundProperty, "BgBrush");
        SetResourceReference(ForegroundProperty, "TextBrush");
        UseLayoutRounding = true;
        TextOptions.SetTextFormattingMode(this, TextFormattingMode.Display);

        var root = new Grid();
        root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(200) });
        root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        // Sidebar
        var side = new DockPanel { LastChildFill = false };
        var sideBox = new Border { Padding = new Thickness(0, 14, 0, 12), BorderThickness = new Thickness(0, 0, 1, 0), Child = side };
        sideBox.SetResourceReference(Border.BorderBrushProperty, "LineBrush");
        sideBox.SetResourceReference(Border.BackgroundProperty, "PanelBrush");
        root.Children.Add(sideBox);

        var brand = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(14, 2, 0, 20) };
        if (icon != null) brand.Children.Add(new Image { Source = icon, Width = 22, Height = 22, Margin = new Thickness(0, 0, 10, 0) });
        brand.Children.Add(Brand());
        DockPanel.SetDock(brand, Dock.Top);
        side.Children.Add(brand);

        _version = Parts.Text("", "Sub");
        _version.FontSize = 11.5;
        _version.Margin = new Thickness(14, 0, 8, 0);
        DockPanel.SetDock(_version, Dock.Bottom);
        side.Children.Add(_version);

        var content = new Grid();
        Grid.SetColumn(content, 1);
        root.Children.Add(content);

        Add(side, content, MainPage.Home, "Home", "", () => new HomePage(app, Go));
        Add(side, content, MainPage.Phones, "Phones", "", () => new PhonesPage(app));
        Add(side, content, MainPage.Gamepad, "Gamepad", "", () => new GamepadPage(app));
        Add(side, content, MainPage.Overlays, "Overlays", "", () => new OverlaysPage(app, this));
        Add(side, content, MainPage.Connection, "Connection", "", () => new ConnectionPage(app));
        Add(side, content, MainPage.Performance, "Performance", "\uE9D9", () => new PerformancePage(app, this, icon));
        Add(side, content, MainPage.App, "App", "", () => new AppPage(app));

        Content = root;
        Go(_lastPage);

        _timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(500) };
        _timer.Tick += (_, _) => RefreshNow();
        SourceInitialized += (_, _) => Theme.TitleBar(this);
        Loaded += (_, _) =>
        {
            RefreshNow();
            _timer.Start();
        };
        StateChanged += (_, _) =>
        {
            TellShown();
            // Minimized, nothing shows: no refreshes (each asks the input process), and one at once when it comes back.
            if (WindowState == WindowState.Minimized) _timer.Stop();
            else if (IsLoaded && !_closed)
            {
                _timer.Start();
                RefreshNow();
            }
        };
        Closed += (_, _) =>
        {
            _timer.Stop();
            _closed = true;
            TellShown();
        };
    }

    private static TextBlock Brand()
    {
        var name = Parts.Text("GyroPhone", "CardTitle");
        name.Margin = default;
        name.VerticalAlignment = VerticalAlignment.Center;
        return name;
    }

    private void Add(DockPanel side, Grid content, MainPage id, string name, string glyph, Func<Page> make)
    {
        var nav = new RadioButton { Content = name, Tag = glyph, Style = Parts.Style("Nav"), GroupName = "nav" };
        nav.Click += (_, _) => Go(id);
        DockPanel.SetDock(nav, Dock.Top);
        side.Children.Add(nav);
        var scroll = new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Visibility = Visibility.Collapsed,
        };
        content.Children.Add(scroll);
        _pages[id] = new PageSlot(nav, scroll, make);
    }

    /// <summary>Makes page <paramref name="id"/> if it isn't yet.</summary>
    private Page Build(MainPage id)
    {
        var slot = _pages[id];
        if (slot.Page is { } made) return made;
        var page = slot.Make();
        slot.Page = page;
        // No wider than this on a big window, or a switch would sit a screen away from its name.
        var body = new Grid { Margin = new Thickness(28, 22, 28, 20) };
        body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star), MaxWidth = PageMaxWidth });
        body.Children.Add(page.View);
        slot.Scroll.Content = body;
        return page;
    }

    /// <summary>Shows page <paramref name="id"/>.</summary>
    public void Go(MainPage id)
    {
        _lastPage = id;
        Build(id);
        foreach (var (key, slot) in _pages)
        {
            Parts.SetChecked(slot.Nav, key == id);
            Parts.Show(slot.Scroll, key == id);
        }
        TellShown();
        if (IsLoaded) RefreshNow();
    }

    /// <summary>Tells each made page whether it is on screen: picked, and the window open and not minimized.</summary>
    private void TellShown()
    {
        bool visible = !_closed && WindowState != WindowState.Minimized;
        foreach (var (key, slot) in _pages)
            slot.Page?.Shown(visible && key == _lastPage);
    }

    /// <summary>Shows the settings and stats as they are now. Called by the tray app on every change, and by the timer.</summary>
    public void RefreshNow()
    {
        if (_refreshing || !IsLoaded || WindowState == WindowState.Minimized) return;
        _refreshing = true;
        try
        {
            var v = _app.View();
            _version.Text = v.UpdatePending is { } p ? $"{v.Version}\n{char.ToUpperInvariant(p[0])}{p[1..]}" : v.Version;
            // Only the page on screen: nothing is measured for a page that isn't.
            if (_pages[_lastPage].Page is { } page) page.Refresh(v);
        }
        finally
        {
            _refreshing = false;
        }
    }

    /// <summary>
    /// Refreshes only the page shown (a slider being dragged, a toggle): the tray app's full refresh,
    /// which also refreshes Home, follows once the changes stop.
    /// </summary>
    public void RefreshShownPage()
    {
        if (_refreshing || !IsLoaded || _pages[_lastPage].Page is not { } page) return;
        _refreshing = true;
        try
        {
            page.Refresh(_app.View());
        }
        finally
        {
            _refreshing = false;
        }
    }

    /// <summary>This window's handle, to own dialogs from the tray app.</summary>
    internal IntPtr Handle => new WindowInteropHelper(this).Handle;
}

/// <summary>One page of the main window.</summary>
internal abstract class Page
{
    public abstract FrameworkElement View { get; }

    public abstract void Refresh(CompanionView v);

    /// <summary>The page came on screen or went off it (another page picked, the window minimized or closed).</summary>
    public virtual void Shown(bool on)
    {
    }
}

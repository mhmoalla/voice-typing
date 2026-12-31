// نوار شناور میکروفون: دکمه، موج صدا، متن زنده
using System;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Shapes;

namespace VoiceType
{
    enum BarState { Idle, Listening, Finishing }

    class Bar : Window
    {
        [DllImport("user32.dll")] static extern int GetWindowLong(IntPtr h, int i);
        [DllImport("user32.dll")] static extern int SetWindowLong(IntPtr h, int i, int v);
        const int GWL_EXSTYLE = -20, WS_EX_NOACTIVATE = 0x08000000, WS_EX_TOOLWINDOW = 0x80;

        public event Action MicClicked = delegate { };
        public event Action LangClicked = delegate { };
        public event Action SettingsClicked = delegate { };
        public event Action HideClicked = delegate { };
        public event Action MenuAsked = delegate { };
        public event Action Moved = delegate { };

        const int Bars = 7;
        static readonly double[] Shape = { 0.45, 0.7, 0.9, 1, 0.9, 0.7, 0.45 };

        readonly Border micButton, langButton, gearButton, closeButton, actionButton;
        readonly Path micIcon, stopIcon;
        readonly StackPanel wave;
        readonly Rectangle[] bars = new Rectangle[Bars];
        readonly TextBlock text, langText, actionText;
        readonly System.Windows.Documents.Run done = new System.Windows.Documents.Run(), live = new System.Windows.Documents.Run();
        readonly Random random = new Random();
        BarState state;
        string hint = "", prompt = "صحبت کنید…", lang = "fa";
        double level;
        Action action;
        public Point Anchor; // وسطِ پایین نوار
        /// <summary>برای عکس گرفتن در آزمایش: نوار سر جایش بماند.</summary>
        public bool Still;

        public Bar()
        {
            Title = Edition.Name;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;
            ShowInTaskbar = false;
            ShowActivated = false;
            Topmost = true;
            ResizeMode = ResizeMode.NoResize;
            SizeToContent = SizeToContent.WidthAndHeight;
            FontFamily = Ui.Font;
            FlowDirection = FlowDirection.RightToLeft;
            UseLayoutRounding = true;
            Resources.MergedDictionaries.Add(Ui.DarkTheme.Styles);

            micIcon = Ui.Icon(Ui.MicIcon, 19, Brushes.White);
            stopIcon = Ui.Icon(Ui.StopIcon, 15, Brushes.White);
            Grid inside = new Grid();
            inside.Children.Add(micIcon);
            inside.Children.Add(stopIcon);
            micButton = new Border { Width = 38, Height = 38, CornerRadius = new CornerRadius(19), Background = Ui.Brand, Child = inside, Cursor = Cursors.Hand, Margin = new Thickness(5, 0, 2, 0) };
            Click(micButton, delegate { MicClicked(); });

            wave = new StackPanel { Orientation = Orientation.Horizontal, Height = 26, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 2, 0), FlowDirection = FlowDirection.LeftToRight, IsHitTestVisible = false };
            for (int i = 0; i < Bars; i++)
            {
                bars[i] = new Rectangle { Width = 3, Height = 4, RadiusX = 1.5, RadiusY = 1.5, Fill = Ui.Text, Margin = new Thickness(1.5, 0, 1.5, 0), VerticalAlignment = VerticalAlignment.Center };
                wave.Children.Add(bars[i]);
            }

            text = new TextBlock { FontSize = 14.5, LineHeight = 24, TextWrapping = TextWrapping.Wrap, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(10, 7, 10, 7), Width = 370 };
            done.Foreground = Ui.Dim;
            live.Foreground = Ui.Text;
            text.Inlines.Add(done);
            text.Inlines.Add(live);

            actionText = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.Medium, Foreground = Ui.Text, VerticalAlignment = VerticalAlignment.Center };
            actionButton = new Border { Height = 30, CornerRadius = new CornerRadius(15), Background = Ui.Hover, Padding = new Thickness(12, 0, 12, 0), Margin = new Thickness(0, 0, 4, 0), Child = actionText, Cursor = Cursors.Hand, VerticalAlignment = VerticalAlignment.Center, Visibility = Visibility.Collapsed };
            Click(actionButton, delegate { Action a = action; if (a != null) a(); });

            langText = new TextBlock { FontSize = 12.5, FontWeight = FontWeights.Bold, Foreground = Ui.Text, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, IsHitTestVisible = false };
            langButton = Small(langText, "تغییر زبان گفتار", delegate { LangClicked(); });
            if (Edition.FaOnly) langButton.Visibility = Visibility.Collapsed;
            gearButton = Small(Ui.Icon(Ui.GearIcon, 15, Ui.Dim), "باز کردن برنامه و تنظیمات", delegate { SettingsClicked(); });
            closeButton = Small(Ui.Icon(Ui.CloseIcon, 10, Ui.Dim), "پنهان کردن نوار (برنامه کنار ساعت می‌ماند)", delegate { HideClicked(); });

            StackPanel row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 4, 6, 4) };
            row.Children.Add(micButton);
            row.Children.Add(wave);
            row.Children.Add(text);
            row.Children.Add(actionButton);
            row.Children.Add(langButton);
            row.Children.Add(gearButton);
            row.Children.Add(closeButton);

            Border shell = new Border
            {
                Background = Ui.Back, BorderBrush = Ui.Line, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(24),
                Margin = new Thickness(14), Child = row,
                Effect = new DropShadowEffect { BlurRadius = 16, ShadowDepth = 3, Opacity = 0.4, Direction = 270 }
            };
            Content = shell;
            Drag(shell);
            shell.MouseRightButtonUp += delegate(object s, MouseButtonEventArgs m) { m.Handled = true; MenuAsked(); };

            SizeChanged += delegate { Place(); };
            SourceInitialized += delegate
            {
                // کلیک روی نوار نباید مکان‌نما را از برنامه‌ی کاربر بگیرد
                IntPtr h = new WindowInteropHelper(this).Handle;
                SetWindowLong(h, GWL_EXSTYLE, GetWindowLong(h, GWL_EXSTYLE) | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW);
            };
            Show(BarState.Idle);
            Lang("fa");
        }

        static void Click(UIElement e, Action a)
        {
            e.MouseLeftButtonDown += delegate(object s, MouseButtonEventArgs m) { m.Handled = true; };
            e.MouseLeftButtonUp += delegate(object s, MouseButtonEventArgs m) { m.Handled = true; a(); };
        }

        static Border Small(UIElement child, string tip, Action a)
        {
            Border b = new Border { Width = 30, Height = 30, CornerRadius = new CornerRadius(15), Background = Ui.Clear, Child = child, ToolTip = tip, Cursor = Cursors.Hand, Margin = new Thickness(1, 0, 1, 0), VerticalAlignment = VerticalAlignment.Center };
            b.MouseEnter += delegate { b.Background = Ui.Hover; };
            b.MouseLeave += delegate { b.Background = Ui.Clear; };
            Click(b, a);
            return b;
        }

        void Drag(Border e)
        {
            Point from = new Point(), start = new Point();
            e.MouseLeftButtonDown += delegate(object s, MouseButtonEventArgs m) { from = ToDip(e.PointToScreen(m.GetPosition(e))); start = Anchor; e.CaptureMouse(); };
            e.MouseMove += delegate(object s, MouseEventArgs m)
            {
                if (!e.IsMouseCaptured) return;
                Point p = ToDip(e.PointToScreen(m.GetPosition(e)));
                Anchor = new Point(start.X + p.X - from.X, start.Y + p.Y - from.Y);
                Place();
            };
            e.MouseLeftButtonUp += delegate { if (e.IsMouseCaptured) { e.ReleaseMouseCapture(); Moved(); } };
        }

        Point ToDip(Point p)
        {
            PresentationSource src = PresentationSource.FromVisual(this);
            return src == null ? p : src.CompositionTarget.TransformFromDevice.Transform(p);
        }

        void Place()
        {
            if (Still) return;
            double w = ActualWidth, h = ActualHeight;
            double x = SystemParameters.VirtualScreenLeft, y = SystemParameters.VirtualScreenTop;
            Left = Math.Max(x, Math.Min(Anchor.X - w / 2, x + SystemParameters.VirtualScreenWidth - w));
            Top = Math.Max(y, Math.Min(Anchor.Y - h, y + SystemParameters.VirtualScreenHeight - h));
        }

        public void Show(BarState s)
        {
            state = s;
            bool on = s == BarState.Listening;
            micIcon.Visibility = on ? Visibility.Collapsed : Visibility.Visible;
            stopIcon.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
            micButton.Background = on ? Ui.Red : s == BarState.Finishing ? Ui.Grey : Ui.Brand;
            wave.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
            gearButton.Visibility = closeButton.Visibility = s == BarState.Idle ? Visibility.Visible : Visibility.Collapsed;
            level = 0;
            foreach (Rectangle r in bars) r.Height = 4;
            if (on) { prompt = "صحبت کنید…"; hint = ""; SetAction(null, null); Words("", ""); }
            if (s == BarState.Idle) { hint = ""; SetAction(null, null); text.Visibility = Visibility.Collapsed; }
            else text.Visibility = Visibility.Visible;
        }

        /// <summary>راهنمای دکمه‌ی میکروفون، همراه با نام کلید میانبر.</summary>
        public void Tips(string hotkey)
        {
            micButton.ToolTip = state == BarState.Listening ? "پایان (" + hotkey + ")" : "شروع تایپ صوتی (" + hotkey + ")";
        }

        public void Lang(string l)
        {
            lang = l;
            langText.Text = l == "fa" ? "فا" : "EN";
        }

        /// <summary>جمله‌ی کم‌رنگی که تا پیش از اولین کلمه دیده می‌شود.</summary>
        public void Prompt(string s) { prompt = s; }

        /// <summary>متن نوشته‌شده کم‌رنگ، متنی که هنوز قطعی نشده پررنگ؛ فقط چند خط آخر.</summary>
        public void Words(string typed, string partial)
        {
            if (hint.Length > 0) return; // پیامی روی نوار است؛ وقتی رفت، متن دوباره نشان داده می‌شود
            if (typed.Length == 0 && partial.Length == 0)
            {
                text.FlowDirection = FlowDirection.RightToLeft;
                done.Text = prompt;
                live.Text = "";
                return;
            }
            text.FlowDirection = lang == "fa" ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
            const int Max = 150;
            partial = Tail(partial, Max);
            typed = Tail(typed, Math.Max(0, Max - partial.Length));
            done.Text = typed.Length > 0 && partial.Length > 0 ? typed + " " : typed;
            live.Text = partial;
        }

        static string Tail(string s, int max)
        {
            if (s.Length <= max) return s;
            int i = s.IndexOf(' ', s.Length - max);
            return i < 0 ? "" : "…" + s.Substring(i + 1);
        }

        /// <summary>پیام خطا یا راهنما، حتی وقتی ضبط خاموش است. می‌تواند یک دکمه هم داشته باشد.</summary>
        public void Message(string s, string actionLabel, Action a)
        {
            hint = s;
            text.Visibility = Visibility.Visible;
            text.FlowDirection = FlowDirection.RightToLeft;
            done.Text = s;
            live.Text = "";
            SetAction(actionLabel, a);
        }

        void SetAction(string label, Action a)
        {
            action = a;
            actionText.Text = label ?? "";
            actionButton.Visibility = a == null ? Visibility.Collapsed : Visibility.Visible;
        }

        public void ClearMessage()
        {
            hint = "";
            SetAction(null, null);
            if (state == BarState.Idle) text.Visibility = Visibility.Collapsed;
        }

        public bool HasMessage { get { return hint.Length > 0; } }

        /// <summary>موج صدا: میله‌ها با بلندی صدا بالا و پایین می‌روند؛ خط صاف یعنی صدایی نمی‌رسد.</summary>
        public void Level(float rms)
        {
            double db = 20 * Math.Log10(Math.Max(rms, 1e-5));
            double v = Math.Max(0, Math.Min(1, (db + 52) / 34));
            level = v > level ? v : level * 0.7 + v * 0.3;
            for (int i = 0; i < Bars; i++)
            {
                double target = 4 + level * 20 * Shape[i] * (0.55 + 0.45 * random.NextDouble());
                bars[i].Height = Math.Round(bars[i].Height * 0.45 + target * 0.55);
            }
        }
    }
}

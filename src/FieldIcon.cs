// آیکون کوچک میکروفون که بالای محل تایپ می‌آید: پیدا کردن محل تایپ در همه‌ی برنامه‌ها، و خودِ آیکون
using System;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Automation.Text;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using System.Windows.Threading;

namespace VoiceType
{
    /// <summary>جایی که کاربر الان می‌تواند بنویسد، با مختصات پیکسلی صفحه.</summary>
    class Field
    {
        public Rect Box;
        /// <summary>فقط جای مکان‌نما معلوم است، نه اندازه‌ی کادر.</summary>
        public bool CaretOnly;
        public IntPtr Window;
        /// <summary>شناسه‌ی کادر؛ وقتی عوض شود یعنی کاربر سراغ کادر دیگری رفته است.</summary>
        public string Id = "";
        /// <summary>این کادر خودش متن را کامل می‌کند (نوار نشانی مرورگر، خانه‌ی اکسل)؛ متن زنده در آن به هم می‌ریزد.</summary>
        public bool FinalOnly;

        public bool Same(Field f)
        {
            return f != null && f.Window == Window && f.CaretOnly == CaretOnly && f.Box == Box && f.Id == Id;
        }
    }

    /// <summary>در یک نخ جدا مدام نگاه می‌کند مکان‌نما در کادر نوشتنی هست یا نه. متنِ کادر خوانده نمی‌شود.</summary>
    class FieldFinder
    {
        [StructLayout(LayoutKind.Sequential)]
        struct RECT { public int Left, Top, Right, Bottom; }
        [StructLayout(LayoutKind.Sequential)]
        struct POINT { public int X, Y; }
        [StructLayout(LayoutKind.Sequential)]
        struct LASTINPUTINFO { public int Size; public int Time; }
        [StructLayout(LayoutKind.Sequential)]
        struct GUITHREADINFO
        {
            public int Size, Flags;
            public IntPtr Active, Focus, Capture, MenuOwner, MoveSize, Caret;
            public RECT CaretRect;
        }

        [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
        [DllImport("user32.dll")] static extern bool ClientToScreen(IntPtr h, ref POINT p);
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, IntPtr pid);
        [DllImport("user32.dll")] static extern bool GetGUIThreadInfo(uint thread, ref GUITHREADINFO info);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassNameW(IntPtr h, System.Text.StringBuilder name, int size);
        [DllImport("user32.dll")] static extern int GetSystemMetrics(int i);
        [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref LASTINPUTINFO info);

        const int Fast = 180;            // تا دو ثانیه بعد از هر حرکت کاربر
        const int Slow = 1200;           // وقتی کاربر کاری نمی‌کند
        const int Asleep = 90000;        // کاربر پای کامپیوتر نیست
        const int GUI_INMOVESIZE = 2, GUI_INMENUMODE = 4;

        enum Verdict { No, Yes, Unknown }

        readonly ManualResetEvent on = new ManualResetEvent(false);
        readonly CacheRequest cache = new CacheRequest();
        Field last;
        int misses;
        bool started;
        volatile bool enabled;

        /// <summary>محل تایپ عوض شد؛ null یعنی الان جایی برای نوشتن نیست. از نخ دیگری صدا زده می‌شود.</summary>
        public event Action<Field> Changed = delegate { };
        /// <summary>فقط برای آزمایش: چیزی که ویندوز درباره‌ی محل تایپ گفته است.</summary>
        internal string Detail = "";

        public bool Enabled
        {
            get { return enabled; }
            set
            {
                enabled = value;
                if (value) on.Set(); else on.Reset();
                if (!value || started) return;
                started = true;
                Thread t = new Thread(Run) { IsBackground = true, Priority = ThreadPriority.BelowNormal, Name = "fields" };
                t.SetApartmentState(ApartmentState.MTA);
                t.Start();
            }
        }

        void Run()
        {
            // همه‌ی چیزهای لازم با یک پرسش گرفته می‌شود تا برنامه‌ی مقصد کند نشود
            foreach (AutomationProperty p in new[] {
                AutomationElement.ControlTypeProperty, AutomationElement.BoundingRectangleProperty, AutomationElement.IsPasswordProperty,
                AutomationElement.IsEnabledProperty, AutomationElement.IsOffscreenProperty, AutomationElement.ClassNameProperty, AutomationElement.AutomationIdProperty,
                AutomationElement.IsTextPatternAvailableProperty, AutomationElement.IsValuePatternAvailableProperty, ValuePattern.IsReadOnlyProperty })
                cache.Add(p);
            cache.TreeFilter = Automation.RawViewCondition;

            int scanned = 0;
            while (true)
            {
                if (!enabled)
                {
                    Report(null);
                    on.WaitOne();
                }
                LASTINPUTINFO input = new LASTINPUTINFO { Size = 8 };
                GetLastInputInfo(ref input);
                int now = Environment.TickCount, quiet = now - input.Time;
                int wait = quiet > Asleep ? Slow * 4 : quiet > 2000 ? Slow : Math.Max(Fast, pause);
                bool moved = Moved();
                if (!moved && now - scanned < wait) { Thread.Sleep(last != null || quiet < 2000 ? 30 : 100); continue; }
                scanned = now;
                Field f = null;
                bool failed = false;
                try { f = Look(); }
                catch (Exception e) { failed = true; Detail = e.GetType().Name; } // پنجره همین لحظه بسته شده یا جواب نمی‌دهد
                pause = (Environment.TickCount - now) * 4; // برنامه‌ی کُند کمتر پرسیده شود
                // جواب نگرفتن هنوز یعنی محل تایپ سر جایش است؛ وگرنه آیکون چشمک می‌زند. ولی جوابِ «نه» همان لحظه اثر می‌کند
                if (f == null && last != null && last.Window == GetForegroundWindow() && (failed || vague) && ++misses < (failed ? 8 : 2)) { scanned = now - wait + 60; continue; }
                misses = 0;
                Report(f);            }
        }

        IntPtr front;
        int pause, clickedAt;
        bool vague;

        /// <summary>پنجره‌ی جلو عوض شده یا کاربر همین الان جایی کلیک کرده است؛ این پرسش برای ویندوز تقریباً مجانی است.</summary>
        bool Moved()
        {
            IntPtr now = GetForegroundWindow();
            if (now != front)
            {
                front = now;
                if (last != null && last.Window != now) Report(null); // بی‌معطلی پنهان شود، حتی اگر پنجره‌ی تازه دیر جواب بدهد
                return true;
            }
            int t = Environment.TickCount;
            if (Typer.Pressed(1) || Typer.Pressed(9)) { clickedAt = t; return true; }
            return clickedAt != 0 && t - clickedAt < 300; // فوکوس کمی بعد از کلیک جابه‌جا می‌شود
        }

        void Report(Field f)
        {
            if (f == null ? last == null : f.Same(last)) return;
            last = f;
            Changed(f);
        }

        Field Look()
        {
            IntPtr window = GetForegroundWindow();
            RECT w;
            if (window == IntPtr.Zero || !GetWindowRect(window, out w)) return null;
            GUITHREADINFO gui = new GUITHREADINFO { Size = Marshal.SizeOf(typeof(GUITHREADINFO)) };
            bool haveGui = GetGUIThreadInfo(GetWindowThreadProcessId(window, IntPtr.Zero), ref gui);
            if (haveGui && (gui.Flags & (GUI_INMOVESIZE | GUI_INMENUMODE)) != 0) return null;

            Rect visible = new Rect(w.Left, w.Top, Math.Max(0, w.Right - w.Left), Math.Max(0, w.Bottom - w.Top));
            visible.Intersect(new Rect(GetSystemMetrics(76), GetSystemMetrics(77), GetSystemMetrics(78), GetSystemMetrics(79))); // همه‌ی نمایشگرها
            if (visible.IsEmpty) return null;
            Rect box;
            string id;
            bool finalOnly;
            Verdict v = Ask(out box, out id, out finalOnly);
            vague = v == Verdict.Unknown;
            System.Text.StringBuilder name = new System.Text.StringBuilder(64);
            GetClassNameW(window, name, 64);
            finalOnly |= name.ToString() == "XLMAIN";
            if (v == Verdict.No) return null;
            if (v == Verdict.Yes && !box.IsEmpty && box.Width >= 16 && box.Height >= 8)
            {
                box.Intersect(visible);
                if (!box.IsEmpty && box.Width >= 16 && box.Height >= 8) return new Field { Box = Round(box), Window = window, Id = window + "/" + id, FinalOnly = finalOnly };
                return null;
            }

            // برنامه‌هایی که کادرشان را معرفی نمی‌کنند (مثل بعضی پیام‌رسان‌ها) دست‌کم جای مکان‌نما را به ویندوز می‌گویند
            if (!haveGui || gui.Caret == IntPtr.Zero) return null;
            POINT p = new POINT { X = gui.CaretRect.Left, Y = gui.CaretRect.Top };
            int height = gui.CaretRect.Bottom - gui.CaretRect.Top;
            if (height <= 0 || !ClientToScreen(gui.Caret, ref p)) return null;
            Rect caret = new Rect(p.X, p.Y, 1, height);
            if (!visible.IntersectsWith(caret)) return null;
            // با هر حرف جابه‌جا نشود؛ فقط وقتی مکان‌نما به سطر یا کادر دیگری می‌رود
            if (last != null && last.CaretOnly && last.Window == window && Math.Abs(last.Box.Y - caret.Y) < 4) return last;
            return new Field { Box = caret, CaretOnly = true, Window = window, Id = window + "/caret " + gui.Caret, FinalOnly = finalOnly };
        }

        static Rect Round(Rect r)
        {
            return new Rect(Math.Round(r.X), Math.Round(r.Y), Math.Round(r.Width), Math.Round(r.Height));
        }

        Verdict Ask(out Rect box, out string id, out bool finalOnly)
        {
            box = Rect.Empty;
            id = "";
            finalOnly = false;
            AutomationElement e;
            using (cache.Activate()) e = AutomationElement.FocusedElement;
            if (e == null) { Detail = "nothing focused"; return Verdict.Unknown; }
            AutomationElement.AutomationElementInformation c = e.Cached;
            ControlType type = c.ControlType;
            object readOnly = e.GetCachedPropertyValue(ValuePattern.IsReadOnlyProperty, true);
            bool text = true.Equals(e.GetCachedPropertyValue(AutomationElement.IsTextPatternAvailableProperty));
            bool value = true.Equals(e.GetCachedPropertyValue(AutomationElement.IsValuePatternAvailableProperty));
            box = c.BoundingRectangle;
            id = string.Join(".", e.GetRuntimeId());
            finalOnly = c.ClassName == "OmniboxViewViews" || c.AutomationId == "urlbar-input";
            Detail = type.ProgrammaticName + " class=" + c.ClassName + " value=" + value + " readonly=" + (readOnly is bool ? readOnly.ToString() : "?") + " text=" + text + " password=" + c.IsPassword + " offscreen=" + c.IsOffscreen + " box=" + box;

            if (c.IsPassword || !c.IsEnabled) return Verdict.No;
            bool locked = value && true.Equals(readOnly), open = value && false.Equals(readOnly);
            if (type == ControlType.Edit) return locked ? Verdict.No : Verdict.Yes;
            if (type == ControlType.Document)
            {
                if (value) return open ? Verdict.Yes : Verdict.No;
                return text ? (Writable(e) ? Verdict.Yes : Verdict.No) : Verdict.Unknown;
            }
            if (open && text) return Verdict.Yes; // کادرهای جست‌وجو و کادرهای ویرایشی صفحه‌های وب
            if (type == ControlType.Pane || type == ControlType.Window || type == ControlType.Custom || type == ControlType.Group || type == ControlType.Text)
                return text && !value && Writable(e) ? Verdict.Yes : Verdict.Unknown; // کادر ویرایشیِ بی‌نام در صفحه‌های وب
            return Verdict.No;
        }

        static bool Writable(AutomationElement e)
        {
            object p;
            if (!e.TryGetCurrentPattern(TextPattern.Pattern, out p)) return false;
            return false.Equals(((TextPattern)p).DocumentRange.GetAttributeValue(TextPattern.IsReadOnlyAttribute));
        }
    }

    /// <summary>
    /// خودِ آیکون. آماده: مربعِ گردِ کوچکی با میکروفون خطی که زیر موس باز می‌شود و نام و کلیدش را می‌گوید.
    /// شنیدن: همان شکل به کپسولی با موج زنده‌ی صدا، زمان و دکمه‌ی پایان باز می‌شود. کلیک روی آن مکان‌نما را از برنامه‌ی کاربر نمی‌گیرد.
    /// </summary>
    class FieldIcon : Window
    {
        [DllImport("user32.dll")] static extern int GetWindowLong(IntPtr h, int i);
        [DllImport("user32.dll")] static extern int SetWindowLong(IntPtr h, int i, int v);
        [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int cx, int cy, uint flags);
        const int GWL_EXSTYLE = -20, WS_EX_NOACTIVATE = 0x08000000, WS_EX_TOOLWINDOW = 0x80;
        const uint SWP_NOSIZE = 1, SWP_NOACTIVATE = 0x10;

        // پنجره شفاف و ثابت است؛ شکل داخلش از لبه‌ی راست به چپ باز و بسته می‌شود
        const double Wide = 236, High = 56, Side = 32, Pad = 12, Round = 11;
        /// <summary>کادری که از این بلندتر است، مثل صفحه‌ی ورد، آیکون را داخل خودش نشان می‌دهد.</summary>
        const double Tall = 260;
        const int WaveBars = 12;

        public event Action Clicked = delegate { };
        public event Action MenuAsked = delegate { };

        readonly Grid shape;
        readonly Canvas idleRow, liveRow;
        readonly Border shadow, plain, active, stop, keycap;
        readonly DropShadowEffect glow = new DropShadowEffect { BlurRadius = 12, ShadowDepth = 2, Direction = 270 };
        readonly ScaleTransform press = new ScaleTransform(1, 1);
        readonly RotateTransform spin = new RotateTransform();
        readonly Path micBody, micLine, ring;
        readonly TextBlock label, keys, time;
        readonly Rectangle[] bars = new Rectangle[WaveBars];
        readonly double[] heard = new double[WaveBars];
        readonly DispatcherTimer hoverTimer;
        IntPtr handle;
        Field field;
        BarState state;
        Palette skin;
        double loud;
        int began, ticks, shownSecond;
        bool open;

        public FieldIcon()
        {
            Title = Edition.Name;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;
            ShowInTaskbar = false;
            ShowActivated = false;
            Topmost = true;
            ResizeMode = ResizeMode.NoResize;
            Width = Wide;
            Height = High;
            WindowStartupLocation = WindowStartupLocation.Manual;
            Left = Top = -9000;
            FontFamily = Ui.Font;
            UseLayoutRounding = true;

            // زمینه: سایه، حالت آماده، و حالت شنیدن که رویش پدیدار می‌شود
            shadow = new Border { CornerRadius = new CornerRadius(Round), Effect = glow, IsHitTestVisible = false };
            plain = new Border { CornerRadius = new CornerRadius(Round), BorderThickness = new Thickness(1) };
            LinearGradientBrush violet = new LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 1) };
            violet.GradientStops.Add(new GradientStop(Color.FromRgb(0x73, 0x5E, 0xFF), 0));
            violet.GradientStops.Add(new GradientStop(Color.FromRgb(0x4A, 0x33, 0xF0), 1));
            violet.Freeze();
            active = new Border { CornerRadius = new CornerRadius(Round), Background = violet, BorderBrush = Ui.B("#47FFFFFF"), BorderThickness = new Thickness(1), Opacity = 0, IsHitTestVisible = false };

            // آماده: میکروفون خطی، و زیر موس نام و کلید میانبر
            micBody = Line("M12,2.8 A3.2,3.2 0 0 1 15.2,6 V11 A3.2,3.2 0 0 1 8.8,11 V6 A3.2,3.2 0 0 1 12,2.8 Z");
            micLine = Line("M18.6,10.6 V11 A6.6,6.6 0 0 1 5.4,11 V10.6 M12,17.8 V21");
            Canvas mic = new Canvas { Width = 24, Height = 24 };
            mic.Children.Add(micBody);
            mic.Children.Add(micLine);
            Viewbox micBox = new Viewbox { Width = 18, Height = 18, Child = mic };
            Border micCell = new Border { Width = Side, Height = Side, Child = micBox };
            label = new TextBlock { Text = "تایپ صوتی", FontSize = 12.5, FontWeight = FontWeights.Medium, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 0, 1) };
            keys = new TextBlock { FontSize = 10.5, FontFamily = new FontFamily("Segoe UI"), FontWeight = FontWeights.SemiBold, FlowDirection = FlowDirection.LeftToRight, VerticalAlignment = VerticalAlignment.Center };
            keycap = new Border { CornerRadius = new CornerRadius(5), Padding = new Thickness(6, 1, 6, 2), Margin = new Thickness(9, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center, Child = keys };
            StackPanel idle = new StackPanel { Orientation = Orientation.Horizontal, FlowDirection = FlowDirection.RightToLeft };
            idle.Children.Add(micCell);
            idle.Children.Add(label);
            idle.Children.Add(keycap);
            idleRow = Row(idle);

            // شنیدن: دکمه‌ی پایان همان‌جای میکروفون است تا با دو کلیک پشت هم روشن و خاموش شود
            stop = new Border
            {
                Width = 22, Height = 22, CornerRadius = new CornerRadius(7), Background = Ui.B("#33FFFFFF"), Margin = new Thickness(5, 0, 9, 0), VerticalAlignment = VerticalAlignment.Center,
                Child = new Border { Width = 8, Height = 8, CornerRadius = new CornerRadius(2), Background = Brushes.White, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
            };
            StackPanel wave = new StackPanel { Orientation = Orientation.Horizontal, Height = 20, VerticalAlignment = VerticalAlignment.Center };
            for (int i = 0; i < WaveBars; i++)
            {
                // تازه‌ترین صدا کنار دکمه است و به سمت چپ می‌رود و کم‌رنگ می‌شود
                bars[i] = new Rectangle { Width = 2, Height = 3, RadiusX = 1, RadiusY = 1, Fill = Brushes.White, Margin = new Thickness(1, 0, 2, 0), VerticalAlignment = VerticalAlignment.Center, Opacity = 1 - 0.6 * i / (WaveBars - 1) };
                wave.Children.Add(bars[i]);
            }
            time = new TextBlock { FontSize = 12, FontWeight = FontWeights.Medium, Foreground = Brushes.White, Width = 34, TextAlignment = TextAlignment.Center, FlowDirection = FlowDirection.LeftToRight, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(5, 1, 6, 0) };
            System.Windows.Documents.Typography.SetNumeralAlignment(time, FontNumeralAlignment.Tabular); // با عوض شدن ثانیه نلرزد
            StackPanel live = new StackPanel { Orientation = Orientation.Horizontal, FlowDirection = FlowDirection.RightToLeft };
            live.Children.Add(stop);
            live.Children.Add(wave);
            live.Children.Add(time);
            liveRow = Row(live);

            // نوشتن آخرین جمله: حلقه‌ی باز که می‌چرخد
            ring = Line("M12,4.5 A7.5,7.5 0 1 1 4.5,12");
            ring.Width = ring.Height = 24;
            ring.RenderTransform = spin;
            ring.RenderTransformOrigin = new Point(0.5, 0.5);
            Border ringCell = new Border { Width = Side, Height = Side, HorizontalAlignment = HorizontalAlignment.Right, IsHitTestVisible = false, Child = new Viewbox { Width = 20, Height = 20, Child = ring } };

            Grid inside = new Grid { ClipToBounds = true };
            inside.Children.Add(idleRow);
            inside.Children.Add(liveRow);
            inside.Children.Add(ringCell);
            shape = new Grid
            {
                Width = Side, Height = Side, Margin = new Thickness(0, 0, Pad, 0), HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center,
                Cursor = Cursors.Hand, RenderTransform = press, Background = Brushes.Transparent
            };
            shape.SizeChanged += delegate { press.CenterX = shape.ActualWidth - Side / 2; press.CenterY = Side / 2; };
            shape.Children.Add(shadow);
            shape.Children.Add(plain);
            shape.Children.Add(active);
            shape.Children.Add(inside);
            Content = new Grid { Children = { shape } };

            hoverTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(140) }; // موسی که فقط رد می‌شود آن را باز نکند
            hoverTimer.Tick += delegate { hoverTimer.Stop(); Hover(true); };
            shape.MouseEnter += delegate { stop.Background = Ui.B("#5CFFFFFF"); if (state == BarState.Idle) hoverTimer.Start(); };
            shape.MouseLeave += delegate { hoverTimer.Stop(); stop.Background = Ui.B("#33FFFFFF"); Press(1); Hover(false); Place(); };
            shape.MouseLeftButtonDown += delegate(object o, MouseButtonEventArgs e) { e.Handled = true; Press(0.93); };
            shape.MouseLeftButtonUp += delegate(object o, MouseButtonEventArgs e) { e.Handled = true; Press(1); hoverTimer.Stop(); Clicked(); };
            shape.MouseRightButtonDown += delegate(object o, MouseButtonEventArgs e) { e.Handled = true; };
            shape.MouseRightButtonUp += delegate(object o, MouseButtonEventArgs e) { e.Handled = true; hoverTimer.Stop(); MenuAsked(); };

            SourceInitialized += delegate
            {
                handle = new WindowInteropHelper(this).Handle;
                SetWindowLong(handle, GWL_EXSTYLE, GetWindowLong(handle, GWL_EXSTYLE) | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW);
            };
            Dress();
            State(BarState.Idle, "");
        }

        static Path Line(string data)
        {
            Path p = new Path { Data = Geometry.Parse(data), StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round, IsHitTestVisible = false };
            p.Data.Freeze();
            return p;
        }

        static Canvas Row(UIElement content)
        {
            // محتوا به لبه‌ی راست چسبیده و وقتی شکل باز می‌شود از زیرش بیرون می‌آید
            Canvas c = new Canvas { IsHitTestVisible = false };
            ((FrameworkElement)content).Height = Side;
            Canvas.SetRight(content, 0);
            c.Children.Add(content);
            return c;
        }

        /// <summary>رنگ‌ها از پوسته‌ی روشن یا تیره‌ی ویندوز.</summary>
        void Dress()
        {
            Palette now = Ui.Windows;
            if (now == skin) return;
            skin = now;
            bool dark = now.Dark;
            plain.Background = Ui.B(dark ? "#2A2B31" : "#FFFFFF");
            plain.BorderBrush = Ui.B(dark ? "#3DFFFFFF" : "#241D1A4D");
            Brush ink = Ui.B(dark ? "#B9B0FF" : "#4F39F6");
            micBody.Stroke = micLine.Stroke = ring.Stroke = ink;
            micBody.Fill = Ui.B(dark ? "#38B9B0FF" : "#244F39F6");
            label.Foreground = now["Text"];
            keys.Foreground = now["Dim"];
            keycap.Background = Ui.B(dark ? "#1FFFFFFF" : "#FFF0EFF7");
            Glow();
        }

        void Glow()
        {
            bool on = state == BarState.Listening;
            glow.Color = on ? Color.FromRgb(0x4F, 0x39, 0xF6) : Colors.Black;
            shadow.Background = on ? Ui.B("#5A45F6") : plain.Background;
            glow.Opacity = on ? 0.5 : skin.Dark ? 0.5 : 0.2;
        }

        static void Go(IAnimatable what, DependencyProperty p, double to, int ms)
        {
            // کسی که پویانمایی را در ویندوز خاموش کرده، همان حالت آخر را می‌بیند
            Duration d = SystemParameters.ClientAreaAnimation ? TimeSpan.FromMilliseconds(ms) : TimeSpan.Zero;
            what.BeginAnimation(p, new DoubleAnimation(to, d) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
        }

        void Press(double to) { Go(press, ScaleTransform.ScaleXProperty, to, 90); Go(press, ScaleTransform.ScaleYProperty, to, 90); }

        void Hover(bool on)
        {
            if (on == open || (on && state != BarState.Idle)) return;
            open = on;
            Shape();
        }

        void Shape()
        {
            double want = Side;
            Canvas from = state == BarState.Listening ? liveRow : open && state == BarState.Idle ? idleRow : null;
            UIElement row = from == null ? null : from.Children[0];
            if (row != null)
            {
                row.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity));
                want = Math.Min(Wide - 2 * Pad, Math.Ceiling(row.DesiredSize.Width));
            }
            Go(shape, WidthProperty, want, 190);
            Go(label, OpacityProperty, open ? 1 : 0, 150);
            Go(keycap, OpacityProperty, open ? 1 : 0, 150);
        }

        public void State(BarState s, string hotkey)
        {
            bool began = s == BarState.Listening && state != s;
            state = s;
            keys.Text = hotkey.Replace(" + ", "+");
            if (began)
            {
                this.began = Environment.TickCount;
                shownSecond = -1;
                loud = 0;
                Array.Clear(heard, 0, WaveBars);
                foreach (Rectangle r in bars) r.Height = 3;
                Clock();
            }
            bool on = s == BarState.Listening, busy = s == BarState.Finishing;
            if (s != BarState.Idle) open = false;
            Go(active, OpacityProperty, on ? 1 : 0, 160);
            Go(plain, OpacityProperty, on ? 0 : 1, 160);
            Go(liveRow, OpacityProperty, on ? 1 : 0, on ? 200 : 90);
            Go(idleRow, OpacityProperty, on || busy ? 0 : 1, on || busy ? 80 : 160);
            ring.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
            spin.BeginAnimation(RotateTransform.AngleProperty, busy ? new DoubleAnimation(0, 360, TimeSpan.FromMilliseconds(800)) { RepeatBehavior = RepeatBehavior.Forever } : null);
            Glow();
            Shape();
        }

        void Clock()
        {
            int second = (Environment.TickCount - began) / 1000;
            if (second == shownSecond) return;
            shownSecond = second;
            time.Text = VoiceType.MainWindow.Digits(second / 60 + ":" + (second % 60).ToString("00"));
        }

        /// <summary>بلندی صدای همین لحظه؛ موج از کنار دکمه به چپ می‌رود. خط صاف یعنی صدایی نمی‌رسد.</summary>
        public void Level(float rms)
        {
            if (!IsVisible || state != BarState.Listening) return;
            double db = 20 * Math.Log10(Math.Max(rms, 1e-5));
            double v = Math.Pow(Math.Max(0, Math.Min(1, (db + 48) / 38)), 1.6);
            loud = Math.Max(v, loud * 0.6);
            if (++ticks % 2 == 0)
            {
                Array.Copy(heard, 0, heard, 1, WaveBars - 1);
                heard[0] = loud;
                loud = 0;
            }
            else heard[0] = Math.Max(heard[0], v);
            for (int i = 0; i < WaveBars; i++) bars[i].Height = 3 + heard[i] * 16;
            Clock();
        }

        /// <summary>آیکون را بالای این محل می‌آورد؛ null یعنی پنهان شو.</summary>
        public void Follow(Field f)
        {
            field = f;
            if (f == null)
            {
                hoverTimer.Stop();
                Hide();
                if (open) { open = false; Shape(); }
                return;
            }
            if (!IsVisible)
            {
                Dress();
                Place();
                Show();
                Place();
                shape.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, SystemParameters.ClientAreaAnimation ? TimeSpan.FromMilliseconds(130) : TimeSpan.Zero));
                return;
            }
            if (shape.IsMouseOver) return; // زیر دستِ کاربر جابه‌جا نشود
            Place();
        }

        void Place()
        {
            if (field == null || handle == IntPtr.Zero) return;
            PresentationSource source = PresentationSource.FromVisual(this);
            double scale = source == null ? 1 : source.CompositionTarget.TransformToDevice.M11;
            Point p = Spot(field, scale);
            SetWindowPos(handle, new IntPtr(-1), (int)Math.Round(p.X), (int)Math.Round(p.Y), 0, 0, SWP_NOSIZE | SWP_NOACTIVATE);
        }

        /// <summary>گوشه‌ی بالا و چپِ پنجره‌ی آیکون، به پیکسل. لبه‌ی راستِ آیکون با لبه‌ی راستِ کادر یکی می‌شود.</summary>
        internal static Point Spot(Field f, double scale)
        {
            double side = Side * scale, above = (High - Side) / 2 * scale;
            Rect b = f.Box;
            double right, y; // لبه‌ی راست و بالای خود آیکون
            if (f.CaretOnly) { right = b.X + side / 2; y = b.Y - side - 8 * scale; }
            else if (b.Height > Tall * scale) { right = b.Right - 26 * scale; y = b.Y + 8 * scale; } // جای نوار لغزنده خالی بماند
            else { right = b.Right; y = b.Y - side - 6 * scale; }
            double left = SystemParameters.VirtualScreenLeft * scale, top = SystemParameters.VirtualScreenTop * scale;
            double end = left + SystemParameters.VirtualScreenWidth * scale, bottom = top + SystemParameters.VirtualScreenHeight * scale;
            if (y < top) y = b.Bottom + 6 * scale; // بالا جا نیست
            right = Math.Max(left + (Wide - 2 * Pad) * scale, Math.Min(right, end - 2 * scale)); // برای باز شدن به چپ هم جا باشد
            y = Math.Max(top, Math.Min(y, bottom - side));
            return new Point(right - (Wide - Pad) * scale, y - above);
        }

        /// <summary>آزمایش: وسطِ دکمه، به پیکسل صفحه.</summary>
        internal Point DevCenter { get { return PointToScreen(new Point(Wide - Pad - Side / 2, High / 2)); } }
        internal void DevHover(bool on) { Hover(on); }
    }
}

// پنجره‌ی اصلی: خانه، فایل صوتی، تنظیمات، دستورهای صوتی، تاریخچه
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;

namespace VoiceType
{
    class MainWindow : Window
    {
        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr h, int attribute, ref int value, int size);

        static readonly int[] Stops = { 15, 30, 60, 180, 0 };
        static readonly string[] Modes = { "smart", "toggle", "hold" };
        const double MeterWidth = 150;
        public const int HomeTab = 0, FilesTab = 1, SettingsTab = 2, CommandsTab = 3, HistoryTab = 4;

        readonly App app;
        readonly Settings s;
        readonly Palette p;
        readonly RadioButton[] nav = new RadioButton[5];
        readonly FrameworkElement[] pages = new FrameworkElement[5];
        readonly DispatcherTimer meterTimer, fileTimer;
        bool loading;
        double shown;

        // خانه
        Border bigMic, homeMeter, homeFill;
        Path bigMicIcon, bigStopIcon;
        TextBlock statusTitle, statusLine;
        StackPanel keycaps;
        TextBox tryBox;
        // فایل صوتی
        Border dropCard;
        Rectangle dropEdge;
        StackPanel dropInside;
        Path dropIcon;
        TextBlock fileSummary;
        Button fileClear;
        StackPanel fileList;
        ComboBox fileLangBox;
        FileJob workingJob;
        TextBlock workingText;
        Border workingFill, workingTrack;
        // تنظیمات
        TextBox hotkeyBox, wordsBox;
        TextBlock hotkeyNote;
        ComboBox modeBox, micBox, langBox, digitsBox, stopBox;
        CheckBox soundsBox, commandsBox, barBox, iconBox, startupBox, lowCpuBox, pasteBox;
        Border testFill;
        Button testButton;
        // تاریخچه
        StackPanel historyList;
        Button clearButton;

        public MainWindow(App a)
        {
            app = a;
            s = a.Settings;
            p = Ui.Windows;
            Title = Edition.Name;
            Icon = a.Picture(32);
            Width = 880;
            Height = Math.Min(700, SystemParameters.WorkArea.Height - 16);
            ResizeMode = ResizeMode.CanMinimize;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            FlowDirection = FlowDirection.RightToLeft;
            FontFamily = Ui.Font;
            FontSize = 13.5;
            Background = p["Bg"];
            Foreground = p["Text"];
            UseLayoutRounding = true;
            Resources.MergedDictionaries.Add(p.Styles);

            Grid root = new Grid();
            root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(214) });
            root.ColumnDefinitions.Add(new ColumnDefinition());
            root.Children.Add(Side());
            Grid body = new Grid();
            Grid.SetColumn(body, 1);
            pages[HomeTab] = Page(Home());
            pages[FilesTab] = Page(FilesPage());
            pages[SettingsTab] = Page(SettingsPage());
            pages[CommandsTab] = Page(CommandsPage());
            pages[HistoryTab] = Page(HistoryPage());
            foreach (FrameworkElement f in pages) body.Children.Add(f);
            root.Children.Add(body);
            Content = root;

            meterTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(50) };
            meterTimer.Tick += delegate { Meters(); };
            fileTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(400) };
            fileTimer.Tick += delegate { ShowProgress(); };

            // فایل را هر جای پنجره که بیندازند پذیرفته می‌شود
            AllowDrop = true;
            PreviewDragEnter += Dragged;
            PreviewDragOver += Dragged;
            PreviewDragLeave += delegate { DropGlow(false); };
            PreviewDrop += delegate(object o, DragEventArgs e)
            {
                DropGlow(false);
                string[] dropped = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (dropped == null) return;
                e.Handled = true;
                Go(FilesTab);
                AddFiles(dropped);
            };

            SourceInitialized += delegate
            {
                if (!p.Dark) return;
                // نوار بالای پنجره هم تیره شود
                IntPtr h = new WindowInteropHelper(this).Handle;
                int on = 1;
                if (DwmSetWindowAttribute(h, 20, ref on, 4) != 0) DwmSetWindowAttribute(h, 19, ref on, 4);
            };
            Loaded += delegate { tryBox.Focus(); };
            app.Changed += Sync;
            app.HistoryChanged += FillHistory;
            app.FilesChanged += FillFiles;
            Closed += delegate
            {
                app.Changed -= Sync;
                app.HistoryChanged -= FillHistory;
                app.FilesChanged -= FillFiles;
                fileTimer.Stop();
                meterTimer.Stop();
                SaveWords();
            };

            Go(HomeTab);
            Sync();
            FillHistory();
            FillFiles();
        }

        // ---------- تکه‌های سازنده ----------

        ScrollViewer Page(UIElement content)
        {
            return new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
                Padding = new Thickness(30, 22, 26, 22), Content = content, Focusable = false, Visibility = Visibility.Collapsed
            };
        }

        Border Card(UIElement child, Thickness padding)
        {
            return new Border { Background = p["Card"], BorderBrush = p["Line"], BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = padding, Child = child };
        }

        TextBlock Sub(string text)
        {
            TextBlock t = Ui.T(text, 13, p["Dim"]);
            t.LineHeight = 21;
            return t;
        }

        Style St(string key) { return (Style)p.Styles[key]; }

        FrameworkElement Row(string title, string desc, FrameworkElement control)
        {
            Grid g = new Grid { Margin = new Thickness(0, 11, 0, 11), MinHeight = 36 };
            g.ColumnDefinitions.Add(new ColumnDefinition());
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            StackPanel t = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 18, 0) };
            t.Children.Add(Ui.T(title, 13.5, p["Text"]));
            if (desc != null)
            {
                TextBlock d = Ui.T(desc, 12, p["Dim"]);
                d.Margin = new Thickness(0, 2, 0, 0);
                d.LineHeight = 19;
                t.Children.Add(d);
            }
            g.Children.Add(t);
            control.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(control, 1);
            g.Children.Add(control);
            return g;
        }

        void Section(Panel page, string title, params FrameworkElement[] rows)
        {
            TextBlock head = Ui.T(title, 12.5, p["Dim"], FontWeights.Medium);
            head.Margin = new Thickness(4, 20, 4, 8);
            page.Children.Add(head);
            StackPanel list = new StackPanel();
            for (int i = 0; i < rows.Length; i++)
            {
                if (i > 0) list.Children.Add(new Border { Height = 1, Background = p["Line"] });
                list.Children.Add(rows[i]);
            }
            page.Children.Add(Card(list, new Thickness(18, 3, 18, 3)));
        }

        ComboBox Combo(double width, params string[] items)
        {
            ComboBox c = new ComboBox { Style = St("Combo"), Width = width };
            foreach (string i in items) c.Items.Add(i);
            return c;
        }

        CheckBox Switch() { return new CheckBox { Style = St("Switch") }; }

        void OnSwitch(CheckBox c, Action<bool> set)
        {
            RoutedEventHandler h = delegate { if (!loading) { set(c.IsChecked == true); app.Apply(false); } };
            c.Checked += h;
            c.Unchecked += h;
        }

        void OnPick(ComboBox c, Action<int> set, bool language)
        {
            c.SelectionChanged += delegate { if (!loading && c.SelectedIndex >= 0) { set(c.SelectedIndex); app.Apply(language); } };
        }

        Border Keycap(string k)
        {
            return new Border
            {
                Background = p["Field"], BorderBrush = p["FieldLine"], BorderThickness = new Thickness(1, 1, 1, 2), CornerRadius = new CornerRadius(6),
                Padding = new Thickness(9, 1, 9, 3), Margin = new Thickness(2, 0, 2, 0), VerticalAlignment = VerticalAlignment.Center,
                Child = new TextBlock { Text = k, FontSize = 12.5, FontFamily = new FontFamily("Segoe UI"), FontWeight = FontWeights.SemiBold, Foreground = p["Text"] }
            };
        }

        Border Phrase(string text)
        {
            return new Border
            {
                Background = p["AccentSoft"], CornerRadius = new CornerRadius(8), Padding = new Thickness(11, 4, 11, 5), Margin = new Thickness(0, 3, 6, 3),
                Child = new TextBlock { Text = "«" + text + "»", FontSize = 13.5, FontWeight = FontWeights.Medium, Foreground = p["AccentText"] }
            };
        }

        Border Meter(out Border fill)
        {
            fill = new Border { Background = p["Accent"], CornerRadius = new CornerRadius(3), HorizontalAlignment = HorizontalAlignment.Left, Width = 0 };
            return new Border { Width = MeterWidth, Height = 6, CornerRadius = new CornerRadius(3), Background = p["Line"], Child = fill, VerticalAlignment = VerticalAlignment.Center };
        }

        // ---------- ستون کناری ----------

        UIElement Side()
        {
            DockPanel d = new DockPanel { LastChildFill = true };

            StackPanel brand = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(18, 22, 14, 20) };
            brand.Children.Add(new Image { Source = app.Picture(64), Width = 40, Height = 40 });
            StackPanel names = new StackPanel { Margin = new Thickness(11, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
            names.Children.Add(Ui.T(Edition.Name, 14.5, p["Text"], FontWeights.Bold));
            names.Children.Add(Ui.T(Edition.Maker, 12, p["AccentText"], FontWeights.Medium));
            brand.Children.Add(names);
            DockPanel.SetDock(brand, Dock.Top);
            d.Children.Add(brand);

            StackPanel foot = new StackPanel { Margin = new Thickness(12, 0, 12, 12) };
            StackPanel safe = new StackPanel();
            StackPanel safeHead = new StackPanel { Orientation = Orientation.Horizontal };
            safeHead.Children.Add(Ui.Icon(Ui.LockIcon, 14, p["AccentText"]));
            TextBlock safeTitle = Ui.T("کاملاً آفلاین", 12.5, p["AccentText"], FontWeights.Bold);
            safeTitle.Margin = new Thickness(6, 0, 0, 0);
            safeHead.Children.Add(safeTitle);
            safe.Children.Add(safeHead);
            TextBlock safeText = Ui.T("صدای شما از این کامپیوتر بیرون نمی‌رود و به اینترنت نیازی نیست.", 11.5, p["Dim"]);
            safeText.Margin = new Thickness(0, 5, 0, 0);
            safeText.LineHeight = 18;
            safe.Children.Add(safeText);
            foot.Children.Add(new Border { Background = p["AccentSoft"], CornerRadius = new CornerRadius(10), Padding = new Thickness(12, 10, 12, 11), Child = safe });
            Button quit = new Button { Style = St("BtnGhost"), HorizontalAlignment = HorizontalAlignment.Stretch, Margin = new Thickness(0, 8, 0, 0), ToolTip = "برنامه کامل بسته می‌شود و دیگر به کلید میانبر جواب نمی‌دهد" };
            StackPanel quitRow = new StackPanel { Orientation = Orientation.Horizontal };
            Path power = Ui.Icon(Ui.PowerIcon, 13, p["Dim"]);
            quitRow.Children.Add(power);
            quitRow.Children.Add(new TextBlock { Text = "خروج از برنامه", FontSize = 12.5, Margin = new Thickness(7, 0, 0, 1) });
            quit.Content = quitRow;
            quit.Click += delegate { app.AskQuit(); };
            foot.Children.Add(quit);
            TextBlock version = Ui.T("نسخه‌ی " + Edition.Version, 11, p["Faint"]);
            version.HorizontalAlignment = HorizontalAlignment.Center;
            version.Margin = new Thickness(0, 2, 0, 0);
            foot.Children.Add(version);
            DockPanel.SetDock(foot, Dock.Bottom);
            d.Children.Add(foot);

            StackPanel list = new StackPanel { Margin = new Thickness(12, 0, 12, 0) };
            string[] titles = { "خانه", "فایل صوتی به متن", "تنظیمات", "دستورهای صوتی", "تاریخچه" };
            string[] icons = { Ui.HomeIcon, Ui.FileIcon, Ui.GearIcon, Ui.ListIcon, Ui.ClockIcon };
            for (int i = 0; i < titles.Length; i++)
            {
                int index = i;
                RadioButton r = new RadioButton { Style = St("Nav"), GroupName = "nav" };
                StackPanel row = new StackPanel { Orientation = Orientation.Horizontal };
                Path icon = Ui.Icon(icons[i], 16, p["Dim"]);
                icon.SetBinding(Shape.FillProperty, new System.Windows.Data.Binding("Foreground") { Source = r });
                row.Children.Add(icon);
                row.Children.Add(new TextBlock { Text = titles[i], FontSize = 13.5, Margin = new Thickness(11, 0, 0, 1), VerticalAlignment = VerticalAlignment.Center });
                r.Content = row;
                r.Checked += delegate { Go(index); };
                nav[i] = r;
                list.Children.Add(r);
            }
            d.Children.Add(list);

            return new Border { Background = p["Side"], BorderBrush = p["Line"], BorderThickness = new Thickness(0, 0, 1, 0), Child = d };
        }

        public void Go(int page)
        {
            for (int i = 0; i < pages.Length; i++) pages[i].Visibility = i == page ? Visibility.Visible : Visibility.Collapsed;
            if (nav[page].IsChecked != true) nav[page].IsChecked = true;
            if (page != SettingsTab) { SaveWords(); if (app.MicTesting) app.MicTest(false); }
            if (page == HomeTab && IsLoaded) tryBox.Focus();
            if (page == FilesTab) ShowProgress();
        }

        // ---------- خانه ----------

        UIElement Home()
        {
            StackPanel h = new StackPanel();
            h.Children.Add(Ui.T("به‌جای تایپ کردن، حرف بزنید", 21, p["Text"], FontWeights.Bold));
            TextBlock lead = Sub("مکان‌نما را هر جا که می‌خواهید بنویسید بگذارید، کلید میانبر را بزنید و حرف بزنید.");
            lead.Margin = new Thickness(0, 5, 0, 18);
            h.Children.Add(lead);

            // کارت وضعیت
            bigMicIcon = Ui.Icon(Ui.MicIcon, 30, Brushes.White);
            bigStopIcon = Ui.Icon(Ui.StopIcon, 24, Brushes.White);
            Grid inside = new Grid();
            inside.Children.Add(bigMicIcon);
            inside.Children.Add(bigStopIcon);
            bigMic = new Border { Width = 68, Height = 68, CornerRadius = new CornerRadius(34), Background = p["Accent"], Child = inside, Cursor = Cursors.Hand, VerticalAlignment = VerticalAlignment.Center };
            bigMic.MouseEnter += delegate { bigMic.Opacity = 0.9; };
            bigMic.MouseLeave += delegate { bigMic.Opacity = 1; };
            bigMic.MouseLeftButtonUp += delegate
            {
                // متنِ آزمایشی در همین کادر نوشته شود
                if (app.State == BarState.Idle) tryBox.Focus();
                app.Toggle();
            };

            statusTitle = Ui.T("", 17, p["Text"], FontWeights.Bold);
            statusLine = Ui.T("", 13, p["Dim"]);
            statusLine.Margin = new Thickness(0, 3, 0, 9);
            keycaps = new StackPanel { Orientation = Orientation.Horizontal, FlowDirection = FlowDirection.LeftToRight };
            StackPanel keyRow = new StackPanel { Orientation = Orientation.Horizontal };
            keyRow.Children.Add(new TextBlock { Text = "کلید میانبر:", FontSize = 12.5, Foreground = p["Dim"], VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 6, 0) });
            keyRow.Children.Add(keycaps);
            Button change = new Button { Style = St("BtnGhost"), Height = 26, Padding = new Thickness(8, 0, 8, 0), Margin = new Thickness(4, 0, 0, 0), Content = new TextBlock { Text = "تغییر", FontSize = 12.5 } };
            change.Click += delegate { Go(SettingsTab); };
            keyRow.Children.Add(change);
            homeMeter = Meter(out homeFill);
            homeMeter.Margin = new Thickness(14, 0, 0, 0);
            homeMeter.Visibility = Visibility.Collapsed;
            keyRow.Children.Add(homeMeter);

            StackPanel words = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(18, 0, 0, 0) };
            words.Children.Add(statusTitle);
            words.Children.Add(statusLine);
            words.Children.Add(keyRow);
            Grid status = new Grid();
            status.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            status.ColumnDefinitions.Add(new ColumnDefinition());
            status.Children.Add(bigMic);
            Grid.SetColumn(words, 1);
            status.Children.Add(words);
            h.Children.Add(Card(status, new Thickness(22, 20, 22, 20)));

            // کادر امتحان
            StackPanel tryPanel = new StackPanel();
            tryPanel.Children.Add(Ui.T("همین‌جا امتحان کنید", 14.5, p["Text"], FontWeights.Bold));
            TextBlock tryHint = Sub("داخل کادر کلیک کنید، کلید میانبر را بزنید و یک جمله بگویید. بعد از مکث کوتاه، جمله نوشته می‌شود.");
            tryHint.Margin = new Thickness(0, 3, 0, 10);
            tryPanel.Children.Add(tryHint);
            tryBox = new TextBox
            {
                Style = St("Field"), AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, Height = 112, FontSize = 15,
                VerticalContentAlignment = VerticalAlignment.Top, VerticalScrollBarVisibility = ScrollBarVisibility.Auto
            };
            tryPanel.Children.Add(tryBox);
            Border tryCard = Card(tryPanel, new Thickness(22, 18, 22, 20));
            tryCard.Margin = new Thickness(0, 14, 0, 14);
            h.Children.Add(tryCard);

            // سه قدم
            Grid steps = new Grid();
            string[] text =
            {
                "مکان‌نما را جایی بگذارید که می‌خواهید بنویسید: ورد، تلگرام، مرورگر یا هر جای دیگر.",
                "کلید میانبر را یک بار بزنید. یا نگهش دارید و تا آخر حرفتان رها نکنید.",
                "حرف بزنید. نقطه و ویرگول خودکار گذاشته می‌شود. برای پایان دوباره کلید را بزنید."
            };
            string[] number = { "۱", "۲", "۳" };
            for (int i = 0; i < 3; i++)
            {
                steps.ColumnDefinitions.Add(new ColumnDefinition());
                StackPanel sp = new StackPanel();
                sp.Children.Add(new Border
                {
                    Width = 26, Height = 26, CornerRadius = new CornerRadius(13), Background = p["AccentSoft"], HorizontalAlignment = HorizontalAlignment.Left,
                    Child = new TextBlock { Text = number[i], FontSize = 13.5, FontWeight = FontWeights.Bold, Foreground = p["AccentText"], HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
                });
                TextBlock t = Ui.T(text[i], 12.5, p["Dim"]);
                t.LineHeight = 20;
                t.Margin = new Thickness(0, 9, 0, 0);
                sp.Children.Add(t);
                Border c = Card(sp, new Thickness(16, 14, 16, 15));
                c.Margin = new Thickness(i == 0 ? 0 : 6, 0, i == 2 ? 0 : 6, 0);
                Grid.SetColumn(c, i);
                steps.Children.Add(c);
            }
            h.Children.Add(steps);
            return h;
        }

        // ---------- فایل صوتی به متن ----------

        UIElement FilesPage()
        {
            StackPanel page = new StackPanel();
            page.Children.Add(Ui.T("تبدیل فایل صوتی به متن", 21, p["Text"], FontWeights.Bold));
            TextBlock lead = Sub("یک یا چند فایل انتخاب کنید. به نوبت تبدیل می‌شوند و متن هر فایل با همان نام، کنار خودش ذخیره می‌شود.");
            lead.Margin = new Thickness(0, 5, 0, 16);
            page.Children.Add(lead);

            StackPanel inside = dropInside = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
            dropIcon = Ui.Icon(Ui.FileIcon, 34, p["AccentText"]);
            dropIcon.HorizontalAlignment = HorizontalAlignment.Center;
            dropIcon.Margin = new Thickness(0, 0, 0, 12);
            inside.Children.Add(dropIcon);
            TextBlock call = Ui.T("فایل‌ها را بکشید و این‌جا رها کنید", 15, p["Text"], FontWeights.Bold);
            call.HorizontalAlignment = HorizontalAlignment.Center;
            call.Margin = new Thickness(0, 0, 0, 12);
            inside.Children.Add(call);
            Button pick = new Button { Style = St("BtnPrimary"), HorizontalAlignment = HorizontalAlignment.Center, Content = new TextBlock { Text = "انتخاب فایل‌ها", FontSize = 13.5 } };
            pick.Click += delegate { PickFiles(); };
            inside.Children.Add(pick);
            TextBlock kinds = Ui.T("پیام صوتی تلگرام و واتساپ، mp3، m4a، wav و صدای ویدیوها", 12, p["Dim"]);
            kinds.HorizontalAlignment = HorizontalAlignment.Center;
            kinds.Margin = new Thickness(0, 12, 0, 0);
            inside.Children.Add(kinds);
            dropEdge = new Rectangle { RadiusX = 12, RadiusY = 12, Stroke = p["FieldLine"], StrokeThickness = 1.5, StrokeDashArray = new DoubleCollection(new double[] { 5, 4 }), IsHitTestVisible = false };
            Grid drop = new Grid();
            dropCard = new Border { Background = p["Card"], CornerRadius = new CornerRadius(12), Child = inside };
            drop.Children.Add(dropCard);
            drop.Children.Add(dropEdge);
            page.Children.Add(drop);

            if (!Edition.FaOnly)
            {
                fileLangBox = Combo(180, "فارسی", "انگلیسی");
                OnPick(fileLangBox, delegate(int i) { s.Lang = i == 0 ? "fa" : "en"; }, true);
                Border lang = Card(Row("زبان فایل‌ها", null, fileLangBox), new Thickness(18, 0, 18, 0));
                lang.Margin = new Thickness(0, 12, 0, 0);
                page.Children.Add(lang);
            }

            Grid head = new Grid { Margin = new Thickness(4, 18, 0, 8), MinHeight = 32 };
            head.ColumnDefinitions.Add(new ColumnDefinition());
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            fileSummary = Ui.T("", 13, p["Dim"], FontWeights.Medium);
            fileSummary.VerticalAlignment = VerticalAlignment.Center;
            head.Children.Add(fileSummary);
            fileClear = new Button { Style = St("BtnGhost"), VerticalAlignment = VerticalAlignment.Center };
            fileClear.Click += delegate { app.Files.Clear(); };
            Grid.SetColumn(fileClear, 1);
            head.Children.Add(fileClear);
            page.Children.Add(head);
            fileList = new StackPanel();
            page.Children.Add(fileList);
            return page;
        }

        void PickFiles()
        {
            string kinds = "*" + string.Join(";*", AudioFile.Extensions);
            Microsoft.Win32.OpenFileDialog d = new Microsoft.Win32.OpenFileDialog
            {
                Title = "فایل‌های صوتی را انتخاب کنید (با Ctrl می‌شود چند تا برداشت)", Multiselect = true, CheckFileExists = true,
                Filter = "فایل‌های صوتی و ویدیو|" + kinds + "|همه‌ی فایل‌ها|*.*"
            };
            if (d.ShowDialog(this) == true) AddFiles(d.FileNames);
        }

        void AddFiles(string[] list)
        {
            if (app.Files.Add(list) == 0 && list.Length > 0) fileSummary.Text = "فایل صوتی تازه‌ای پیدا نشد؛ شاید از قبل در فهرست است.";
        }

        void Dragged(object o, DragEventArgs e)
        {
            if (!e.Data.GetDataPresent(DataFormats.FileDrop)) return;
            e.Effects = DragDropEffects.Copy;
            e.Handled = true;
            DropGlow(true);
        }

        void DropGlow(bool on)
        {
            dropCard.Background = on ? p["AccentSoft"] : p["Card"];
            dropEdge.Stroke = on ? p["AccentText"] : p["FieldLine"];
        }

        void FillFiles()
        {
            FileJob[] jobs = app.Files.Jobs;
            fileList.Children.Clear();
            workingJob = null;
            int done = 0, failed = 0;
            foreach (FileJob j in jobs)
            {
                if (j.State == JobState.Done) done++;
                else if (j.State == JobState.Failed) failed++;
                fileList.Children.Add(FileRow(j));
            }
            // وقتی فهرست پر است کادر بالا جمع می‌شود تا فایل‌ها دیده شوند
            dropIcon.Visibility = jobs.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
            dropInside.Margin = jobs.Length == 0 ? new Thickness(20, 30, 20, 28) : new Thickness(20, 15, 20, 14);
            bool busy = done + failed < jobs.Length;
            fileSummary.Text = jobs.Length == 0 ? ""
                : busy ? Digits(done + " از " + jobs.Length) + " فایل تبدیل شده است"
                : Digits(done.ToString()) + " فایل تبدیل شد" + (failed > 0 ? "، " + Digits(failed.ToString()) + " فایل تبدیل نشد" : "");
            fileClear.Content = new TextBlock { Text = busy ? "توقف و خالی کردن فهرست" : "خالی کردن فهرست", FontSize = 12.5 };
            fileClear.Visibility = jobs.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
            ShowProgress();
            if (workingJob != null) fileTimer.Start(); else fileTimer.Stop();
        }

        Border FileRow(FileJob j)
        {
            JobState st = j.State;
            Grid g = new Grid();
            g.ColumnDefinitions.Add(new ColumnDefinition());
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            StackPanel info = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            info.Children.Add(new TextBlock { Text = j.Name, FontSize = 14, FontWeight = FontWeights.Medium, Foreground = p["Text"], TextTrimming = TextTrimming.CharacterEllipsis, ToolTip = j.File });
            TextBlock line = Ui.T("", 12, st == JobState.Failed ? p["Red"] : p["Dim"]);
            line.Margin = new Thickness(0, 3, 0, 0);
            line.LineHeight = 19;
            info.Children.Add(line);
            StackPanel tools = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 0, 0) };
            switch (st)
            {
                case JobState.Waiting:
                    line.Text = "در نوبت";
                    break;
                case JobState.Working:
                    workingJob = j;
                    workingText = line;
                    workingFill = new Border { Background = p["Accent"], CornerRadius = new CornerRadius(3), HorizontalAlignment = HorizontalAlignment.Left, Width = 0 };
                    workingTrack = new Border { Height = 6, CornerRadius = new CornerRadius(3), Background = p["Line"], Child = workingFill, Margin = new Thickness(0, 7, 0, 2) };
                    info.Children.Add(workingTrack);
                    break;
                case JobState.Done:
                    line.Text = j.Note.Length > 0 ? j.Note : "متن ذخیره شد: " + System.IO.Path.GetFileName(j.Result);
                    Button open = new Button { Style = St("Btn"), Height = 32, Padding = new Thickness(12, 0, 12, 0), Content = new TextBlock { Text = "باز کردن متن", FontSize = 12.5 } };
                    open.Click += delegate { Launch(j.Result, null); };
                    tools.Children.Add(open);
                    tools.Children.Add(CopyButton(j.Text));
                    tools.Children.Add(Tool(Ui.FolderIcon, "نشان دادن در پوشه", delegate { Launch("explorer.exe", "/select,\"" + j.Result + "\""); }));
                    break;
                case JobState.Failed:
                    line.Text = j.Note;
                    tools.Children.Add(Tool(Ui.AgainIcon, "دوباره امتحان کن", delegate { app.Files.Retry(j); }));
                    break;
            }
            if (st != JobState.Done) tools.Children.Add(Tool(Ui.CloseIcon, st == JobState.Working ? "توقف این فایل" : "برداشتن از فهرست", delegate { app.Files.Remove(j); }));
            g.Children.Add(info);
            Grid.SetColumn(tools, 1);
            g.Children.Add(tools);
            Border c = Card(g, new Thickness(18, 12, 12, 12));
            c.Margin = new Thickness(0, 0, 0, 8);
            return c;
        }

        /// <summary>پیشرفت فایلی که الان نوبتش است.</summary>
        void ShowProgress()
        {
            FileJob j = workingJob;
            if (j == null || pages[FilesTab] == null || pages[FilesTab].Visibility != Visibility.Visible) return;
            double part = j.Length > 0 ? Math.Max(0, Math.Min(1, j.At / j.Length)) : 0;
            if (app.Files.Hold) workingText.Text = "صبر می‌کند تا حرف زدن شما تمام شود…";
            else if (j.At <= 0) workingText.Text = "در حال تبدیل…";
            else if (j.Length <= 0) workingText.Text = "در حال تبدیل… " + Digits(((int)(j.At / 60)) + ":" + ((int)j.At % 60).ToString("00")) + " از صدا نوشته شد";
            else workingText.Text = "در حال تبدیل… " + Digits(((int)(part * 100)).ToString()) + "٪" + (j.Left <= 0 ? "" : j.Left < 60 ? " · کمتر از یک دقیقه مانده" : " · حدود " + Digits(((int)Math.Round(j.Left / 60)).ToString()) + " دقیقه مانده");
            workingFill.Width = Math.Round(part * workingTrack.ActualWidth);
        }

        static void Launch(string file, string arguments)
        {
            try { System.Diagnostics.Process.Start(file, arguments ?? ""); }
            catch (System.ComponentModel.Win32Exception) { }
            catch (System.IO.FileNotFoundException) { }
        }

        Button Tool(string icon, string tip, Action a)
        {
            Button b = new Button { Style = St("BtnGhost"), Width = 34, Height = 34, Padding = new Thickness(0), Margin = new Thickness(4, 0, 0, 0), ToolTip = tip, Content = Ui.Icon(icon, icon == Ui.CloseIcon ? 11 : 15, p["Dim"]) };
            b.Click += delegate { a(); };
            return b;
        }

        Button CopyButton(string text)
        {
            Button copy = null;
            copy = Tool(Ui.CopyIcon, "کپی متن", delegate
            {
                try { Clipboard.SetDataObject(text, true); }
                catch (ExternalException) { return; }
                copy.Content = Ui.Icon(Ui.CheckIcon, 15, p["AccentText"]);
                DispatcherTimer back = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1.5) };
                back.Tick += delegate { back.Stop(); copy.Content = Ui.Icon(Ui.CopyIcon, 15, p["Dim"]); };
                back.Start();
            });
            return copy;
        }

        // ---------- تنظیمات ----------

        UIElement SettingsPage()
        {
            StackPanel page = new StackPanel();
            page.Children.Add(Ui.T("تنظیمات", 21, p["Text"], FontWeights.Bold));
            TextBlock lead = Sub("هر تغییری همان لحظه ذخیره می‌شود.");
            lead.Margin = new Thickness(0, 5, 0, 0);
            page.Children.Add(lead);

            // کلید
            hotkeyBox = new TextBox
            {
                Style = St("Field"), IsReadOnly = true, Width = 250, Height = 36, FlowDirection = FlowDirection.LeftToRight, TextAlignment = TextAlignment.Center,
                VerticalContentAlignment = VerticalAlignment.Center, Cursor = Cursors.Hand, FontFamily = new FontFamily("Segoe UI"), FontWeight = FontWeights.SemiBold, IsReadOnlyCaretVisible = false
            };
            hotkeyBox.GotKeyboardFocus += delegate { hotkeyBox.FontFamily = Ui.Font; hotkeyBox.Text = "کلیدهای تازه را بزنید…"; hotkeyNote.Text = ""; app.PauseHotkey(true); };
            hotkeyBox.LostKeyboardFocus += delegate { ShowHotkey(); app.PauseHotkey(false); };
            hotkeyBox.PreviewKeyDown += Capture;
            hotkeyNote = Ui.T("", 12, p["Red"]);
            hotkeyNote.Width = 250;
            hotkeyNote.Margin = new Thickness(0, 4, 0, 0);
            StackPanel hotkeyPanel = new StackPanel();
            hotkeyPanel.Children.Add(hotkeyBox);
            hotkeyPanel.Children.Add(hotkeyNote);
            modeBox = Combo(250, "هوشمند: بزن، یا نگه دار و رها کن", "با هر بار زدن، روشن یا خاموش", "فقط تا وقتی نگه داشته‌ام");
            OnPick(modeBox, delegate(int i) { s.Mode = Modes[i]; }, false);
            Section(page, "کلید میانبر",
                Row("کلید شروع و پایان", "روی کادر کلیک کنید و کلیدهای تازه را با هم بزنید.", hotkeyPanel),
                Row("روش کار کلید", "در حالت هوشمند، اگر کلید را نگه دارید با رها کردنش تمام می‌شود.", modeBox));

            // میکروفون
            micBox = Combo(250);
            micBox.DropDownOpened += delegate { FillMics(); };
            OnPick(micBox, delegate(int i) { s.Mic = i <= 0 ? "" : (string)micBox.Items[i]; if (app.MicTesting) { app.MicTest(false); app.MicTest(true); } }, false);
            testButton = new Button { Style = St("Btn"), Width = 84, Margin = new Thickness(12, 0, 0, 0) };
            testButton.Click += delegate { app.MicTest(!app.MicTesting); };
            StackPanel test = new StackPanel { Orientation = Orientation.Horizontal };
            test.Children.Add(Meter(out testFill));
            test.Children.Add(testButton);
            soundsBox = Switch();
            OnSwitch(soundsBox, delegate(bool on) { s.Sounds = on; });
            Section(page, "میکروفون",
                Row("میکروفون", null, micBox),
                Row("آزمایش میکروفون", "دکمه را بزنید و حرف بزنید؛ نوار باید پر و خالی شود.", test),
                Row("صدای کوتاهِ شروع و پایان", null, soundsBox));

            // متن
            List<FrameworkElement> textRows = new List<FrameworkElement>();
            if (!Edition.FaOnly)
            {
                langBox = Combo(250, "فارسی", "انگلیسی");
                OnPick(langBox, delegate(int i) { s.Lang = i == 0 ? "fa" : "en"; }, true);
                textRows.Add(Row("زبان گفتار", "از روی نوار میکروفون هم عوض می‌شود.", langBox));
            }
            digitsBox = Combo(250, "فارسی (۱۲۳)", "انگلیسی (123)");
            OnPick(digitsBox, delegate(int i) { s.LatinDigits = i == 1; }, false);
            textRows.Add(Row("عددها با کدام رقم نوشته شوند", null, digitsBox));
            commandsBox = Switch();
            OnSwitch(commandsBox, delegate(bool on) { s.Commands = on; });
            textRows.Add(Row("دستورهای صوتی", "مثل «خط جدید» و «پاکش کن». فهرست کامل در بخش دستورهای صوتی است.", commandsBox));
            wordsBox = new TextBox
            {
                Style = St("Field"), AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, Height = 78, VerticalContentAlignment = VerticalAlignment.Top,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Margin = new Thickness(0, 8, 0, 0)
            };
            wordsBox.LostKeyboardFocus += delegate { SaveWords(); };
            StackPanel wordsPanel = new StackPanel { Margin = new Thickness(0, 11, 0, 14) };
            wordsPanel.Children.Add(Ui.T("اسم‌ها و کلمه‌های خاص", 13.5, p["Text"]));
            TextBlock wordsHint = Ui.T("اسم آدم‌ها، شرکت‌ها یا کلمه‌هایی که اشتباه نوشته می‌شوند؛ هر کدام در یک خط.", 12, p["Dim"]);
            wordsHint.Margin = new Thickness(0, 2, 0, 0);
            wordsPanel.Children.Add(wordsHint);
            wordsPanel.Children.Add(wordsBox);
            textRows.Add(wordsPanel);
            Section(page, "متن", textRows.ToArray());

            // برنامه
            barBox = Switch();
            OnSwitch(barBox, delegate(bool on) { s.ShowBar = on; });
            iconBox = Switch();
            OnSwitch(iconBox, delegate(bool on) { s.FieldIcon = on; });
            stopBox = Combo(250, "بعد از ۱۵ ثانیه سکوت", "بعد از ۳۰ ثانیه سکوت", "بعد از ۱ دقیقه سکوت", "بعد از ۳ دقیقه سکوت", "هیچ‌وقت");
            OnPick(stopBox, delegate(int i) { s.AutoStop = Stops[i]; }, false);
            startupBox = Switch();
            startupBox.Checked += delegate { SetStartup(true); };
            startupBox.Unchecked += delegate { SetStartup(false); };
            Section(page, "برنامه",
                Row("آیکون میکروفون بالای محل تایپ", "هر جا بشود نوشت، آیکون کوچکی بالای آن می‌آید. رویش کلیک کنید و حرف بزنید.", iconBox),
                Row("نوار میکروفون همیشه روی صفحه باشد", "اگر خاموش باشد، نوار فقط وقتی می‌آید که برنامه کادر نوشتن را پیدا نکند یا پیامی داشته باشد.", barBox),
                Row("خاموش شدن خودکار", "اگر این مدت چیزی نگویید، گوش دادن تمام می‌شود.", stopBox),
                Row("با روشن شدن ویندوز اجرا شود", "برنامه بی‌صدا کنار ساعت می‌نشیند.", startupBox));

            // پیشرفته
            lowCpuBox = Switch();
            OnSwitch(lowCpuBox, delegate(bool on) { s.LowCpu = on; });
            pasteBox = Switch();
            OnSwitch(pasteBox, delegate(bool on) { s.Paste = on; });
            Section(page, "برای وقتی که مشکلی هست",
                Row("حالت سبک", "برای کامپیوترهای قدیمی‌تر. پردازنده‌ی کمتری می‌گیرد و متنِ زنده کمی دیرتر می‌آید.", lowCpuBox),
                Row("نوشتن از راه چسباندن", "اگر در برنامه‌ای حروف درست نوشته نمی‌شوند روشن کنید. متن مثل Ctrl+V چسبانده می‌شود.", pasteBox));
            return page;
        }

        void FillMics()
        {
            bool was = loading;
            loading = true;
            micBox.Items.Clear();
            micBox.Items.Add("پیش‌فرض ویندوز");
            foreach (string n in Mic.Names()) if (n.Length > 0) micBox.Items.Add(n);
            int at = s.Mic.Length == 0 ? 0 : micBox.Items.IndexOf(s.Mic);
            micBox.SelectedIndex = Math.Max(0, at);
            loading = was;
        }

        void SetStartup(bool on)
        {
            if (loading) return;
            try { Settings.RunAtStartup = on; }
            catch (UnauthorizedAccessException) { }
            catch (System.Security.SecurityException) { }
        }

        void ShowHotkey()
        {
            hotkeyBox.FontFamily = new FontFamily("Segoe UI");
            hotkeyBox.Text = s.HotkeyText;
        }

        void Capture(object o, KeyEventArgs e)
        {
            e.Handled = true;
            Key k = e.Key == Key.System ? e.SystemKey : e.Key;
            if (k == Key.Escape || k == Key.Tab) { Keyboard.ClearFocus(); return; }
            if (k == Key.LeftCtrl || k == Key.RightCtrl || k == Key.LeftAlt || k == Key.RightAlt || k == Key.LeftShift ||
                k == Key.RightShift || k == Key.LWin || k == Key.RWin || k == Key.ImeProcessed || k == Key.DeadCharProcessed) return;
            ModifierKeys m = Keyboard.Modifiers;
            bool alone = (k >= Key.F1 && k <= Key.F24) || k == Key.Pause || k == Key.Scroll || k == Key.Insert;
            // کلید تنها (یا فقط با Shift) جلوی تایپ معمولی کاربر را می‌گیرد
            if (!alone && (m & ~ModifierKeys.Shift) == 0)
            {
                hotkeyBox.Text = "همراه با Ctrl یا Alt بزنید…";
                return;
            }
            bool ok = app.ChangeHotkey(m, k);
            Keyboard.ClearFocus();
            hotkeyNote.Text = ok ? "" : "کلید " + Settings.KeyName(m, k) + " را برنامه‌ی دیگری گرفته است؛ کلید قبلی ماند.";
        }

        void SaveWords()
        {
            if (wordsBox == null) return;
            string w = wordsBox.Text.Trim();
            if (w == s.Words) return;
            s.Words = w;
            s.Save();
        }

        // ---------- دستورهای صوتی ----------

        UIElement CommandsPage()
        {
            StackPanel page = new StackPanel();
            page.Children.Add(Ui.T("دستورهای صوتی", 21, p["Text"], FontWeights.Bold));
            TextBlock lead = Sub("هر دستور را جدا بگویید: قبلش کمی مکث کنید، دستور را بگویید و دوباره مکث کنید.");
            lead.Margin = new Thickness(0, 5, 0, 0);
            page.Children.Add(lead);

            Section(page, "هنگام حرف زدن بگویید",
                CommandRow("به خط بعد می‌رود.", "خط جدید", "خط بعد"),
                CommandRow("یک خط خالی می‌گذارد و پاراگراف تازه شروع می‌کند.", "پاراگراف جدید"),
                CommandRow("آخرین جمله را پاک می‌کند. چند بار پشت هم هم می‌شود گفت.", "پاکش کن"),
                CommandRow("کلید Enter را می‌زند؛ برای فرستادن پیام.", "اینتر بزن", "ارسال کن"),
                CommandRow("گوش دادن را تمام می‌کند.", "پایان تایپ"));

            keyHelp = new StackPanel { Orientation = Orientation.Horizontal, FlowDirection = FlowDirection.LeftToRight };
            StackPanel esc = new StackPanel { Orientation = Orientation.Horizontal, FlowDirection = FlowDirection.LeftToRight };
            esc.Children.Add(Keycap("Esc"));
            Section(page, "کلیدها",
                Row("شروع و پایان", "یک بار بزنید، یا نگه دارید و آخر حرفتان رها کنید.", keyHelp),
                Row("لغو", "گوش دادن تمام می‌شود و جمله‌ی نیمه‌کاره نوشته نمی‌شود.", esc));

            StackPanel tips = new StackPanel { Margin = new Thickness(0, 9, 0, 11) };
            foreach (string t in new[]
            {
                "جمله را کامل و با سرعت معمولی بگویید و آخر جمله کمی مکث کنید.",
                "میکروفون نزدیک دهان باشد و سر و صدای اطراف کم.",
                "اگر اسمی اشتباه نوشته می‌شود، آن را در «تنظیمات ← اسم‌ها و کلمه‌های خاص» بنویسید.",
                "نقطه، ویرگول و علامت سؤال خودکار گذاشته می‌شود؛ لازم نیست بگویید.",
                "اگر پنجره‌ای با «Run as administrator» باز شده باشد، ویندوز اجازه‌ی نوشتن در آن را نمی‌دهد."
            })
            {
                Grid g = new Grid { Margin = new Thickness(0, 4, 0, 4) };
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                g.ColumnDefinitions.Add(new ColumnDefinition());
                g.Children.Add(new Border { Width = 5, Height = 5, CornerRadius = new CornerRadius(3), Background = p["AccentText"], VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 8, 10, 0) });
                TextBlock tb = Ui.T(t, 13, p["Text"]);
                tb.LineHeight = 21;
                Grid.SetColumn(tb, 1);
                g.Children.Add(tb);
                tips.Children.Add(g);
            }
            Section(page, "برای نتیجه‌ی بهتر", tips);
            return page;
        }

        StackPanel keyHelp;

        FrameworkElement CommandRow(string does, params string[] phrases)
        {
            Grid g = new Grid { Margin = new Thickness(0, 8, 0, 8) };
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(230) });
            g.ColumnDefinitions.Add(new ColumnDefinition());
            WrapPanel w = new WrapPanel { VerticalAlignment = VerticalAlignment.Center };
            for (int i = 0; i < phrases.Length; i++)
            {
                if (i > 0) w.Children.Add(new TextBlock { Text = "یا", FontSize = 12, Foreground = p["Faint"], VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 6, 0) });
                w.Children.Add(Phrase(phrases[i]));
            }
            g.Children.Add(w);
            TextBlock t = Ui.T(does, 13, p["Text"]);
            t.VerticalAlignment = VerticalAlignment.Center;
            t.LineHeight = 21;
            Grid.SetColumn(t, 1);
            g.Children.Add(t);
            return g;
        }

        // ---------- تاریخچه ----------

        UIElement HistoryPage()
        {
            StackPanel page = new StackPanel();
            Grid head = new Grid();
            head.ColumnDefinitions.Add(new ColumnDefinition());
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            head.Children.Add(Ui.T("تاریخچه", 21, p["Text"], FontWeights.Bold));
            clearButton = new Button { Style = St("BtnGhost"), VerticalAlignment = VerticalAlignment.Center };
            StackPanel clearRow = new StackPanel { Orientation = Orientation.Horizontal };
            clearRow.Children.Add(Ui.Icon(Ui.TrashIcon, 13, p["Dim"]));
            clearRow.Children.Add(new TextBlock { Text = "پاک کردن همه", FontSize = 12.5, Margin = new Thickness(7, 0, 0, 1) });
            clearButton.Content = clearRow;
            clearButton.Click += delegate { app.History.Clear(); FillHistory(); };
            Grid.SetColumn(clearButton, 1);
            head.Children.Add(clearButton);
            page.Children.Add(head);
            TextBlock lead = Sub("متن‌هایی که از وقتی برنامه باز شده گفته‌اید. جایی ذخیره نمی‌شوند و با بستن برنامه پاک می‌شوند.");
            lead.Margin = new Thickness(0, 5, 0, 16);
            page.Children.Add(lead);
            historyList = new StackPanel();
            page.Children.Add(historyList);
            return page;
        }

        void FillHistory()
        {
            historyList.Children.Clear();
            clearButton.Visibility = app.History.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            if (app.History.Count == 0)
            {
                StackPanel empty = new StackPanel { Margin = new Thickness(0, 46, 0, 46) };
                Path clock = Ui.Icon(Ui.ClockIcon, 34, p["Faint"]);
                clock.HorizontalAlignment = HorizontalAlignment.Center;
                empty.Children.Add(clock);
                TextBlock t = Ui.T("هنوز چیزی نگفته‌اید.", 13.5, p["Dim"]);
                t.HorizontalAlignment = HorizontalAlignment.Center;
                t.Margin = new Thickness(0, 12, 0, 0);
                empty.Children.Add(t);
                historyList.Children.Add(Card(empty, new Thickness(18)));
                return;
            }
            foreach (HistoryItem item in app.History)
            {
                string text = item.Text;
                Grid g = new Grid();
                g.ColumnDefinitions.Add(new ColumnDefinition());
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                StackPanel left = new StackPanel();
                TextBlock body = Ui.T(text, 14, p["Text"]);
                body.LineHeight = 23;
                left.Children.Add(body);
                TextBlock time = Ui.T(Digits(item.Time.ToString("HH:mm")), 11.5, p["Faint"]);
                time.Margin = new Thickness(0, 5, 0, 0);
                left.Children.Add(time);
                g.Children.Add(left);
                Button copy = CopyButton(text);
                copy.VerticalAlignment = VerticalAlignment.Top;
                Grid.SetColumn(copy, 1);
                g.Children.Add(copy);
                Border c = Card(g, new Thickness(18, 13, 12, 13));
                c.Margin = new Thickness(0, 0, 0, 8);
                historyList.Children.Add(c);
            }
        }

        internal static string Digits(string t)
        {
            char[] a = t.ToCharArray();
            for (int i = 0; i < a.Length; i++) if (a[i] >= '0' && a[i] <= '9') a[i] = (char)(a[i] - '0' + '۰');
            return new string(a);
        }

        // ---------- هماهنگی با برنامه ----------

        void Sync()
        {
            loading = true;
            BarState st = app.State;
            bool on = st == BarState.Listening;
            bigMicIcon.Visibility = on ? Visibility.Collapsed : Visibility.Visible;
            bigStopIcon.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
            bigMic.Background = on ? p["Red"] : st == BarState.Finishing ? p["SwitchOff"] : p["Accent"];
            bigMic.ToolTip = on ? "پایان" : "شروع";
            statusLine.Foreground = p["Dim"];
            if (on) { statusTitle.Text = "گوش می‌دهم…"; statusLine.Text = "حرف بزنید. برای پایان، دوباره کلید را بزنید."; }
            else if (st == BarState.Finishing) { statusTitle.Text = "در حال نوشتن…"; statusLine.Text = "آخرین جمله دارد نوشته می‌شود."; }
            else if (!app.HotkeyOk)
            {
                statusTitle.Text = "کلید میانبر کار نمی‌کند";
                statusLine.Text = "برنامه‌ی دیگری این کلید را گرفته است. «تغییر» را بزنید و کلید دیگری انتخاب کنید.";
                statusLine.Foreground = p["Red"];
            }
            else { statusTitle.Text = "آماده‌ام"; statusLine.Text = "کلید میانبر را بزنید، یا روی میکروفون کلیک کنید."; }
            homeMeter.Visibility = on ? Visibility.Visible : Visibility.Collapsed;

            foreach (StackPanel caps in new[] { keycaps, keyHelp })
            {
                caps.Children.Clear();
                List<string> parts = Settings.KeyParts(s.Mods, s.Key);
                for (int i = 0; i < parts.Count; i++)
                {
                    if (i > 0) caps.Children.Add(new TextBlock { Text = "+", Foreground = p["Faint"], VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(2, 0, 2, 0) });
                    caps.Children.Add(Keycap(parts[i]));
                }
            }

            if (!hotkeyBox.IsKeyboardFocused) ShowHotkey();
            modeBox.SelectedIndex = Math.Max(0, Array.IndexOf(Modes, s.Mode));
            if (!micBox.IsDropDownOpen) FillMics();
            if (langBox != null) langBox.SelectedIndex = fileLangBox.SelectedIndex = s.Lang == "fa" ? 0 : 1;
            digitsBox.SelectedIndex = s.LatinDigits ? 1 : 0;
            stopBox.SelectedIndex = Math.Max(0, Array.IndexOf(Stops, s.AutoStop));
            soundsBox.IsChecked = s.Sounds;
            commandsBox.IsChecked = s.Commands;
            barBox.IsChecked = s.ShowBar;
            iconBox.IsChecked = s.FieldIcon;
            lowCpuBox.IsChecked = s.LowCpu;
            pasteBox.IsChecked = s.Paste;
            startupBox.IsChecked = Settings.RunAtStartup;
            if (!wordsBox.IsKeyboardFocused) wordsBox.Text = s.Words;
            testButton.Content = new TextBlock { Text = app.MicTesting ? "پایان" : "آزمایش", FontSize = 13 };
            testButton.IsEnabled = st == BarState.Idle;
            loading = false;

            if (on || app.MicTesting) meterTimer.Start();
            else { meterTimer.Stop(); shown = 0; homeFill.Width = testFill.Width = 0; }
        }

        void Meters()
        {
            double db = 20 * Math.Log10(Math.Max(app.Level, 1e-5));
            double v = Math.Max(0, Math.Min(1, (db + 52) / 34));
            shown = v > shown ? v : shown * 0.8 + v * 0.2;
            double w = Math.Round(shown * MeterWidth);
            if (app.MicTesting) testFill.Width = w;
            else homeFill.Width = w;
        }
    }
}

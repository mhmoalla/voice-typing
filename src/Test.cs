// ابزار آزمایش برای سازنده‌ی برنامه؛ در برنامه‌ای که به کاربر داده می‌شود نیست.
#if DEVTEST
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace VoiceType
{
    static class DevTest
    {
        [STAThread]
        static int Main(string[] a)
        {
            try
            {
                switch (a[0])
                {
                    case "text": return TextCases(a[1]);
                    case "engine": return EngineRun(a[1], a[2], a[3], a[4], a.Length > 5 && a[5] == "low");
                    case "shots": return Shots(a[1], DoShots);
                    case "live": return Shots(a[1], DoLive);
                    case "typer": return TyperRun(a[1]);
                    case "files": return FilesRun(a);
                    case "live2": return LiveFast(a);
                    case "queue": return QueueRun(a);
                }
                return 2;
            }
            catch (Exception e)
            {
                File.WriteAllText(a[a.Length > 1 ? 1 : 0] + ".error.txt", e.ToString(), Encoding.UTF8);
                return 1;
            }
        }

        // ---------- متن و دستورها ----------

        static int TextCases(string outFile)
        {
            StringBuilder b = new StringBuilder();
            string[] fa =
            {
                "سلام ، خوبي؟", "كتاب هاي علي", "قيمت 25 هزار تومان است.", "فایل mp3 و برگه A4 و 3 عدد", "ساعت ٩ و ٣٠ دقیقه",
                "آره,ولی نه;شاید?", "عدد 1,250 درست است", "می‌خوام برم خونه .", "نسخه 2.5 آمد", "او گفت:«بله»،بعد رفت"
            };
            foreach (string t in fa) b.AppendLine("fa  [" + t + "] -> [" + TextFix.Clean(t, "fa", false) + "]   latin: [" + TextFix.Clean(t, "fa", true) + "]");
            b.AppendLine("en  [Hello ,  world .] -> [" + TextFix.Clean("Hello ,  world .", "en", false) + "]");
            b.AppendLine();
            foreach (string t in new[] { "سلام خوبی؟ خط جدید. من خوبم.", "خط جدید.", "یک خط جدید اضافه کن.", "ساعت 9.30 می‌آیم. پاکش کن!", "It is 9 a.m. tomorrow. New line." })
            {
                b.Append("split [" + t + "] ->");
                foreach (string s in TextFix.Sentences(t)) b.Append(" {" + s + " | plain=" + TextFix.Plain(s) + "}");
                b.AppendLine();
            }
            b.AppendLine();
            object j = Json.Parse("[{\"type\":\"commit\",\"words\":[{\"text\":\"Hello,\",\"start\":0.20,\"end\":0.52},{\"text\":\"\\n\",\"join\":true},{\"text\":\"\\u0633\\u0644\\u0627\\u0645 \\\"x\\\"\"}]},{\"type\":\"eou\",\"at\":3.1,\"p\":0.93},{\"type\":\"partial\",\"open\":[],\"tail\":[]}]");
            List<object> l = (List<object>)j;
            b.AppendLine("json events " + l.Count + ": " + ((Dictionary<string, object>)l[0])["type"] + ", " + ((Dictionary<string, object>)l[1])["p"] + ", words=" + ((List<object>)((Dictionary<string, object>)l[0])["words"]).Count
                + ", third=[" + ((Dictionary<string, object>)((List<object>)((Dictionary<string, object>)l[0])["words"])[2])["text"] + "]");
            File.WriteAllText(outFile, b.ToString(), Encoding.UTF8);
            return 0;
        }

        // ---------- موتور ----------

        static int EngineRun(string modelsDir, string wav, string lang, string outFile, bool low)
        {
            Pack.Models = modelsDir;
            StringBuilder b = new StringBuilder();
            byte[] w = File.ReadAllBytes(wav);
            int at = 12, dataAt = 0, dataLen = 0;
            while (at + 8 <= w.Length)
            {
                string id = Encoding.ASCII.GetString(w, at, 4);
                int len = BitConverter.ToInt32(w, at + 4);
                if (id == "data") { dataAt = at + 8; dataLen = Math.Min(len, w.Length - dataAt); break; }
                at += 8 + len + (len & 1);
            }
            float[] pcm = new float[dataLen / 2];
            for (int i = 0; i < pcm.Length; i++) pcm[i] = BitConverter.ToInt16(w, dataAt + i * 2) / 32768f;

            Engine e = new Engine();
            ManualResetEvent done = new ManualResetEvent(false);
            int partials = 0;
            object gate = new object();
            Stopwatch clock = Stopwatch.StartNew();
            e.Partial += delegate(int id, string t) { partials++; };
            e.Committed += delegate(int id, string t)
            {
                lock (gate)
                    foreach (string s in TextFix.Sentences(t))
                        b.AppendLine((clock.ElapsedMilliseconds / 1000.0).ToString("0.0") + "s  " + TextFix.Clean(s, lang, false) + "   (plain: " + TextFix.Plain(s) + ")");
            };
            e.Loading += delegate(int id, bool busy) { lock (gate) b.AppendLine((busy ? "loading model… " : "model ready ") + clock.ElapsedMilliseconds + " ms"); };
            e.Failed += delegate(int id, string m) { lock (gate) b.AppendLine("FAILED: " + m); done.Set(); };
            e.Finished += delegate(int id) { done.Set(); };
            e.Start(1, lang, "", low);
            double worstBehind = 0;
            // با همان سرعتِ حرف زدن داده می‌شود، مثل میکروفون واقعی
            for (int i = 0; i < pcm.Length; i += 640)
            {
                float[] c = new float[Math.Min(640, pcm.Length - i)];
                Array.Copy(pcm, i, c, 0, c.Length);
                e.Push(c);
                worstBehind = Math.Max(worstBehind, e.Behind);
                long due = (long)(i / 16.0);
                if (clock.ElapsedMilliseconds < due) Thread.Sleep((int)(due - clock.ElapsedMilliseconds));
            }
            e.Stop();
            bool ok = done.WaitOne(60000);
            Process me = Process.GetCurrentProcess();
            lock (gate)
            {
                b.AppendLine("finished=" + ok + "  audio=" + (pcm.Length / 16000.0).ToString("0.0") + "s  wall=" + (clock.ElapsedMilliseconds / 1000.0).ToString("0.0") + "s  cpu=" + me.TotalProcessorTime.TotalSeconds.ToString("0.0")
                    + "s  partials=" + partials + "  worst backlog=" + worstBehind.ToString("0.00") + "s  private=" + me.PrivateMemorySize64 / 1048576 + "MB");
                // با عوض شدن زبان نباید دو مدل با هم در حافظه بمانند
                string other = lang == "fa" ? "en" : "fa";
                if (File.Exists(Path.Combine(modelsDir, other == "fa" ? "fa.tzf" : "en-fa.tzf")))
                {
                    e.Preload(other);
                    Thread.Sleep(1500);
                    me.Refresh();
                    b.AppendLine("after switching to " + other + " private=" + me.PrivateMemorySize64 / 1048576 + "MB");
                }
                e.Unload();
                Thread.Sleep(600);
                GC.Collect();
                me.Refresh();
                b.AppendLine("after unload private=" + me.PrivateMemorySize64 / 1048576 + "MB");
                File.WriteAllText(outFile, b.ToString(), Encoding.UTF8);
            }
            return ok ? 0 : 1;
        }

        /// <summary>live2 خروجی پوشه‌ی‌مدل زبان فایل: همان مسیر تایپ زنده، ولی بی‌آن‌که منتظر گذشت زمان واقعی بماند.</summary>
        static int LiveFast(string[] a)
        {
            Pack.Models = a[2];
            StringBuilder b = new StringBuilder();
            ManualResetEvent done = new ManualResetEvent(false);
            Engine e = new Engine();
            e.Committed += delegate(int id, string t) { lock (b) b.AppendLine(t); };
            e.Failed += delegate(int id, string m) { lock (b) b.AppendLine("FAILED " + m); done.Set(); };
            e.Finished += delegate { done.Set(); };
            e.Start(1, a[3], "", false);
            using (AudioFile f = new AudioFile(a[4]))
            {
                float[] x;
                while ((x = f.Read()) != null)
                {
                    e.Push(x);
                    while (e.Behind > 3) Thread.Sleep(5);
                }
            }
            e.Stop();
            bool ok = done.WaitOne(200000);
            File.WriteAllText(a[1], b.ToString(), Encoding.UTF8);
            return ok ? 0 : 1;
        }

        /// <summary>queue خروجی پوشه‌ی‌مدل بلند کوتاه قفل: صبر هنگام حرف زدن، توقف وسط کار، پوشه‌ی فقط‌خواندنی.</summary>
        static int QueueRun(string[] a)
        {
            Pack.Models = a[2];
            StringBuilder b = new StringBuilder();
            FileQueue q = new FileQueue();
            q.Options = delegate { return new FileOptions { Lang = "en" }; };
            ManualResetEvent done = new ManualResetEvent(false);
            q.AllDone += delegate(int good, int bad) { b.AppendLine("done good=" + good + " bad=" + bad); done.Set(); };
            q.Add(new[] { a[3], a[4], a[5] });
            FileJob first = q.Jobs[0];
            Thread.Sleep(4000);
            q.Hold = true;
            Thread.Sleep(2500);
            double at = first.At;
            Thread.Sleep(3000);
            b.AppendLine("hold: at " + at.ToString("0.0") + " -> " + first.At.ToString("0.0"));
            q.Hold = false;
            Thread.Sleep(2500);
            b.AppendLine("after hold: " + first.At.ToString("0.0") + " state=" + first.State);
            q.Remove(first);
            bool ok = done.WaitOne(40000);
            foreach (FileJob j in q.Jobs) b.AppendLine(j.Name + " " + j.State + " -> " + j.Result + "  " + j.Note);
            b.AppendLine("removed one saved nothing: " + (first.Result.Length == 0) + "  active=" + q.Active);
            File.WriteAllText(a[1], b.ToString(), Encoding.UTF8);
            return ok ? 0 : 1;
        }

        // ---------- تبدیل فایل صوتی ----------

        /// <summary>files خروجی پوشه‌ی‌مدل زبان فایل۱ فایل۲ …</summary>
        static int FilesRun(string[] a)
        {
            Pack.Models = a[2];
            string lang = a[3];
            StringBuilder b = new StringBuilder();
            FileQueue q = new FileQueue();
            q.Options = delegate { return new FileOptions { Lang = lang }; };
            ManualResetEvent done = new ManualResetEvent(false);
            Stopwatch clock = Stopwatch.StartNew();
            q.Changed += delegate
            {
                lock (b)
                {
                    b.Append((clock.ElapsedMilliseconds / 1000.0).ToString("0.0") + "s ");
                    foreach (FileJob j in q.Jobs) b.Append(" " + j.State);
                    b.AppendLine();
                }
            };
            q.AllDone += delegate(int good, int bad) { lock (b) b.AppendLine("ALL DONE good=" + good + " bad=" + bad); done.Set(); };
            string[] list = new string[a.Length - 4];
            Array.Copy(a, 4, list, 0, list.Length);
            lock (b) b.AppendLine("added " + q.Add(list));
            bool ok = done.WaitOne(600000);
            using (Process me = Process.GetCurrentProcess())
            {
                foreach (FileJob j in q.Jobs)
                    b.AppendLine().AppendLine("== " + j.Name + "  " + j.State + "  length=" + j.Length.ToString("0.00") + "  at=" + j.At.ToString("0.00") + "  -> " + Path.GetFileName(j.Result) + "  " + j.Note).AppendLine(j.Text);
                b.AppendLine().AppendLine("wall=" + (clock.ElapsedMilliseconds / 1000.0).ToString("0.0") + "s cpu=" + me.TotalProcessorTime.TotalSeconds.ToString("0.0") + "s peak=" + me.PeakPagedMemorySize64 / 1048576 + "MB now=" + me.PrivateMemorySize64 / 1048576 + "MB");
            }
            File.WriteAllText(a[1], b.ToString(), Encoding.UTF8);
            return ok ? 0 : 1;
        }

        // ---------- عکس از پنجره‌ها ----------

        /// <summary>پنجره، فهرست بازشو و منو را واقعاً روی صفحه باز می‌کند تا از بیرون عکس گرفته شود.</summary>
        static void DoLive(App a, string dir)
        {
            MainWindow w = new MainWindow(a);
            w.WindowStartupLocation = WindowStartupLocation.Manual;
            w.Left = 60;
            w.Top = 40;
            w.ShowActivated = false;
            w.Show();
            w.Go(MainWindow.SettingsTab);
            Wait(500);
            ComboBox combo = FindFirst<ComboBox>((FrameworkElement)w.Content);
            if (combo != null) combo.IsDropDownOpen = true;
            Wait(500);
            File.WriteAllText(Path.Combine(dir, "stage1.txt"), "combo open: " + (combo != null && combo.IsDropDownOpen));
            Wait(2500);
            if (combo != null) combo.IsDropDownOpen = false;
            ContextMenu m = a.BuildMenu();
            m.Placement = System.Windows.Controls.Primitives.PlacementMode.AbsolutePoint;
            m.HorizontalOffset = 1100;
            m.VerticalOffset = 300;
            m.IsOpen = true;
            Wait(500);
            File.WriteAllText(Path.Combine(dir, "stage2.txt"), "menu open: " + m.IsOpen);
            Wait(2500);
            m.IsOpen = false;
            w.Close();
            File.WriteAllText(Path.Combine(dir, "done.txt"), "live");
        }

        static int Shots(string outDir, Action<App, string> body)
        {
            Directory.CreateDirectory(outDir);
            App a = new App();
            a.TestMode = true;
            a.ShutdownMode = ShutdownMode.OnExplicitShutdown;
            a.DevHook = delegate
            {
                a.Dispatcher.BeginInvoke(new Action(delegate
                {
                    try { body(a, outDir); }
                    catch (Exception e) { File.WriteAllText(Path.Combine(outDir, "error.txt"), e.ToString(), Encoding.UTF8); }
                    a.Shutdown();
                }), DispatcherPriority.ApplicationIdle);
            };
            a.Run();
            return File.Exists(Path.Combine(outDir, "error.txt")) ? 1 : 0;
        }

        static void Wait(int ms)
        {
            DispatcherFrame f = new DispatcherFrame();
            DispatcherTimer t = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(ms) };
            t.Tick += delegate { t.Stop(); f.Continue = false; };
            t.Start();
            Dispatcher.PushFrame(f);
        }

        static void Snap(FrameworkElement root, string file, Color back, double pad)
        {
            Wait(260);
            double w = root.ActualWidth, h = root.ActualHeight;
            DrawingVisual v = new DrawingVisual();
            using (DrawingContext dc = v.RenderOpen())
            {
                dc.DrawRectangle(new SolidColorBrush(back), null, new Rect(0, 0, w + pad * 2, h + pad * 2));
                dc.PushTransform(new ScaleTransform(-1, 1, (w + pad * 2) / 2, 0));
                dc.DrawRectangle(new VisualBrush(root) { Stretch = Stretch.None }, null, new Rect(pad, pad, w, h));
                dc.Pop();
            }
            RenderTargetBitmap bmp = new RenderTargetBitmap((int)Math.Ceiling(w + pad * 2), (int)Math.Ceiling(h + pad * 2), 96, 96, PixelFormats.Pbgra32);
            bmp.Render(v);
            PngBitmapEncoder enc = new PngBitmapEncoder();
            enc.Frames.Add(BitmapFrame.Create(bmp));
            using (FileStream s = File.Create(file)) enc.Save(s);
        }

        static void DoShots(App a, string dir)
        {
            Color desk = Color.FromRgb(0x6E, 0x7B, 0x8C);
            Bar bar = a.bar;
            bar.Still = true;
            bar.Left = -9000;
            bar.Top = -9000;
            bar.Show();
            FrameworkElement shell = (FrameworkElement)bar.Content;
            Snap(shell, Path.Combine(dir, "bar-1-idle.png"), desk, 6);
            bar.Show(BarState.Listening);
            for (int i = 0; i < 8; i++) bar.Level(0.0f);
            Snap(shell, Path.Combine(dir, "bar-2-listening-empty.png"), desk, 6);
            bar.Words("سلام، وقت بخیر.", "می‌خواستم بپرسم جلسه‌ی فردا ساعت چند شروع می‌شود");
            for (int i = 0; i < 8; i++) bar.Level(0.09f);
            Snap(shell, Path.Combine(dir, "bar-3-listening-text.png"), desk, 6);
            bar.Message("صدایی از میکروفون نمی‌رسد. میکروفون خاموش است یا ویندوز اجازه نداده.", "تنظیمات میکروفون", delegate { });
            for (int i = 0; i < 8; i++) bar.Level(0.0f);
            Snap(shell, Path.Combine(dir, "bar-4-message.png"), desk, 6);
            bar.ClearMessage();
            bar.Show(BarState.Idle);
            bar.Message("چیزی شنیده نشد.", null, null);
            Snap(shell, Path.Combine(dir, "bar-5-idle-message.png"), desk, 6);
            bar.ClearMessage();
            bar.Hide();

            a.History.Add(new HistoryItem { Time = DateTime.Now, Text = "سلام، وقت بخیر. می‌خواستم بپرسم جلسه‌ی فردا ساعت چند شروع می‌شود؟" });
            a.History.Add(new HistoryItem { Time = DateTime.Now.AddMinutes(-7), Text = "لطفاً فایل گزارش را تا آخر هفته برایم بفرستید. اگر سؤالی بود همین‌جا بپرسید تا با هم مرورش کنیم و نسخه‌ی نهایی را آماده کنیم." });
            a.Files.DevSet(
                new FileJob { File = @"D:\ضبط\جلسه‌ی دوشنبه.m4a", State = JobState.Done, Result = @"D:\ضبط\جلسه‌ی دوشنبه.txt", Text = "x" },
                new FileJob { File = @"D:\ضبط\audio_2026-12-28_14-05-11.ogg", State = JobState.Failed, Note = "ویندوز این نوع فایل را نمی‌شناسد. آن را به mp3 تبدیل کنید و دوباره امتحان کنید." },
                new FileJob { File = @"D:\ضبط\درس سوم - بخش اول.mp3", State = JobState.Working, At = 512, Length = 1218, Left = 170 },
                new FileJob { File = @"D:\ضبط\درس سوم - بخش دوم.mp3", State = JobState.Waiting });
            foreach (Palette p in new[] { Ui.DarkTheme, Ui.LightTheme })
            {
                Ui.Force = p;
                string tag = p.Dark ? "dark" : "light";
                MainWindow w = new MainWindow(a);
                w.WindowStartupLocation = WindowStartupLocation.Manual;
                w.Left = -9000;
                w.Top = -9000;
                w.ShowActivated = false;
                w.ShowInTaskbar = false;
                w.Show();
                FrameworkElement root = (FrameworkElement)w.Content;
                Color bg = p.Color("Bg");
                string[] names = { "home", "files", "settings", "commands", "history" };
                for (int i = 0; i < names.Length; i++)
                {
                    w.Go(i);
                    Snap(root, Path.Combine(dir, "win-" + tag + "-" + (i + 1) + "-" + names[i] + ".png"), bg, 0);
                }
                FileJob[] keep = a.Files.Jobs;
                a.Files.DevSet();
                w.Go(MainWindow.FilesTab);
                Snap(root, Path.Combine(dir, "win-" + tag + "-2a-files-empty.png"), bg, 0);
                a.Files.DevSet(keep);
                // پایین صفحه‌ی تنظیمات
                w.Go(MainWindow.SettingsTab);
                Wait(100);
                ScrollViewer sv = FindScroll(root, MainWindow.SettingsTab);
                if (sv != null) { sv.ScrollToEnd(); Snap(root, Path.Combine(dir, "win-" + tag + "-2b-settings-end.png"), bg, 0); sv.ScrollToHome(); }
                w.Go(0);
                a.DevState(BarState.Listening);
                Snap(root, Path.Combine(dir, "win-" + tag + "-1b-home-listening.png"), bg, 0);
                a.DevState(BarState.Idle);
                // فهرست بازشو
                w.Go(MainWindow.SettingsTab);
                Wait(100);
                ComboBox combo = FindFirst<ComboBox>(root);
                if (combo != null)
                {
                    combo.IsDropDownOpen = true;
                    Wait(350);
                    Popup(combo, Path.Combine(dir, "popup-" + tag + "-combo.png"), bg);
                    combo.IsDropDownOpen = false;
                }
                ContextMenu menu = a.BuildMenu();
                menu.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity));
                menu.Arrange(new Rect(menu.DesiredSize));
                menu.UpdateLayout();
                Snap(menu, Path.Combine(dir, "menu-" + tag + ".png"), bg, 10);
                w.Close();
            }
            Ui.Force = null;
            File.WriteAllText(Path.Combine(dir, "done.txt"), "font: " + Ui.Font.Source, Encoding.UTF8);
        }

        static void Popup(ComboBox combo, string file, Color bg)
        {
            System.Windows.Controls.Primitives.Popup pop = combo.Template.FindName("PART_Popup", combo) as System.Windows.Controls.Primitives.Popup;
            if (pop == null || pop.Child == null) return;
            Snap((FrameworkElement)pop.Child, file, bg, 10);
        }

        static ScrollViewer FindScroll(DependencyObject root, int index)
        {
            List<ScrollViewer> all = new List<ScrollViewer>();
            Collect(root, all, 0);
            return index < all.Count ? all[index] : null;
        }

        static void Collect(DependencyObject o, List<ScrollViewer> all, int depth)
        {
            int n = VisualTreeHelper.GetChildrenCount(o);
            for (int i = 0; i < n; i++)
            {
                DependencyObject c = VisualTreeHelper.GetChild(o, i);
                ScrollViewer s = c as ScrollViewer;
                // فقط صفحه‌ها، نه لغزنده‌ی داخل کادرهای متن
                if (s != null && s.Padding.Left > 20) { all.Add(s); continue; }
                if (depth < 6) Collect(c, all, depth + 1);
            }
        }

        static T FindFirst<T>(DependencyObject o) where T : DependencyObject
        {
            int n = VisualTreeHelper.GetChildrenCount(o);
            for (int i = 0; i < n; i++)
            {
                DependencyObject c = VisualTreeHelper.GetChild(o, i);
                UIElement u = c as UIElement;
                if (u != null && u.Visibility != Visibility.Visible) continue;
                T t = c as T;
                if (t != null) return t;
                T deep = FindFirst<T>(c);
                if (deep != null) return deep;
            }
            return null;
        }

        // ---------- نوشتن و چسباندن ----------

        [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();

        /// <summary>در پنجره‌ی خودِ آزمایش می‌نویسد؛ اگر آن پنجره جلو نباشد هیچ کلیدی فرستاده نمی‌شود.</summary>
        static int TyperRun(string outFile)
        {
            StringBuilder b = new StringBuilder();
            Application app = new Application();
            Window w = new Window { Width = 520, Height = 220, Title = "آزمایش نوشتن", WindowStartupLocation = WindowStartupLocation.CenterScreen, Topmost = true };
            TextBox box = new TextBox { AcceptsReturn = true, FontSize = 16, FlowDirection = FlowDirection.RightToLeft, TextWrapping = TextWrapping.Wrap };
            w.Content = box;
            w.Loaded += delegate
            {
                w.Activate();
                box.Focus();
                DispatcherTimer t = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(700) };
                int step = 0;
                string keep = null;
                bool mine = false;
                Typer typer = new Typer();
                w.Closed += delegate
                {
                    if (!mine) return;
                    try { if (keep != null) Clipboard.SetText(keep); else Clipboard.Clear(); } catch (Exception) { }
                };
                IntPtr me = new System.Windows.Interop.WindowInteropHelper(w).Handle;
                t.Tick += delegate
                {
                    if (GetForegroundWindow() != me) { b.AppendLine("SKIPPED: test window is not in front; nothing was typed."); t.Stop(); w.Close(); return; }
                    step++;
                    if (step == 1)
                    {
                        // حافظه‌ی موقت کاربر دست نمی‌خورد مگر خالی یا متن باشد؛ آخر کار هم برمی‌گردد
                        try
                        {
                            if (Clipboard.ContainsText()) keep = Clipboard.GetText();
                            IDataObject d = Clipboard.GetDataObject();
                            if (keep != null || d == null || d.GetFormats().Length == 0) { Clipboard.SetText("متن قبلی کاربر"); mine = true; }
                        }
                        catch (Exception e) { b.AppendLine("clipboard: " + e.Message); }
                        typer.Text("سلام، این آزمایشِ نیم‌فاصله‌ی «می‌روم» است. ");
                    }
                    else if (step == 2) { b.AppendLine("typed:  [" + box.Text + "]"); typer.NewLine(1); typer.Text("خط دوم ۱۲۳. "); }
                    else if (step == 3) { b.AppendLine("line2:  [" + box.Text.Replace("\r\n", "\\n") + "]"); typer.Undo(); }
                    else if (step == 4) { b.AppendLine("undo1:  [" + box.Text.Replace("\r\n", "\\n") + "]"); typer.Undo(); }
                    else if (step == 5) { b.AppendLine("undo2:  [" + box.Text.Replace("\r\n", "\\n") + "]"); box.Clear(); typer.Paste = true; typer.Text("چسباندن: می‌خواهم ۴۵ کتاب بخرم. "); }
                    else if (step == 7) { b.AppendLine("pasted: [" + box.Text + "]"); b.AppendLine("clipboard after paste" + (mine ? "" : " (user's own content, left alone)") + ": [" + (mine ? Clipboard.GetText() : "…") + "]"); typer.Undo(); }
                    else if (step == 8) { b.AppendLine("undo3:  [" + box.Text + "]"); t.Stop(); w.Close(); }
                };
                t.Start();
            };
            app.Run(w);
            File.WriteAllText(outFile, b.ToString(), Encoding.UTF8);
            return 0;
        }
    }
}
#endif

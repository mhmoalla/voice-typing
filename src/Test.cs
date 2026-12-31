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
                    case "icon": Pack.Models = a[2]; return Shots(a[1], DoIcon);
                    case "flow": Pack.Models = a[2]; flowKind = a[3]; if (a.Length > 4) flowAudio = a[4]; return Shots(a[1], flowKind == "voice" ? (Action<App, string>)DoVoice : DoFlow);
                    case "look": return Shots(a[1], DoLook);
                    case "iconcpu": return Shots(a[1], DoIconCpu);
                    case "fields": return FieldsRun(a[1], int.Parse(a[2]));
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

        // ---------- پیدا کردن محل تایپ ----------

        /// <summary>fields خروجی ثانیه: هر تغییرِ محل تایپ را همان‌طور که کاربر بین برنامه‌ها می‌گردد می‌نویسد؛ متن کادرها نوشته نمی‌شود.</summary>
        static int FieldsRun(string outFile, int seconds)
        {
            StringBuilder b = new StringBuilder();
            FieldFinder f = new FieldFinder();
            f.Changed += delegate(Field x)
            {
                lock (b) b.AppendLine("  => " + (x == null ? "none" : (x.CaretOnly ? "caret " : "field ") + x.Box + "  icon at " + FieldIcon.Spot(x, 1)));
            };
            f.Enabled = true;
            Stopwatch clock = Stopwatch.StartNew();
            string before = "", name = "?";
            IntPtr front = IntPtr.Zero;
            while (clock.Elapsed.TotalSeconds < seconds)
            {
                Thread.Sleep(100);
                if (GetForegroundWindow() != front)
                {
                    uint pid;
                    GetWindowThreadProcessId(front = GetForegroundWindow(), out pid);
                    try { using (Process p = Process.GetProcessById((int)pid)) name = p.ProcessName; } catch (ArgumentException) { }
                }
                string now = name + ": " + f.Detail;
                if (now != before) lock (b) b.AppendLine(clock.Elapsed.TotalSeconds.ToString("0.0") + "s " + now);
                before = now;
            }
            using (Process me = Process.GetCurrentProcess())
                lock (b) b.AppendLine("cpu=" + me.TotalProcessorTime.TotalSeconds.ToString("0.00") + "s of " + seconds + "s  private=" + me.PrivateMemorySize64 / 1048576 + "MB");
            lock (b) File.WriteAllText(outFile, b.ToString(), Encoding.UTF8);
            return 0;
        }

        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
        [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
        [DllImport("user32.dll")] static extern bool GetCursorPos(out System.Drawing.Point p);
        [DllImport("user32.dll")] static extern void mouse_event(uint flags, int x, int y, uint data, IntPtr extra);

        /// <summary>icon خروجی پوشه‌ی‌مدل: آیکون واقعی بالای کادرِ پنجره‌ی آزمایش می‌آید و با موس روی آن کلیک می‌شود.</summary>
        static void DoIcon(App a, string dir)
        {
            StringBuilder b = new StringBuilder();
            TextBox box = new TextBox { Height = 40, FontSize = 16, Margin = new Thickness(30, 60, 30, 0), VerticalAlignment = VerticalAlignment.Top, FlowDirection = FlowDirection.RightToLeft, Text = "این‌جا بنویسید" };
            Button other = new Button { Content = "دکمه", Width = 80, Height = 30, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(0, 0, 0, 20) };
            Grid g = new Grid();
            g.Children.Add(box);
            g.Children.Add(other);
            Window w = new Window { Width = 520, Height = 240, Title = "آزمایش آیکون", WindowStartupLocation = WindowStartupLocation.CenterScreen, Topmost = true, Content = g };
            w.Show();
            w.Activate();
            box.Focus();
            IntPtr me = new System.Windows.Interop.WindowInteropHelper(w).Handle;
            a.finder.Enabled = true;
            Wait(1500);
            b.AppendLine("in front=" + (GetForegroundWindow() == me) + "  icon visible=" + a.fieldIcon.IsVisible + "  detail: " + a.finder.Detail);
            Screen(w, Path.Combine(dir, "icon-1-idle.png"));
            if (GetForegroundWindow() == me && a.fieldIcon.IsVisible)
            {
                System.Drawing.Point keep;
                GetCursorPos(out keep);
                Point p = a.fieldIcon.DevCenter;
                for (int i = 1; i <= 2; i++)
                {
                    SetCursorPos((int)p.X, (int)p.Y);
                    Wait(150);
                    mouse_event(2, 0, 0, 0, IntPtr.Zero);
                    mouse_event(4, 0, 0, 0, IntPtr.Zero);
                    Wait(900);
                    b.AppendLine("click " + i + ": state=" + a.State + "  field kept focus=" + (GetForegroundWindow() == me && box.IsKeyboardFocused));
                    Screen(w, Path.Combine(dir, "icon-" + (i + 1) + "-click.png"));
                }
                SetCursorPos(keep.X, keep.Y);
                other.Focus();
                Wait(900);
                b.AppendLine("on a button: icon visible=" + a.fieldIcon.IsVisible);
                box.Focus();
                Wait(900);
                b.AppendLine("back in field: icon visible=" + a.fieldIcon.IsVisible);
                a.Settings.FieldIcon = false;
            }
            w.Close();
            Wait(900);
            b.AppendLine("window closed: icon visible=" + a.fieldIcon.IsVisible);
            File.WriteAllText(Path.Combine(dir, "icon.txt"), b.ToString(), Encoding.UTF8);
        }

        /// <summary>iconcpu خروجی: پردازنده‌ای که موج زنده‌ی آیکون هنگام شنیدن می‌گیرد.</summary>
        static void DoIconCpu(App a, string dir)
        {
            FieldIcon icon = new FieldIcon();
            icon.Show();
            StringBuilder b = new StringBuilder();
            Random r = new Random(1);
            foreach (bool on in new[] { false, true })
            {
                icon.State(on ? BarState.Listening : BarState.Idle, "Ctrl + Space");
                Wait(800);
                double from = Process.GetCurrentProcess().TotalProcessorTime.TotalMilliseconds;
                for (int i = 0; i < 150; i++) { if (on) icon.Level((float)(0.02 + 0.1 * r.NextDouble())); Wait(40); }
                b.AppendLine((on ? "listening " : "idle ") + ((Process.GetCurrentProcess().TotalProcessorTime.TotalMilliseconds - from) / 60).ToString("0.0") + "% of one core");
            }
            File.WriteAllText(Path.Combine(dir, "cpu.txt"), b.ToString());
        }

        /// <summary>look خروجی: همه‌ی حالت‌های آیکون بالای کادرهای نمونه، سه برابر، در پوسته‌ی روشن و تیره؛ بیرون از صفحه.</summary>
        static void DoLook(App a, string dir)
        {
            const int K = 3, W = 330, H = 112;
            string[] names = { "idle", "hover", "live", "quiet", "busy" };
            using (System.Drawing.Bitmap sheet = new System.Drawing.Bitmap(W * K * 2, H * K * names.Length))
            {
                using (System.Drawing.Graphics d = System.Drawing.Graphics.FromImage(sheet))
                for (int t = 0; t < 2; t++)
                {
                    Ui.Force = t == 0 ? Ui.LightTheme : Ui.DarkTheme;
                    FieldIcon icon = new FieldIcon();
                    icon.Show();
                    icon.State(BarState.Idle, "Ctrl + Space");
                    d.FillRectangle(new System.Drawing.SolidBrush(t == 0 ? System.Drawing.Color.FromArgb(247, 248, 250) : System.Drawing.Color.FromArgb(32, 33, 36)), t * W * K, 0, W * K, sheet.Height);
                    for (int n = 0; n < names.Length; n++)
                    {
                        if (n == 1) icon.DevHover(true);
                        if (n == 2) { icon.State(BarState.Listening, "Ctrl + Space"); double[] v = { .02, .05, .2, .09, .03, .12, .3, .16, .04, .02, .07, .22, .11, .28, .06, .1 }; for (int i = 0; i < 30; i++) { icon.Level((float)v[i / 2 % v.Length]); Wait(45); } }
                        if (n == 3) for (int i = 0; i < 30; i++) icon.Level(0);
                        if (n == 4) icon.State(BarState.Finishing, "Ctrl + Space");
                        Wait(420);
                        int x = t * W * K + 20 * K, y = n * H * K + 54 * K;
                        using (System.Drawing.Pen pen = new System.Drawing.Pen(t == 0 ? System.Drawing.Color.FromArgb(205, 209, 217) : System.Drawing.Color.FromArgb(80, 84, 94), K))
                        using (System.Drawing.SolidBrush fill = new System.Drawing.SolidBrush(t == 0 ? System.Drawing.Color.White : System.Drawing.Color.FromArgb(42, 44, 49)))
                        { d.FillRectangle(fill, x, y, (W - 40) * K, 40 * K); d.DrawRectangle(pen, x, y, (W - 40) * K, 40 * K); }
                        FrameworkElement root = (FrameworkElement)icon.Content;
                        RenderTargetBitmap bmp = new RenderTargetBitmap((int)root.ActualWidth * K, (int)root.ActualHeight * K, 96 * K, 96 * K, PixelFormats.Pbgra32);
                        bmp.Render(root);
                        PngBitmapEncoder enc = new PngBitmapEncoder();
                        enc.Frames.Add(BitmapFrame.Create(bmp));
                        using (MemoryStream m = new MemoryStream())
                        {
                            enc.Save(m);
                            using (System.Drawing.Bitmap i = new System.Drawing.Bitmap(m))
                            {
                                Point spot = FieldIcon.Spot(new Field { Box = new Rect(520, 554, W - 40, 40) }, 1); // جای واقعی نسبت به کادر
                                d.DrawImage(i, x + (int)(spot.X - 520) * K, y + (int)(spot.Y - 554) * K, i.Width, i.Height);
                            }
                        }
                    }
                    icon.Close();
                }
                Ui.Force = null;
                sheet.Save(Path.Combine(dir, "look.png"), System.Drawing.Imaging.ImageFormat.Png);
            }
        }

        static string flowKind = "self", flowAudio;

        /// <summary>flow خروجی مدل‌ها voice فایل: صدای واقعی با سرعت حرف زدن داده می‌شود و وسطش به کادر دوم می‌رود.</summary>
        static void DoVoice(App a, string dir)
        {
            StringBuilder b = new StringBuilder();
            a.NoMic = true;
            bool keepIcon = a.Settings.FieldIcon, keepBar = a.Settings.ShowBar;
            a.Settings.FieldIcon = true;
            a.Settings.ShowBar = false;
            StackPanel g = new StackPanel { Margin = new Thickness(30, 50, 30, 20) };
            for (int i = 0; i < 2; i++) g.Children.Add(new TextBox { Height = 80, FontSize = 15, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 46), FlowDirection = FlowDirection.RightToLeft });
            Window w = new Window { Width = 640, Height = 380, Title = "آزمایش با صدا", WindowStartupLocation = WindowStartupLocation.CenterScreen, Topmost = true, Content = g };
            TextBox one = (TextBox)g.Children[0], two = (TextBox)g.Children[1];
            w.Show();
            IntPtr h = new System.Windows.Interop.WindowInteropHelper(w).Handle;
            Front(h);
            one.Focus();
            a.finder.Enabled = true;
            Wait(1500);
            a.Toggle();
            List<float> all = new List<float>();
            using (AudioFile f = new AudioFile(flowAudio)) { float[] x; while (all.Count < 16 * 16000 && (x = f.Read()) != null) all.AddRange(x); }
            Stopwatch clock = Stopwatch.StartNew();
            string last = "";
            bool moved = false;
            for (int i = 0; i < all.Count; i += 1600)
            {
                if (GetForegroundWindow() != h) { b.AppendLine("lost the front; stopped"); break; }
                a.DevPush(all.GetRange(i, Math.Min(1600, all.Count - i)).ToArray());
                while (clock.ElapsedMilliseconds < i / 16) Wait(10);
                if (!moved && i > 8 * 16000) { moved = true; Tap(9); b.AppendLine("---- Tab to the second field"); }
                string now = moved ? two.Text : one.Text;
                if (now != last) b.AppendLine((i / 16000.0).ToString("0.0") + "s " + now);
                last = now;
            }
            a.Toggle();
            Wait(1500);
            b.AppendLine().AppendLine("first:  " + one.Text).AppendLine("second: " + two.Text).AppendLine("state=" + a.State + " bar=" + a.DevBarVisible + " real input=" + a.watch.Real);
            if (a.History.Count > 0) b.AppendLine("history: " + a.History[0].Text);
            a.Settings.FieldIcon = keepIcon;
            a.Settings.ShowBar = keepBar;
            File.WriteAllText(Path.Combine(dir, "voice.txt"), b.ToString(), Encoding.UTF8);
            w.Close();
        }
        delegate bool EnumProc(IntPtr h, IntPtr l);
        [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc p, IntPtr l);
        [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
        [StructLayout(LayoutKind.Sequential)]
        struct PT { public int X, Y; }
        [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(PT p);
        static string Under()
        {
            System.Drawing.Point c;
            GetCursorPos(out c);
            uint pid;
            GetWindowThreadProcessId(WindowFromPoint(new PT { X = c.X, Y = c.Y }), out pid);
            return pid == Process.GetCurrentProcess().Id ? "test" : "other " + pid;
        }
        [StructLayout(LayoutKind.Sequential)]
        struct LASTINPUT { public int Size, Time; }
        [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref LASTINPUT i);
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr h);

        /// <summary>صبر می‌کند تا کاربر دو ثانیه دست نگه دارد، بعد پنجره‌ی آزمایش را جلو می‌آورد.</summary>
        static void Front(IntPtr h)
        {
            for (int i = 0; i < 300; i++)
            {
                LASTINPUT l = new LASTINPUT { Size = 8 };
                GetLastInputInfo(ref l);
                if (Environment.TickCount - l.Time > 3000) break;
                Wait(100);
            }
            if (GetForegroundWindow() == h) return;
            keybd_event(0xE8, 0, 0, IntPtr.Zero); // ویندوز فقط بعد از یک ورودی اجازه‌ی جلو آمدن می‌دهد
            SetForegroundWindow(h);
            keybd_event(0xE8, 0, 2, IntPtr.Zero);
            Wait(200);
        }
        [DllImport("user32.dll")] static extern void keybd_event(byte vk, byte scan, uint flags, IntPtr extra);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowTextW(IntPtr h, StringBuilder b, int n);

        static void Tap(byte vk) { keybd_event(vk, 0, 0, IntPtr.Zero); keybd_event(vk, 0, 2, IntPtr.Zero); }

        /// <summary>متن کادری که فوکوس دارد؛ از نخ دیگری پرسیده می‌شود تا پنجره‌ی خود آزمایش قفل نشود.</summary>
        static string ReadFocused()
        {
            string r = null;
            Thread t = new Thread(delegate()
            {
                try
                {
                    System.Windows.Automation.AutomationElement e = System.Windows.Automation.AutomationElement.FocusedElement;
                    object p;
                    if (e.TryGetCurrentPattern(System.Windows.Automation.ValuePattern.Pattern, out p)) r = ((System.Windows.Automation.ValuePattern)p).Current.Value;
                    else if (e.TryGetCurrentPattern(System.Windows.Automation.TextPattern.Pattern, out p)) r = ((System.Windows.Automation.TextPattern)p).DocumentRange.GetText(-1);
                }
                catch (Exception x) { r = "ERR " + x.GetType().Name; }
            });
            t.SetApartmentState(ApartmentState.MTA);
            t.Start();
            for (int i = 0; i < 60 && t.IsAlive; i++) Wait(25);
            return r == null ? null : r.Replace("\uFFFC", ""); // نشانه‌ی کادر خالی در مرورگر
        }

        /// <summary>flow خروجی مدل‌ها self|web: متن زنده در کادر، رفتن به کادر دیگر، بیرون رفتن از کادر، منوی راست‌کلیک.</summary>
        static void DoFlow(App a, string dir)
        {
            StringBuilder b = new StringBuilder();
            int bad = 0;
            Action<string, bool, string> check = delegate(string what, bool ok, string more) { if (!ok) bad++; b.AppendLine((ok ? "ok    " : "WRONG ") + what + "   " + more); };
            bool keepIcon = a.Settings.FieldIcon, keepBar = a.Settings.ShowBar;
            a.NoMic = true;
            a.Settings.FieldIcon = true;
            a.Settings.ShowBar = false;
            a.Settings.Paste = false;
            Window w = null;
            IntPtr front = IntPtr.Zero;
            if (flowKind != "web")
            {
                StackPanel g = new StackPanel { Margin = new Thickness(30, 50, 30, 20) };
                for (int i = 0; i < 2; i++) g.Children.Add(new TextBox { Height = 36, FontSize = 16, Margin = new Thickness(0, 0, 0, 46), FlowDirection = FlowDirection.RightToLeft });
                g.Children.Add(new Button { Content = "دکمه", Width = 80, Height = 30 });
                w = new Window { Width = 560, Height = 320, Title = "آزمایش رفتار", WindowStartupLocation = WindowStartupLocation.CenterScreen, Topmost = true, Content = g };
                w.Show();
                w.Activate();
                g.Children[0].Focus();
                front = new System.Windows.Interop.WindowInteropHelper(w).Handle;
                Front(front);
                g.Children[0].Focus();
            }
            else
                for (int i = 0; i < 100 && front == IntPtr.Zero; i++)
                {
                    EnumWindows(delegate(IntPtr h, IntPtr x)
                    {
                        StringBuilder title = new StringBuilder(200);
                        GetWindowTextW(h, title, 200);
                        if (title.ToString().StartsWith("FLOW") && IsWindowVisible(h)) front = h;
                        return true;
                    }, IntPtr.Zero);
                    Wait(100);
                }
            if (w == null && front != IntPtr.Zero) { Wait(1500); Front(front); Wait(800); }
            a.finder.Enabled = true;
            Wait(1200);
            for (int i = 0; i < 40 && !a.fieldIcon.IsVisible; i++) Wait(100);
            Func<bool> here = delegate { return front != IntPtr.Zero && GetForegroundWindow() == front; };
            Action<string, bool> say = delegate(string t, bool final) { if (!here()) throw new Exception("window lost the front; stopped\r\n" + b); a.DevHear(t, final); Wait(220); };
            try
            {
                check("icon over first field", here() && a.fieldIcon.IsVisible, a.finder.Detail);
                if (!here() || !a.fieldIcon.IsVisible) return;
                string first = "";
                Stopwatch clock;
                if (flowKind != "menu")
                {
                a.Toggle();
                Wait(500);
                check("no floating bar while listening", a.State == BarState.Listening && !a.DevBarVisible, a.State + " bar=" + a.DevBarVisible);
                say("سلام", false);
                say("سلام من می", false);
                check("live text in field", ReadFocused() == "سلام من می", "[" + ReadFocused() + "]");
                say("سلام من می‌خواهم به", false);
                say("سلام من می‌خواهم به خانه بروم", false);
                check("live text corrected in field", ReadFocused() == "سلام من می‌خواهم به خانه بروم", "[" + ReadFocused() + "]");
                a.DevHear("سلام، من می‌خواهم به خانه بروم.", true);
                a.DevHear("بعد", false);
                Wait(300);
                check("final + next live", ReadFocused() == "سلام، من می‌خواهم به خانه بروم. بعد", "[" + ReadFocused() + "]");
                say("بعد زنگ می‌زنم", false);
                if (w != null) Screen(w, Path.Combine(dir, "flow-1-live.png"));
                first = ReadFocused();
                Tap(9); // کاربر با Tab به کادر دوم می‌رود
                Wait(700);
                check("second field starts empty", (ReadFocused() ?? "") == "" && a.State == BarState.Listening, "[" + ReadFocused() + "] " + a.State);
                say("متن تازه", false);
                say("متن تازه.", true);
                check("second field gets only new words", (ReadFocused() ?? "").Trim() == "متن تازه.", "[" + ReadFocused() + "]");
                say("خط جدید", false);
                check("command words are not shown", (ReadFocused() ?? "").Trim() == "متن تازه.", "[" + ReadFocused() + "]");
                say("پاکش کن.", true);
                Wait(200);
                check("voice undo", (ReadFocused() ?? "").Trim() == "", "[" + ReadFocused() + "]");
                say("نیمه‌کاره می‌ماند", false);
                Tap(0x1B);
                Wait(500);
                check("Esc removes the live text", (ReadFocused() ?? "").Trim() == "" && a.State == BarState.Idle, "[" + ReadFocused() + "] " + a.State);
                a.Toggle();
                Wait(400);
                say("جمله‌ی آخر", false);
                clock = Stopwatch.StartNew();
                Tap(9); // روی دکمه
                while (a.fieldIcon.IsVisible && clock.ElapsedMilliseconds < 5000) Wait(10);
                check("icon gone after leaving the field", !a.fieldIcon.IsVisible && clock.ElapsedMilliseconds < 500, clock.ElapsedMilliseconds + " ms");
                Wait(1500);
                check("listening ended by itself, no bar", a.State == BarState.Idle && !a.DevBarVisible, a.State + " bar=" + a.DevBarVisible);
                b.AppendLine("history: " + (a.History.Count > 1 ? a.History[1].Text + " | " + a.History[0].Text : a.History.Count.ToString()) + "   typed left=[" + a.DevTyped + "]");
                }
                if (w == null) return;

                StackPanel g = (StackPanel)w.Content;
                check("first field kept its text", ((TextBox)g.Children[0]).Text == first, "[" + ((TextBox)g.Children[0]).Text + "]");
                g.Children[0].Focus();
                Wait(900);
                Point p = a.fieldIcon.DevCenter;
                System.Drawing.Point keep;
                GetCursorPos(out keep);
                a.fieldIcon.Topmost = false;
                a.fieldIcon.Topmost = true; // اگر نسخه‌ی باز کاربر هم آیکونش همین‌جاست، مال آزمایش رو باشد
                SetCursorPos((int)p.X, (int)p.Y);
                Wait(200);
                mouse_event(8, 0, 0, 0, IntPtr.Zero);
                mouse_event(16, 0, 0, 0, IntPtr.Zero);
                Wait(700);
                b.AppendLine("menu made=" + (a.DevMenu != null) + " open after 0.7s=" + (a.DevMenu != null && a.DevMenu.IsOpen) + " under mouse=" + Under());
                Wait(1800);
                check("right-click menu stays open", a.DevMenu != null && a.DevMenu.IsOpen && a.fieldIcon.IsVisible, "open=" + (a.DevMenu != null && a.DevMenu.IsOpen) + " icon=" + a.fieldIcon.IsVisible);
                using (System.Drawing.Bitmap m = new System.Drawing.Bitmap(620, 520))
                {
                    using (System.Drawing.Graphics d = System.Drawing.Graphics.FromImage(m)) d.CopyFromScreen((int)p.X - 420, (int)p.Y - 60, 0, 0, m.Size);
                    m.Save(Path.Combine(dir, "flow-2-menu.png"), System.Drawing.Imaging.ImageFormat.Png);
                }
                if (a.DevMenu != null) a.DevMenu.IsOpen = false;
                SetCursorPos(keep.X, keep.Y);
                Wait(900);
                check("focus returned to the field", here() && g.Children[0].IsKeyboardFocused && a.fieldIcon.IsVisible, "front=" + here() + " focused=" + g.Children[0].IsKeyboardFocused + " icon=" + a.fieldIcon.IsVisible + " detail=" + a.finder.Detail);
                clock = Stopwatch.StartNew();
                w.WindowState = WindowState.Minimized;
                while (a.fieldIcon.IsVisible && a.DevFieldWindow == front && clock.ElapsedMilliseconds < 5000) Wait(10);
                check("icon left the old window", clock.ElapsedMilliseconds < 500, clock.ElapsedMilliseconds + " ms");
                Wait(600);
                b.AppendLine("now: icon=" + a.fieldIcon.IsVisible + " old window=" + front + " foreground=" + GetForegroundWindow() + " field window=" + a.DevFieldWindow + " " + a.finder.Detail);
            }
            finally
            {
                a.Settings.FieldIcon = keepIcon;
                a.Settings.ShowBar = keepBar;
                b.AppendLine((bad == 0 ? "ALL OK" : bad + " WRONG") + "   real user input during test: " + a.watch.Real);
                File.WriteAllText(Path.Combine(dir, "flow.txt"), b.ToString(), Encoding.UTF8);
                if (w != null) w.Close();
            }
        }

        static void Screen(Window w, string file)
        {
            using (System.Drawing.Bitmap m = new System.Drawing.Bitmap((int)w.ActualWidth, (int)w.ActualHeight))
            {
                using (System.Drawing.Graphics d = System.Drawing.Graphics.FromImage(m)) d.CopyFromScreen((int)w.Left, (int)w.Top, 0, 0, m.Size);
                m.Save(file, System.Drawing.Imaging.ImageFormat.Png);
            }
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

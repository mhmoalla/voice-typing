// تایپ صوتی: همه‌ی بخش‌ها این‌جا به هم وصل می‌شوند
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Media;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace VoiceType
{
    class HistoryItem
    {
        public DateTime Time;
        public string Text;
    }

    /// <summary>خطاهای پیش‌بینی‌نشده در log.txt کنار تنظیمات نوشته می‌شوند.</summary>
    static class Log
    {
        public static void Write(Exception e)
        {
            if (e == null) return;
            try
            {
                string f = Path.Combine(Settings.Dir, "log.txt");
                if (File.Exists(f) && new FileInfo(f).Length > 200000) File.Delete(f);
                File.AppendAllText(f, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "  " + e + Environment.NewLine + Environment.NewLine, Encoding.UTF8);
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    class App : Application
    {
        [DllImport("user32.dll", SetLastError = true)] static extern bool RegisterHotKey(IntPtr h, int id, uint mods, uint vk);
        [DllImport("user32.dll")] static extern bool UnregisterHotKey(IntPtr h, int id);
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr h);
        [DllImport("user32.dll")] static extern bool AllowSetForegroundWindow(int pid);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int RegisterWindowMessageW(string name);
        [DllImport("user32.dll")] static extern int GetSystemMetrics(int i);
        [DllImport("user32.dll", SetLastError = true)] static extern IntPtr CreateIconFromResourceEx(byte[] bits, uint size, bool icon, uint version, int cx, int cy, uint flags);
        [DllImport("shell32.dll", CharSet = CharSet.Unicode)] static extern bool Shell_NotifyIconW(int message, ref NOTIFYICONDATA data);
        [DllImport("kernel32.dll")] static extern IntPtr GetCurrentProcess();
        [DllImport("kernel32.dll")] static extern bool SetProcessWorkingSetSize(IntPtr process, IntPtr min, IntPtr max);

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct NOTIFYICONDATA
        {
            public int cbSize;
            public IntPtr hWnd;
            public int uID, uFlags, uCallbackMessage;
            public IntPtr hIcon;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string szTip;
            public int dwState, dwStateMask;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string szInfo;
            public int uVersion;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)] public string szInfoTitle;
            public int dwInfoFlags;
            public Guid guidItem;
            public IntPtr hBalloonIcon;
        }

        const int WM_HOTKEY = 0x312, WM_LBUTTONUP = 0x202, WM_RBUTTONUP = 0x205, TrayMessage = 0x8001;
        const int NIM_ADD = 0, NIM_MODIFY = 1, NIM_DELETE = 2, NIF_MESSAGE = 1, NIF_ICON = 2, NIF_TIP = 4, NIF_INFO = 0x10;
        const uint MOD_NOREPEAT = 0x4000;
        const int VK_ESCAPE = 0x1B;
        /// <summary>کلید کمتر از این نگه داشته شود یعنی «زدن»، بیشتر یعنی «نگه داشتن».</summary>
        const int HoldMs = 600;
        const int MaxHistory = 50;

        readonly Settings settings = Settings.Load();
        readonly Mic mic = new Mic();
        readonly Typer typer = new Typer();
        readonly StringBuilder typed = new StringBuilder();
        readonly List<HistoryItem> history = new List<HistoryItem>();
        readonly FileQueue files = new FileQueue();
        Engine engine;
        internal Bar bar;
        MainWindow main;
        IntPtr hwnd, iconIdle, iconOn;
        byte[] icoIdle;
        int taskbarCreated;
        DispatcherTimer tick, messageTimer, idleTimer;
        BarState state;
        int session, startedAt, pressedAt;
        string partial = "", lastText = "";
        DateTime heard, lastUse = DateTime.UtcNow;
        volatile float level, peak;
        volatile bool feeding;
        bool watching, pendingStart, micTest, silentShown, slow, loaded, hotkeyOk, balloonShown;
        internal bool Background, TestMode;

        public Settings Settings { get { return settings; } }
        public BarState State { get { return state; } }
        public float Level { get { return level; } }
        public List<HistoryItem> History { get { return history; } }
        public bool HotkeyOk { get { return hotkeyOk; } }
        public bool MicTesting { get { return micTest; } }
        /// <summary>وضعیت شنیدن یا تنظیمات عوض شد.</summary>
        public event Action Changed = delegate { };
        public event Action HistoryChanged = delegate { };
        /// <summary>فهرست فایل‌های صوتی یا وضعیت یکی از آن‌ها عوض شد.</summary>
        public event Action FilesChanged = delegate { };
        public FileQueue Files { get { return files; } }

        [STAThread]
        static void Main(string[] args)
        {
            bool first, fresh, quit = Array.IndexOf(args, "--quit") >= 0;
            using (Mutex one = new Mutex(true, Edition.Id + ".TinyASR", out first))
            using (EventWaitHandle show = new EventWaitHandle(false, EventResetMode.AutoReset, Edition.Id + ".TinyASR.Show", out fresh))
            using (EventWaitHandle close = new EventWaitHandle(false, EventResetMode.AutoReset, Edition.Id + ".TinyASR.Quit"))
            {
                if (!first)
                {
                    // نسخه‌ی ۱ این علامت‌ها را نمی‌شناسد و خودش جلو نمی‌آید؛ به کاربر بگو آن را ببندد
                    if (fresh && !quit)
                        MessageBox.Show("نسخه‌ی قبلی «" + Edition.Name + "» هنوز باز است.\n\nکنار ساعت روی آیکون میکروفون راست‌کلیک کنید و از آن خارج شوید؛ بعد برنامه را دوباره باز کنید.",
                            Edition.Name, MessageBoxButton.OK, MessageBoxImage.Information, MessageBoxResult.OK, MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign);
                    // برنامه از قبل باز است: همان را جلو بیاور (یا با ‎--quit‎ ببندش)
                    else { AllowSetForegroundWindow(-1); if (quit) close.Set(); else show.Set(); }
                    return;
                }
                if (quit) return;
                try { Pack.Open(); }
                catch (Exception e)
                {
                    if (!(e is IOException) && !(e is UnauthorizedAccessException)) throw;
                    Log.Write(e);
                    MessageBox.Show("برنامه نتوانست فایل‌های لازمش را آماده کند.\n\n" + e.Message + "\n\nشاید دیسک پر است یا آنتی‌ویروس جلوی برنامه را گرفته است.",
                        Edition.Name, MessageBoxButton.OK, MessageBoxImage.Warning, MessageBoxResult.OK, MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign);
                    return;
                }
                App a = new App();
                a.Background = Array.IndexOf(args, "--background") >= 0;
                a.ShutdownMode = ShutdownMode.OnExplicitShutdown;
                ThreadPool.RegisterWaitForSingleObject(show, delegate { a.Dispatcher.BeginInvoke(new Action(a.OpenMain)); }, null, -1, false);
                ThreadPool.RegisterWaitForSingleObject(close, delegate { a.Dispatcher.BeginInvoke(new Action(a.Quit)); }, null, -1, false);
                a.Run();
            }
        }

        protected override void OnStartup(StartupEventArgs e)
        {
            base.OnStartup(e);
            // برای پنجره‌های کوچک این برنامه، رسم نرم‌افزاری حافظه‌ی کمتری می‌گیرد و زودتر بالا می‌آید
            RenderOptions.ProcessRenderMode = RenderMode.SoftwareOnly;
            DispatcherUnhandledException += delegate(object o, DispatcherUnhandledExceptionEventArgs x)
            {
                x.Handled = true;
                Log.Write(x.Exception);
                Tell("خطا: " + x.Exception.Message);
            };
            AppDomain.CurrentDomain.UnhandledException += delegate(object o, UnhandledExceptionEventArgs x) { Log.Write(x.ExceptionObject as Exception); };

            icoIdle = Resource("app.ico");
            int small = Math.Max(16, GetSystemMetrics(49));
            iconIdle = HIcon(icoIdle, small);
            iconOn = HIcon(Resource("on.ico"), small);

            bar = new Bar();
            Rect area = SystemParameters.WorkArea;
            bar.Anchor = double.IsNaN(settings.BarX) ? new Point(area.Left + area.Width / 2, area.Bottom - 8) : new Point(settings.BarX, settings.BarY);
            bar.Lang(settings.Lang);
            bar.MicClicked += Toggle;
            bar.LangClicked += SwitchLang;
            bar.SettingsClicked += OpenMain;
            bar.MenuAsked += ShowMenu;
            bar.HideClicked += HideBar;
            bar.Moved += delegate { settings.BarX = bar.Anchor.X; settings.BarY = bar.Anchor.Y; settings.Save(); };
            hwnd = new WindowInteropHelper(bar).EnsureHandle();
            HwndSource.FromHwnd(hwnd).AddHook(Hook);

            messageTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(6) };
            messageTimer.Tick += delegate
            {
                messageTimer.Stop();
                bar.ClearMessage();
                if (state == BarState.Idle) { if (!settings.ShowBar) bar.Hide(); }
                else Refresh();
            };
            tick = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(40) };
            tick.Tick += Tick;
            idleTimer = new DispatcherTimer { Interval = TimeSpan.FromMinutes(1) };
            idleTimer.Tick += delegate { RestIfIdle(); };

            files.Options = delegate { return new FileOptions { Lang = settings.Lang, Words = settings.Words, LatinDigits = settings.LatinDigits }; };
            files.Changed += delegate { Dispatcher.BeginInvoke(new Action(delegate { FilesChanged(); })); };
            files.AllDone += delegate(int good, int bad) { Dispatcher.BeginInvoke(new Action(delegate { FilesDone(good, bad); })); };

            engine = new Engine();
            engine.Partial += delegate(int id, string t) { On(id, delegate { partial = t; heard = DateTime.UtcNow; Refresh(); }); };
            engine.Committed += delegate(int id, string t) { On(id, delegate { Commit(t); }); };
            engine.Finished += delegate(int id) { On(id, Finished); };
            engine.Failed += delegate(int id, string m) { Dispatcher.BeginInvoke(new Action(delegate { Broken(m); })); };
            engine.Loading += delegate(int id, bool busy) { On(id, delegate { bar.Prompt(busy ? "در حال آماده شدن…" : "صحبت کنید…"); Refresh(); }); };
            mic.Data += delegate(float[] x)
            {
                if (feeding) engine.Push(x);
                double sum = 0;
                float top = 0;
                foreach (float f in x) { sum += f * f; float a = Math.Abs(f); if (a > top) top = a; }
                level = (float)Math.Sqrt(sum / x.Length);
                if (top > peak) peak = top;
            };
            mic.Failed += delegate(string m) { Dispatcher.BeginInvoke(new Action(delegate { Broken(m); })); };
            typer.Paste = settings.Paste;
            typer.Blocked += delegate
            {
                Dispatcher.BeginInvoke(new Action(delegate { Tell("این پنجره با دسترسی مدیر باز شده و ویندوز اجازه‌ی نوشتن نمی‌دهد. متن در «تاریخچه» می‌ماند."); }));
            };

            SetState(BarState.Idle);
            if (TestMode) { hotkeyOk = true; DevHook(); return; }

            taskbarCreated = RegisterWindowMessageW("TaskbarCreated");
            Tray(NIM_ADD);
            if (settings.ShowBar) bar.Show();
            if (Settings.RunAtStartup) Settings.RunAtStartup = true; // نشانی و گزینه‌ی اجرای بی‌صدا تازه شود
            idleTimer.Start();

            StartHotkey();

            if (!settings.Welcomed || !Background)
            {
                settings.Welcomed = true;
                settings.Save();
                engine.Preload(settings.Lang);
                loaded = true;
                OpenMain();
            }
            // حافظه‌ای که فقط برای بالا آمدن لازم بود به ویندوز پس داده می‌شود
            After(4, Trim);
        }

        /// <summary>جای اتصال ابزار آزمایش؛ در برنامه‌ی اصلی کاری نمی‌کند.</summary>
        internal Action DevHook = delegate { };

        static byte[] Resource(string name)
        {
            using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
            {
                byte[] b = new byte[s.Length];
                s.Read(b, 0, b.Length);
                return b;
            }
        }

        /// <summary>از فایل آیکون، تصویری را که به اندازه‌ی خواسته‌شده نزدیک‌تر است برمی‌دارد.</summary>
        static IntPtr HIcon(byte[] ico, int size)
        {
            int count = BitConverter.ToUInt16(ico, 4), best = -1, bestW = 0;
            for (int i = 0; i < count; i++)
            {
                int w = ico[6 + 16 * i] == 0 ? 256 : ico[6 + 16 * i];
                bool better = best < 0 || (w >= size ? (bestW < size || w < bestW) : (bestW < size && w > bestW));
                if (better) { best = i; bestW = w; }
            }
            int at = 6 + 16 * best, len = BitConverter.ToInt32(ico, at + 8), from = BitConverter.ToInt32(ico, at + 12);
            byte[] image = new byte[len];
            Buffer.BlockCopy(ico, from, image, 0, len);
            return CreateIconFromResourceEx(image, (uint)len, true, 0x00030000, size, size, 0);
        }

        /// <summary>تصویر برنامه برای پنجره‌ها.</summary>
        public BitmapSource Picture(int size)
        {
            BitmapDecoder d = new IconBitmapDecoder(new MemoryStream(icoIdle), BitmapCreateOptions.None, BitmapCacheOption.OnLoad);
            BitmapSource best = d.Frames[0];
            foreach (BitmapSource f in d.Frames)
                if (f.PixelWidth >= size && (best.PixelWidth < size || f.PixelWidth < best.PixelWidth)) best = f;
                else if (best.PixelWidth < size && f.PixelWidth > best.PixelWidth) best = f;
            return best;
        }

        void On(int id, Action a)
        {
            Dispatcher.BeginInvoke(new Action(delegate { if (id == session) a(); }));
        }

        void After(double seconds, Action a)
        {
            DispatcherTimer t = new DispatcherTimer { Interval = TimeSpan.FromSeconds(seconds) };
            t.Tick += delegate { t.Stop(); a(); };
            t.Start();
        }

        // ---------- شروع و پایان ----------

        public void Toggle()
        {
            if (state == BarState.Listening) Stop();
            else if (state == BarState.Finishing) pendingStart = true; // جمله‌ی قبلی دارد نوشته می‌شود؛ بعدش شروع کن
            else Start();
        }

        void Start()
        {
            session++;
            typed.Length = 0;
            partial = "";
            heard = lastUse = DateTime.UtcNow;
            startedAt = Environment.TickCount;
            peak = 0;
            level = 0;
            silentShown = slow = watching = pendingStart = false;
            micTest = false;
            messageTimer.Stop();
            bar.ClearMessage();
            bar.Lang(settings.Lang);
            SetState(BarState.Listening);
            if (!loaded) { bar.Prompt("در حال آماده شدن…"); Refresh(); }
            bar.Show();
            Beep(true);
            Typer.Pressed(VK_ESCAPE); // فشارهای قبلیِ Esc حساب نشود
            typer.Forget();
            engine.Start(session, settings.Lang, settings.Words, settings.LowCpu);
            loaded = true;
            feeding = true;
            mic.Start(settings.Mic);
            tick.Start();
        }

        void Stop()
        {
            if (state != BarState.Listening) return;
            tick.Stop();
            watching = false;
            SetState(BarState.Finishing);
            mic.Stop();     // آخرین تکه‌های صدا هم به موتور می‌رسد
            feeding = false;
            engine.Stop();
            Beep(false);
        }

        /// <summary>کلید Esc: تمام کن و جمله‌ی نیمه‌کاره را ننویس.</summary>
        void Cancel()
        {
            if (state != BarState.Listening) return;
            tick.Stop();
            watching = false;
            mic.Stop();
            feeding = false;
            session++; // هر چه موتور بعد از این بگوید نادیده گرفته می‌شود
            engine.Stop();
            Beep(false);
            Keep();
            SetState(BarState.Idle);
            Tell("لغو شد.", 2);
        }

        void Finished()
        {
            if (state != BarState.Finishing) return;
            bool nothing = typed.Length == 0;
            Keep();
            SetState(BarState.Idle);
            lastUse = DateTime.UtcNow;
            if (pendingStart) { Start(); return; }
            if (slow && !settings.LowCpu)
            {
                settings.LowCpu = true;
                settings.Save();
                Changed();
                Tell("کامپیوتر از صحبت شما عقب می‌ماند؛ «حالت سبک» روشن شد تا روان‌تر شود.");
            }
            else if (nothing && !bar.HasMessage) Tell("چیزی شنیده نشد.", 3);
            else if (!settings.ShowBar && !bar.HasMessage) bar.Hide();
        }

        void Broken(string message)
        {
            tick.Stop();
            watching = pendingStart = micTest = false;
            mic.Stop();
            feeding = false;
            if (state == BarState.Listening) engine.Stop(); // جمله‌ی نیمه‌کاره هنوز نوشته می‌شود
            Keep();
            SetState(BarState.Idle);
            Tell(message, 8);
        }

        /// <summary>متن این بار را در تاریخچه نگه می‌دارد.</summary>
        void Keep()
        {
            if (typed.Length == 0) return;
            lastText = typed.ToString();
            history.Insert(0, new HistoryItem { Time = DateTime.Now, Text = lastText });
            if (history.Count > MaxHistory) history.RemoveRange(MaxHistory, history.Count - MaxHistory);
            typed.Length = 0;
            HistoryChanged();
        }

        void Tick(object o, EventArgs e)
        {
            if (state != BarState.Listening) { if (!micTest) tick.Stop(); return; }
            bar.Level(level);

            // حالت هوشمند: اگر کلید را نگه داشته بودند، با رها کردن تمام می‌شود؛ اگر فقط زده بودند، ادامه می‌دهد
            if (watching && !Typer.Down(KeyInterop.VirtualKeyFromKey(settings.Key)))
            {
                watching = false;
                if (settings.Mode == "hold" || Environment.TickCount - pressedAt >= HoldMs) { Stop(); return; }
            }
            if (Typer.Pressed(VK_ESCAPE)) { Cancel(); return; }
            if (settings.AutoStop > 0 && (DateTime.UtcNow - heard).TotalSeconds > settings.AutoStop) { Stop(); return; }

            // میکروفونی که ویندوز اجازه نداده یا بی‌صدا شده، سکوتِ مطلق می‌دهد
            if (peak > 0.0001f)
            {
                if (silentShown) { silentShown = false; bar.ClearMessage(); Refresh(); }
            }
            else if (!silentShown && Environment.TickCount - startedAt > 4000)
            {
                silentShown = true;
                bar.Message("صدایی از میکروفون نمی‌رسد. میکروفون خاموش است یا ویندوز اجازه نداده.", "تنظیمات میکروفون", OpenMicPrivacy);
            }
            if (engine.Behind > 4) slow = true;
        }

        static void OpenMicPrivacy()
        {
            try { Process.Start("ms-settings:privacy-microphone"); }
            catch (System.ComponentModel.Win32Exception) { }
        }

        void SetState(BarState s)
        {
            state = s;
            files.Hold = s != BarState.Idle; // وقتی کاربر حرف می‌زند تبدیل فایل صبر می‌کند
            bar.Show(s);
            bar.Tips(settings.HotkeyText);
            if (!TestMode && hwnd != IntPtr.Zero && taskbarCreated != 0) Tray(NIM_MODIFY);
            Changed();
        }

        /// <summary>بعد از چند دقیقه بیکاری، مدل از حافظه خالی می‌شود. بار دوباره‌اش کمتر از نیم ثانیه است و صدایی هم جا نمی‌ماند.</summary>
        void RestIfIdle()
        {
            if (state != BarState.Idle || !loaded || micTest || (DateTime.UtcNow - lastUse).TotalMinutes < 5) return;
            if (main != null && main.IsActive) return;
            loaded = false;
            engine.Unload();
            After(1, Trim);
        }

        /// <summary>نوبت همه‌ی فایل‌ها تمام شد؛ اگر کاربر سراغ کار دیگری رفته، خبرش کن.</summary>
        void FilesDone(int good, int bad)
        {
            FilesChanged();
            After(1, Trim);
            if (main != null && main.IsActive) return;
            string text = good == 0 ? "هیچ فایلی تبدیل نشد. علتش در بخش «فایل صوتی» نوشته شده است."
                : (good == 1 ? "متن فایل کنار خودش ذخیره شد." : "متن " + VoiceType.MainWindow.Digits(good.ToString()) + " فایل کنار خودشان ذخیره شد.")
                  + (bad > 0 ? " " + VoiceType.MainWindow.Digits(bad.ToString()) + " فایل تبدیل نشد." : "");
            Balloon("تبدیل فایل صوتی تمام شد", text);
        }

        static void Trim()
        {
            GC.Collect();
            GC.WaitForPendingFinalizers();
            SetProcessWorkingSetSize(GetCurrentProcess(), (IntPtr)(-1), (IntPtr)(-1));
        }

        void SwitchLang()
        {
            if (Edition.FaOnly) return;
            settings.Lang = settings.Lang == "fa" ? "en" : "fa";
            settings.Save();
            LangChanged();
            Changed();
        }

        void LangChanged()
        {
            bar.Lang(settings.Lang);
            if (state == BarState.Listening)
            {
                // ادامه‌ی همین ضبط با زبان تازه؛ جمله‌ی نیمه‌کاره‌ی قبلی هم نوشته می‌شود
                engine.Start(session, settings.Lang, settings.Words, settings.LowCpu);
            }
            else { engine.Preload(settings.Lang); loaded = true; lastUse = DateTime.UtcNow; }
        }

        // ---------- متن ----------

        void Commit(string t)
        {
            heard = DateTime.UtcNow;
            partial = "";
            foreach (string piece in TextFix.Sentences(t))
            {
                if (settings.Commands && Command(piece)) continue;
                string s = TextFix.Clean(piece, settings.Lang, settings.LatinDigits);
                if (s.Length == 0) continue;
                typer.Text(s + " ");
                if (typed.Length > 0 && typed[typed.Length - 1] != '\n') typed.Append(' ');
                typed.Append(s);
            }
            Refresh();
        }

        void Refresh()
        {
            if (state != BarState.Idle) bar.Words(typed.ToString().Replace('\n', ' ').Trim(), partial);
        }

        bool Command(string t)
        {
            switch (TextFix.Plain(t))
            {
                case "خط جدید": case "خط بعد": case "خط بعدی": case "برو خط بعد": case "برو خط بعدی": case "سر خط": case "برو سر خط":
                case "new line": case "next line":
                    typer.NewLine(1); typed.Append('\n'); return true;
                case "پاراگراف جدید": case "پاراگراف بعد": case "پاراگراف بعدی": case "new paragraph":
                    typer.NewLine(2); typed.Append("\n\n"); return true;
                case "پاکش کن": case "پاک کن": case "اینو پاک کن": case "این را پاک کن": case "حذفش کن": case "delete that": case "scratch that":
                    Unsay(); typer.Undo(); return true;
                case "اینتر بزن": case "اینتر": case "ارسال کن": case "press enter": case "send it":
                    typer.Enter(); typed.Append('\n'); return true;
                case "پایان تایپ": case "تایپ تمام": case "توقف تایپ": case "stop typing":
                    Stop(); return true;
            }
            return false;
        }

        /// <summary>آخرین جمله را از متنِ روی نوار هم برمی‌دارد.</summary>
        void Unsay()
        {
            string s = typed.ToString();
            if (s.Length == 0) return;
            if (s.EndsWith("\n")) { typed.Length = s.TrimEnd('\n').Length; return; }
            List<string> parts = TextFix.Sentences(s);
            if (parts.Count == 0) { typed.Length = 0; return; }
            int cut = s.LastIndexOf(parts[parts.Count - 1], StringComparison.Ordinal);
            typed.Length = Math.Max(0, cut);
            while (typed.Length > 0 && typed[typed.Length - 1] == ' ') typed.Length--;
        }

        void Tell(string m) { Tell(m, 6, null, null); }
        void Tell(string m, double seconds) { Tell(m, seconds, null, null); }

        void Tell(string m, double seconds, string actionLabel, Action action)
        {
            if (bar == null || TestMode) return;
            bar.Message(m, actionLabel, action);
            bar.Show();
            messageTimer.Stop();
            messageTimer.Interval = TimeSpan.FromSeconds(seconds);
            messageTimer.Start();
        }

        public void CopyLast()
        {
            if (lastText.Length == 0) return;
            try { Clipboard.SetDataObject(lastText, true); }
            catch (ExternalException) { }
        }

        void HideBar()
        {
            if (state == BarState.Listening) Stop();
            settings.ShowBar = false;
            settings.Save();
            bar.Hide();
            Changed();
            if (!balloonShown) { balloonShown = true; Balloon(Edition.Name + " روشن است", "نوار پنهان شد. با کلید " + settings.HotkeyText + " هر وقت خواستید حرف بزنید. برنامه کنار ساعت است."); }
        }

        // ---------- کلید میانبر ----------

        bool SetHotkey(bool on)
        {
            UnregisterHotKey(hwnd, 1);
            return !on || RegisterHotKey(hwnd, 1, (uint)settings.Mods | MOD_NOREPEAT, (uint)KeyInterop.VirtualKeyFromKey(settings.Key));
        }

        // کلیدهای جایگزین، به ترتیب، برای وقتی که کلید انتخاب‌شده دست برنامه‌ی دیگری است
        static readonly ModifierKeys[] SpareMods =
        {
            ModifierKeys.Control | ModifierKeys.Alt, ModifierKeys.Control | ModifierKeys.Shift,
            ModifierKeys.Control | ModifierKeys.Alt | ModifierKeys.Shift, ModifierKeys.Control, ModifierKeys.Control
        };
        static readonly Key[] SpareKeys = { Key.Space, Key.Space, Key.Space, Key.F9, Key.F10 };

        /// <summary>کلید میانبر را می‌گیرد؛ اگر آزاد نبود، اولین کلید آزاد را جایش می‌گذارد تا برنامه بی‌کلید نماند.</summary>
        void StartHotkey()
        {
            hotkeyOk = SetHotkey(true);
            if (hotkeyOk) return;
            string taken = settings.HotkeyText;
            ModifierKeys oldMods = settings.Mods;
            Key oldKey = settings.Key;
            for (int i = 0; i < SpareKeys.Length && !hotkeyOk; i++)
            {
                if (SpareMods[i] == oldMods && SpareKeys[i] == oldKey) continue;
                settings.Mods = SpareMods[i];
                settings.Key = SpareKeys[i];
                hotkeyOk = SetHotkey(true);
            }
            Action open = delegate { OpenMain(VoiceType.MainWindow.SettingsTab); };
            if (hotkeyOk && !settings.Welcomed)
            {
                // بار اول است و کاربر هنوز کلیدی انتخاب نکرده: همین کلید آزاد می‌ماند
                settings.Save();
                Tell("کلید " + taken + " دست برنامه‌ی دیگری است. کلید میانبر شما شد: " + settings.HotkeyText, 14, "تغییر کلید", open);
            }
            else if (hotkeyOk)
            {
                // انتخاب خود کاربر در فایل می‌ماند و دفعه‌ی بعد دوباره امتحان می‌شود
                settings.WantMods = oldMods;
                settings.WantKey = oldKey;
                Tell("کلید " + taken + " الان دست برنامه‌ی دیگری است. این بار کلید میانبر: " + settings.HotkeyText, 14, "تغییر کلید", open);
            }
            else
            {
                settings.Mods = oldMods;
                settings.Key = oldKey;
                Tell("کلید " + taken + " را برنامه‌ی دیگری گرفته است. کلید دیگری انتخاب کنید.", 14, "تنظیمات", open);
            }
        }

        /// <summary>تا وقتی کاربر دارد کلید تازه انتخاب می‌کند، میانبر فعلی خاموش می‌ماند.</summary>
        public void PauseHotkey(bool pause)
        {
            if (pause) SetHotkey(false);
            else hotkeyOk = SetHotkey(true);
        }

        /// <summary>کلید تازه را امتحان می‌کند؛ اگر برنامه‌ی دیگری آن را گرفته باشد، کلید قبلی می‌ماند.</summary>
        public bool ChangeHotkey(ModifierKeys mods, Key key)
        {
            ModifierKeys oldMods = settings.Mods;
            Key oldKey = settings.Key;
            settings.Mods = mods;
            settings.Key = key;
            if (SetHotkey(true))
            {
                hotkeyOk = true;
                settings.WantMods = null;
                settings.WantKey = null;
                settings.Save();
                SetState(state);
                return true;
            }
            settings.Mods = oldMods;
            settings.Key = oldKey;
            hotkeyOk = SetHotkey(true);
            return false;
        }

        IntPtr Hook(IntPtr h, int msg, IntPtr w, IntPtr l, ref bool handled)
        {
            if (msg == WM_HOTKEY)
            {
                handled = true;
                if (state == BarState.Idle)
                {
                    Start();
                    if (settings.Mode != "toggle") { watching = true; pressedAt = Environment.TickCount; }
                }
                else if (state == BarState.Listening) { if (!watching) Stop(); }
                else pendingStart = true;
            }
            else if (msg == TrayMessage)
            {
                int what = (int)((long)l & 0xFFFF);
                if (what == WM_LBUTTONUP) OpenMain();
                else if (what == WM_RBUTTONUP) ShowMenu();
            }
            else if (msg == taskbarCreated && taskbarCreated != 0) Tray(NIM_ADD); // ویندوز اکسپلورر دوباره راه افتاده
            return IntPtr.Zero;
        }

        // ---------- آیکون کنار ساعت ----------

        void Tray(int message)
        {
            NOTIFYICONDATA d = new NOTIFYICONDATA();
            d.cbSize = Marshal.SizeOf(typeof(NOTIFYICONDATA));
            d.hWnd = hwnd;
            d.uID = 1;
            d.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP;
            d.uCallbackMessage = TrayMessage;
            d.hIcon = state == BarState.Listening ? iconOn : iconIdle;
            d.szTip = state == BarState.Listening ? Edition.Name + ": در حال شنیدن" : Edition.Name + " (" + settings.HotkeyText + ")";
            d.szInfo = d.szInfoTitle = "";
            Shell_NotifyIconW(message, ref d);
        }

        void Balloon(string title, string text)
        {
            if (TestMode) return;
            NOTIFYICONDATA d = new NOTIFYICONDATA();
            d.cbSize = Marshal.SizeOf(typeof(NOTIFYICONDATA));
            d.hWnd = hwnd;
            d.uID = 1;
            d.uFlags = NIF_INFO;
            d.szTip = "";
            d.szInfo = text;
            d.szInfoTitle = title;
            d.dwInfoFlags = 1;
            Shell_NotifyIconW(NIM_MODIFY, ref d);
        }

        void ShowMenu()
        {
            ContextMenu m = BuildMenu();
            m.Placement = PlacementMode.MousePoint;
            m.IsOpen = true;
            // منو باید پنجره‌ی فعال باشد تا با کلیک بیرون از آن بسته شود
            HwndSource source = PresentationSource.FromVisual(m) as HwndSource;
            if (source != null) SetForegroundWindow(source.Handle);
        }

        internal void DevState(BarState s) { SetState(s); }

        internal ContextMenu BuildMenu()
        {
            ContextMenu m = new ContextMenu();
            m.Resources.MergedDictionaries.Add(Ui.Windows.Styles);
            Item(m, state == BarState.Listening ? "پایان" : "شروع تایپ صوتی", true, false, Toggle);
            m.Items.Add(new Separator());
            if (!Edition.FaOnly)
            {
                Item(m, "فارسی", true, settings.Lang == "fa", delegate { if (settings.Lang != "fa") SwitchLang(); });
                Item(m, "انگلیسی", true, settings.Lang == "en", delegate { if (settings.Lang != "en") SwitchLang(); });
                m.Items.Add(new Separator());
            }
            Item(m, "کپی آخرین متن", lastText.Length > 0, false, CopyLast);
            Item(m, "نوار میکروفون روی صفحه", true, settings.ShowBar, delegate
            {
                if (settings.ShowBar) HideBar();
                else { settings.ShowBar = true; settings.Save(); bar.Show(); Changed(); }
            });
            Item(m, "تبدیل فایل صوتی به متن", true, false, delegate { OpenMain(VoiceType.MainWindow.FilesTab); });
            Item(m, "باز کردن برنامه", true, false, OpenMain);
            m.Items.Add(new Separator());
            Item(m, "خروج", true, false, AskQuit);
            return m;
        }

        static void Item(ContextMenu m, string text, bool enabled, bool check, Action a)
        {
            MenuItem i = new MenuItem { Header = text, IsEnabled = enabled, IsChecked = check };
            i.Click += delegate { a(); };
            m.Items.Add(i);
        }

        /// <summary>خروج به خواست کاربر؛ اگر فایلی وسط تبدیل باشد اول می‌پرسد.</summary>
        public void AskQuit()
        {
            if (files.Active && MessageBox.Show("هنوز همه‌ی فایل‌های صوتی به متن تبدیل نشده‌اند. اگر خارج شوید، فایلی که وسط کار است و فایل‌های در نوبت تبدیل نمی‌شوند.\n\nخارج می‌شوید؟",
                    Edition.Name, MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No, MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign) != MessageBoxResult.Yes) return;
            Quit();
        }

        public void Quit()
        {
            mic.Stop();
            Tray(NIM_DELETE);
            Shutdown();
        }

        // ---------- پنجره‌ی اصلی ----------

        public void OpenMain()
        {
            if (main == null)
            {
                main = new MainWindow(this);
                main.Closed += delegate
                {
                    main = null;
                    if (micTest) MicTest(false);
                    if (!balloonShown) { balloonShown = true; Balloon(Edition.Name + " روشن می‌ماند", "برنامه کنار ساعت است. کلید " + settings.HotkeyText + " را بزنید و حرف بزنید."); }
                    After(2, Trim);
                };
            }
            main.Show();
            if (main.WindowState == WindowState.Minimized) main.WindowState = WindowState.Normal;
            main.Activate();
            if (!loaded && state == BarState.Idle) { engine.Preload(settings.Lang); loaded = true; lastUse = DateTime.UtcNow; }
        }

        void OpenMain(int page)
        {
            OpenMain();
            main.Go(page);
        }

        /// <summary>تنظیمی عوض شده است: ذخیره و اعمال کن.</summary>
        public void Apply(bool languageChanged)
        {
            if (Edition.FaOnly) settings.Lang = "fa";
            settings.Save();
            typer.Paste = settings.Paste;
            if (languageChanged) LangChanged();
            if (state == BarState.Idle && !bar.HasMessage) { if (settings.ShowBar) bar.Show(); else bar.Hide(); }
            Changed();
        }

        /// <summary>میکروفون را فقط برای دیدن بلندی صدا باز می‌کند؛ چیزی نوشته نمی‌شود.</summary>
        public void MicTest(bool on)
        {
            if (state != BarState.Idle) return;
            micTest = on;
            level = 0;
            if (on) mic.Start(settings.Mic);
            else mic.Stop();
            Changed();
        }

        // ---------- صدای شروع و پایان ----------

        void Beep(bool start)
        {
            if (!settings.Sounds || TestMode) return;
            const int Rate = 22050, Ms = 90;
            int n = Rate * Ms / 1000;
            MemoryStream m = new MemoryStream();
            BinaryWriter w = new BinaryWriter(m);
            w.Write(Encoding.ASCII.GetBytes("RIFF")); w.Write(36 + n * 2); w.Write(Encoding.ASCII.GetBytes("WAVEfmt "));
            w.Write(16); w.Write((short)1); w.Write((short)1); w.Write(Rate); w.Write(Rate * 2); w.Write((short)2); w.Write((short)16);
            w.Write(Encoding.ASCII.GetBytes("data")); w.Write(n * 2);
            double phase = 0;
            for (int i = 0; i < n; i++)
            {
                double t = (double)i / n;
                phase += 2 * Math.PI * (start ? 520 + 260 * t : 780 - 260 * t) / Rate;
                w.Write((short)(Math.Sin(phase) * Math.Sin(Math.PI * t) * 3500));
            }
            m.Position = 0;
            new SoundPlayer(m).Play();
        }
    }
}

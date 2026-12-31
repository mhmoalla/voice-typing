// فقط هنگام شنیدن: خبر می‌دهد که کاربر خودش کلیدی زده یا جایی کلیک کرده است.
// آن وقت مکان‌نما جابه‌جا شده و برنامه نباید متنِ نیمه‌کاره‌اش را پاک و اصلاح کند. این‌که چه کلیدی زده شده جایی نگه داشته نمی‌شود.
using System;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Threading;

namespace VoiceType
{
    class InputWatch
    {
        delegate IntPtr HookProc(int code, IntPtr w, IntPtr l);
        [StructLayout(LayoutKind.Sequential)]
        struct KEY { public int Vk, Scan, Flags, Time; public IntPtr Extra; }
        [StructLayout(LayoutKind.Sequential)]
        struct POINT { public int X, Y; }
        [StructLayout(LayoutKind.Sequential)]
        struct MOUSE { public POINT At; public int Data, Flags, Time; public IntPtr Extra; }

        [DllImport("user32.dll", SetLastError = true)] static extern IntPtr SetWindowsHookExW(int id, HookProc p, IntPtr module, uint thread);
        [DllImport("user32.dll")] static extern bool UnhookWindowsHookEx(IntPtr h);
        [DllImport("user32.dll")] static extern IntPtr CallNextHookEx(IntPtr h, int code, IntPtr w, IntPtr l);
        [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(POINT p);
        [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr h, uint what);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern IntPtr GetModuleHandleW(string name);

        const int WH_KEYBOARD_LL = 13, WH_MOUSE_LL = 14, WM_KEYDOWN = 0x100, WM_SYSKEYDOWN = 0x104, WM_LBUTTONDOWN = 0x201, WM_RBUTTONDOWN = 0x204, WM_MBUTTONDOWN = 0x207;
        const int VK_ESCAPE = 0x1B;

        readonly HookProc onKey, onMouse;
        Dispatcher loop;
        IntPtr keys, mouse;
        bool escDown;
        /// <summary>فقط برای آزمایش: چند کلید یا کلیک واقعاً از دست کاربر آمده است.</summary>
        internal volatile int Real;

        /// <summary>کلیدی که شنیدن را تمام می‌کند؛ زدنش دست بردن در متن حساب نمی‌شود.</summary>
        public volatile int HotkeyVk;
        /// <summary>پنجره‌های خود برنامه که کلیک رویشان مکان‌نما را جابه‌جا نمی‌کند.</summary>
        public IntPtr[] Mine = new IntPtr[0];

        /// <summary>از نخ دیگری و پیش از رسیدن کلید یا کلیک به برنامه‌ی مقصد صدا زده می‌شود.</summary>
        public event Action Touched = delegate { };
        /// <summary>Esc زده شد؛ خودِ کلید به برنامه‌ی مقصد نمی‌رسد تا کادر یا پنجره‌ای بسته نشود.</summary>
        public event Action Escaped = delegate { };

        public InputWatch() { onKey = Key; onMouse = Mouse; }

        public bool On
        {
            set
            {
                if (loop == null)
                {
                    if (!value) return;
                    ManualResetEvent ready = new ManualResetEvent(false);
                    Thread t = new Thread(delegate() { loop = Dispatcher.CurrentDispatcher; ready.Set(); Dispatcher.Run(); });
                    t.IsBackground = true;
                    t.Name = "input";
                    t.Priority = ThreadPriority.Highest; // کلید و موس کاربر معطل این نخ نشود
                    t.Start();
                    ready.WaitOne();
                }
                loop.BeginInvoke(new Action(delegate { Set(value); }));
            }
        }

        void Set(bool value)
        {
            if (value == (keys != IntPtr.Zero)) return;
            if (value)
            {
                IntPtr me = GetModuleHandleW(null);
                escDown = false;
                keys = SetWindowsHookExW(WH_KEYBOARD_LL, onKey, me, 0);
                mouse = SetWindowsHookExW(WH_MOUSE_LL, onMouse, me, 0);
            }
            else
            {
                UnhookWindowsHookEx(keys);
                UnhookWindowsHookEx(mouse);
                keys = mouse = IntPtr.Zero;
            }
        }

        IntPtr Key(int code, IntPtr w, IntPtr l)
        {
            if (code >= 0)
            {
                KEY k = (KEY)Marshal.PtrToStructure(l, typeof(KEY));
                bool down = (int)w == WM_KEYDOWN || (int)w == WM_SYSKEYDOWN;
                if ((k.Flags & 0x10) == 0) Real++;
                if (k.Extra != Typer.Mark)
                {
                    bool held = Typer.Down(0x11) || Typer.Down(0x12) || Typer.Down(0x10) || Typer.Down(0x5B) || Typer.Down(0x5C);
                    if (k.Vk == VK_ESCAPE && (down ? !held : escDown))
                    {
                        if (down && !escDown) Escaped();
                        escDown = down;
                        return (IntPtr)1;
                    }
                    if (down && !Quiet(k.Vk) && k.Vk != HotkeyVk) Touched();
                }
            }
            return CallNextHookEx(IntPtr.Zero, code, w, l);
        }

        // کلیدهایی که به‌تنهایی متن یا مکان‌نما را عوض نمی‌کنند: Shift و Ctrl و Alt و Win، قفل‌ها، عکس صفحه و صدا
        static bool Quiet(int vk)
        {
            return (vk >= 0x10 && vk <= 0x12) || (vk >= 0xA0 && vk <= 0xA5) || vk == 0x5B || vk == 0x5C || vk == 0x14 || vk == 0x90 || vk == 0x91 || vk == 0x2C || (vk >= 0xAD && vk <= 0xB7);
        }

        IntPtr Mouse(int code, IntPtr w, IntPtr l)
        {
            int m = (int)w;
            if (code >= 0 && (m == WM_LBUTTONDOWN || m == WM_RBUTTONDOWN || m == WM_MBUTTONDOWN))
            {
                MOUSE i = (MOUSE)Marshal.PtrToStructure(l, typeof(MOUSE));
                if ((i.Flags & 1) == 0) Real++;
                IntPtr at = GetAncestor(WindowFromPoint(i.At), 2);
                if (Array.IndexOf(Mine, at) < 0) Touched();
            }
            return CallNextHookEx(IntPtr.Zero, code, w, l);
        }
    }
}

// نوشتن متن در پنجره‌ی فعال، مستقل از زبان کیبورد
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;

namespace VoiceType
{
    class Typer
    {
        [StructLayout(LayoutKind.Sequential)]
        struct MOUSEINPUT { public int dx, dy; public uint data, flags, time; public IntPtr extra; }
        [StructLayout(LayoutKind.Sequential)]
        struct KEYBDINPUT { public ushort vk, scan; public uint flags, time; public IntPtr extra; }
        [StructLayout(LayoutKind.Explicit)]
        struct UNION { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }
        [StructLayout(LayoutKind.Sequential)]
        struct INPUT { public uint type; public UNION u; }

        [DllImport("user32.dll", SetLastError = true)] static extern uint SendInput(uint n, INPUT[] p, int size);
        [DllImport("user32.dll")] static extern short GetAsyncKeyState(int vk);
        [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
        [DllImport("kernel32.dll", SetLastError = true)] static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);
        [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
        [DllImport("advapi32.dll", SetLastError = true)] static extern bool OpenProcessToken(IntPtr p, uint access, out IntPtr token);

        const uint KEYUP = 2, UNICODE = 4;
        /// <summary>نشانه‌ی کلیدهایی که خود برنامه می‌زند، تا با کلیدهای کاربر اشتباه نشوند.</summary>
        public static readonly IntPtr Mark = new IntPtr(0x4D4F414C);
        const ushort VK_BACK = 0x08, VK_RETURN = 0x0D, VK_SHIFT = 0x10, VK_CONTROL = 0x11, VK_V = 0x56;

        struct Done { public int Length; public IntPtr Window; }

        readonly BlockingCollection<Action> queue = new BlockingCollection<Action>();
        readonly Stack<Done> done = new Stack<Done>(); // برای «پاکش کن»، چند بار پشت هم

        /// <summary>به‌جای تایپ حرف‌به‌حرف، متن با Ctrl+V چسبانده شود.</summary>
        public volatile bool Paste;

        /// <summary>متن نوشته نشد چون پنجره‌ی فعال با دسترسی مدیر باز شده است.</summary>
        public event Action Blocked = delegate { };

        public Typer()
        {
            Thread t = new Thread(delegate() { foreach (Action a in queue.GetConsumingEnumerable()) a(); });
            t.IsBackground = true;
            t.SetApartmentState(ApartmentState.STA); // کلیپ‌بورد ویندوز این را می‌خواهد
            t.Start();
        }

        /// <summary>یادِ «پاکش کن» را خالی می‌کند؛ اول هر بار شنیدن.</summary>
        public void Forget() { queue.Add(delegate { done.Clear(); }); }

        string shown = "";          // متنِ زنده‌ای که الان در کادر است و هنوز قطعی نشده؛ فقط در نخ همین کلاس
        volatile int generation;    // با هر دست بردنِ کاربر در متن یک شماره جلو می‌رود
        volatile int writes;

        public void Text(string s) { Write(s, ""); }

        /// <summary>
        /// متن قطعی را می‌نویسد و متن زنده را پشت سرش. متن زنده‌ی قبلی فقط همان‌قدر که عوض شده پاک و از نو نوشته می‌شود.
        /// </summary>
        public void Write(string final, string live)
        {
            int g = generation, n = ++writes; // فقط نخ اصلی این را زیاد می‌کند
            queue.Add(delegate
            {
                if (final.Length == 0 && n != writes) return; // متن زنده‌ی تازه‌تری در راه است
                WaitModifiers();
                if (g != generation) return; // کاربر مکان‌نما را جابه‌جا کرده؛ این متن دیگر جایی ندارد
                string want = final + live;
                if (want == shown) { shown = live; if (final.Length > 0) done.Push(new Done { Length = final.Length, Window = GetForegroundWindow() }); return; }
                IntPtr w = GetForegroundWindow();
                if (IsProtected(w)) { Blocked(); return; }
                if (!Paste || shown.Length > 0 || live.Length > 0 || !PasteText(want))
                {
                    int same = Common(shown, want);
                    List<INPUT> l = new List<INPUT>();
                    for (int i = same; i < shown.Length; i++) { l.Add(Key(VK_BACK, 0)); l.Add(Key(VK_BACK, KEYUP)); }
                    for (int i = same; i < want.Length; i++) { l.Add(Uni(want[i], 0)); l.Add(Uni(want[i], KEYUP)); }
                    if (!Send(l, g)) { shown = ""; return; }
                }
                shown = live;
                if (final.Length > 0) done.Push(new Done { Length = final.Length, Window = w });
            });
        }

        /// <summary>از همین لحظه چیزی پاک نمی‌شود: کاربر کلیدی زده یا جای دیگری رفته. از هر نخی می‌شود صدا زد.</summary>
        public void Break()
        {
            Interlocked.Increment(ref generation);
            queue.Add(delegate { shown = ""; done.Clear(); });
        }

        /// <summary>چند حرف اول دو متن یکی است.</summary>
        internal static int Common(string a, string b)
        {
            int n = 0;
            while (n < a.Length && n < b.Length && a[n] == b[n]) n++;
            if (n == a.Length) return n; // فقط ادامه‌ی متن است؛ چیزی پاک نمی‌شود
            // حرف را از نیم‌فاصله یا اعرابِ چسبیده‌اش جدا نکن
            while (n > 0 && (Sticks(a[n]) || (n < b.Length && Sticks(b[n])))) n--;
            return n;
        }

        static bool Sticks(char c) { return c == '\u200c' || c == '\u200d' || (c >= '\u064B' && c <= '\u065F') || c == '\u0670' || char.IsLowSurrogate(c); }

        /// <summary>Shift+Enter: در برنامه‌های چت به‌جای فرستادن پیام، خط تازه باز می‌کند.</summary>
        public void NewLine(int count)
        {
            queue.Add(delegate
            {
                WaitModifiers();
                List<INPUT> l = new List<INPUT>();
                for (int i = 0; i < count; i++)
                {
                    l.Add(Key(VK_SHIFT, 0)); l.Add(Key(VK_RETURN, 0));
                    l.Add(Key(VK_RETURN, KEYUP)); l.Add(Key(VK_SHIFT, KEYUP));
                }
                Send(l);
                done.Push(new Done { Length = count, Window = GetForegroundWindow() });
            });
        }

        /// <summary>کلید Enter؛ برای فرستادن پیام.</summary>
        public void Enter()
        {
            queue.Add(delegate
            {
                WaitModifiers();
                List<INPUT> l = new List<INPUT>();
                l.Add(Key(VK_RETURN, 0)); l.Add(Key(VK_RETURN, KEYUP));
                Send(l);
                done.Clear(); // پیام رفته است؛ چیزی برای پاک کردن نمانده
            });
        }

        /// <summary>آخرین تکه‌ی نوشته‌شده را پاک می‌کند، فقط اگر هنوز همان پنجره فعال باشد.</summary>
        public void Undo()
        {
            queue.Add(delegate
            {
                WaitModifiers();
                if (done.Count == 0) return;
                Done d = done.Pop();
                if (GetForegroundWindow() != d.Window) { done.Clear(); return; }
                List<INPUT> l = new List<INPUT>();
                for (int i = 0; i < d.Length; i++) { l.Add(Key(VK_BACK, 0)); l.Add(Key(VK_BACK, KEYUP)); }
                Send(l);
            });
        }

        // ---------- چسباندن ----------

        bool PasteText(string s)
        {
            IDataObject before = Snapshot();
            DataObject mine = new DataObject();
            mine.SetData(DataFormats.UnicodeText, s);
            // این نشانه به ویندوز می‌گوید متن را در «تاریخچه‌ی کلیپ‌بورد» و همگام‌سازی ابری نگه ندارد
            mine.SetData("ExcludeClipboardContentFromMonitorProcessing", new MemoryStream(new byte[] { 1, 0, 0, 0 }));
            if (!Put(mine)) return false;
            List<INPUT> l = new List<INPUT>();
            l.Add(Key(VK_CONTROL, 0)); l.Add(Key(VK_V, 0)); l.Add(Key(VK_V, KEYUP)); l.Add(Key(VK_CONTROL, KEYUP));
            Send(l);
            Thread.Sleep(350); // برنامه‌ی مقصد فرصت کند متن را بردارد
            if (before != null) Put(before);
            else try { Clipboard.Clear(); } catch (ExternalException) { }
            return true;
        }

        /// <summary>چیزی که کاربر خودش کپی کرده بود را نگه می‌دارد تا بعد برگردانده شود.</summary>
        static IDataObject Snapshot()
        {
            try
            {
                IDataObject now = Clipboard.GetDataObject();
                if (now == null) return null;
                DataObject keep = new DataObject();
                bool any = false;
                foreach (string f in new[] { DataFormats.UnicodeText, DataFormats.Rtf, DataFormats.Html, DataFormats.FileDrop, DataFormats.Bitmap })
                {
                    try
                    {
                        if (!now.GetDataPresent(f)) continue;
                        object d = now.GetData(f);
                        if (d != null) { keep.SetData(f, d); any = true; }
                    }
                    catch (ExternalException) { }
                    catch (OutOfMemoryException) { }
                }
                return any ? keep : null;
            }
            catch (ExternalException) { return null; }
        }

        static bool Put(IDataObject d)
        {
            for (int i = 0; i < 8; i++)
            {
                try { Clipboard.SetDataObject(d, true); return true; }
                catch (ExternalException) { Thread.Sleep(30); } // برنامه‌ی دیگری همین لحظه کلیپ‌بورد را باز کرده
            }
            return false;
        }

        // ---------- کلیدها ----------

        // تا کاربر Ctrl و Alt و... را نگه داشته، حروف به‌جای متن تبدیل به میانبر می‌شوند
        static void WaitModifiers()
        {
            while (Down(0x10) || Down(0x11) || Down(0x12) || Down(0x5B) || Down(0x5C)) Thread.Sleep(15);
        }

        public static bool Down(int vk) { return (GetAsyncKeyState(vk) & 0x8000) != 0; }

        /// <summary>از آخرین باری که پرسیده شد، این کلید زده شده است یا نه.</summary>
        public static bool Pressed(int vk) { return (GetAsyncKeyState(vk) & 0x8001) != 0; }

        static void Send(List<INPUT> l) { foreach (INPUT[] a in Batches(l)) { SendInput((uint)a.Length, a, Marshal.SizeOf(typeof(INPUT))); Thread.Sleep(8); } }

        /// <summary>اگر وسط کار کاربر دست به متن ببرد، بقیه فرستاده نمی‌شود.</summary>
        bool Send(List<INPUT> l, int g)
        {
            foreach (INPUT[] a in Batches(l))
            {
                if (g != generation) return false;
                SendInput((uint)a.Length, a, Marshal.SizeOf(typeof(INPUT)));
                Thread.Sleep(8);
            }
            return true;
        }

        static IEnumerable<INPUT[]> Batches(List<INPUT> l)
        {
            const int Batch = 40;
            for (int i = 0; i < l.Count; i += Batch) yield return l.GetRange(i, Math.Min(Batch, l.Count - i)).ToArray();
        }

        static INPUT Uni(char c, uint flags)
        {
            INPUT i = new INPUT(); i.type = 1; i.u.ki.scan = c; i.u.ki.flags = UNICODE | flags; i.u.ki.extra = Mark; return i;
        }

        static INPUT Key(ushort vk, uint flags)
        {
            INPUT i = new INPUT(); i.type = 1; i.u.ki.vk = vk; i.u.ki.flags = flags; i.u.ki.extra = Mark; return i;
        }

        // ویندوز بی‌صدا جلوی تایپ در برنامه‌های «Run as administrator» را می‌گیرد
        static bool IsProtected(IntPtr w)
        {
            uint pid;
            if (w == IntPtr.Zero || GetWindowThreadProcessId(w, out pid) == 0) return false;
            IntPtr p = OpenProcess(0x1000, false, pid);
            if (p == IntPtr.Zero) return Marshal.GetLastWin32Error() == 5;
            IntPtr t;
            bool ok = OpenProcessToken(p, 8, out t);
            bool denied = !ok && Marshal.GetLastWin32Error() == 5;
            if (ok) CloseHandle(t);
            CloseHandle(p);
            return denied;
        }
    }
}

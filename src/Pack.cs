// چیزهایی که برنامه لازم دارد (موتور، مدل، قلم) یا داخل خود فایل exe است یا در پوشه‌های کنارش.
// در حالت یک‌فایلی مدل‌ها مستقیم از داخل exe خوانده می‌شوند؛ فقط موتور و قلم، که ویندوز از روی دیسک می‌خواهد، یک بار باز می‌شوند.
using System;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;

namespace VoiceType
{
    static class Pack
    {
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern IntPtr LoadLibraryExW(string file, IntPtr zero, uint flags);

        static readonly Assembly me = Assembly.GetExecutingAssembly();
        /// <summary>همه‌چیز داخل همین یک فایل است.</summary>
        public static readonly bool Single = me.GetManifestResourceInfo("models/fa.tzf") != null;
        /// <summary>پوشه‌ی این برنامه در بخش داده‌های کاربر.</summary>
        public static readonly string UserDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), Edition.Id);
        public static readonly string Fonts = Path.Combine(Single ? Path.Combine(UserDir, "files") : AppDomain.CurrentDomain.BaseDirectory, "fonts");
        /// <summary>پوشه‌ی مدل‌ها وقتی داخل exe نیستند.</summary>
        public static string Models = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "models");

        /// <summary>پیش از هر کاری صدا زده می‌شود. اگر فایل‌ها از قبل باز شده و سالم باشند چیزی نوشته نمی‌شود.</summary>
        public static void Open()
        {
            if (!Single) return;
            const string mark = "files/";
            foreach (string name in me.GetManifestResourceNames())
            {
                if (!name.StartsWith(mark, StringComparison.Ordinal)) continue;
                string to = Path.Combine(UserDir, name.Replace('/', Path.DirectorySeparatorChar));
                byte[] want = Bytes(name);
                if (Same(to, want)) continue;
                Directory.CreateDirectory(Path.GetDirectoryName(to));
                string fresh = to + ".new";
                File.WriteAllBytes(fresh, want);
                if (File.Exists(to)) File.Delete(to);
                File.Move(fresh, to);
            }
            string dll = Path.Combine(UserDir, "files", "tinyasr.dll");
            // با نشانی کامل بار می‌شود؛ بعد از این، نام خالیِ tinyasr.dll همین را پیدا می‌کند
            if (LoadLibraryExW(dll, IntPtr.Zero, 8) == IntPtr.Zero) throw new IOException("موتور گفتار باز نشد (کد " + Marshal.GetLastWin32Error() + ").");
        }

        static byte[] Bytes(string name)
        {
            using (Stream s = me.GetManifestResourceStream(name))
            {
                byte[] b = new byte[s.Length];
                int at = 0, r;
                while (at < b.Length && (r = s.Read(b, at, b.Length - at)) > 0) at += r;
                return b;
            }
        }

        static bool Same(string file, byte[] want)
        {
            FileInfo i = new FileInfo(file);
            if (!i.Exists || i.Length != want.Length) return false;
            byte[] have = File.ReadAllBytes(file);
            for (int k = 0; k < want.Length; k++) if (have[k] != want[k]) return false;
            return true;
        }

        /// <summary>مدل یک زبان را بار می‌کند؛ آزاد کردنش با صدازننده است.</summary>
        public static IntPtr Model(string lang)
        {
            byte[] err = new byte[512];
            IntPtr m = Single ? FromExe(lang, err) : FromFiles(lang, err);
            if (m == IntPtr.Zero) throw new Exception("مدل بارگذاری نشد: " + Native.FromUtf8(err));
            // اندازه‌گیری نشان داد بیشتر از نصف هسته‌ها فقط پردازنده می‌سوزاند و سریع‌تر نمی‌شود
            Native.tinyasr_set_threads(m, (uint)Math.Max(1, Math.Min(4, Environment.ProcessorCount / 2)));
            return m;
        }

        static unsafe IntPtr FromExe(string lang, byte[] err)
        {
            string name = "models/" + (lang == "fa" ? "fa.tzf" : "en-fa.tzf");
            // این حافظه همان فایل exe است که ویندوز نگاشته؛ رونوشت جدا ساخته نمی‌شود
            using (UnmanagedMemoryStream asr = (UnmanagedMemoryStream)me.GetManifestResourceStream(name))
            using (UnmanagedMemoryStream vad = (UnmanagedMemoryStream)me.GetManifestResourceStream("models/silero_vad.onnx"))
                return Native.tinyasr_load((IntPtr)asr.PositionPointer, (UIntPtr)(ulong)asr.Length, (IntPtr)vad.PositionPointer, (UIntPtr)(ulong)vad.Length, err, (UIntPtr)(uint)err.Length);
        }

        static IntPtr FromFiles(string lang, byte[] err)
        {
            string file = Path.Combine(Models, lang == "fa" ? "fa.tzf" : "en-fa.tzf");
            // اگر fa.tzf نبود، فایل دوزبانه هم فارسی را بلد است
            if (lang == "fa" && !File.Exists(file)) file = Path.Combine(Models, "en-fa.tzf");
            string vad = Path.Combine(Models, "silero_vad.onnx");
            if (!File.Exists(file) || !File.Exists(vad))
                throw new Exception("فایل مدل پیدا نشد. پوشه‌ی models باید کنار برنامه باشد.");
            return Native.tinyasr_load_file(Native.Utf8(file), Native.Utf8(vad), err, (UIntPtr)(uint)err.Length);
        }
    }
}

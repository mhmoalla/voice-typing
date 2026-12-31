// تنظیمات کاربر در settings.txt: کنار خود برنامه، یا در نسخه‌ی یک‌فایلی در پوشه‌ی داده‌های کاربر
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using System.Windows.Input;
using Microsoft.Win32;

namespace VoiceType
{
    class Settings
    {
        public string Lang = "fa";
        public string Mic = "";
        public ModifierKeys Mods = ModifierKeys.Control | ModifierKeys.Alt;
        public Key Key = Key.Space;
        /// <summary>کلیدی که کاربر انتخاب کرده ولی این بار دست برنامه‌ی دیگری بود. در فایل همین می‌ماند تا دفعه‌ی بعد دوباره امتحان شود.</summary>
        public ModifierKeys? WantMods;
        public Key? WantKey;
        /// <summary>smart: یک بار بزن یا نگه دار. toggle: فقط زدن. hold: فقط نگه داشتن.</summary>
        public string Mode = "smart";
        public string Words = "";
        public int AutoStop = 60;      // ثانیه‌ی سکوت؛ صفر یعنی هرگز
        public bool ShowBar = false;   // نوار شناور همیشه روی صفحه
        public bool FieldIcon = true;  // آیکون کوچک بالای محل تایپ
        public bool Sounds = true;
        public bool Commands = true;
        public bool LatinDigits = false;
        public bool Paste = false;     // نوشتن از راه چسباندن
        public bool LowCpu = false;    // حالت سبک برای کامپیوترهای قدیمی
        public bool Welcomed = false;  // پنجره‌ی خوش‌آمد یک بار دیده شده
        public double BarX = double.NaN, BarY = double.NaN; // وسطِ پایین نوار

        static string dir;

        /// <summary>پوشه‌ی برنامه؛ اگر نوشتن در آن ممکن نباشد (مثل Program Files)، پوشه‌ی کاربر.</summary>
        public static string Dir
        {
            get
            {
                if (dir != null) return dir;
                string b = AppDomain.CurrentDomain.BaseDirectory;
                if (Pack.Single)
                {
                    // کنار فایل برنامه چیزی ساخته نمی‌شود
                    dir = Pack.UserDir;
                    try
                    {
                        Directory.CreateDirectory(dir);
                        // تنظیماتِ نسخه‌ی چندفایلیِ قبلی یک بار به جای تازه منتقل می‌شود
                        string old = Path.Combine(b, "settings.txt"), now = Path.Combine(dir, "settings.txt");
                        if (File.Exists(old) && !File.Exists(now) && File.ReadAllText(old).StartsWith("lang=")) File.Move(old, now);
                    }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                    return dir;
                }
                if (Writable(b)) return dir = b;
                dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), Edition.Id);
                try { Directory.CreateDirectory(dir); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
                return dir;
            }
        }

        static bool Writable(string d)
        {
            try
            {
                string f = Path.Combine(d, "settings.txt");
                using (new FileStream(f, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.ReadWrite)) { }
                return true;
            }
            catch (IOException) { return false; }
            catch (UnauthorizedAccessException) { return false; }
        }

        static string FilePath { get { return Path.Combine(Dir, "settings.txt"); } }

        public static Settings Load()
        {
            Settings s = new Settings();
            try
            {
                Dictionary<string, string> d = new Dictionary<string, string>();
                if (File.Exists(FilePath))
                    foreach (string line in File.ReadAllLines(FilePath, Encoding.UTF8))
                    {
                        int i = line.IndexOf('=');
                        if (i > 0) d[line.Substring(0, i)] = line.Substring(i + 1);
                    }
                string v; int n; double x; ModifierKeys m; Key k;
                if (d.TryGetValue("lang", out v) && (v == "fa" || v == "en")) s.Lang = v;
                if (d.TryGetValue("mic", out v)) s.Mic = v;
                if (d.TryGetValue("mods", out v) && Enum.TryParse(v, out m)) s.Mods = m;
                if (d.TryGetValue("key", out v) && Enum.TryParse(v, out k)) s.Key = k;
                if (d.TryGetValue("hold", out v) && v == "1") s.Mode = "hold"; // تنظیم نسخه‌ی قبلی
                if (d.TryGetValue("mode", out v) && (v == "smart" || v == "toggle" || v == "hold")) s.Mode = v;
                if (d.TryGetValue("words", out v)) s.Words = v.Replace("\\n", "\n");
                if (d.TryGetValue("autostop", out v) && int.TryParse(v, out n)) s.AutoStop = n;
                if (d.TryGetValue("showbar", out v)) s.ShowBar = v == "1";
                if (d.TryGetValue("fieldicon", out v)) s.FieldIcon = v == "1";
                if (d.TryGetValue("sounds", out v)) s.Sounds = v == "1";
                if (d.TryGetValue("commands", out v)) s.Commands = v == "1";
                if (d.TryGetValue("latindigits", out v)) s.LatinDigits = v == "1";
                if (d.TryGetValue("paste", out v)) s.Paste = v == "1";
                if (d.TryGetValue("lowcpu", out v)) s.LowCpu = v == "1";
                if (d.TryGetValue("welcomed", out v)) s.Welcomed = v == "1";
                if (d.TryGetValue("barx", out v) && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out x)) s.BarX = x;
                if (d.TryGetValue("bary", out v) && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out x)) s.BarY = x;
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            if (Edition.FaOnly) s.Lang = "fa";
            return s;
        }

        public void Save()
        {
            string[] l =
            {
                "lang=" + Lang, "mic=" + Mic, "mods=" + (int)(WantMods ?? Mods), "key=" + (WantKey ?? Key), "mode=" + Mode,
                "words=" + Words.Replace("\r", "").Replace("\n", "\\n"), "autostop=" + AutoStop,
                "showbar=" + B(ShowBar), "fieldicon=" + B(FieldIcon), "sounds=" + B(Sounds), "commands=" + B(Commands),
                "latindigits=" + B(LatinDigits), "paste=" + B(Paste), "lowcpu=" + B(LowCpu), "welcomed=" + B(Welcomed),
                "barx=" + BarX.ToString(CultureInfo.InvariantCulture), "bary=" + BarY.ToString(CultureInfo.InvariantCulture)
            };
            try { File.WriteAllLines(FilePath, l, new UTF8Encoding(false)); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }

        static string B(bool b) { return b ? "1" : "0"; }

        public string HotkeyText { get { return KeyName(Mods, Key); } }

        public static string KeyName(ModifierKeys m, Key k)
        {
            return string.Join(" + ", KeyParts(m, k));
        }

        public static List<string> KeyParts(ModifierKeys m, Key k)
        {
            List<string> l = new List<string>();
            if ((m & ModifierKeys.Control) != 0) l.Add("Ctrl");
            if ((m & ModifierKeys.Alt) != 0) l.Add("Alt");
            if ((m & ModifierKeys.Shift) != 0) l.Add("Shift");
            if ((m & ModifierKeys.Windows) != 0) l.Add("Win");
            string n = k.ToString();
            if (n.Length == 2 && n[0] == 'D' && char.IsDigit(n[1])) n = n.Substring(1);
            l.Add(n);
            return l;
        }

        // ---- اجرا با روشن شدن ویندوز ----
        const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

        public static bool RunAtStartup
        {
            get
            {
                using (RegistryKey k = Registry.CurrentUser.OpenSubKey(RunKey))
                    return k != null && k.GetValue(Edition.Id) != null;
            }
            set
            {
                using (RegistryKey k = Registry.CurrentUser.CreateSubKey(RunKey))
                {
                    // ‎--background یعنی بی‌صدا کنار ساعت بنشین و پنجره باز نکن
                    if (value) k.SetValue(Edition.Id, "\"" + System.Reflection.Assembly.GetExecutingAssembly().Location + "\" --background");
                    else k.DeleteValue(Edition.Id, false);
                }
            }
        }
    }
}

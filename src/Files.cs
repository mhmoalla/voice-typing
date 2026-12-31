// تبدیل فایل‌های صوتی به متن: یکی‌یکی و به نوبت؛ متن هر فایل کنار خودش ذخیره می‌شود
using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace VoiceType
{
    enum JobState { Waiting, Working, Done, Failed }

    class FileJob
    {
        public string File;
        public string Name { get { return Path.GetFileName(File); } }
        public volatile JobState State;
        /// <summary>چند ثانیه از صدا تبدیل شده، کل صدا چند ثانیه است (صفر یعنی معلوم نیست) و حدوداً چند ثانیه کار مانده.</summary>
        public double At, Length, Left;
        /// <summary>علت خطا، یا نکته‌ای که کاربر باید بداند.</summary>
        public string Note = "";
        /// <summary>فایل متنی که ساخته شد.</summary>
        public string Result = "";
        public string Text = "";
        internal volatile bool Stop;
    }

    /// <summary>تنظیم‌هایی که متن فایل‌ها با آن ساخته می‌شود.</summary>
    class FileOptions
    {
        public string Lang = "fa", Words = "";
        public bool LatinDigits;
    }

    class FileQueue
    {
        [DllImport("kernel32.dll")] static extern uint SetThreadExecutionState(uint flags);
        const uint Continuous = 0x80000000, SystemRequired = 1;

        readonly List<FileJob> jobs = new List<FileJob>();
        bool running;
        /// <summary>وقتی کاربر دارد حرف می‌زند، تبدیل فایل صبر می‌کند تا تایپ زنده کند نشود.</summary>
        public volatile bool Hold;
        public Func<FileOptions> Options = delegate { return new FileOptions(); };
        /// <summary>فهرست یا وضعیت یکی از فایل‌ها عوض شد. از نخ دیگری هم صدا زده می‌شود.</summary>
        public event Action Changed = delegate { };
        /// <summary>نوبت همه‌ی فایل‌ها تمام شد: چند تا درست، چند تا ناموفق.</summary>
        public event Action<int, int> AllDone = delegate { };

#if DEVTEST
        internal void DevSet(params FileJob[] list) { lock (jobs) { jobs.Clear(); jobs.AddRange(list); } Changed(); }
#endif
        public FileJob[] Jobs { get { lock (jobs) return jobs.ToArray(); } }
        public bool Active { get { lock (jobs) return running; } }

        /// <summary>فایل‌ها (یا پوشه‌ها) را ته صف می‌گذارد؛ می‌گوید چند تا اضافه شد.</summary>
        public int Add(IEnumerable<string> paths)
        {
            List<string> all = new List<string>();
            foreach (string p in paths)
            {
                if (!Directory.Exists(p)) { all.Add(p); continue; }
                try
                {
                    string[] inside = Directory.GetFiles(p);
                    Array.Sort(inside, StringComparer.CurrentCultureIgnoreCase);
                    foreach (string f in inside) if (Known(f)) all.Add(f);
                }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
            int n = 0;
            lock (jobs)
                foreach (string f in all)
                {
                    if (jobs.Exists(delegate(FileJob j) { return j.State != JobState.Failed && string.Equals(j.File, f, StringComparison.OrdinalIgnoreCase); })) continue;
                    jobs.RemoveAll(delegate(FileJob j) { return j.State == JobState.Failed && string.Equals(j.File, f, StringComparison.OrdinalIgnoreCase); });
                    jobs.Add(new FileJob { File = f });
                    n++;
                }
            if (n > 0) Go();
            Changed();
            return n;
        }

        static bool Known(string f) { return Array.IndexOf(AudioFile.Extensions, Path.GetExtension(f).ToLowerInvariant()) >= 0; }

        /// <summary>از فهرست برمی‌دارد؛ اگر وسط کار باشد همان‌جا رها می‌شود و چیزی ذخیره نمی‌شود.</summary>
        public void Remove(FileJob j)
        {
            j.Stop = true;
            lock (jobs) jobs.Remove(j);
            Changed();
        }

        public void Clear()
        {
            lock (jobs)
            {
                foreach (FileJob j in jobs) j.Stop = true;
                jobs.Clear();
            }
            Changed();
        }

        public void Retry(FileJob j)
        {
            j.Note = "";
            j.At = j.Left = 0;
            j.State = JobState.Waiting;
            Go();
            Changed();
        }

        void Go()
        {
            lock (jobs)
            {
                if (running) return;
                running = true;
            }
            Thread t = new Thread(Run);
            t.IsBackground = true;
            t.Name = "files";
            t.Priority = ThreadPriority.BelowNormal; // کارهای دیگر کاربر کند نشود
            t.Start();
        }

        void Run()
        {
            IntPtr model = IntPtr.Zero;
            string lang = null;
            int good = 0, bad = 0;
            // کامپیوتر وسط کار خودش نخوابد
            SetThreadExecutionState(Continuous | SystemRequired);
            try
            {
                while (true)
                {
                    FileJob j;
                    lock (jobs)
                    {
                        j = jobs.Find(delegate(FileJob x) { return x.State == JobState.Waiting; });
                        if (j == null) { running = false; break; }
                        j.State = JobState.Working;
                    }
                    Changed();
                    try
                    {
                        FileOptions o = Options();
                        if (model == IntPtr.Zero || lang != o.Lang)
                        {
                            if (model != IntPtr.Zero) Native.tinyasr_free(model);
                            model = IntPtr.Zero;
                            model = Pack.Model(o.Lang);
                            lang = o.Lang;
                        }
                        string text = Convert(model, j, o);
                        if (text == null) continue; // کاربر از فهرست برداشت
                        if (text.Length == 0) throw new AudioException("در این فایل حرفی شنیده نشد.");
                        j.Text = text;
                        Save(j);
                        j.State = JobState.Done;
                        good++;
                    }
                    catch (Exception e)
                    {
                        if (!(e is AudioException)) Log.Write(e);
                        else if (e.InnerException != null) Log.Write(e.InnerException);
                        j.Note = e.Message;
                        j.State = JobState.Failed;
                        bad++;
                    }
                    Changed();
                }
            }
            finally
            {
                if (model != IntPtr.Zero) Native.tinyasr_free(model);
                SetThreadExecutionState(Continuous);
            }
            Changed();
            if (good + bad > 0) AllDone(good, bad);
        }

        /// <summary>متن کامل یک فایل؛ null یعنی کاربر وسط کار منصرف شد.</summary>
        string Convert(IntPtr model, FileJob j, FileOptions o)
        {
            byte[] err = new byte[512];
            using (AudioFile audio = new AudioFile(j.File))
            {
                j.Length = audio.Duration;
                IntPtr f = Native.tinyasr_file_new(model, Native.Utf8(o.Lang), 0, err, (UIntPtr)(uint)err.Length);
                if (f == IntPtr.Zero) throw new Exception(Native.FromUtf8(err));
                try
                {
                    if (!string.IsNullOrWhiteSpace(o.Words)) Native.tinyasr_file_set_context(f, Native.Utf8(o.Words), null, null, 0f);
                    Paragraphs text = new Paragraphs(o);
                    Refill refill = new Refill(model, o.Lang, o.Words, 1.2, 0.5);
                    Stopwatch work = Stopwatch.StartNew();
                    while (true)
                    {
                        if (j.Stop) return null;
                        float[] pcm = audio.Read();
                        if (pcm == null) Native.tinyasr_file_finish(f);
                        else if (pcm.Length == 0) continue;
                        else
                        {
                            refill.Hear(pcm);
                            Native.tinyasr_file_push(f, pcm, (UIntPtr)(uint)pcm.Length);
                        }
                        IntPtr json;
                        while ((json = Native.tinyasr_file_next(f)) != IntPtr.Zero)
                        {
                            List<Word> words = Word.List(Json.Parse(Native.FromUtf8(json)));
                            j.At = Math.Max(j.At, Native.tinyasr_file_position(f));
                            text.Add(refill.Fix(words, refill.Quiet(j.At) > 40 ? j.At - 1 : -1));
                            if (j.Length > 0 && j.At > 0 && work.Elapsed.TotalSeconds > 4)
                                j.Left = Math.Max(1, work.Elapsed.TotalSeconds / j.At * (j.Length - j.At));
                            if (j.Stop) return null;
                            if (Hold)
                            {
                                work.Stop();
                                while (Hold && !j.Stop) Thread.Sleep(150);
                                work.Start();
                            }
                        }
                        if (pcm == null)
                        {
                            text.Add(refill.Fix(new List<Word>(), refill.Heard));
                            return text.ToString();
                        }
                    }
                }
                finally { Native.tinyasr_file_free(f); }
            }
        }

        /// <summary>متن را با همان نام کنار فایل صوتی می‌گذارد. فایلی که از قبل هست هیچ‌وقت عوض نمی‌شود.</summary>
        static void Save(FileJob j)
        {
            try { j.Result = Write(Path.GetDirectoryName(j.File), j); }
            catch (Exception e)
            {
                if (!(e is IOException) && !(e is UnauthorizedAccessException)) throw;
                // مثلاً فایل روی سی‌دی یا پوشه‌ی فقط‌خواندنی است
                j.Result = Write(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), j);
                j.Note = "کنار فایل اجازه‌ی نوشتن نبود؛ متن در پوشه‌ی «اسناد» (Documents) ذخیره شد.";
            }
        }

        static string Write(string dir, FileJob j)
        {
            string name = Path.GetFileNameWithoutExtension(j.File);
            byte[] body = new UTF8Encoding(true).GetPreamble();
            byte[] text = Encoding.UTF8.GetBytes(j.Text + "\r\n");
            for (int i = 1; ; i++)
            {
                string to = Path.Combine(dir, name + (i == 1 ? "" : " (" + i + ")") + ".txt");
                if (File.Exists(to)) continue;
                using (FileStream s = new FileStream(to, FileMode.CreateNew, FileAccess.Write))
                {
                    s.Write(body, 0, body.Length);
                    s.Write(text, 0, text.Length);
                }
                return to;
            }
        }
    }

    /// <summary>کلمه‌ها را به جمله و بند تبدیل می‌کند: مکثِ بلندِ گوینده یعنی بند تازه.</summary>
    class Paragraphs
    {
        const double Pause = 1.6, ShortPause = 0.7;
        const int Enough = 4, TooMany = 8;
        readonly FileOptions options;
        readonly StringBuilder all = new StringBuilder(), now = new StringBuilder();
        double end = -1;
        int sentences;

        public Paragraphs(FileOptions o) { options = o; }

        public void Add(List<Word> words)
        {
            foreach (Word w in words)
            {
                if (now.Length > 0 && !w.Glued)
                {
                    char last = now[now.Length - 1];
                    bool closed = last == '.' || last == '!' || last == '?' || last == '؟' || last == '…';
                    if (closed) sentences++;
                    double gap = w.Start - end;
                    if (closed ? gap >= Pause || sentences >= TooMany || (sentences >= Enough && gap >= ShortPause) : gap >= Pause * 3) Close();
                    else now.Append(' ');
                }
                now.Append(w.Text);
                end = w.End;
            }
        }

        void Close()
        {
            string t = TextFix.Clean(now.ToString(), options.Lang, options.LatinDigits);
            if (t.Length > 0)
            {
                if (all.Length > 0) all.Append("\r\n\r\n");
                all.Append(t);
            }
            now.Length = 0;
            sentences = 0;
        }

        public override string ToString()
        {
            Close();
            return all.ToString();
        }
    }
}

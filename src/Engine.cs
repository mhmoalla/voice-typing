// موتور تشخیص گفتار: پل بین برنامه و کتابخانه‌ی tinyasr.dll
using System;
using System.Collections;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace VoiceType
{
    static class Native
    {
        const string Dll = "tinyasr.dll";
        const CallingConvention C = CallingConvention.Cdecl;

        [UnmanagedFunctionPointer(C)]
        public delegate double ClockFn();

        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_load_file(byte[] asrPath, byte[] vadPath, byte[] err, UIntPtr errLen);
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_load(IntPtr asr, UIntPtr asrLen, IntPtr vad, UIntPtr vadLen, byte[] err, UIntPtr errLen);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_set_threads(IntPtr m, uint threads);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_free(IntPtr m);
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_session_new(IntPtr m, byte[] lang, IntPtr clock, uint beam, int lowCpu, byte[] err, UIntPtr errLen);
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_session_push(IntPtr s, float[] pcm, UIntPtr n);
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_session_finish(IntPtr s);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_session_set_context(IntPtr s, byte[] title, byte[] description, byte[] caption, float score);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_session_free(IntPtr s);
        // تبدیل فایل: صدا داده می‌شود، بعد next تا وقتی صفر برگرداند
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_file_new(IntPtr m, byte[] lang, uint beam, byte[] err, UIntPtr errLen);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_file_set_context(IntPtr f, byte[] title, byte[] description, byte[] caption, float score);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_file_push(IntPtr f, float[] pcm, UIntPtr n);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_file_finish(IntPtr f);
        [DllImport(Dll, CallingConvention = C)]
        public static extern IntPtr tinyasr_file_next(IntPtr f);
        [DllImport(Dll, CallingConvention = C)]
        public static extern float tinyasr_file_position(IntPtr f);
        [DllImport(Dll, CallingConvention = C)]
        public static extern void tinyasr_file_free(IntPtr f);

        public static byte[] Utf8(string s)
        {
            return Encoding.UTF8.GetBytes((s ?? "") + "\0");
        }

        public static string FromUtf8(IntPtr p)
        {
            if (p == IntPtr.Zero) return "";
            int n = 0;
            while (Marshal.ReadByte(p, n) != 0) n++;
            byte[] b = new byte[n];
            Marshal.Copy(p, b, 0, n);
            return Encoding.UTF8.GetString(b);
        }

        public static string FromUtf8(byte[] b)
        {
            int n = Array.IndexOf(b, (byte)0);
            return Encoding.UTF8.GetString(b, 0, n < 0 ? b.Length : n);
        }
    }

    /// <summary>همه‌ی کار مدل روی یک نخ جداست؛ رویدادها هم از همان نخ صدا زده می‌شوند.</summary>
    class Engine
    {
        class StartCmd { public int Id; public string Lang; public string Words; public bool LowCpu; }
        class StopCmd { }
        class UnloadCmd { }

        // ساعتی که موتور با آن می‌فهمد از صحبت عقب افتاده یا نه و خودش را سبک‌تر می‌کند
        static readonly Native.ClockFn clock = delegate { return Stopwatch.GetTimestamp() / (double)Stopwatch.Frequency; };
        static readonly IntPtr clockPtr = Marshal.GetFunctionPointerForDelegate(clock);

        readonly BlockingCollection<object> queue = new BlockingCollection<object>();
        readonly Dictionary<string, IntPtr> models = new Dictionary<string, IntPtr>();
        IntPtr session = IntPtr.Zero;
        int sessionId;
        Refill refill;   // جاهایی را که مدل رد کرده دوباره می‌شنود
        long waiting; // نمونه‌های صدایی که هنوز پردازش نشده‌اند

        public event Action<int, string> Partial = delegate { };
        public event Action<int, string> Committed = delegate { };
        public event Action<int> Finished = delegate { };
        public event Action<int, string> Failed = delegate { };
        /// <summary>مدل دارد از روی دیسک خوانده می‌شود (true) یا آماده‌ی شنیدن شد (false).</summary>
        public event Action<int, bool> Loading = delegate { };

        public Engine()
        {
            Thread t = new Thread(Run);
            t.IsBackground = true;
            t.Name = "tinyasr";
            t.Priority = ThreadPriority.AboveNormal;
            t.Start();
        }

        public void Preload(string lang) { queue.Add("load:" + lang); }
        public void Start(int id, string lang, string words, bool lowCpu) { queue.Add(new StartCmd { Id = id, Lang = lang, Words = words, LowCpu = lowCpu }); }
        public void Push(float[] pcm) { Interlocked.Add(ref waiting, pcm.Length); queue.Add(pcm); }
        public void Stop() { queue.Add(new StopCmd()); }
        /// <summary>وقتی برنامه بیکار است مدل از حافظه خالی می‌شود؛ بار دوباره‌اش کمتر از نیم ثانیه است.</summary>
        public void Unload() { queue.Add(new UnloadCmd()); }

        /// <summary>چند ثانیه صدا هنوز در صف پردازش مانده است.</summary>
        public double Behind { get { return Interlocked.Read(ref waiting) / 16000.0; } }

        void Run()
        {
            foreach (object first in queue.GetConsumingEnumerable())
            {
                object cmd = first;
                try
                {
                    while (cmd != null)
                    {
                        object next = null;
                        float[] pcm = cmd as float[];
                        if (pcm != null)
                        {
                            // اگر عقب افتاده باشیم، صداهای توی صف یک‌جا داده می‌شوند
                            List<float> all = null;
                            object more;
                            while (queue.TryTake(out more))
                            {
                                float[] p = more as float[];
                                if (p == null) { next = more; break; }
                                if (all == null) all = new List<float>(pcm);
                                all.AddRange(p);
                            }
                            if (all != null) pcm = all.ToArray();
                            try
                            {
                                if (session != IntPtr.Zero)
                                {
                                    refill.Hear(pcm);
                                    Emit(Native.tinyasr_session_push(session, pcm, (UIntPtr)(uint)pcm.Length), false);
                                }
                            }
                            finally { Interlocked.Add(ref waiting, -pcm.Length); }
                        }
                        else if (cmd is StartCmd) Begin((StartCmd)cmd);
                        else if (cmd is StopCmd) End();
                        else if (cmd is UnloadCmd) Free();
                        else if (cmd is string) Model(((string)cmd).Substring(5));
                        cmd = next;
                    }
                }
                catch (Exception e)
                {
                    Failed(sessionId, e is DllNotFoundException ? "فایل tinyasr.dll کنار برنامه پیدا نشد." : e.Message);
                }
            }
        }

        IntPtr Model(string lang)
        {
            IntPtr m;
            if (models.TryGetValue(lang, out m)) return m;
            // فقط یک مدل در حافظه می‌ماند: با عوض شدن زبان، مدل زبان قبلی جا را خالی می‌کند
            Free();
            m = Pack.Model(lang);
            models[lang] = m;
            return m;
        }

        void Free()
        {
            if (session != IntPtr.Zero) return; // وسط شنیدن، مدل لازم است
            foreach (IntPtr m in models.Values) Native.tinyasr_free(m);
            models.Clear();
        }

        void Begin(StartCmd c)
        {
            if (session != IntPtr.Zero) End();
            sessionId = c.Id;
            bool cold = !models.ContainsKey(c.Lang);
            if (cold) Loading(c.Id, true);
            IntPtr m = Model(c.Lang);
            byte[] err = new byte[512];
            session = Native.tinyasr_session_new(m, Native.Utf8(c.Lang), clockPtr, 0, c.LowCpu ? 1 : 0, err, (UIntPtr)(uint)err.Length);
            if (session == IntPtr.Zero) throw new Exception(Native.FromUtf8(err));
            // سخت‌گیرتر از تبدیل فایل، تا سرفه و صدای کیبورد به متن اضافه نشود
            refill = new Refill(m, c.Lang, c.Words, 1.5, 0.9);
            if (!string.IsNullOrWhiteSpace(c.Words))
                Native.tinyasr_session_set_context(session, Native.Utf8(c.Words), null, null, 0f);
            if (cold) Loading(c.Id, false);
        }

        void End()
        {
            if (session != IntPtr.Zero)
            {
                try { Emit(Native.tinyasr_session_finish(session), true); }
                finally
                {
                    Native.tinyasr_session_free(session);
                    session = IntPtr.Zero;
                }
            }
            Finished(sessionId);
        }

        void Emit(IntPtr p, bool final)
        {
            string s = Native.FromUtf8(p);
            if (s.Length <= 2 && !final) return;
            string partial = null;
            foreach (object o in s.Length <= 2 ? new object[0] : (IEnumerable)Json.Parse(s))
            {
                Dictionary<string, object> e = (Dictionary<string, object>)o;
                switch ((string)e["type"])
                {
                    case "commit":
                        string t = Word.Join(refill.Fix(Word.List(e["words"]), -1));
                        // مدل ته جمله‌ی ناتمام «...» می‌گذارد؛ برای تایپ به درد نمی‌خورد
                        if (final && t.EndsWith("...")) t = t.Substring(0, t.Length - 3).TrimEnd();
                        if (t.Length > 0) Committed(sessionId, t);
                        break;
                    case "partial":
                        partial = Join(e["tail"], Join(e["open"], ""));
                        break;
                }
            }
            if (final)
            {
                string rest = Word.Join(refill.Fix(new List<Word>(), refill.Heard));
                if (rest.Length > 0) Committed(sessionId, rest);
            }
            if (partial != null) Partial(sessionId, partial);
        }

        static string Join(object words, string before)
        {
            StringBuilder b = new StringBuilder(before);
            foreach (object o in (IEnumerable)words)
            {
                Dictionary<string, object> w = (Dictionary<string, object>)o;
                object join;
                bool glued = w.TryGetValue("join", out join) && true.Equals(join);
                if (b.Length > 0 && !glued) b.Append(' ');
                b.Append((string)w["text"]);
            }
            return b.ToString().Trim();
        }
    }
}

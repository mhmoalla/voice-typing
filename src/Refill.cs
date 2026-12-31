// مدل گاهی وسط حرفِ پیوسته چند ثانیه را رد می‌کند. زمان هر کلمه معلوم است، پس جای خالی پیدا می‌شود:
// اگر بین دو کلمه فاصله افتاده و در آن فاصله واقعاً صدای حرف هست، همان تکه دوباره به مدل داده می‌شود.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Text;

namespace VoiceType
{
    class Word
    {
        public string Text;
        public double Start, End;
        /// <summary>به کلمه‌ی قبلی می‌چسبد و فاصله نمی‌خواهد.</summary>
        public bool Glued;

        public static List<Word> List(object json)
        {
            List<Word> l = new List<Word>();
            foreach (object o in (IEnumerable)json)
            {
                Dictionary<string, object> d = (Dictionary<string, object>)o;
                string t = (string)d["text"];
                if (string.IsNullOrEmpty(t)) continue;
                object v;
                Word w = new Word { Text = t, Glued = d.TryGetValue("join", out v) && true.Equals(v) };
                if (d.TryGetValue("start", out v) && v is double) w.Start = (double)v;
                w.End = d.TryGetValue("end", out v) && v is double ? (double)v : w.Start;
                l.Add(w);
            }
            return l;
        }

        public static string Join(List<Word> words)
        {
            StringBuilder b = new StringBuilder();
            foreach (Word w in words)
            {
                if (b.Length > 0 && !w.Glued) b.Append(' ');
                b.Append(w.Text);
            }
            return b.ToString().Trim();
        }
    }

    class Refill
    {
        const int Rate = 16000, Frame = 320; // ۲۰ میلی‌ثانیه
        const int Deepest = 3;
        readonly IntPtr model;
        readonly string lang, hints;
        readonly double minGap, minVoice;
        float[] pcm = new float[Rate * 40];
        int count;
        long first;       // شماره‌ی اولین نمونه‌ای که نگه داشته‌ایم
        double end;       // تا این ثانیه تکلیف متن روشن است
        double loud;      // بلندی معمول صدای گوینده

        /// <param name="gap">فاصله‌ی کوتاه‌تر از این، مکث معمولی حساب می‌شود (ثانیه).</param>
        /// <param name="voice">دست‌کم این‌قدر صدای بلند باید در فاصله باشد (ثانیه).</param>
        public Refill(IntPtr model, string lang, string hints, double gap, double voice)
        {
            this.model = model;
            this.lang = lang;
            this.hints = hints;
            minGap = gap;
            minVoice = voice;
        }

        public double Heard { get { return (first + count) / (double)Rate; } }

        public void Hear(float[] x)
        {
            if (count + x.Length > pcm.Length) Array.Resize(ref pcm, Math.Max(pcm.Length * 3 / 2, count + x.Length));
            Array.Copy(x, 0, pcm, count, x.Length);
            count += x.Length;
        }

        /// <summary>کلمه‌های تازه‌ی مدل را می‌گیرد و جاهای خالی‌اش را پر می‌کند. upTo: تا کجای صدا بعد از آخرین کلمه هم بررسی شود.</summary>
        public List<Word> Fix(List<Word> words, double upTo)
        {
            List<Word> o = new List<Word>();
            Learn(words);
            foreach (Word w in words)
            {
                if (w.Start - end >= minGap) Insert(o, Again(end, w.Start, 0), w);
                o.Add(w);
                end = Math.Max(end, w.End);
            }
            if (upTo > end)
            {
                if (upTo - end >= minGap) Insert(o, Again(end, upTo, 0), null);
                end = upTo;
            }
            Forget();
            return o;
        }

        /// <summary>کلمه‌ای که درست لبِ مرز است ممکن است دو بار شنیده شده باشد؛ فقط یکی می‌ماند.</summary>
        static void Insert(List<Word> o, List<Word> found, Word next)
        {
            if (found.Count > 0 && o.Count > 0 && Twice(o[o.Count - 1], found[0])) found.RemoveAt(0);
            if (found.Count > 0 && next != null && Twice(found[found.Count - 1], next)) found.RemoveAt(found.Count - 1);
            o.AddRange(found);
        }

        static bool Twice(Word a, Word b)
        {
            return b.Start - a.End < 0.3 && TextFix.Plain(a.Text) == TextFix.Plain(b.Text);
        }

        /// <summary>چند ثانیه صدا بی‌هیچ کلمه‌ای رد شده است.</summary>
        public double Quiet(double position) { return position - end; }

        List<Word> Again(double a, double b, int depth)
        {
            List<Word> o = new List<Word>();
            if (b - a < minGap || Voice(a, b) < minVoice) return o;
            List<Word> got = Listen(a, b);
            if (got.Count == 0)
            {
                // تکه‌ی بلند را از ساکت‌ترین جای وسطش نصف کن
                if (depth >= Deepest || b - a < 4) return o;
                double mid = Calm(a + (b - a) * 0.3, a + (b - a) * 0.7);
                o.AddRange(Again(a, mid, depth + 1));
                o.AddRange(Again(mid, b, depth + 1));
                return o;
            }
            double at = a;
            foreach (Word w in got)
            {
                if (depth < Deepest && w.Start - at >= minGap) o.AddRange(Again(at, w.Start, depth + 1));
                o.Add(w);
                at = Math.Max(at, w.End);
            }
            if (depth < Deepest && b - at >= minGap) o.AddRange(Again(at, b, depth + 1));
            return o;
        }

        List<Word> Listen(double a, double b)
        {
            List<Word> o = new List<Word>();
            int from = Index(a - 0.15), to = Index(b + 0.15);
            float[] x = new float[to - from + Rate / 2];
            Array.Copy(pcm, from, x, 0, to - from);
            double zero = (first + from) / (double)Rate;
            byte[] err = new byte[256];
            // پهنای ۱ در اندازه‌گیری کمتر از بقیه حرف جا انداخت و تندتر هم هست
            IntPtr f = Native.tinyasr_file_new(model, Native.Utf8(lang), 1, err, (UIntPtr)(uint)err.Length);
            if (f == IntPtr.Zero) return o;
            try
            {
                if (!string.IsNullOrWhiteSpace(hints)) Native.tinyasr_file_set_context(f, Native.Utf8(hints), null, null, 0f);
                Native.tinyasr_file_push(f, x, (UIntPtr)(uint)x.Length);
                Native.tinyasr_file_finish(f);
                IntPtr json;
                while ((json = Native.tinyasr_file_next(f)) != IntPtr.Zero)
                    foreach (Word w in Word.List(Json.Parse(Native.FromUtf8(json))))
                    {
                        w.Start += zero;
                        w.End += zero;
                        double middle = (w.Start + w.End) / 2;
                        if (middle < a - 0.05 || middle > b + 0.05) continue; // کلمه‌ی همسایه که از قبل داریم
                        if (w.Text.EndsWith("...")) w.Text = w.Text.Substring(0, w.Text.Length - 3);
                        if (w.Text.Length == 0) continue;
                        if (o.Count == 0) w.Glued = false;
                        o.Add(w);
                    }
            }
            finally { Native.tinyasr_file_free(f); }
            return o;
        }

        // ---------- بلندی صدا ----------

        int Index(double t) { return (int)Math.Max(0, Math.Min(count, (long)(t * Rate) - first)); }

        double Rms(int at)
        {
            double s = 0;
            int to = Math.Min(count, at + Frame);
            for (int i = at; i < to; i++) s += pcm[i] * pcm[i];
            return Math.Sqrt(s / Frame);
        }

        List<double> Levels(double a, double b)
        {
            List<double> l = new List<double>();
            for (int i = Index(a), to = Index(b); i + Frame <= to; i += Frame) l.Add(Rms(i));
            return l;
        }

        void Learn(List<Word> words)
        {
            List<double> l = new List<double>();
            foreach (Word w in words) l.AddRange(Levels(w.Start, w.End));
            if (l.Count < 10) return;
            l.Sort();
            double m = l[l.Count / 2];
            loud = loud == 0 ? m : loud * 0.7 + m * 0.3;
        }

        /// <summary>در این فاصله چند ثانیه صدایی به بلندی حرف زدن هست.</summary>
        double Voice(double a, double b)
        {
            List<double> l = Levels(a + 0.1, b - 0.1);
            double limit = loud * 0.25;
            if (loud == 0)
            {
                List<double> s = new List<double>(l);
                s.Sort();
                limit = s.Count == 0 ? 1 : Math.Max(0.004, s[s.Count * 8 / 10] * 0.4);
            }
            int n = 0;
            foreach (double x in l) if (x > limit) n++;
            return n * Frame / (double)Rate;
        }

        double Calm(double a, double b)
        {
            List<double> l = Levels(a, b);
            const int Wide = 8;
            double best = double.MaxValue, at = (a + b) / 2;
            for (int i = 0; i + Wide <= l.Count; i++)
            {
                double s = 0;
                for (int k = 0; k < Wide; k++) s += l[i + k];
                if (s < best) { best = s; at = a + (i + Wide / 2) * Frame / (double)Rate; }
            }
            return at;
        }

        void Forget()
        {
            int drop = Index(end - 1);
            if (drop < Rate * 5) return;
            count -= drop;
            Array.Copy(pcm, drop, pcm, 0, count);
            first += drop;
        }
    }
}

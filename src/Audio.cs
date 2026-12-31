// خواندن فایل صوتی (و صدای ویدیو) با ابزارهای خود ویندوز و تبدیل آن به چیزی که موتور می‌خواهد: تک‌کاناله، ۱۶ کیلوهرتز
using System;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;

namespace VoiceType
{
    /// <summary>خطایی که متنش همان‌طور به کاربر نشان داده می‌شود.</summary>
    class AudioException : Exception
    {
        public AudioException(string m) : base(m) { }
        public AudioException(string m, Exception inner) : base(m, inner) { }
    }

    /// <summary>صدای خام یک فایل، تکه‌تکه.</summary>
    abstract class PcmSource : IDisposable
    {
        public int Rate, Channels;
        /// <summary>طول فایل به ثانیه؛ صفر یعنی معلوم نیست.</summary>
        public double Duration;
        /// <summary>تکه‌ی بعدی (کانال‌ها یکی در میان)؛ null یعنی فایل تمام شد.</summary>
        public abstract float[] Read();
        public abstract void Dispose();
    }

    /// <summary>فایل صوتی از دید برنامه: فقط Read تا وقتی null بدهد.</summary>
    class AudioFile : IDisposable
    {
        public static readonly string[] Extensions =
        {
            ".mp3", ".m4a", ".wav", ".ogg", ".opus", ".oga", ".aac", ".wma", ".flac", ".amr", ".3gp", ".3gpp", ".m4b", ".aif", ".aiff",
            ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".avi", ".wmv", ".mpg", ".mpeg", ".ts"
        };

        readonly PcmSource source;
        Resampler resampler;
        int rate;

        public double Duration { get { return source.Duration; } }

        public AudioFile(string path)
        {
            if (!File.Exists(path)) throw new AudioException("فایل پیدا نشد. شاید جابه‌جا یا پاک شده است.");
            try { using (new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) { } }
            catch (IOException e) { throw new AudioException("فایل باز نشد. شاید برنامه‌ی دیگری آن را نگه داشته است.", e); }
            catch (UnauthorizedAccessException e) { throw new AudioException("اجازه‌ی خواندن این فایل داده نشد.", e); }
            try
            {
                // پیام صوتی تلگرام و واتساپ: مستقیم خوانده می‌شود تا به افزونه‌ی فروشگاه ویندوز نیاز نباشد
                source = OggOpus.Is(path) ? (PcmSource)new OggOpus(path) : new MediaFile(path);
            }
            catch (DllNotFoundException e) { throw new AudioException("ویندوز این کامپیوتر بخش پخش صدا و ویدیو (Media Feature Pack) را ندارد.", e); }
            catch (COMException e) { throw new AudioException(Explain(e.ErrorCode), e); }
        }

        /// <summary>تکه‌ی بعدی با ۱۶ کیلوهرتز، تک‌کاناله؛ null یعنی تمام شد.</summary>
        public float[] Read()
        {
            float[] x;
            try { x = source.Read(); }
            catch (COMException e) { throw new AudioException(Explain(e.ErrorCode), e); }
            if (x == null)
            {
                if (resampler == null) return null;
                float[] last = resampler.Finish();
                resampler = null;
                return last.Length > 0 ? last : null;
            }
            int c = Math.Max(1, source.Channels), n = x.Length / c;
            float[] mono = x;
            if (c > 1)
            {
                mono = new float[n];
                for (int i = 0, at = 0; i < n; i++)
                {
                    float sum = 0;
                    for (int k = 0; k < c; k++) sum += x[at++];
                    mono[i] = sum / c;
                }
            }
            float[] before = null;
            if (resampler == null || rate != source.Rate)
            {
                if (resampler != null) before = resampler.Finish();
                rate = source.Rate;
                resampler = new Resampler(rate, 16000);
            }
            float[] y = resampler.Push(mono);
            if (before == null || before.Length == 0) return y;
            float[] both = new float[before.Length + y.Length];
            before.CopyTo(both, 0);
            y.CopyTo(both, before.Length);
            return both;
        }

        public void Dispose() { source.Dispose(); }

        static string Explain(int hr)
        {
            switch ((uint)hr)
            {
                case 0xC00D36B3: return "در این فایل صدایی پیدا نشد.";
                case 0xC00D36C4: case 0xC00D5212: case 0xC00D36B4: case 0xC00D36B6: case 0xC00D36E6: case 0xC00D36BE:
                    return "ویندوز این فایل را نشناخت. شاید خراب است؛ اگر سالم است، آن را به mp3 تبدیل کنید و دوباره امتحان کنید.";
                case 0x80070020: return "فایل باز نشد. شاید برنامه‌ی دیگری آن را نگه داشته است.";
                default: return "این فایل خوانده نشد؛ شاید خراب یا ناقص است. (کد " + ((uint)hr).ToString("X8") + ")";
            }
        }
    }

    /// <summary>تغییر سرعت نمونه‌برداری با صافی sinc تا صدای زیر روی حرف‌ها نیفتد.</summary>
    class Resampler
    {
        const int Zeros = 16, Fine = 256;
        readonly double step, cut;
        readonly int half;
        readonly float[] table;
        readonly List<float> hold = new List<float>();
        long holdAt;     // شماره‌ی اولین نمونه‌ی hold
        long made;       // چند نمونه‌ی خروجی ساخته شده
        long got;

        public Resampler(int from, int to)
        {
            step = from / (double)to;
            cut = Math.Min(1, to / (double)from) * 0.95;
            half = (int)Math.Ceiling(Zeros / cut);
            table = new float[half * Fine + 2];
            for (int i = 0; i < table.Length; i++)
            {
                double x = i / (double)Fine, w = x / half;
                double window = w >= 1 ? 0 : 0.42 + 0.5 * Math.Cos(Math.PI * w) + 0.08 * Math.Cos(2 * Math.PI * w);
                double a = Math.PI * x * cut;
                table[i] = (float)((x == 0 ? 1 : Math.Sin(a) / a) * window * cut);
            }
            // سکوتِ قبل از شروع، تا اولین نمونه‌ها هم همسایه داشته باشند
            hold.AddRange(new float[half]);
            holdAt = -half;
        }

        public float[] Push(float[] x)
        {
            hold.AddRange(x);
            got += x.Length;
            return Make(got - half);
        }

        public float[] Finish()
        {
            hold.AddRange(new float[half + 1]);
            return Make(got);
        }

        float[] Make(long until)
        {
            int n = (int)Math.Max(0, (long)Math.Ceiling(until / step) - made);
            float[] y = new float[n];
            float[] h = hold.ToArray();
            for (int i = 0; i < n; i++)
            {
                double t = (made + i) * step;
                long mid = (long)Math.Floor(t);
                double sum = 0;
                for (long k = mid - half + 1; k <= mid + half; k++)
                {
                    double d = Math.Abs(t - k) * Fine;
                    int at = (int)d;
                    if (at >= table.Length - 1) continue;
                    long from = k - holdAt;
                    if (from < 0 || from >= h.Length) continue;
                    double f = d - at;
                    sum += h[from] * (table[at] * (1 - f) + table[at + 1] * f);
                }
                y[i] = (float)sum;
            }
            made += n;
            long keep = (long)Math.Floor(made * step) - half - holdAt;
            if (keep > 0)
            {
                keep = Math.Min(keep, hold.Count);
                hold.RemoveRange(0, (int)keep);
                holdAt += keep;
            }
            return y;
        }
    }

    // ---------- Media Foundation: بخش پخش صدا و ویدیوی ویندوز ----------

    [ComImport, Guid("2cd2d921-c447-44a7-a13c-4adabfc247e3"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFAttributes
    {
        void _01(); void _02(); void _03(); void _04();
        void GetUINT32([In, MarshalAs(UnmanagedType.LPStruct)] Guid key, out int value);
        void _06(); void _07(); void _08(); void _09(); void _10(); void _11(); void _12(); void _13(); void _14(); void _15(); void _16(); void _17(); void _18();
        void SetUINT32([In, MarshalAs(UnmanagedType.LPStruct)] Guid key, int value);
        void _20(); void _21();
        void SetGUID([In, MarshalAs(UnmanagedType.LPStruct)] Guid key, [In, MarshalAs(UnmanagedType.LPStruct)] Guid value);
        void _23();
        void SetBlob([In, MarshalAs(UnmanagedType.LPStruct)] Guid key, [In, MarshalAs(UnmanagedType.LPArray)] byte[] data, int size);
    }

    /// <summary>همان IMFMediaType؛ فقط بخش ویژگی‌هایش لازم است.</summary>
    [ComImport, Guid("44ae0fa8-ea31-4109-8d2e-4cae4997c555"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFMediaType { }

    [ComImport, Guid("045FA593-8799-42b8-BC8D-8968C6453507"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFMediaBuffer
    {
        void Lock(out IntPtr data, out int max, out int length);
        void Unlock();
        void GetCurrentLength(out int length);
        void SetCurrentLength(int length);
        void GetMaxLength(out int max);
    }

    [ComImport, Guid("c40a00f2-b93a-4d80-ae8c-5a1c634f58e4"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFSample
    {
        void _01(); void _02(); void _03(); void _04(); void _05(); void _06(); void _07(); void _08(); void _09(); void _10();
        void _11(); void _12(); void _13(); void _14(); void _15(); void _16(); void _17(); void _18(); void _19(); void _20();
        void _21(); void _22(); void _23(); void _24(); void _25(); void _26(); void _27(); void _28(); void _29(); void _30();
        void GetSampleFlags(out int flags);
        void SetSampleFlags(int flags);
        void GetSampleTime(out long time);
        void SetSampleTime(long time);
        void GetSampleDuration(out long time);
        void SetSampleDuration(long time);
        void GetBufferCount(out int count);
        void GetBufferByIndex(int index, out IMFMediaBuffer buffer);
        void ConvertToContiguousBuffer(out IMFMediaBuffer buffer);
        void AddBuffer(IMFMediaBuffer buffer);
    }

    [StructLayout(LayoutKind.Explicit, Size = 24)]
    struct PropVariant
    {
        [FieldOffset(0)] public short Type;
        [FieldOffset(8)] public long Value;
    }

    [ComImport, Guid("70ae66f2-c809-4e4f-8915-bdcb406b7993"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFSourceReader
    {
        void GetStreamSelection(int stream, [MarshalAs(UnmanagedType.Bool)] out bool selected);
        void SetStreamSelection(int stream, [MarshalAs(UnmanagedType.Bool)] bool selected);
        void GetNativeMediaType(int stream, int index, out IMFMediaType type);
        void GetCurrentMediaType(int stream, out IMFMediaType type);
        [PreserveSig] int SetCurrentMediaType(int stream, IntPtr reserved, IMFMediaType type);
        void SetCurrentPosition([In, MarshalAs(UnmanagedType.LPStruct)] Guid format, ref PropVariant position);
        void ReadSample(int stream, int control, out int actual, out int flags, out long time, out IMFSample sample);
        void Flush(int stream);
        void GetServiceForStream(int stream, [In, MarshalAs(UnmanagedType.LPStruct)] Guid service, [In, MarshalAs(UnmanagedType.LPStruct)] Guid iid, out IntPtr o);
        [PreserveSig] int GetPresentationAttribute(int stream, [In, MarshalAs(UnmanagedType.LPStruct)] Guid key, out PropVariant value);
    }

    [StructLayout(LayoutKind.Sequential)]
    struct OutputBuffer
    {
        public int Stream;
        public IntPtr Sample;
        public int Status;
        public IntPtr Events;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct OutputInfo { public int Flags, Size, Alignment; }

    [ComImport, Guid("bf94c121-5b05-4e6f-8000-ba598961414d"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMFTransform
    {
        void _01(); void _02(); void _03(); void _04();
        void GetOutputStreamInfo(int stream, out OutputInfo info);
        void _06(); void _07(); void _08(); void _09(); void _10(); void _11();
        [PreserveSig] int GetOutputAvailableType(int stream, int index, out IMFMediaType type);
        void SetInputType(int stream, IMFMediaType type, int flags);
        void SetOutputType(int stream, IMFMediaType type, int flags);
        void _15(); void _16(); void _17(); void _18(); void _19(); void _20();
        void ProcessMessage(int message, IntPtr param);
        [PreserveSig] int ProcessInput(int stream, IMFSample sample, int flags);
        [PreserveSig] int ProcessOutput(int flags, int count, ref OutputBuffer buffer, out int status);
    }

    static class Mf
    {
        [DllImport("mfplat.dll", PreserveSig = false)] static extern void MFStartup(int version, int flags);
        [DllImport("mfplat.dll", PreserveSig = false)] public static extern void MFCreateMediaType(out IMFMediaType type);
        [DllImport("mfplat.dll", PreserveSig = false)] public static extern void MFCreateSample(out IMFSample sample);
        [DllImport("mfplat.dll", PreserveSig = false)] public static extern void MFCreateMemoryBuffer(int size, out IMFMediaBuffer buffer);
        [DllImport("mfreadwrite.dll", PreserveSig = false, CharSet = CharSet.Unicode)]
        public static extern void MFCreateSourceReaderFromURL(string url, IntPtr attributes, out IMFSourceReader reader);

        public static readonly Guid MajorType = new Guid("48eba18e-f8c9-4687-bf11-0a74c9f96a8f"), SubType = new Guid("f7e34c9a-42e8-4714-b74b-cb29d72c35e5"),
            Audio = new Guid("73647561-0000-0010-8000-00AA00389B71"), Float = new Guid("00000003-0000-0010-8000-00AA00389B71"), Pcm = new Guid("00000001-0000-0010-8000-00AA00389B71"),
            Opus = new Guid("0000704F-0000-0010-8000-00AA00389B71"), Channels = new Guid("37e48bf5-645e-4c5b-89de-ada9e29b696a"), Rate = new Guid("5faeeae7-0290-4c31-9e8a-c534f68d9dba"),
            Bits = new Guid("f2deb57f-40fa-4764-aa33-ed4f2d1ff669"), UserData = new Guid("b6bc765f-4c3b-40a4-bd51-2535b66fe09d"), Duration = new Guid("6c990d33-bb8e-477a-8598-0d5d96fcd88a");

        static bool started;
        public static void Start()
        {
            if (started) return;
            MFStartup(0x00020070, 1);
            started = true;
        }

        public static IMFMediaType AudioType(Guid sub)
        {
            IMFMediaType t;
            MFCreateMediaType(out t);
            ((IMFAttributes)t).SetGUID(MajorType, Audio);
            ((IMFAttributes)t).SetGUID(SubType, sub);
            return t;
        }

        /// <summary>نمونه‌های یک بسته‌ی صدا به صورت عدد اعشاری.</summary>
        public static float[] Samples(IMFSample s, int bits, bool isFloat)
        {
            IMFMediaBuffer b;
            s.ConvertToContiguousBuffer(out b);
            try
            {
                IntPtr p; int max, len;
                b.Lock(out p, out max, out len);
                try
                {
                    if (isFloat)
                    {
                        float[] f = new float[len / 4];
                        Marshal.Copy(p, f, 0, f.Length);
                        return f;
                    }
                    byte[] raw = new byte[len];
                    Marshal.Copy(p, raw, 0, len);
                    int size = bits / 8;
                    float[] y = new float[len / size];
                    for (int i = 0, at = 0; i < y.Length; i++, at += size)
                        y[i] = size == 1 ? (raw[at] - 128) / 128f
                             : size == 2 ? BitConverter.ToInt16(raw, at) / 32768f
                             : size == 3 ? ((raw[at] << 8 | raw[at + 1] << 16 | raw[at + 2] << 24) >> 8) / 8388608f
                             : BitConverter.ToInt32(raw, at) / 2147483648f;
                    return y;
                }
                finally { b.Unlock(); }
            }
            finally { Marshal.ReleaseComObject(b); }
        }
    }

    /// <summary>هر فایلی که خود ویندوز بلد است پخش کند.</summary>
    class MediaFile : PcmSource
    {
        const int AudioStream = -3, AllStreams = -2, WholeFile = -1;
        IMFSourceReader reader;
        bool isFloat;
        int bits;

        public MediaFile(string path)
        {
            Mf.Start();
            Mf.MFCreateSourceReaderFromURL(path, IntPtr.Zero, out reader);
            try
            {
                reader.SetStreamSelection(AllStreams, false); // تصویر ویدیو بی‌خود باز نشود
                reader.SetStreamSelection(AudioStream, true);
                IMFMediaType want = Mf.AudioType(Mf.Float);
                isFloat = reader.SetCurrentMediaType(AudioStream, IntPtr.Zero, want) >= 0;
                if (!isFloat) Marshal.ThrowExceptionForHR(reader.SetCurrentMediaType(AudioStream, IntPtr.Zero, Mf.AudioType(Mf.Pcm)));
                Format();
                PropVariant v;
                if (reader.GetPresentationAttribute(WholeFile, Mf.Duration, out v) >= 0) Duration = v.Value / 1e7;
            }
            catch { Dispose(); throw; }
        }

        void Format()
        {
            IMFMediaType t;
            reader.GetCurrentMediaType(AudioStream, out t);
            IMFAttributes a = (IMFAttributes)t;
            a.GetUINT32(Mf.Rate, out Rate);
            a.GetUINT32(Mf.Channels, out Channels);
            a.GetUINT32(Mf.Bits, out bits);
        }

        public override float[] Read()
        {
            while (true)
            {
                int actual, flags; long time; IMFSample s;
                reader.ReadSample(AudioStream, 0, out actual, out flags, out time, out s);
                if ((flags & 0x20) != 0) Format();
                if (s != null)
                {
                    try { return Mf.Samples(s, bits, isFloat); }
                    finally { Marshal.ReleaseComObject(s); }
                }
                if ((flags & 1) != 0) throw new COMException("read", unchecked((int)0x80004005));
                if ((flags & 2) != 0) return null;
            }
        }

        public override void Dispose()
        {
            if (reader != null) Marshal.ReleaseComObject(reader);
            reader = null;
        }
    }

    /// <summary>فایل Ogg Opus (پیام صوتی تلگرام و واتساپ): بسته‌ها را خودمان جدا می‌کنیم و رمزگشای خود ویندوز بازشان می‌کند.</summary>
    class OggOpus : PcmSource
    {
        [ComImport, Guid("63e17c10-2d43-4c42-8fe3-8d8b63e46a6a")] class Decoder { }

        readonly FileStream file;
        readonly Queue<byte[]> packets = new Queue<byte[]>();
        readonly MemoryStream part = new MemoryStream();
        IMFTransform decoder;
        int serial, skip, outSize, bits;
        bool isFloat, ended, drained;
        long clock;

        public static bool Is(string path)
        {
            byte[] b = new byte[64];
            using (FileStream f = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) Fill(f, b, b.Length);
            return b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S' && System.Text.Encoding.ASCII.GetString(b).Contains("OpusHead");
        }

        static int Fill(Stream s, byte[] b, int n)
        {
            int at = 0;
            while (at < n)
            {
                int r = s.Read(b, at, n - at);
                if (r <= 0) break;
                at += r;
            }
            return at;
        }

        public OggOpus(string path)
        {
            file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 65536);
            try
            {
                while (packets.Count == 0 && Page(true)) { }
                byte[] head = packets.Count > 0 ? packets.Dequeue() : new byte[0];
                if (head.Length < 19) throw new AudioException("این فایل صوتی ناقص است.");
                Channels = head[9];
                skip = BitConverter.ToUInt16(head, 10);
                Rate = 48000;
                long back = file.Position;
                Duration = Length();
                file.Position = back;
                Open(head);
            }
            catch { Dispose(); throw; }
        }

        void Open(byte[] head)
        {
            Mf.Start();
            decoder = (IMFTransform)new Decoder();
            IMFMediaType t = Mf.AudioType(Mf.Opus);
            IMFAttributes a = (IMFAttributes)t;
            a.SetUINT32(Mf.Channels, Channels);
            a.SetUINT32(Mf.Rate, Rate);
            a.SetBlob(Mf.UserData, head, head.Length);
            decoder.SetInputType(0, t, 0);
            IMFMediaType o;
            Marshal.ThrowExceptionForHR(decoder.GetOutputAvailableType(0, 0, out o));
            decoder.SetOutputType(0, o, 0);
            IMFAttributes oa = (IMFAttributes)o;
            oa.GetUINT32(Mf.Bits, out bits);
            oa.GetUINT32(Mf.Rate, out Rate);
            oa.GetUINT32(Mf.Channels, out Channels);
            isFloat = bits == 32;
            OutputInfo info;
            decoder.GetOutputStreamInfo(0, out info);
            outSize = Math.Max(info.Size, 48000 / 1000 * 120 * Channels * 4); // بلندترین بسته ۱۲۰ میلی‌ثانیه است
        }

        /// <summary>یک برگ از فایل را می‌خواند و بسته‌های کاملش را به صف می‌دهد.</summary>
        bool Page(bool first)
        {
            byte[] h = new byte[27];
            // دنبال نشانه‌ی OggS بگرد؛ اگر وسط فایل خراب بود از برگ بعدی ادامه بده
            if (Fill(file, h, 4) < 4) return false;
            while (h[0] != 'O' || h[1] != 'g' || h[2] != 'g' || h[3] != 'S')
            {
                h[0] = h[1]; h[1] = h[2]; h[2] = h[3];
                int b = file.ReadByte();
                if (b < 0) return false;
                h[3] = (byte)b;
            }
            byte[] rest = new byte[23];
            if (Fill(file, rest, 23) < 23) return false;
            int flags = rest[1], id = BitConverter.ToInt32(rest, 10);
            byte[] seg = new byte[rest[22]];
            if (Fill(file, seg, seg.Length) < seg.Length) return false;
            int total = 0;
            foreach (byte x in seg) total += x;
            byte[] body = new byte[total];
            int have = Fill(file, body, total);
            if (first && packets.Count == 0 && total >= 8 && System.Text.Encoding.ASCII.GetString(body, 0, 8) == "OpusHead") serial = id;
            if (id != serial) return true;
            if ((flags & 1) == 0) part.SetLength(0);
            int at = 0;
            foreach (byte x in seg)
            {
                if (at + x > have) return false;
                part.Write(body, at, x);
                at += x;
                if (x == 255) continue;
                byte[] p = part.ToArray();
                part.SetLength(0);
                bool tags = p.Length >= 8 && p[0] == 'O' && p[1] == 'p' && p[2] == 'u' && p[3] == 's' && p[4] == 'T';
                if (p.Length > 0 && !tags) packets.Enqueue(p);
            }
            return true;
        }

        /// <summary>طول صدا از روی شماره‌ی آخرین برگ.</summary>
        double Length()
        {
            int n = (int)Math.Min(file.Length, 70000);
            byte[] b = new byte[n];
            file.Position = file.Length - n;
            n = Fill(file, b, n);
            for (int i = n - 27; i >= 0; i--)
                if (b[i] == 'O' && b[i + 1] == 'g' && b[i + 2] == 'g' && b[i + 3] == 'S' && BitConverter.ToInt32(b, i + 14) == serial)
                {
                    long g = BitConverter.ToInt64(b, i + 6);
                    if (g > 0) return Math.Max(0, g - skip) / 48000.0;
                }
            return 0;
        }

        public override float[] Read()
        {
            while (true)
            {
                float[] y = Take();
                if (y != null)
                {
                    int drop = Math.Min(skip * Channels, y.Length);
                    if (drop == 0) return y;
                    skip -= drop / Channels;
                    if (drop == y.Length) continue;
                    float[] z = new float[y.Length - drop];
                    Array.Copy(y, drop, z, 0, z.Length);
                    return z;
                }
                while (packets.Count == 0 && !ended) if (!Page(false)) ended = true;
                if (packets.Count == 0)
                {
                    if (drained) return null;
                    drained = true;
                    decoder.ProcessMessage(1, IntPtr.Zero); // هر چه مانده بیرون بده
                    continue;
                }
                Give(packets.Dequeue());
            }
        }

        void Give(byte[] p)
        {
            IMFMediaBuffer b; IMFSample s;
            Mf.MFCreateMemoryBuffer(p.Length, out b);
            Mf.MFCreateSample(out s);
            try
            {
                IntPtr to; int max, len;
                b.Lock(out to, out max, out len);
                Marshal.Copy(p, 0, to, p.Length);
                b.Unlock();
                b.SetCurrentLength(p.Length);
                s.AddBuffer(b);
                s.SetSampleTime(clock);
                clock += 200000;
                decoder.ProcessInput(0, s, 0); // بسته‌ی خراب نادیده گرفته می‌شود
            }
            finally { Marshal.ReleaseComObject(s); Marshal.ReleaseComObject(b); }
        }

        float[] Take()
        {
            IMFMediaBuffer b; IMFSample s;
            Mf.MFCreateMemoryBuffer(outSize, out b);
            Mf.MFCreateSample(out s);
            IntPtr raw = IntPtr.Zero;
            try
            {
                s.AddBuffer(b);
                raw = Marshal.GetIUnknownForObject(s);
                IntPtr asSample;
                Guid iid = typeof(IMFSample).GUID;
                Marshal.ThrowExceptionForHR(Marshal.QueryInterface(raw, ref iid, out asSample));
                Marshal.Release(raw);
                raw = asSample;
                OutputBuffer o = new OutputBuffer { Sample = raw };
                int status;
                int hr = decoder.ProcessOutput(0, 1, ref o, out status);
                if (o.Events != IntPtr.Zero) Marshal.Release(o.Events);
                return hr < 0 ? null : Mf.Samples(s, bits, isFloat);
            }
            finally
            {
                if (raw != IntPtr.Zero) Marshal.Release(raw);
                Marshal.ReleaseComObject(s);
                Marshal.ReleaseComObject(b);
            }
        }

        public override void Dispose()
        {
            file.Dispose();
            if (decoder != null) Marshal.ReleaseComObject(decoder);
            decoder = null;
        }
    }
}

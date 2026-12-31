// ضبط میکروفون با waveIn ویندوز: ۱۶ کیلوهرتز، تک‌کاناله
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Threading;

namespace VoiceType
{
    class Mic
    {
        const int Samples = 640;      // ۴۰ میلی‌ثانیه
        const int Buffers = 12;
        const uint WHDR_DONE = 1;
        const uint CALLBACK_EVENT = 0x50000;
        const uint WAVE_MAPPER = 0xFFFFFFFF;

        [StructLayout(LayoutKind.Sequential, Pack = 2)]
        struct WAVEFORMATEX
        {
            public ushort wFormatTag, nChannels;
            public uint nSamplesPerSec, nAvgBytesPerSec;
            public ushort nBlockAlign, wBitsPerSample, cbSize;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct WAVEHDR
        {
            public IntPtr lpData;
            public uint dwBufferLength, dwBytesRecorded;
            public IntPtr dwUser;
            public uint dwFlags, dwLoops;
            public IntPtr lpNext, reserved;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct WAVEINCAPS
        {
            public ushort wMid, wPid;
            public uint vDriverVersion;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
            public string szPname;
            public uint dwFormats;
            public ushort wChannels, wReserved1;
        }

        [DllImport("winmm.dll")] static extern uint waveInGetNumDevs();
        [DllImport("winmm.dll", CharSet = CharSet.Unicode)] static extern uint waveInGetDevCapsW(UIntPtr id, out WAVEINCAPS caps, uint size);
        [DllImport("winmm.dll")] static extern uint waveInOpen(out IntPtr h, uint id, ref WAVEFORMATEX f, IntPtr cb, IntPtr inst, uint flags);
        [DllImport("winmm.dll")] static extern uint waveInPrepareHeader(IntPtr h, IntPtr hdr, uint size);
        [DllImport("winmm.dll")] static extern uint waveInUnprepareHeader(IntPtr h, IntPtr hdr, uint size);
        [DllImport("winmm.dll")] static extern uint waveInAddBuffer(IntPtr h, IntPtr hdr, uint size);
        [DllImport("winmm.dll")] static extern uint waveInStart(IntPtr h);
        [DllImport("winmm.dll")] static extern uint waveInReset(IntPtr h);
        [DllImport("winmm.dll")] static extern uint waveInClose(IntPtr h);

        /// <summary>صدای تازه (بین ‎-1 و 1). روی نخ ضبط صدا زده می‌شود.</summary>
        public event Action<float[]> Data = delegate { };
        public event Action<string> Failed = delegate { };

        volatile bool running;
        Thread thread;

        public static List<string> Names()
        {
            List<string> l = new List<string>();
            uint n = waveInGetNumDevs();
            for (uint i = 0; i < n; i++)
            {
                WAVEINCAPS c;
                if (waveInGetDevCapsW((UIntPtr)i, out c, (uint)Marshal.SizeOf(typeof(WAVEINCAPS))) == 0) l.Add(c.szPname);
                else l.Add("");
            }
            return l;
        }

        /// <summary>نام خالی یا ناپیدا یعنی میکروفون پیش‌فرض ویندوز.</summary>
        public void Start(string device)
        {
            Stop();
            running = true;
            thread = new Thread(delegate() { Record(device); });
            thread.IsBackground = true;
            thread.Priority = ThreadPriority.Highest;
            thread.Start();
        }

        /// <summary>برمی‌گردد وقتی آخرین صداها هم تحویل شده باشد.</summary>
        public void Stop()
        {
            running = false;
            if (thread != null && thread != Thread.CurrentThread) thread.Join(3000);
            thread = null;
        }

        void Record(string device)
        {
            uint id = WAVE_MAPPER;
            if (!string.IsNullOrEmpty(device))
            {
                int i = Names().IndexOf(device);
                if (i >= 0) id = (uint)i;
            }
            WAVEFORMATEX f = new WAVEFORMATEX();
            f.wFormatTag = 1; f.nChannels = 1; f.nSamplesPerSec = 16000; f.nAvgBytesPerSec = 32000; f.nBlockAlign = 2; f.wBitsPerSample = 16;

            using (AutoResetEvent ready = new AutoResetEvent(false))
            {
                IntPtr h;
                uint r = waveInOpen(out h, id, ref f, ready.SafeWaitHandle.DangerousGetHandle(), IntPtr.Zero, CALLBACK_EVENT);
                if (r != 0)
                {
                    running = false;
                    Failed(waveInGetNumDevs() == 0 ? "میکروفونی به کامپیوتر وصل نیست." : "میکروفون باز نشد. شاید برنامه‌ی دیگری آن را گرفته یا اجازه‌ی میکروفون در تنظیمات ویندوز بسته است.");
                    return;
                }
                uint size = (uint)Marshal.SizeOf(typeof(WAVEHDR));
                int flagsAt = (int)Marshal.OffsetOf(typeof(WAVEHDR), "dwFlags");
                IntPtr[] hdr = new IntPtr[Buffers];
                for (int i = 0; i < Buffers; i++)
                {
                    WAVEHDR w = new WAVEHDR();
                    w.lpData = Marshal.AllocHGlobal(Samples * 2);
                    w.dwBufferLength = Samples * 2;
                    hdr[i] = Marshal.AllocHGlobal((int)size);
                    Marshal.StructureToPtr(w, hdr[i], false);
                    waveInPrepareHeader(h, hdr[i], size);
                    waveInAddBuffer(h, hdr[i], size);
                }
                waveInStart(h);
                int next = 0;
                bool lost = false;
                DateTime last = DateTime.UtcNow;
                while (running)
                {
                    ready.WaitOne(200);
                    while (((uint)Marshal.ReadInt32(hdr[next], flagsAt) & WHDR_DONE) != 0)
                    {
                        Deliver(hdr[next]);
                        if (waveInAddBuffer(h, hdr[next], size) != 0) { lost = true; break; }
                        next = (next + 1) % Buffers;
                        last = DateTime.UtcNow;
                    }
                    if (lost || (DateTime.UtcNow - last).TotalSeconds > 3) { lost = true; break; }
                }
                waveInReset(h); // بافر نیمه‌پر را هم برمی‌گرداند
                for (int k = 0; k < Buffers; k++)
                {
                    IntPtr p = hdr[(next + k) % Buffers];
                    if (!lost) Deliver(p);
                    waveInUnprepareHeader(h, p, size);
                    Marshal.FreeHGlobal(((WAVEHDR)Marshal.PtrToStructure(p, typeof(WAVEHDR))).lpData);
                    Marshal.FreeHGlobal(p);
                }
                waveInClose(h);
                if (lost)
                {
                    running = false;
                    Failed("ارتباط با میکروفون قطع شد.");
                }
            }
        }

        void Deliver(IntPtr p)
        {
            WAVEHDR w = (WAVEHDR)Marshal.PtrToStructure(p, typeof(WAVEHDR));
            int n = (int)w.dwBytesRecorded / 2;
            if (n == 0) return;
            short[] s = new short[n];
            Marshal.Copy(w.lpData, s, 0, n);
            float[] x = new float[n];
            for (int i = 0; i < n; i++) x[i] = s[i] / 32768f;
            Data(x);
        }
    }
}

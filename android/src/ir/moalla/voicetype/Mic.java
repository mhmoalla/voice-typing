package ir.moalla.voicetype;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** ضبط میکروفون: ۱۶ کیلوهرتز، تک‌کاناله. */
final class Mic {
    interface Listener {
        /** روی نخ ضبط صدا زده می‌شود. */
        void sound(float[] pcm);
        /** روی نخ اصلی صدا زده می‌شود. */
        void micFailed(String why);
    }

    private static final int RATE = 16000, SAMPLES = 640; // ۴۰ میلی‌ثانیه
    private final Listener listener;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    /** اندروید صدا را به برنامه‌ی دیگری داده و به ما فقط سکوت می‌رسد. */
    volatile boolean silenced;
    private Thread thread;

    Mic(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    void start() {
        stop();
        running = true;
        silenced = false;
        thread = new Thread(this::record, "mic");
        thread.start();
    }

    /** برمی‌گردد وقتی آخرین صداها هم تحویل شده باشد. */
    void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t == null || t == Thread.currentThread()) return;
        try { t.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @SuppressLint("MissingPermission") // پیش از start بررسی شده است
    private static AudioRecord open(int source) {
        int size = Math.max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE); // نیم ثانیه جا
        try {
            AudioRecord r = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                r.startRecording();
                if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return r;
            }
            r.release();
        } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
            Log.w("VoiceType", "mic " + source, e);
        }
        return null;
    }

    private void record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        if (Flavor.TEST && playFile()) return;
        AudioRecord r = open(MediaRecorder.AudioSource.VOICE_RECOGNITION);
        if (r == null) r = open(MediaRecorder.AudioSource.MIC);
        if (r == null) { broken("میکروفون باز نشد. شاید برنامه‌ی دیگری آن را گرفته است."); return; }
        short[] s = new short[SAMPLES];
        int blocks = 0;
        String why = null;
        try {
            while (running) {
                int n = r.read(s, 0, SAMPLES);
                if (n < 0) { why = "ارتباط با میکروفون قطع شد."; break; }
                if (n == 0) continue;
                float[] x = new float[n];
                for (int i = 0; i < n; i++) x[i] = s[i] / 32768f;
                listener.sound(x);
                if (Build.VERSION.SDK_INT >= 29 && ++blocks % 25 == 0) {
                    AudioRecordingConfiguration c = r.getActiveRecordingConfiguration();
                    silenced = c != null && c.isClientSilenced();
                    if (Flavor.TEST) Log.i("VoiceType", "MIC silenced=" + silenced);
                }
            }
        } finally {
            try { r.stop(); } catch (IllegalStateException e) { Log.w("VoiceType", "mic stop", e); }
            r.release();
        }
        if (why != null) broken(why);
    }

    private void broken(String why) {
        running = false;
        main.post(() -> listener.micFailed(why));
    }

    /** فقط نسخه‌ی آزمایشی: به‌جای میکروفون، یک فایل صدا با سرعت واقعی شنیده می‌شود. */
    private boolean playFile() {
        File f = new File(context.getFilesDir(), "speech.pcm");
        if (!f.exists()) return false;
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            byte[] b = new byte[SAMPLES * 2];
            long at = System.nanoTime();
            boolean more = true;
            while (running) {
                float[] x = new float[SAMPLES];
                if (more) {
                    try {
                        in.readFully(b);
                        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < SAMPLES; i++) x[i] = bb.getShort() / 32768f;
                    } catch (IOException e) { more = false; Log.i("VoiceType", "SPEECH END"); }
                }
                listener.sound(x);
                at += 40_000_000L;
                long wait = (at - System.nanoTime()) / 1_000_000L;
                if (wait > 0) Thread.sleep(wait);
            }
        } catch (IOException e) {
            Log.e("VoiceType", "test speech", e);
            return false;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return true;
    }
}

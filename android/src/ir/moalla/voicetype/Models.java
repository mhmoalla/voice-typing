package ir.moalla.voicetype;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/**
 * مدل‌های گفتار داخل برنامه نیستند: هر زبان یک بار از صفحه‌ی اصلیِ خودِ مدل گرفته می‌شود و در حافظه‌ی خصوصی برنامه می‌ماند.
 * تنها کاری که برنامه با اینترنت دارد همین است؛ فقط فایل می‌گیرد و چیزی نمی‌فرستد.
 */
final class Models {
    enum Lang {
        FA("fa", "فارسی", 34), EN("en", "انگلیسی", 29);
        final String code, title;
        final int megabytes;
        Lang(String code, String title, int megabytes) { this.code = code; this.title = title; this.megabytes = megabytes; }
        static Lang of(boolean persian) { return persian ? FA : EN; }
    }

    /** روی نخ اصلی خبر می‌گیرد. */
    interface Listener { void modelsChanged(); }

    private static final class Part {
        final String name, sha;
        final long size; // فشرده، برای نشان دادن پیشرفت
        Part(String name, long size, String sha) { this.name = name; this.size = size; this.sha = sha; }
    }

    private static final Part
        VAD = new Part("silero_vad.onnx", 1936861, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        FA = new Part("fa.tzf", 35815690, "a80a02ad9ebf8d07b44ab748f7117a76406dab060b4db24d919095e4aab18d8e"),
        EN = new Part("en-fa.tzf", 30111631, "35464d05b0f542c898a1194fb7d5abcb99f2743760abcf4dc48934e08a0583c8");
    /** هر دو مالِ سازنده‌ی مدل است؛ اگر اولی در دسترس نبود از دومی گرفته می‌شود. */
    private static final String[] SOURCES = {
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/",
        "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/" };
    private static final int TIMEOUT = 20000, TRIES = 3;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static File folder;
    private static Lang busy;
    private static volatile boolean cancelled;
    private static int percent;
    private static String error;
    private static Lang failed;

    static void open(Context c) { if (folder == null) { folder = new File(c.getApplicationContext().getFilesDir(), "models"); folder.mkdirs(); } }

    // ---------- وضعیت؛ همه روی نخ اصلی ----------

    static File file(Lang l) { return new File(folder, (l == Lang.FA ? FA : EN).name); }
    static File voice() { return new File(folder, VAD.name); }
    static boolean ready(Lang l) { return file(l).exists() && voice().exists(); }
    /** زبانی که دارد گرفته می‌شود؛ null یعنی هیچ‌کدام. */
    static Lang busy() { return busy; }
    static int percent() { return percent; }
    /** علت ناتمام ماندنِ آخرین دانلودِ این زبان، یا null. */
    static String error(Lang l) { return failed == l ? error : null; }

    static void listen(Listener l) { if (!LISTENERS.contains(l)) LISTENERS.add(l); }
    static void forget(Listener l) { LISTENERS.remove(l); }
    private static void tell() { for (Listener l : new ArrayList<>(LISTENERS)) l.modelsChanged(); }

    static void cancel() { cancelled = true; }

    static void delete(Lang l) {
        if (!file(l).delete()) Log.w("VoiceType", "model not deleted");
        tell();
    }

    // ---------- گرفتن ----------

    static void get(Lang l) {
        if (busy != null || ready(l)) return;
        busy = l;
        percent = 0;
        cancelled = false;
        error = null;
        failed = null;
        tell();
        WORK.execute(() -> {
            String why = null;
            try {
                long all = 0, gone = 0;
                List<Part> need = new ArrayList<>();
                for (Part p : new Part[] { VAD, l == Lang.FA ? FA : EN }) if (!new File(folder, p.name).exists()) { need.add(p); all += p.size; }
                if (folder.getUsableSpace() < all * 5 / 2) throw new IOException("space");
                for (Part p : need) { get(p, gone, all); gone += p.size; }
            } catch (IOException e) {
                Log.w("VoiceType", "model download", e);
                why = cancelled ? "" : "space".equals(e.getMessage()) ? "حافظه‌ی گوشی جا ندارد؛ حدود ۱۰۰ مگابایت خالی کنید." : "دانلود ناتمام ماند. اینترنت (یا فیلترشکن) را بررسی کنید و دوباره بزنید؛ از همان‌جا ادامه پیدا می‌کند.";
            }
            String end = why;
            MAIN.post(() -> {
                busy = null;
                if (end != null && !end.isEmpty()) { error = end; failed = l; }
                if (Flavor.TEST) Log.i("VoiceType", "MODEL " + l.code + " " + (end == null ? "ready" : "failed " + end));
                tell();
            });
        });
    }

    private static void get(Part p, long gone, long all) throws IOException {
        IOException last = new IOException("no source");
        for (int i = 0; i < TRIES * SOURCES.length; i++) {
            int s = i % SOURCES.length;
            // تکه‌ی نیمه‌کاره‌ی هر منبع جدا می‌ماند تا دفعه‌ی بعد ادامه پیدا کند
            File part = new File(folder, p.name + "." + s + ".part");
            try {
                fetch(SOURCES[s] + p.name + ".gz", part, gone, all);
                unpack(part, p);
                for (int k = 0; k < SOURCES.length; k++) remove(new File(folder, p.name + "." + k + ".part"));
                return;
            } catch (IOException e) {
                if (cancelled) throw e;
                Log.w("VoiceType", "model source " + s, e);
                last = e;
            }
        }
        throw last;
    }

    private static void fetch(String from, File part, long gone, long all) throws IOException {
        long have = part.length();
        HttpURLConnection c = (HttpURLConnection) new URL(from).openConnection();
        c.setConnectTimeout(TIMEOUT);
        c.setReadTimeout(TIMEOUT);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        try {
            int code = c.getResponseCode();
            if (code == 416) return; // همه‌اش از قبل گرفته شده؛ درستی‌اش در unpack معلوم می‌شود
            if (code != 200 && code != 206) throw new IOException("http " + code);
            if (code == 200) have = 0;
            String length = c.getHeaderField("Content-Length");
            long want = length == null ? -1 : have + Long.parseLong(length);
            try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(part, have > 0)) {
                byte[] b = new byte[1 << 16];
                for (int n; (n = in.read(b)) > 0; ) {
                    if (cancelled) throw new IOException("cancelled");
                    o.write(b, 0, n);
                    have += n;
                    int now = (int) Math.min(99, (gone + have) * 100 / all);
                    MAIN.post(() -> { if (now != percent && busy != null) { percent = now; tell(); } });
                }
            }
            if (want >= 0 && have < want) throw new IOException("cut short");
        } finally { c.disconnect(); }
    }

    /** باز کردن و سنجیدنِ درستیِ فایل؛ فایلِ خراب هیچ وقت جای مدل نمی‌نشیند. */
    private static void unpack(File part, Part p) throws IOException {
        File fresh = new File(folder, p.name + ".new");
        MessageDigest d;
        try { d = MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        try (DigestInputStream in = new DigestInputStream(new GZIPInputStream(new FileInputStream(part), 1 << 16), d); FileOutputStream o = new FileOutputStream(fresh)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            o.getFD().sync();
        } catch (IOException e) { remove(fresh); remove(part); throw e; }
        StringBuilder h = new StringBuilder();
        for (byte x : d.digest()) h.append(String.format("%02x", x & 255));
        if (!h.toString().equals(p.sha)) { remove(fresh); remove(part); throw new IOException("wrong checksum"); }
        if (!fresh.renameTo(new File(folder, p.name))) throw new IOException("rename");
    }

    private static void remove(File f) { if (f.exists() && !f.delete()) Log.w("VoiceType", "not deleted " + f.getName()); }

    private Models() { }
}

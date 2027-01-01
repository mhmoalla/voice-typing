package ir.moalla.voicetype;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** همه‌ی کار مدل روی یک نخ جداست؛ خبرها روی نخ اصلی داده می‌شوند. */
final class Engine {
    interface Listener {
        void partial(int id, String text);
        void committed(int id, String text);
        void finished(int id);
        void failed(int id, String why);
        /** مدل دارد خوانده می‌شود (true) یا آماده‌ی شنیدن شد (false). */
        void loading(int id, boolean on);
    }

    /** متن کردنِ یک فایل صوتی. */
    interface Reader {
        /** @param part چه بخشی از فایل شنیده شده، بین صفر و یک */
        void piece(Job j, List<Word> words, double part);
        /** @param why علت خراب شدن، یا null */
        void over(Job j, String why);
    }

    static final class Job {
        final Context context;
        final Uri file;
        final Models.Lang lang;
        final String words;
        final Reader to;
        volatile boolean cancelled;
        /** درازای فایل؛ تا معلوم نشده، آن‌چه تا حالا خوانده شده. */
        volatile double seconds;
        Job(Context context, Uri file, Models.Lang lang, String words, Reader to) { this.context = context; this.file = file; this.lang = lang; this.words = words; this.to = to; }
    }

    private static final class Start { int id; String words; boolean lowCpu; Models.Lang lang; }
    private static final Object STOP = new Object(), UNLOAD = new Object();

    private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final AtomicLong waiting = new AtomicLong(); // نمونه‌های صدایی که هنوز پردازش نشده‌اند
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;

    private long model, session;
    /** زبانِ مدلی که الان در حافظه است. */
    private Models.Lang loaded;
    private int sessionId, cores = -1;
    private Refill refill;
    private double cut = Double.MAX_VALUE; // کلمه‌های بعد از این ثانیه نوشته نمی‌شوند
    /** گفتنِ «تمام» شنیده شود. */
    volatile boolean finish = true;

    Engine(Listener listener) {
        this.listener = listener;
        Thread t = new Thread(this::run, "tinyasr");
        t.setDaemon(true);
        t.start();
    }

    void preload(Models.Lang lang) { queue.add(lang); }
    void start(int id, Models.Lang lang, String words, boolean lowCpu) {
        Start s = new Start();
        s.id = id;
        s.lang = lang;
        s.words = words;
        s.lowCpu = lowCpu;
        queue.add(s);
    }
    void read(Job j) { queue.add(j); }
    void push(float[] pcm) { waiting.addAndGet(pcm.length); queue.add(pcm); }
    void stop() { queue.add(STOP); }
    /** وقتی برنامه بیکار است مدل از حافظه خالی می‌شود. */
    void unload() { queue.add(UNLOAD); }
    /** چند ثانیه صدا هنوز در صف پردازش مانده است. */
    double behind() { return waiting.get() / 16000.0; }

    private void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
        while (true) {
            Object cmd;
            try { cmd = queue.take(); } catch (InterruptedException e) { return; }
            while (cmd != null) cmd = step(cmd);
        }
    }

    /** @return فرمانی که همراهِ این یکی از صف برداشته شد */
    private Object step(Object cmd) {
        Object next = null;
        try {
            if (cmd instanceof float[]) {
                // اگر عقب افتاده باشیم، صداهای توی صف یک‌جا داده می‌شوند
                float[] pcm = (float[]) cmd;
                List<float[]> more = null;
                int n = pcm.length;
                while ((next = queue.poll()) instanceof float[]) {
                    if (more == null) more = new ArrayList<>();
                    more.add((float[]) next);
                    n += ((float[]) next).length;
                }
                if (more != null) {
                    float[] all = new float[n];
                    System.arraycopy(pcm, 0, all, 0, pcm.length);
                    int at = pcm.length;
                    for (float[] m : more) { System.arraycopy(m, 0, all, at, m.length); at += m.length; }
                    pcm = all;
                }
                try {
                    if (session != 0) {
                        refill.hear(pcm);
                        emit(Native.sessionPush(session, pcm), false, false);
                        if (finish && loaded == Models.Lang.FA) hearFinish();
                    }
                } finally { waiting.addAndGet(-n); }
            }
            else if (cmd instanceof Start) begin((Start) cmd);
            else if (cmd == STOP) { if (session != 0) close(true); int id = sessionId; main.post(() -> listener.finished(id)); }
            else if (cmd == UNLOAD) { if (session == 0) free(); }
            else if (cmd instanceof Job) { if (session == 0) file((Job) cmd); else queue.add(cmd); }
            else if (cmd instanceof Models.Lang) { if (session == 0) open((Models.Lang) cmd); }
        } catch (JSONException | RuntimeException | UnsatisfiedLinkError e) {
            Log.e("VoiceType", "engine", e);
            int id = sessionId;
            String why = String.valueOf(e.getMessage());
            main.post(() -> listener.failed(id, why));
        }
        return next;
    }

    /**
     * وسطِ کارِ یک فایلِ بلند، میکروفون معطل نمی‌ماند: تایپ صوتی همان‌جا انجام می‌شود و بعد فایل ادامه پیدا می‌کند.
     * مدلِ فایل تا آخر لازم است؛ اگر تایپ با زبان دیگری باشد، مدل دوم کنارش خوانده می‌شود.
     */
    private void live() {
        if (queue.isEmpty()) return;
        long own = model;
        Models.Lang was = loaded;
        List<Object> later = new ArrayList<>();
        try {
            Object c = queue.poll();
            while (c != null) {
                Object next = null;
                if (c instanceof Job || c == UNLOAD) later.add(c);
                else if (!(c instanceof Models.Lang)) {
                    if (c instanceof Start && ((Start) c).lang != loaded && model == own) { model = 0; loaded = null; }
                    next = step(c);
                }
                c = next != null ? next : session != 0 ? queue.take() : queue.poll();
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        finally {
            if (model != own) { free(); model = own; loaded = was; }
            queue.addAll(later);
        }
    }

    private void free() {
        if (model != 0) Native.free(model);
        model = 0;
        loaded = null;
    }

    /** فقط مدلِ یک زبان در حافظه می‌ماند. */
    private void open(Models.Lang lang) {
        if (loaded == lang) return;
        free();
        if (cores < 0) cores = Native.bigCores(); // یک بار، روی همین نخ
        model = Native.load(Models.file(lang).getPath(), Models.voice().getPath());
        loaded = lang;
        int n = cores > 0 ? cores : Runtime.getRuntime().availableProcessors() / 2;
        Native.threads(model, Math.max(1, Math.min(4, n)));
    }

    private void begin(Start c) throws JSONException {
        // ادامه در کادر تازه: جمله‌ی قبلی تحویل داده می‌شود ولی شنیدن تمام نشده، پس خبرِ پایان داده نمی‌شود
        if (session != 0) { close(false); partial(""); }
        sessionId = c.id;
        cut = Double.MAX_VALUE;
        boolean cold = loaded != c.lang;
        int id = c.id;
        if (cold) main.post(() -> listener.loading(id, true));
        open(c.lang);
        byte[] code = c.lang.code.getBytes(StandardCharsets.UTF_8);
        session = Native.sessionNew(model, code, c.lowCpu);
        // سخت‌گیرتر از تبدیل فایل، تا سرفه و صدای محیط به متن اضافه نشود
        refill = new Refill(model, code, c.words, 1.5, 0.9);
        if (c.words != null && !c.words.trim().isEmpty()) Native.sessionContext(session, c.words.getBytes(StandardCharsets.UTF_8));
        if (cold) main.post(() -> listener.loading(id, false));
    }

    /** فایل تکه‌تکه شنیده می‌شود؛ جاهایی که مدل رد می‌کند همان‌جا دوباره شنیده می‌شود. */
    private void file(Job j) {
        if (j.cancelled) return;
        long[] f = { 0 };
        String why = null;
        try {
            open(j.lang);
            byte[] code = j.lang.code.getBytes(StandardCharsets.UTF_8);
            f[0] = Native.fileNew(model, code, 0);
            if (f[0] == 0) throw new IllegalStateException("file");
            if (!j.words.trim().isEmpty()) Native.fileContext(f[0], j.words.getBytes(StandardCharsets.UTF_8));
            Refill r = new Refill(model, code, j.words, 1.2, 0.6); // همان عددهای تبدیل فایل در ویندوز
            Sound.read(j.context, j.file, (x, at, all) -> {
                live();
                j.seconds = Math.max(all, at);
                r.hear(x);
                Native.filePush(f[0], x);
                next(j, f[0], r, all > 0 ? Math.min(0.99, at / all) : 0);
                return !j.cancelled;
            });
            if (j.cancelled) return;
            Native.fileFinish(f[0]);
            next(j, f[0], r, 1);
            List<Word> rest = r.fix(new ArrayList<>(), r.heard());
            if (!rest.isEmpty()) main.post(() -> j.to.piece(j, rest, 1));
        } catch (Exception | UnsatisfiedLinkError e) {
            Log.w("VoiceType", "file", e);
            why = String.valueOf(e.getMessage());
        } finally { if (f[0] != 0) Native.fileFree(f[0]); }
        String end = why;
        main.post(() -> j.to.over(j, end));
    }

    private void next(Job j, long f, Refill r, double part) throws JSONException {
        byte[] json;
        while ((json = Native.fileNext(f)) != null) {
            List<Word> l = r.fix(Word.list(new JSONArray(new String(json, StandardCharsets.UTF_8))), -1);
            main.post(() -> j.to.piece(j, l, part));
        }
    }

    /** کلمه‌ی کوتاهی که تنها گفته شده شاید «تمام» باشد؛ لازم نیست منتظر بمانیم تا موتور خودش پایان جمله را اعلام کند. */
    private void hearFinish() throws JSONException {
        if (!refill.lonely()) return;
        double a = refill.wordFrom;
        String heard = refill.hearAgain(a, refill.wordTo);
        if (Flavor.TEST) android.util.Log.i("VoiceType", "ALONE " + heard);
        if (!TextFix.finish(heard) && !TextFix.almost(heard)) return;
        cut = a - 0.15; // هر چه مدل از خودِ این کلمه فهمیده دور ریخته می‌شود
        close(false);
        committed("تمام.");
    }

    /** «تمام» را، وقتی آخرین کلمه‌ی حرف است، از جمله‌ی قبلش جدا می‌کند؛ مدل معمولاً به آن می‌چسباند. */
    private static void split(List<Word> words) {
        int n = words.size() - 1;
        if (n < 1 || !TextFix.finish(words.get(n).text)) return;
        // کلمه‌ای که کاربر خودش گذاشته در حرف معمولی هم می‌آید («دکمه‌ی ارسال»)؛ پیش از فرمان باید مکثی باشد
        if (!TextFix.done(words.get(n).text) && words.get(n).start - words.get(n - 1).end < 0.25) return;
        words.get(n - 1).text = closed(words.get(n - 1).text);
        words.get(n).glued = false;
    }

    /** ته جمله نقطه می‌گذارد، اگر خودش علامت پایان ندارد. */
    private static String closed(String t) {
        int n = t.length();
        while (n > 0 && "،,؛".indexOf(t.charAt(n - 1)) >= 0) n--;
        t = t.substring(0, n);
        return n > 0 && ".!?؟…".indexOf(t.charAt(n - 1)) < 0 ? t + "." : t;
    }

    /** @param over کاربر حرفش را تمام کرده است، نه این‌که فقط کادر عوض شده باشد */
    private void close(boolean over) throws JSONException {
        try { emit(Native.sessionFinish(session), true, over); }
        finally {
            Native.sessionFree(session);
            session = 0;
        }
    }

    private void emit(byte[] json, boolean last, boolean over) throws JSONException {
        JSONArray events = json == null || json.length <= 2 ? new JSONArray() : new JSONArray(new String(json, StandardCharsets.UTF_8));
        if (events.length() == 0 && !last) return;
        String partial = null;
        // کلمه‌ی بازی نمانده یعنی گوینده ساکت شده است؛ در «تمامِ تلاشم را…» بقیه‌ی جمله هنوز باز است
        boolean silent = over;
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            if (e.getString("type").equals("partial")) {
                List<Word> open = Word.list(e.optJSONArray("open"));
                open.addAll(Word.list(e.optJSONArray("tail")));
                partial = Word.join(open);
                if (!last) silent = partial.isEmpty();
            }
        }
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            if (!e.getString("type").equals("commit")) continue;
            List<Word> words = refill.fix(Word.list(e.optJSONArray("words")), -1);
            words.removeIf(w -> w.start >= cut);
            if (silent && finish) split(words);
            String t = Word.join(words);
            if (cut < Double.MAX_VALUE) t = closed(t);
            // مدل ته جمله‌ی ناتمام «...» می‌گذارد؛ برای تایپ به درد نمی‌خورد
            if (last && t.endsWith("...")) t = t.substring(0, t.length() - 3).trim();
            if (!t.isEmpty()) committed(t);
        }
        if (last) {
            List<Word> tail = refill.fix(new ArrayList<>(), refill.heard());
            tail.removeIf(w -> w.start >= cut);
            String rest = Word.join(tail);
            if (!rest.isEmpty()) committed(rest);
        }
        if (partial != null) partial(partial);
    }

    private void partial(String t) { int id = sessionId; main.post(() -> listener.partial(id, t)); }
    private void committed(String t) { int id = sessionId; main.post(() -> listener.committed(id, t)); }
}

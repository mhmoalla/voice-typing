package ir.moalla.voicetype;

import android.content.res.AssetManager;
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

    private static final class Start { int id; String words; boolean lowCpu; }
    private static final Object STOP = new Object(), UNLOAD = new Object(), PRELOAD = new Object();
    private static final byte[] FA = "fa".getBytes(StandardCharsets.UTF_8);

    private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final AtomicLong waiting = new AtomicLong(); // نمونه‌های صدایی که هنوز پردازش نشده‌اند
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AssetManager assets;
    private final Listener listener;

    private long model, session;
    private int sessionId, cores = -1;
    private Refill refill;
    private double cut = Double.MAX_VALUE; // کلمه‌های بعد از این ثانیه نوشته نمی‌شوند
    /** گفتنِ «تمام» شنیده شود. */
    volatile boolean finish = true;

    Engine(AssetManager assets, Listener listener) {
        this.assets = assets;
        this.listener = listener;
        Thread t = new Thread(this::run, "tinyasr");
        t.setDaemon(true);
        t.start();
    }

    void preload() { queue.add(PRELOAD); }
    void start(int id, String words, boolean lowCpu) {
        Start s = new Start();
        s.id = id;
        s.words = words;
        s.lowCpu = lowCpu;
        queue.add(s);
    }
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
            while (cmd != null) {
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
                                if (finish) hearFinish();
                            }
                        } finally { waiting.addAndGet(-n); }
                    }
                    else if (cmd instanceof Start) begin((Start) cmd);
                    else if (cmd == STOP) { if (session != 0) close(true); int id = sessionId; main.post(() -> listener.finished(id)); }
                    else if (cmd == UNLOAD) { if (session == 0 && model != 0) { Native.free(model); model = 0; } }
                    else if (cmd == PRELOAD) open();
                } catch (JSONException | RuntimeException | UnsatisfiedLinkError e) {
                    Log.e("VoiceType", "engine", e);
                    int id = sessionId;
                    String why = String.valueOf(e.getMessage());
                    main.post(() -> listener.failed(id, why));
                }
                cmd = next;
            }
        }
    }

    private void open() {
        if (model != 0) return;
        if (cores < 0) cores = Native.bigCores(); // یک بار، روی همین نخ
        model = Native.load(assets, "models/fa.tzf", "models/silero_vad.onnx");
        int n = cores > 0 ? cores : Runtime.getRuntime().availableProcessors() / 2;
        Native.threads(model, Math.max(1, Math.min(4, n)));
    }

    private void begin(Start c) throws JSONException {
        // ادامه در کادر تازه: جمله‌ی قبلی تحویل داده می‌شود ولی شنیدن تمام نشده، پس خبرِ پایان داده نمی‌شود
        if (session != 0) { close(false); partial(""); }
        sessionId = c.id;
        cut = Double.MAX_VALUE;
        boolean cold = model == 0;
        int id = c.id;
        if (cold) main.post(() -> listener.loading(id, true));
        open();
        session = Native.sessionNew(model, FA, c.lowCpu);
        // سخت‌گیرتر از تبدیل فایل، تا سرفه و صدای محیط به متن اضافه نشود
        refill = new Refill(model, FA, c.words, 1.5, 0.9);
        if (c.words != null && !c.words.trim().isEmpty()) Native.sessionContext(session, c.words.getBytes(StandardCharsets.UTF_8));
        if (cold) main.post(() -> listener.loading(id, false));
    }

    /** کلمه‌ی کوتاهی که تنها گفته شده شاید «تمام» باشد؛ لازم نیست منتظر بمانیم تا موتور خودش پایان جمله را اعلام کند. */
    private void hearFinish() throws JSONException {
        if (!refill.lonely()) return;
        double a = refill.wordFrom;
        if (!TextFix.finish(refill.hearAgain(a, refill.wordTo))) return;
        cut = a - 0.15; // هر چه مدل از خودِ این کلمه فهمیده دور ریخته می‌شود
        close(false);
        committed("تمام.");
    }

    /** «تمام» را، وقتی آخرین کلمه‌ی حرف است، از جمله‌ی قبلش جدا می‌کند؛ مدل معمولاً به آن می‌چسباند. */
    private static void split(List<Word> words) {
        int n = words.size() - 1;
        if (n < 1 || !TextFix.finish(words.get(n).text)) return;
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

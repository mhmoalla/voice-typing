package ir.moalla.voicetype;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** شنیدن و نوشتن. میکروفون شناور و کیبورد صوتی هر دو از همین یکی استفاده می‌کنند. */
final class Dictation implements Engine.Listener, Mic.Listener {
    enum State { IDLE, LISTENING, FINISHING }

    /** جایی که دکمه‌ی میکروفونش زده شده است. */
    interface Host {
        /** زبانی که کیبورد الان روی آن است؛ میکروفون با همان مدل می‌شنود. */
        Models.Lang lang();
        /** کادر فعلی؛ null یعنی الان کادری نیست. */
        Conn conn();
        void changed();
        void message(String text);
        /** این جمله‌ها از حرفِ کاربر در کادر نوشته شد. */
        default void wrote(String text) {}
        /** کاربر آخرین جمله را نخواست. */
        default void unsaid() {}
        /** کاربر با گفتنِ کلمه‌ی پایان، متن را فرستاد؛ پیش از خالی شدنِ کادر خبر داده می‌شود. */
        default void sending() {}
    }

    private static Dictation one;
    static Dictation get(Context c) {
        if (one == null) one = new Dictation(c.getApplicationContext());
        return one;
    }

    private static final int REST_MS = 5 * 60 * 1000;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Engine engine;
    private final Mic mic;
    private final Typer typer = new Typer();
    private final AudioManager audio;
    private AudioFocusRequest focus;

    private Host host;
    private State state = State.IDLE;
    private Models.Lang lang = Models.Lang.FA;
    private int session, firstSession;
    private String partial = "";
    private final StringBuilder outbox = new StringBuilder(), typed = new StringBuilder();
    private boolean ended, mute, flushing, slow, silentTold, loading, spoken;
    private long heard, startedAt;
    private volatile float level, peak;

    private final Runnable tick = this::tick, rest = this::rest, flush = () -> { flushing = false; if (state != State.IDLE) flushNow(true); };

    private Dictation(Context c) {
        context = c;
        Settings.open(c);
        Models.open(c);
        engine = new Engine(this);
        mic = new Mic(c, this);
        audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    State state() { return state; }
    boolean loading() { return loading; }
    float level() { return level; }
    int seconds() { return (int) ((SystemClock.elapsedRealtime() - startedAt) / 1000); }
    boolean mine(Host h) { return host == h && state != State.IDLE; }

    static boolean allowed(Context c) { return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    void toggle(Host h) {
        if (state == State.LISTENING) { boolean same = host == h; stop(); if (same) return; }
        start(h);
    }

    /** مدل از قبل خوانده شود تا اولین کلمه معطل نماند. */
    void preload(Host h) {
        if (!Models.ready(h.lang())) return;
        engine.preload(h.lang());
        main.removeCallbacks(rest);
        main.postDelayed(rest, REST_MS);
    }

    void start(Host h) {
        if (state != State.IDLE) finishNow();
        main.removeCallbacks(rest);
        host = h;
        lang = h.lang();
        session++;
        firstSession = session;
        partial = "";
        outbox.setLength(0);
        typed.setLength(0);
        ended = mute = slow = silentTold = loading = false;
        level = peak = 0;
        heard = startedAt = SystemClock.elapsedRealtime();
        typer.begin();
        engine.finish = Settings.commands();
        listen();
        holdMusic(true);
        mic.start();
        main.postDelayed(tick, 100);
        set(State.LISTENING);
    }

    /** پایان: آخرین جمله هم نوشته می‌شود. */
    void stop() {
        if (state != State.LISTENING) return;
        main.removeCallbacks(tick);
        mic.stop();     // آخرین تکه‌های صدا هم به موتور می‌رسد
        holdMusic(false);
        engine.stop();
        level = 0;
        set(State.FINISHING);
    }

    /** کلید فاصله فقط کمی دیر رها شده بود و کسی حرفی نزد. */
    void drop() {
        if (state != State.LISTENING) return;
        ended = mute = true;
        stop();
    }

    /** متن کردنِ فایل صوتی؛ خبرها روی نخ اصلی می‌آید. */
    Engine.Job read(android.net.Uri file, Models.Lang lang, Engine.Reader to) {
        Engine.Job j = new Engine.Job(context, file, lang, hints(lang), to);
        main.removeCallbacks(rest);
        main.postDelayed(rest, REST_MS);
        engine.read(j);
        return j;
    }

    /** نیمه‌کاره رها شد: آن‌چه در کادر است می‌ماند و بقیه‌ی حرف، اگر برسد، فقط به تاریخچه می‌رود. */
    private void finishNow() {
        stop();
        session++;
        typer.settle(host == null ? null : host.conn());
        keep();
        set(State.IDLE);
    }

    /** کادر عوض شد: کادر تازه از صفر شروع می‌شود. */
    void fieldChanged(Host h) {
        if (host == h) spoken = false;
        if (host != h || state == State.IDLE) return;
        if (state == State.FINISHING) { mute = true; typer.begin(); }
        else cut();
    }

    /** کاربر با دکمه‌ای خودش در متن دست برد: متن تا این‌جا همان‌طور می‌ماند. */
    void touch() {
        if (state == State.IDLE) return;
        boolean live = typer.hasLive();
        typer.settle(host.conn());
        if (state == State.FINISHING) { if (live) mute = true; }
        else if (live || !partial.isEmpty()) cut();
    }

    /** حرف‌های تا این‌جا کنار گذاشته می‌شوند و شنیدن از نو شروع می‌شود، بی‌آن‌که میکروفون قطع شود. */
    private void cut() {
        session++;
        partial = "";
        outbox.setLength(0);
        typer.begin();
        listen();
    }

    private void listen() { engine.start(session, lang, hints(lang), Settings.lowCpu()); }

    private static String hints(Models.Lang lang) {
        String w = Settings.words();
        if (lang == Models.Lang.EN) { // واژه‌های فارسی به کار مدل انگلیسی نمی‌آید
            StringBuilder b = new StringBuilder();
            for (String s : w.split("\n")) if (s.matches(".*[A-Za-z].*")) b.append(s).append('\n');
            w = b.toString();
        }
        return w;
    }

    /** زبانِ کیبورد وسط حرف زدن عوض شد: آن‌چه گفته شده می‌ماند و بقیه با زبان تازه شنیده می‌شود. */
    void language(Host h) {
        if (!mine(h) || lang == h.lang()) return;
        if (state != State.LISTENING) return;
        if (!Models.ready(h.lang())) { stop(); return; }
        lang = h.lang();
        typer.settle(host.conn());
        cut();
    }

    private String clean(String s) { return TextFix.clean(s, Settings.latinDigits() || lang == Models.Lang.EN); }

    /** آیا آخرین چیزِ کادر را صدا نوشته (پس ته آن یک فاصله هست)؟ فقط یک بار «بله» می‌گوید. */
    boolean spoken() {
        boolean s = spoken;
        spoken = false;
        return s;
    }

    void undo(Host h) {
        Conn c = h.conn();
        if (c == null) return;
        if (host != h) { h.message("جمله‌ای برای پاک کردن نیست."); return; }
        if (typer.hasLive()) { typer.write(c, "", ""); if (state == State.LISTENING) cut(); return; }
        host.unsaid(); if (typer.undo(c)) unsay(); else tell("جمله‌ای برای پاک کردن نیست.");
    }

    void mark(Host h, String mark) {
        Conn c = h.conn();
        if (c == null) return;
        if (host == h) touch();
        typer.mark(c, mark);
    }

    private boolean lag; // فقط برای آزمایش: آیا موتور هنوز از حرف‌ها عقب است؟

    private void tick() {
        if (state != State.LISTENING) return;
        long now = SystemClock.elapsedRealtime();
        if (now - heard > Settings.autoStop() * 1000L) { stop(); return; }
        // میکروفونی که اندروید اجازه نداده یا دست برنامه‌ی دیگری است، سکوتِ مطلق می‌دهد
        if (!silentTold && now - startedAt > 3000 && (mic.silenced || peak < 0.0001f)) {
            silentTold = true;
            tell("صدایی از میکروفون نمی‌رسد. شاید برنامه‌ی دیگری (مثل تماس) آن را گرفته یا دسترسی میکروفون گوشی خاموش است.");
        }
        if (engine.behind() > 4) slow = true;
        if (Flavor.TEST && lag != engine.behind() > 1) Log.i("VoiceType", "LAG " + ((lag = !lag) ? 1 : 0));
        host.changed();
        main.postDelayed(tick, 80);
    }

    private void set(State s) {
        state = s;
        if (Flavor.TEST) Log.i("VoiceType", "STATE " + s);
        host.changed();
        if (s == State.IDLE) main.postDelayed(rest, REST_MS);
    }

    private void rest() { if (state == State.IDLE) engine.unload(); }

    private void tell(String text) { if (host != null) host.message(text); }

    private void holdMusic(boolean on) {
        if (Build.VERSION.SDK_INT < 26) return;
        if (on) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build();
            audio.requestAudioFocus(focus);
        } else if (focus != null) { audio.abandonAudioFocusRequest(focus); focus = null; }
    }

    // ---------- خبرهای میکروفون و موتور ----------

    @Override public void sound(float[] x) {
        float m = 0;
        for (float v : x) m = Math.max(m, Math.abs(v));
        level = Math.max(m, level * 0.7f);
        if (m > peak) peak = m;
        engine.push(x);
    }

    @Override public void micFailed(String why) {
        if (state != State.LISTENING) return;
        stop();
        tell(why);
    }

    @Override public void partial(int id, String text) {
        if (id != session || state == State.IDLE || mute) return;
        partial = text;
        if (!text.isEmpty()) heard = SystemClock.elapsedRealtime();
        flushSoon();
    }

    @Override public void committed(int id, String text) {
        if (Flavor.TEST) Log.i("VoiceType", "COMMIT " + text);
        if (id == session && !mute && state != State.IDLE) commit(text);
        else if (id >= firstSession && id <= session) { remember(text); if (state == State.IDLE) keep(); }
    }

    @Override public void finished(int id) {
        if (state != State.FINISHING) return;
        partial = "";
        flushNow(true);
        boolean nothing = typed.length() == 0 && !ended;
        keep();
        set(State.IDLE);
        if (slow && !Settings.lowCpu()) Settings.set("lowCpu", true);
        else if (nothing && !silentTold) tell("چیزی شنیده نشد.");
    }

    @Override public void failed(int id, String why) {
        if (state == State.IDLE) return;
        main.removeCallbacks(tick);
        mic.stop();
        holdMusic(false);
        if (state == State.LISTENING) engine.stop();
        typer.settle(host.conn());
        keep();
        set(State.IDLE);
        tell("موتور گفتار کار نکرد: " + why);
    }

    @Override public void loading(int id, boolean on) {
        loading = on;
        if (host != null) host.changed();
    }

    // ---------- متن ----------

    private void commit(String t) {
        heard = SystemClock.elapsedRealtime();
        partial = "";
        for (String piece : TextFix.sentences(t)) {
            if (ended) { remember(piece); continue; } // حرفِ بعد از «تمام» دیگر در کادر نوشته نمی‌شود
            if (Settings.commands() && isCommand(piece)) {
                flushNow(false); // اول متنِ پیش از دستور سر جایش بنشیند
                command(piece);
                continue;
            }
            String s = clean(piece);
            if (s.isEmpty()) continue;
            outbox.append(s).append(' ');
            append(s);
        }
        flushSoon();
    }

    private void append(String s) {
        if (typed.length() > 0 && typed.charAt(typed.length() - 1) != '\n') typed.append(' ');
        typed.append(s);
    }

    /** جمله‌ای که وسطش کاربر جای دیگری رفته: نوشته نمی‌شود ولی در تاریخچه می‌ماند. */
    private void remember(String t) {
        for (String piece : TextFix.sentences(t)) {
            String s = clean(piece);
            if (!s.isEmpty() && !(Settings.commands() && isCommand(piece))) append(s);
        }
    }

    private void keep() {
        String s = typed.toString().trim();
        typed.setLength(0);
        if (!s.isEmpty()) Settings.remember(s);
    }

    private String liveText() {
        if (mute) return "";
        List<String> pieces = new ArrayList<>(TextFix.sentences(partial));
        if (Settings.commands() && !pieces.isEmpty() && isCommand(pieces.get(pieces.size() - 1))) pieces.remove(pieces.size() - 1);
        StringBuilder b = new StringBuilder();
        for (String s : pieces) {
            if (b.length() > 0) b.append(' ');
            b.append(clean(s));
        }
        return b.toString();
    }

    /** متن قطعی و متن زنده‌ی بعدش معمولاً با هم می‌رسند؛ یک‌جا فرستاده می‌شوند تا نوشته نپرد. */
    private void flushSoon() {
        if (flushing) return;
        flushing = true;
        main.post(flush);
    }

    private void flushNow(boolean live) {
        String text = outbox.toString();
        outbox.setLength(0);
        Conn c = host.conn();
        if (c == null) return;
        if (!typer.write(c, text, live && !c.finalOnly() ? liveText() : "")) { if (state == State.LISTENING) cut(); }
        else if (typer.hasLive() || !text.isEmpty()) { spoken = !typer.hasLive(); if (!text.isEmpty()) host.wrote(text); }
    }

    private static final Set<String>
        LINE = set("خط جدید", "خط بعد", "خط بعدی", "برو خط بعد", "برو خط بعدی", "سر خط", "برو سر خط", "new line", "next line"),
        PARAGRAPH = set("پاراگراف جدید", "پاراگراف بعد", "پاراگراف بعدی", "new paragraph"),
        ERASE = set("پاکش کن", "پاک کن", "اینو پاک کن", "این را پاک کن", "حذفش کن", "delete that", "scratch that"),
        SEND = set("اینتر بزن", "اینتر", "ارسال کن", "press enter", "send it"),
        END = set("پایان تایپ", "تایپ تمام", "توقف تایپ", "stop typing");

    private static Set<String> set(String... s) { return new HashSet<>(Arrays.asList(s)); }

    static boolean isCommand(String t) {
        String p = TextFix.plain(t);
        return TextFix.finish(t) || LINE.contains(p) || PARAGRAPH.contains(p) || ERASE.contains(p) || SEND.contains(p) || END.contains(p);
    }

    private void command(String t) {
        String p = TextFix.plain(t);
        Conn c = host.conn();
        if (TextFix.finish(t)) {
            ended = mute = true;
            if (c != null) { host.sending(); c.enter(); }
            stop();
        }
        else if (END.contains(p)) stop();
        else if (c == null) return;
        else if (LINE.contains(p)) { typer.newLine(c, 1); typed.append('\n'); }
        else if (PARAGRAPH.contains(p)) { typer.newLine(c, 2); typed.append("\n\n"); }
        else if (ERASE.contains(p)) { host.unsaid(); if (typer.undo(c)) unsay(); }
        else if (SEND.contains(p)) { host.sending(); c.enter(); typer.begin(); typed.append('\n'); }
    }

    /** آخرین جمله را از متن تاریخچه هم برمی‌دارد. */
    private void unsay() {
        String s = typed.toString();
        int n = s.length();
        while (n > 0 && Character.isWhitespace(s.charAt(n - 1))) n--;
        if (n == s.length()) {
            List<String> parts = TextFix.sentences(s);
            n = parts.isEmpty() ? 0 : Math.max(0, s.lastIndexOf(parts.get(parts.size() - 1)));
            while (n > 0 && s.charAt(n - 1) == ' ') n--;
        }
        typed.setLength(n);
    }
}

package ir.moalla.voicetype;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** کیبورد کامل فارسی و انگلیسی، شبیه جیبورد، که میکروفونش همیشه بالای کلیدهاست. */
public final class VoiceKeyboard extends InputMethodService implements Dictation.Host, Keys.Host, Models.Listener, ClipPanel.Host, EmojiPanel.Host {
    private enum Page { LETTERS, SYMBOLS, MORE, NUMBERS, PHONE }

    /** واژه‌نامه‌ها یک بار و بیرون از نخ اصلی خوانده می‌شوند. */
    private static final ExecutorService READER = Executors.newSingleThreadExecutor();
    private static final Words[] WORDS = new Words[2];
    private static Swipe net;
    private static final int WORD_MAX = 48, LOOK_BACK = 120;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Dictation dictation;
    private Ui ui;
    private MicBar mic;
    private Keys keys;
    private FrameLayout board;
    private LinearLayout ideas;
    private TextView note;
    private View panel, undo, paste, tools, texts;
    private EmojiPanel emoji;
    private Clips clips;
    private Page page = Page.LETTERS;
    private boolean persian = true, secret, helped;
    private long shiftAt;
    private String said;
    /** کلمه‌ای که با سوایپ آمده و هنوز همان‌جا پیش از مکان‌نماست. */
    private String swiped = "";
    /** فاصله‌ی آخر را خود کیبورد گذاشته است؛ علامت بعدی جای آن می‌نشیند. */
    private boolean softSpace;
    /** آخرین چیز را کاربر با کلیدها نوشته، نه با صدا؛ فقط آن وقت پیشنهاد می‌آید تا دکمه‌ی میکروفون زیر انگشت جابه‌جا نشود. */
    private boolean byHand;
    /** نوشته‌ی کاربر پیش از اصلاح خودکار و شکلِ درست‌شده‌اش؛ پاک‌کردنِ بلافاصله آن را برمی‌گرداند. */
    private String wrong = "", right = "";
    private boolean learns;
    /** آخرین باری که خود کیبورد به متن دست زد؛ جابه‌جایی مکان‌نما غیر از آن یعنی کاربر جایی را لمس کرده. */
    private long touched, spaceAt;
    /** پیشنهادها برای عوض کردن کلِ کلمه‌ای است که کاربر رویش زده؛ fixed کلمه‌ای است که همین حالا عوض شده. */
    private boolean fixing;
    private String fixed = "";
    /** کلمه‌هایی که با کشیدن از روی پاک‌کن رفته‌اند و شاید برگردند. */
    private final ArrayDeque<String> erased = new ArrayDeque<>();
    /** نویسه‌ای که لمسِ خودِ پاک‌کن پیش از کشیدن برداشته؛ با برگشتنِ انگشت آن هم برمی‌گردد. */
    private String dropped = "";
    private String tip;
    private volatile int asked;
    /** آخرین واژه‌ای که هنگام تایپ بررسی شده، با متنِ پیش از آن، و درستش؛ فاصله که زده شد دوباره حساب نمی‌شود تا کیبورد نایستد. */
    private String checked = "", checkedTo;
    private List<String> shown = new ArrayList<>();
    private final Runnable forget = () -> { said = null; changed(); }, think = this::think;

    @Override public void onCreate() {
        super.onCreate();
        Settings.open(this);
        dictation = Dictation.get(this);
        persian = Settings.persian();
        clips = new Clips(this);
        Models.listen(this);
        look = Settings.look();
        now = this;
    }

    private static VoiceKeyboard now;

    /** تنظیمات عوض شد؛ اگر کیبورد باز است همان لحظه دیده شود. */
    static void refresh() {
        VoiceKeyboard k = now;
        if (k == null || k.keys == null) return;
        if (!k.look.equals(Settings.look())) { k.look = Settings.look(); k.setInputView(k.onCreateInputView()); k.enterIcon(); }
        else k.show(k.page);
    }

    /** ظاهرِ آخرین کیبوردی که ساخته شده؛ اگر در تنظیمات عوض شود از نو ساخته می‌شود. */
    private String look = "";

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        setInputView(onCreateInputView());
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (!restarting) { dictation.fieldChanged(this); forgetSpoken(); }
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (!look.equals(Settings.look())) { look = Settings.look(); setInputView(onCreateInputView()); }
        int kind = info.inputType & InputType.TYPE_MASK_CLASS, form = info.inputType & InputType.TYPE_MASK_VARIATION;
        boolean text = kind == InputType.TYPE_CLASS_TEXT;
        secret = (text && (form == InputType.TYPE_TEXT_VARIATION_PASSWORD || form == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || form == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
            || (kind == InputType.TYPE_CLASS_NUMBER && form == InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        boolean latin = secret || (text && (form == InputType.TYPE_TEXT_VARIATION_URI || form == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || form == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS));
        helped = text && !latin && (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0;
        learns = helped && Settings.learn() && (Build.VERSION.SDK_INT < 26 || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0);
        enterIcon();
        if (!restarting) {
            // نشانی سایت و ایمیل و رمز انگلیسی است؛ زبانی که کاربر برای بقیه‌ی جاها انتخاب کرده عوض نمی‌شود
            persian = !latin && Settings.persian();
            swiped = "";
            softSpace = byHand = false;
            wrong = right = "";
            closePanel();
            fixed = "";
            touched = SystemClock.elapsedRealtime();
            show(kind == InputType.TYPE_CLASS_PHONE ? Page.PHONE : kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_DATETIME ? Page.NUMBERS : Page.LETTERS);
            if (secret && dictation.mine(this)) dictation.stop();
            if (Settings.autoStart() && !secret && dictation.state() == Dictation.State.IDLE && Dictation.allowed(this) && Models.ready(lang())) listen();
            else if (!secret && Dictation.allowed(this)) dictation.preload(this);
        }
        ideas(new ArrayList<>());
        where();
        watch();
        read();
        capital();
        thinkSoon();
        changed();
    }

    private void enterIcon() {
        EditorInfo i = getCurrentInputEditorInfo();
        if (i == null) return;
        int a = i.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean line = (i.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        keys.enterIcon(line ? R.drawable.ic_enter : a == EditorInfo.IME_ACTION_SEND ? R.drawable.ic_send : a == EditorInfo.IME_ACTION_SEARCH ? R.drawable.ic_search : R.drawable.ic_enter);
    }

    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        if (ns != os && SystemClock.elapsedRealtime() - touched > 500) {
            InputConnection ic = getCurrentInputConnection();
            boolean mine = dictation.mine(this);
            // وسط حرف زدن هم اگر کاربر روی کلمه‌ای بزند، می‌خواهد آن را درست کند
            if (mine && ns == ne && cs < 0 && !wordBefore(ic).isEmpty() && !wordAfter(ic).isEmpty()) { dictation.stop(); mine = false; }
            if (!mine) { byHand = false; softSpace = false; }
        }
        watch();
        capital();
        thinkSoon();
    }

    @Override public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if (dictation.mine(this)) dictation.stop();
        save(this);
    }

    @Override public void onDestroy() {
        if (dictation.mine(this)) dictation.stop();
        Models.forget(this);
        now = null;
        clips.close();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- میکروفون ----------

    @Override public Models.Lang lang() { return Models.Lang.of(persian); }

    private void pressMic() {
        if (secret) { message("در کادر رمز، میکروفون خاموش است."); return; }
        if (dictation.mine(this) && dictation.state() == Dictation.State.LISTENING) { dictation.stop(); return; }
        if (canListen()) listen();
    }

    /** اگر مدلِ این زبان نیست یا اجازه‌ی میکروفون داده نشده، صفحه‌ی همان کار باز می‌شود. */
    private boolean canListen() {
        if (!Models.ready(lang())) {
            startActivity(new Intent(this, ModelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("lang", lang().code));
            return false;
        }
        if (!Dictation.allowed(this)) { openApp(true); return false; }
        return true;
    }

    private static final String[] TIPS = { "برای فرستادن بگویید «%s»", "برای خط تازه بگویید «خط جدید»", "برای برداشتنِ جمله بگویید «پاکش کن»" };

    private void listen() {
        ready();
        said = null;
        int n = Settings.tips();
        tip = null;
        if (n < TIPS.length * 3 && Settings.commands() && persian) {
            tip = String.format(TIPS[n % TIPS.length], Settings.finishWord().trim().isEmpty() ? "تمام" : Settings.finishWord().trim());
            Settings.set("tips", n + 1);
            main.postDelayed(() -> { tip = null; changed(); }, 6000);
        }
        dictation.start(this);
    }

    /** نوشته‌ی کیبورد از این‌جا به بعد ادامه‌ی تایپ دستی نیست. */
    private void ready() {
        swiped = fixed = "";
        softSpace = byHand = false;
        wrong = right = "";
    }

    @Override public boolean talk(boolean on) {
        if (!on) { if (dictation.mine(this)) dictation.stop(); return true; }
        if (!Settings.holdSpace() || secret || dictation.state() == Dictation.State.LISTENING || !Models.ready(lang()) || !Dictation.allowed(this)) return false;
        listen();
        return true;
    }

    @Override public void talkDropped() { dictation.drop(); }

    @Override public void modelsChanged() {
        if (Models.busy() == null && Models.ready(lang()) && downloading) message("تایپ صوتیِ " + lang().title + " آماده شد؛ میکروفون را بزنید.");
        downloading = Models.busy() != null;
        changed();
    }
    private boolean downloading;

    // ---------- Dictation.Host ----------

    @Override public Conn conn() {
        InputConnection ic = getCurrentInputConnection();
        return ic == null || !getCurrentInputStarted() ? null : new ImeConn(ic, getCurrentInputEditorInfo());
    }

    /** فقط برای آزمایش خودکار: جای دکمه‌های بیرونِ کلیدها. */
    private final Runnable views = () -> {
        StringBuilder b = new StringBuilder();
        views(board.getRootView(), b);
        if (!dictation.mine(this)) changed();
        if (!b.toString().equals(this.seen)) Log.i("VoiceType", "VIEWS " + (this.seen = b.toString()));
    };
    private String seen = "";

    private static void views(View v, StringBuilder b) {
        if (v.getVisibility() != View.VISIBLE) return;
        CharSequence s = v.getContentDescription() != null ? v.getContentDescription() : v instanceof TextView ? ((TextView) v).getText() : null;
        if (s != null && s.length() > 0 && v.getWidth() > 0) {
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            b.append('{').append(s.toString().replace('\n', ' ')).append('@').append(at[0] + v.getWidth() / 2).append(' ').append(at[1] + v.getHeight() / 2).append('}');
        }
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) views(((android.view.ViewGroup) v).getChildAt(i), b);
    }

    @Override public void changed() {
        if (mic == null) return;
        if (Flavor.TEST && !dictation.mine(this)) { main.removeCallbacks(views); main.postDelayed(views, 500); }
        boolean busy = dictation.mine(this), search = emoji != null && emoji.searching(), tell = !busy && said != null && !search;
        mic.show(busy ? dictation.state() : Dictation.State.IDLE, said != null ? said : tip, secret, Models.busy() == lang() ? Models.percent() : -1);
        boolean list = !busy && !tell && !secret && !search && !shown.isEmpty();
        note.setVisibility(tell ? View.VISIBLE : View.GONE);
        if (tell) note.setText(said);
        ideas.setVisibility(list || search ? View.VISIBLE : View.GONE);
        boolean plain = !busy && !tell && !search;
        texts.setVisibility(plain && !secret ? View.VISIBLE : View.GONE);
        paste.setVisibility(plain && !list ? View.VISIBLE : View.GONE);
        undo.setVisibility(busy || plain && !list && !secret ? View.VISIBLE : View.GONE);
        tools.setVisibility(plain && !list ? View.VISIBLE : View.GONE);
        gap.setVisibility(plain && !list ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) mic.getLayoutParams();
        int w = busy ? 0 : ui.dp(MicBar.WIDE);
        if (p.width != w) { p.width = w; p.weight = busy ? 1 : 0; mic.setLayoutParams(p); }
    }

    @Override public void message(String text) {
        said = text;
        main.removeCallbacks(forget);
        main.postDelayed(forget, 4500);
        changed();
    }

    // ---------- یاد گرفتن از حرف‌هایی که بی‌اصلاح فرستاده شدند ----------

    /** کلمه‌هایی که با صدا در این کادر آمده‌اند، و آخرین متنِ کادر پیش از فرستادن. */
    private final java.util.Set<String> spokenWords = new java.util.HashSet<>();
    private String draft = "";
    /** آخرین کار، پاک کردن بود؛ کادری که این‌طور خالی شود فرستاده نشده است. */
    private boolean erasing;

    @Override public void wrote(String text) {
        if (!learns) return;
        for (String[] w : Words.each(text)) spokenWords.add(w[1]);
        erasing = false;
        watch();
    }

    @Override public void unsaid() { erasing = true; }

    /** کادرهایی مثل جست‌وجو بعد از فرستادن خالی نمی‌شوند. */
    @Override public void sending() { watch(); EditorInfo i = getCurrentInputEditorInfo(); if (i != null && sends(i)) learnSent(); }

    private static boolean sends(EditorInfo i) {
        int a = i.imeOptions & EditorInfo.IME_MASK_ACTION;
        return (i.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 && (a == EditorInfo.IME_ACTION_SEND || a == EditorInfo.IME_ACTION_SEARCH || a == EditorInfo.IME_ACTION_GO || a == EditorInfo.IME_ACTION_DONE);
    }

    /** پیام‌رسان با فرستادن، کادر را خالی می‌کند؛ همان لحظه یعنی کاربر متن را پذیرفته است. */
    private void watch() {
        if (spokenWords.isEmpty()) return;
        InputConnection ic = getCurrentInputConnection();
        CharSequence a = ic == null ? null : ic.getTextBeforeCursor(3000, 0), b = a == null ? null : ic.getTextAfterCursor(1000, 0);
        if (a == null) return;
        String s = b == null ? a.toString() : a.toString() + b;
        if (!s.trim().isEmpty()) { draft = s; return; }
        if (erasing) forgetSpoken(); else if (!draft.isEmpty()) learnSent();
    }

    private void learnSent() {
        String s = draft;
        java.util.Set<String> spoken = new java.util.HashSet<>(spokenWords);
        forgetSpoken();
        if (!learns || spoken.isEmpty()) return;
        Context app = getApplicationContext();
        READER.execute(() -> {
            int n = 0;
            for (int i = 0; i < 2; i++) { // در یک پیام فارسی و انگلیسی با هم می‌آیند
                Words w;
                synchronized (WORDS) { w = WORDS[i]; }
                if (w != null) n += w.learnSent(s, spoken);
            }
            if (Flavor.TEST) Log.i("VoiceType", "LEARNED " + n);
        });
        save(app);
    }

    private void forgetSpoken() { spokenWords.clear(); draft = ""; erasing = false; }

    // ---------- ظاهر ----------

    @Override public View onCreateInputView() {
        ui = Ui.keyboard(this);
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout all = new FrameLayout(this);
        all.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // جای کلیدها مثل کیبوردهای معمولی
        all.setBackgroundColor(ui.board);

        int top = ui.dp(wide ? 42 : 52), side = ui.dp(44), pad = ui.dp(3), key = ui.dp(wide ? new int[] { 36, 40, 46 }[Settings.height()] : new int[] { 48, 54, 62 }[Settings.height()]);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(pad, 0, pad, 0);
        texts = tool(R.drawable.ic_texts, "متن‌های کپی‌شده و آماده", v -> open(panel instanceof ClipPanel ? null : new ClipPanel(this, ui, this)));
        paste = tool(R.drawable.ic_paste, "جای‌گذاری", v -> paste());
        undo = tool(R.drawable.ic_undo, "پاک کردن آخرین جمله", v -> dictation.undo(this));
        tools = tool(R.drawable.ic_settings, "تنظیمات و تم", v -> openSettings(null));
        for (View v : new View[] { texts, paste, undo, tools }) bar.addView(v, new LinearLayout.LayoutParams(side, side));
        gap = new View(this);
        bar.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        ideas = new LinearLayout(this);
        ideas.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(ideas, new LinearLayout.LayoutParams(0, -1, 1));
        note = ui.label("", 14.5f, ui.accentText, 1);
        note.setGravity(Gravity.CENTER);
        note.setMaxLines(2);
        note.setLineSpacing(0, 1);
        note.setTextDirection(View.TEXT_DIRECTION_RTL);
        bar.addView(note, new LinearLayout.LayoutParams(0, -1, 1));
        mic = new MicBar(this, ui, dictation);
        mic.setOnClickListener(v -> { Ui.tap(v); pressMic(); });
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(ui.dp(MicBar.WIDE), ui.dp(wide ? 36 : 42));
        m.setMargins(ui.dp(4), 0, ui.dp(3), 0);
        bar.addView(mic, m);
        all.addView(bar, new FrameLayout.LayoutParams(-1, top));

        keys = new Keys(this, ui, this, key);
        board = new FrameLayout(this);
        FrameLayout.LayoutParams k = new FrameLayout.LayoutParams(-1, -2);
        k.setMargins(pad, top, pad, ui.dp(4));
        all.addView(keys, k);
        all.addView(board, new FrameLayout.LayoutParams(k));
        // هم‌اندازه‌ی کل کیبورد است تا حرف بزرگ‌شده‌ی ردیف بالا هم دیده شود
        all.addView(keys.over(), new FrameLayout.LayoutParams(-1, -1));
        panel = null;
        shown = new ArrayList<>();
        emoji = null;
        show(page);

        Window w = getWindow().getWindow();
        if (w != null) {
            w.setNavigationBarColor(ui.board);
            if (Build.VERSION.SDK_INT >= 26) {
                int f = w.getDecorView().getSystemUiVisibility(), light = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                w.getDecorView().setSystemUiVisibility(ui.dark ? f & ~light : f | light);
            }
        }
        where();
        changed();
        return all;
    }

    private View gap;

    private void where() {
        // بار دوم وقتی است که جای پنجره، بالای دکمه‌های خود گوشی، قطعی شده
        if (Flavor.TEST) for (int wait : new int[]{700, 2200}) mic.postDelayed(() -> {
            int[] at = new int[2];
            mic.getLocationOnScreen(at);
            Log.i("VoiceType", "MICBAR " + (at[0] + mic.getWidth() - ui.dp(MicBar.WIDE) / 2) + " " + (at[1] + mic.getHeight() / 2));
        }, wait);
    }

    private View tool(int icon, String name, View.OnClickListener go) {
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(ui.dim));
        int p = ui.dp(11);
        i.setPadding(p, p, p, p);
        i.setBackground(ui.press(0, 22, 0));
        i.setContentDescription(name);
        i.setOnClickListener(v -> { Ui.tap(v); go.onClick(v); });
        return i;
    }

    private void show(Page p) {
        page = p;
        keys.shift(0);
        boolean search = emoji != null && emoji.searching(); // نامِ ایموجی‌ها فارسی است
        keys.swiping(p == Page.LETTERS && !secret && !search && Settings.swipe());
        keys.show(p == Page.NUMBERS || p == Page.PHONE ? Board.numbers(p == Page.PHONE)
            : p == Page.LETTERS ? Board.letters(persian || search, Settings.marks() && !search) : Board.symbols(persian, p == Page.MORE));
    }

    /** اول جمله‌ی انگلیسی خودش بزرگ می‌شود. */
    private void capital() {
        if (keys == null || persian || page != Page.LETTERS || keys.shift() == 2) return;
        InputConnection ic = getCurrentInputConnection();
        EditorInfo i = getCurrentInputEditorInfo();
        keys.shift(ic != null && i != null && i.inputType != 0 && ic.getCursorCapsMode(i.inputType) != 0 ? 1 : 0);
    }

    // ---------- واژه‌نامه، سوایپ و پیشنهاد ----------

    private Words words() { synchronized (WORDS) { return WORDS[persian ? 0 : 1]; } }

    private void read() {
        boolean fa = persian;
        if (words() != null) return;
        String own = fa ? Settings.words() : "";
        READER.execute(() -> {
            synchronized (WORDS) { if (WORDS[fa ? 0 : 1] != null) return; }
            try {
                String lang = fa ? "fa" : "en";
                Words w = new Words(getAssets().open("words/" + lang + ".txt"), getAssets().open("words/" + lang + ".lm"), fa, own);
                if (net == null) net = new Swipe(getAssets().open("words/swipe.net"));
                File f = learned(this, fa);
                if (f.exists()) w.load(all(f));
                synchronized (WORDS) { WORDS[fa ? 0 : 1] = w; }
                if (Flavor.TEST) Log.i("VoiceType", "WORDS " + lang + " " + w.size());
                main.post(this::thinkSoon);
            } catch (IOException e) { throw new IllegalStateException(e); }
        });
    }

    /** برای مرتب کردنِ متنِ صوتی (TextFix). */
    static String join(String a, String b) {
        Words d;
        synchronized (WORDS) { d = WORDS[0]; }
        return Words.join(a, b, d);
    }

    private static File learned(Context c, boolean fa) { return new File(c.getFilesDir(), fa ? "learned-fa.txt" : "learned-en.txt"); }

    private static String all(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        try (java.io.DataInputStream d = new java.io.DataInputStream(new FileInputStream(f))) { d.readFully(b); }
        return new String(b, "UTF-8");
    }

    /** یادگرفته‌ها در حافظه‌ی خصوصی برنامه نگه داشته می‌شوند. */
    private static void save(Context c) {
        Context app = c.getApplicationContext();
        READER.execute(() -> {
            for (int i = 0; i < 2; i++) {
                Words w;
                synchronized (WORDS) { w = WORDS[i]; }
                String s = w == null ? null : w.save();
                if (s == null) continue;
                File f = learned(app, i == 0), part = new File(f.getPath() + ".new");
                try (FileOutputStream o = new FileOutputStream(part)) { o.write(s.getBytes("UTF-8")); }
                catch (IOException e) { Log.w("VoiceType", "learned words not saved", e); continue; }
                if (!part.renameTo(f)) Log.w("VoiceType", "learned words not saved");
            }
        });
    }

    static void forgetWords(Context c) {
        Context app = c.getApplicationContext();
        READER.execute(() -> {
            synchronized (WORDS) { WORDS[0] = WORDS[1] = null; }
            for (int i = 0; i < 2; i++) { File f = learned(app, i == 0); if (f.exists() && !f.delete()) Log.w("VoiceType", "learned words not deleted"); }
        });
    }

    /** متنِ پیش از کلمه‌ای که مکان‌نما ته آن است (n حرفِ آخر کنار گذاشته می‌شود). */
    private static CharSequence textBefore(InputConnection ic, int n) {
        CharSequence s = ic.getTextBeforeCursor(LOOK_BACK, 0);
        return s == null || s.length() < n ? "" : s.subSequence(0, s.length() - n);
    }

    /** کلمه‌ی پیش از مکان‌نما پذیرفته شد: یاد گرفته می‌شود. */
    private void accept(InputConnection ic, boolean sure) {
        checked = "";
        Words d = words();
        if (!learns || d == null) return;
        String w = wordBefore(ic);
        if (!w.isEmpty() && w.length() < WORD_MAX) { String b = textBefore(ic, w.length()).toString(); READER.execute(() -> d.learn(b, w, sure)); }
    }

    /** پیش از فاصله یا علامت: اگر کلمه‌ی تایپ‌شده غلط باشد درست می‌شود. */
    private void correct(InputConnection ic, String end) {
        wrong = right = "";
        Words d = words();
        String w = wordBefore(ic);
        if (d == null || !helped || w.isEmpty() || w.length() >= WORD_MAX || !byHand || !TextUtils.isEmpty(ic.getSelectedText(0))) return;
        if (swiped.isEmpty() && Settings.fix() && page == Page.LETTERS) {
            CharSequence before = textBefore(ic, w.length());
            String s = stuck(before) ? null : checked.equals(before + "\n" + w) ? checkedTo : d.fix(w, d.context(before));
            if (s != null) {
                if (Character.isUpperCase(w.charAt(0))) s = capital(s);
                ic.deleteSurroundingText(w.length(), 0);
                ic.commitText(s, 1);
                wrong = w;
                right = s + end;
                if (Flavor.TEST) Log.i("VoiceType", "FIX " + w + " > " + s);
                return; // شاید کاربر برش گرداند؛ چیزی یاد گرفته نمی‌شود
            }
        }
        CharSequence before = textBefore(ic, w.length());
        if (persian && Settings.halfSpace() && before.length() > 1 && before.charAt(before.length() - 1) == ' ') {
            int b = before.length() - 1, a = b;
            while (a > 0 && Words.inWord(before.charAt(a - 1))) a--;
            String last = before.subSequence(a, b).toString(), all = Words.join(last, w, d);
            if (all != null) {
                ic.deleteSurroundingText(last.length() + 1 + w.length(), 0);
                ic.commitText(all, 1);
                wrong = last + " " + w;
                right = all + end;
                if (Flavor.TEST) Log.i("VoiceType", "JOIN " + wrong + " > " + all);
                return;
            }
        }
        accept(ic, false);
    }

    /** کلمه‌ای که مکان‌نما ته آن است. */
    private static String wordBefore(InputConnection ic) {
        CharSequence s = ic == null ? null : ic.getTextBeforeCursor(WORD_MAX, 0);
        if (s == null) return "";
        int i = s.length();
        while (i > 0 && Words.inWord(s.charAt(i - 1))) i--;
        return s.subSequence(i, s.length()).toString();
    }

    /** بقیه‌ی کلمه‌ای که مکان‌نما وسط آن است. */
    private static String wordAfter(InputConnection ic) {
        CharSequence s = ic == null ? null : ic.getTextAfterCursor(WORD_MAX, 0);
        if (s == null) return "";
        int i = 0;
        while (i < s.length() && Words.inWord(s.charAt(i))) i++;
        return s.subSequence(0, i).toString();
    }

    /** کلمه‌ای که بعد از کلمه‌ی زیر مکان‌نما می‌آید؛ خالی اگر جمله همان‌جا تمام شده باشد. */
    private static String nextWord(InputConnection ic, int skip) {
        CharSequence s = ic.getTextAfterCursor(WORD_MAX * 2, 0);
        int a = skip;
        if (s == null || a >= s.length() || s.charAt(a) != ' ') return "";
        int b = ++a;
        while (b < s.length() && Words.inWord(s.charAt(b))) b++;
        return s.subSequence(a, b).toString();
    }

    private void thinkSoon() {
        main.removeCallbacks(think);
        main.postDelayed(think, 60);
    }

    private void think() {
        if (emoji != null && emoji.searching()) return; // جای پیشنهادها دست جست‌وجوست
        InputConnection ic = getCurrentInputConnection();
        if (!helped || ic == null || dictation.mine(this)) { ideas(new ArrayList<>()); return; }
        String w = wordBefore(ic), rest = wordAfter(ic), whole = w + rest;
        if (!swiped.isEmpty() && whole.equals(swiped)) return; // پیشنهادهای خود سوایپ می‌مانند
        swiped = "";
        Words d = words();
        if (!whole.isEmpty() && (!rest.isEmpty() || !byHand)) {
            if (whole.equals(fixed)) return; // شاید یکی دیگر از همان گزینه‌ها را بخواهد
            fixed = "";
            fix(ic, d, w, rest);
            return;
        }
        fixed = "";
        fixing = false;
        int id = ++asked;
        CharSequence before = textBefore(ic, w.length());
        if (!Settings.suggest() || d == null || w.length() >= WORD_MAX || Words.marked(w) || !byHand || w.isEmpty() && before.length() == 0) { ideas(new ArrayList<>()); return; }
        boolean big = !persian && (w.isEmpty() ? keys.shift() == 1 : Character.isUpperCase(w.charAt(0))), fix = Settings.fix();
        boolean loud = loud(w) || w.isEmpty() && keys.shift() == 2, free = fix && !stuck(before);
        READER.execute(() -> {
            if (id != asked) return; // حرف بعدی هم زده شده است
            int[] c = d.context(before);
            List<String> l = w.isEmpty() ? d.next(c[0], c[1], 3) : d.suggest(w, c, 3);
            if (!w.isEmpty()) {
                // آن‌چه با فاصله نوشته خواهد شد وسط است: درست‌شده‌ی غلط، یا خود نوشته
                String f = free ? d.fix(w, c) : null;
                if (f != null) { l.remove(f); l.add(0, f); }
                if (free) main.post(() -> { checked = before + "\n" + w; checkedTo = f; });
            }
            for (int i = 0; i < l.size(); i++) if (loud) l.set(i, l.get(i).toUpperCase(java.util.Locale.ENGLISH)); else if (big) l.set(i, capital(l.get(i)));
            // آن‌چه خود کاربر نوشته همیشه یکی از گزینه‌هاست
            if (!w.isEmpty() && !l.contains(w)) l.add(Math.min(1, l.size()), w);
            while (l.size() > 3) l.remove(3);
            main.post(() -> { if (id == asked) ideas(l); });
        });
    }

    /** کاربر روی کلمه‌ای زده: کلمه‌های نزدیک به آن می‌آیند تا با یک لمس عوض شود. */
    private void fix(InputConnection ic, Words d, String w, String rest) {
        String whole = w + rest, after = nextWord(ic, rest.length());
        int id = ++asked;
        if (d == null || whole.length() >= WORD_MAX || !TextUtils.isEmpty(ic.getSelectedText(0))) { ideas(new ArrayList<>()); return; }
        CharSequence before = textBefore(ic, w.length());
        READER.execute(() -> {
            List<String> l = d.alike(whole, d.context(before), after, 3);
            if (Character.isUpperCase(whole.charAt(0))) for (int i = 0; i < l.size(); i++) l.set(i, capital(l.get(i)));
            main.post(() -> { if (id == asked) { fixing = !l.isEmpty(); ideas(l); } });
        });
    }

    /** همه‌ی حرف‌ها بزرگ نوشته شده‌اند. */
    private static boolean loud(String w) { return w.length() > 1 && w.charAt(1) < 128 && w.equals(w.toUpperCase(java.util.Locale.ENGLISH)) && !w.equals(w.toLowerCase(java.util.Locale.ENGLISH)); }

    /** چسبیده به چیزی مثل @ و # و / و عدد: نام کاربری، نشانی یا هشتگ است و دست نمی‌خورد. */
    private static boolean stuck(CharSequence before) {
        if (before.length() == 0) return false;
        char c = before.charAt(before.length() - 1);
        return Character.isDigit(c) || "@#/\\_-.&=+$%~".indexOf(c) >= 0;
    }

    private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /** بهترین گزینه وسط است، مثل جیبورد. */
    private void ideas(List<String> l) {
        if (ideas == null || l.equals(shown) || emoji != null && emoji.searching()) return;
        shown = l;
        ideas.removeAllViews();
        int[] order = l.size() == 3 ? new int[] { 1, 0, 2 } : l.size() == 2 ? new int[] { 1, 0 } : new int[] { 0 };
        if (!l.isEmpty()) for (int i = 0; i < order.length; i++) {
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(ui.line);
                ideas.addView(line, new LinearLayout.LayoutParams(Math.max(1, ui.dp(1)), ui.dp(22)));
            }
            String s = l.get(order[i]);
            TextView t = ui.label(s, 17, ui.text, order[i] == 0 ? 1 : 0);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.START);
            t.setPadding(ui.dp(4), 0, ui.dp(4), 0);
            t.setBackground(ui.press(0, 12, 0));
            t.setOnClickListener(v -> { Ui.tap(v); pick(s); });
            ideas.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
        }
        if (Flavor.TEST) Log.i("VoiceType", "IDEAS " + l);
        changed();
    }

    private void pick(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String w = wordBefore(ic);
        touched = SystemClock.elapsedRealtime();
        if (fixing && (!byHand || !wordAfter(ic).isEmpty())) { replace(ic, w, wordAfter(ic), s); return; }
        boolean swipe = !swiped.isEmpty() && w.equals(swiped);
        checked = "";
        ic.beginBatchEdit();
        ic.deleteSurroundingText(w.length(), 0);
        ic.commitText(swipe ? s : s + " ", 1);
        ic.endBatchEdit();
        byHand = true;
        wrong = right = "";
        if (!swipe && learns && words() != null) { Words d = words(); String b = textBefore(ic, s.length() + 1).toString(); READER.execute(() -> d.learn(b, s, s.equals(w))); }
        if (swipe) { swiped = s; return; } // شاید باز هم گزینه‌ی دیگری را بخواهد
        softSpace = true;
        thinkSoon();
    }

    /** کلِ کلمه عوض می‌شود و کلمه‌ی قبلی جای آن در گزینه‌ها می‌نشیند تا بشود برگشت. */
    private void replace(InputConnection ic, String w, String rest, String s) {
        ic.beginBatchEdit();
        ic.finishComposingText();
        ic.deleteSurroundingText(w.length(), rest.length());
        ic.commitText(s, 1);
        ic.endBatchEdit();
        fixed = s;
        List<String> l = new ArrayList<>(shown);
        int i = l.indexOf(s);
        if (i >= 0) l.set(i, w + rest);
        ideas(l);
        Words d = words();
        if (learns && d != null) { String b = textBefore(ic, s.length()).toString(); READER.execute(() -> d.learn(b, s, false)); }
    }

    @Override public void swiping(float[] x, float[] y, float[] t, int n) {
        Words d = words();
        Swipe net = VoiceKeyboard.net;
        InputConnection ic = getCurrentInputConnection();
        if (d == null || net == null || ic == null) return;
        String letters = persian ? Words.PERSIAN : Words.ENGLISH;
        float[][] c = keys.centers(letters);
        int k = letters.length(), id = ++asked;
        CharSequence before = textBefore(ic, 0);
        READER.execute(() -> {
            if (id != asked) return;
            List<String> l = d.swipe(net, x, y, t, n, c[0], c[1], c[0][k], c[1][k], d.context(before), 3);
            main.post(() -> { if (id == asked && !l.isEmpty()) ideas(l); });
        });
    }

    @Override public void swipe(float[] x, float[] y, float[] t, int n) {
        touched = SystemClock.elapsedRealtime();
        Words d = words();
        Swipe net = VoiceKeyboard.net;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (d == null || net == null) { read(); message("واژه‌نامه دارد آماده می‌شود؛ یک لحظه بعد دوباره بکشید."); return; }
        String letters = persian ? Words.PERSIAN : Words.ENGLISH;
        float[][] c = keys.centers(letters);
        int k = letters.length();
        List<String> l = d.swipe(net, x, y, t, n, c[0], c[1], c[0][k], c[1][k], d.context(textBefore(ic, 0)), 3);
        asked++;
        if (l.isEmpty()) { ideas(l); message("این شکل را نشناختم؛ دوباره بکشید."); return; }
        if (keys.shift() > 0) for (int i = 0; i < l.size(); i++) l.set(i, keys.shift() == 2 ? l.get(i).toUpperCase(java.util.Locale.ENGLISH) : capital(l.get(i)));
        if (dictation.mine(this)) dictation.touch();
        dictation.spoken();
        if (byHand) correct(ic, "");
        byHand = true;
        CharSequence b = ic.getTextBeforeCursor(1, 0);
        boolean gap = b != null && b.length() == 1 && (Character.isLetterOrDigit(b.charAt(0)) || ".،؛:؟!,;?)»…".indexOf(b.charAt(0)) >= 0);
        ic.commitText((gap ? " " : "") + l.get(0), 1);
        swiped = l.get(0);
        softSpace = false;
        wrong = right = "";
        if (Flavor.TEST) Log.i("VoiceType", "SWIPE " + l);
        if (keys.shift() == 1) keys.shift(0);
        ideas(l);
    }

    // ---------- صفحه‌های روی کیبورد: ایموجی و متن‌ها ----------

    private void open(View v) {
        closePanel();
        if (v == null) return;
        panel = v;
        if (v instanceof EmojiPanel) emoji = (EmojiPanel) v;
        board.addView(v, new FrameLayout.LayoutParams(-1, keys.getHeight()));
        changed();
    }

    @Override public void closePanel() {
        boolean search = emoji != null && emoji.searching();
        if (panel != null) board.removeView(panel);
        panel = null;
        emoji = null;
        if (search) { shown = new ArrayList<>(); ideas.removeAllViews(); show(Page.LETTERS); capital(); thinkSoon(); }
        changed();
    }

    /** جست‌وجوی ایموجی: حرف‌های کیبورد به‌جای کادر، در نوارِ بالا نوشته می‌شوند و ایموجی‌ها همان‌جا می‌آیند. */
    @Override public void searchEmoji() {
        EmojiPanel e = emoji;
        if (e == null) return;
        board.removeView(panel);
        panel = null;
        ideas.removeAllViews();
        ideas.addView(e.search(), new LinearLayout.LayoutParams(-1, -1));
        show(Page.LETTERS);
        changed();
    }

    @Override public void put(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (dictation.mine(this)) dictation.touch();
        touched = SystemClock.elapsedRealtime();
        ready();
        dictation.spoken();
        ic.commitText(s, 1);
        if (panel instanceof ClipPanel) closePanel();
    }

    @Override public void paste() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        touched = SystemClock.elapsedRealtime();
        ready();
        // راهِ خود برنامه عکس را هم می‌گذارد؛ اگر بلد نبود، متن نوشته می‌شود
        String s = clips.now();
        if (s != null) ic.commitText(s, 1);
        else if (!ic.performContextMenuAction(android.R.id.paste)) message("چیزی کپی نشده است.");
        if (panel instanceof ClipPanel) closePanel();
    }

    @Override public void newText() { openSettings("texts"); }

    // ---------- کلیدها ----------

    private static boolean spaceBefore(InputConnection ic) {
        CharSequence b = ic.getTextBeforeCursor(1, 0);
        return b != null && b.length() == 1 && b.charAt(0) == ' ';
    }

    @Override public void text(String s) {
        if (emoji != null && emoji.searching()) { emoji.type(s); return; }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        touched = SystemClock.elapsedRealtime();
        erased.clear();
        erasing = false;
        boolean mark = s.length() == 1 && ".،؛:؟!,;?".contains(s), letter = Character.isLetter(s.charAt(0)), moved = false;
        if (dictation.mine(this)) dictation.touch();
        if (dictation.spoken() && mark && spaceBefore(ic)) dictation.mark(this, s);
        else {
            boolean after = letter && !swiped.isEmpty() && wordBefore(ic).equals(swiped);
            ic.beginBatchEdit();
            if (mark || after) correct(ic, s); else wrong = right = "";
            // «کلمه ،» ← «کلمه، »: علامت می‌چسبد و فاصله بعد از آن می‌آید
            if ((mark || ")»".contains(s)) && softSpace && spaceBefore(ic)) { ic.deleteSurroundingText(1, 0); moved = mark && !s.equals(":"); }
            // حرفی که بعد از یک کلمه‌ی سوایپ‌شده زده می‌شود، شروع کلمه‌ی بعدی است
            ic.commitText(after ? " " + s : moved ? s + " " : s, 1);
            ic.endBatchEdit();
        }
        byHand = true;
        swiped = "";
        softSpace = moved;
        if (keys.shift() == 1) keys.shift(0);
    }

    @Override public boolean hold(int code) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showInputMethodPicker();
        return true;
    }

    @Override public void key(int code) {
        InputConnection ic = getCurrentInputConnection();
        touched = SystemClock.elapsedRealtime();
        if (emoji != null && emoji.searching()) { emoji.key(code); return; }
        switch (code) {
            case Board.SHIFT:
                long now = System.currentTimeMillis();
                keys.shift(keys.shift() == 2 ? 0 : keys.shift() == 1 && now - shiftAt < 350 ? 2 : keys.shift() == 1 ? 0 : 1);
                shiftAt = now;
                return;
            case Board.LANG:
                persian = !persian;
                if (!secret) Settings.set("persian", persian);
                show(page == Page.NUMBERS || page == Page.PHONE ? Page.LETTERS : page);
                swiped = "";
                dictation.language(this);
                if (!secret && Dictation.allowed(this) && !dictation.mine(this)) dictation.preload(this);
                changed();
                read();
                capital();
                thinkSoon();
                return;
            case Board.EMOJI: open(new EmojiPanel(this, ui, this)); return;
            case Board.MARKS: Settings.set("marks", !Settings.marks()); look = Settings.look(); show(Page.LETTERS); return;
            case Board.SYMBOLS: show(Page.SYMBOLS); return;
            case Board.MORE: show(page == Page.MORE ? Page.SYMBOLS : Page.MORE); return;
            case Board.LETTERS: show(Page.LETTERS); capital(); return;
        }
        if (ic == null) return;
        if (dictation.mine(this)) dictation.touch();
        erased.clear();
        dropped = "";
        erasing = code == Board.ERASE;
        long past = touched - spaceAt;
        spaceAt = code == Board.SPACE ? touched : 0;
        boolean ours = dictation.spoken() || softSpace; // فاصله همین حالا هم گذاشته شده است
        String last = swiped;
        if (code == Board.SPACE && past < 600 && Settings.dotSpace() && dot(ic)) { swiped = ""; softSpace = false; wrong = right = ""; return; }
        if (code == Board.SPACE) correct(ic, " ");
        else if (code == Board.ENTER) { if (byHand) accept(ic, false); } // پیامی که دارد می‌رود بی‌خبر عوض نمی‌شود
        else if (code != Board.ERASE) wrong = right = "";
        swiped = "";
        softSpace = false;
        switch (code) {
            case Board.SPACE:
                if (!ours || !spaceBefore(ic)) ic.commitText(" ", 1);
                if (page == Page.SYMBOLS || page == Page.MORE) show(Page.LETTERS);
                break;
            case Board.HALF_SPACE: ic.commitText("\u200c", 1); break;
            case Board.ERASE:
                CharSequence end = right.isEmpty() ? null : ic.getTextBeforeCursor(right.length(), 0);
                if (end != null && right.contentEquals(end)) { // اصلاح خودکار را نمی‌خواست
                    ic.beginBatchEdit();
                    ic.deleteSurroundingText(right.length(), 0);
                    ic.commitText(wrong, 1);
                    accept(ic, true);
                    ic.commitText(right.substring(right.length() - 1), 1);
                    ic.endBatchEdit();
                    wrong = right = "";
                    break;
                }
                wrong = right = "";
                CharSequence one = TextUtils.isEmpty(ic.getSelectedText(0)) ? ic.getTextBeforeCursor(1, 0) : null;
                dropped = one == null || one.length() == 0 || Character.isSurrogate(one.charAt(0)) || one.charAt(0) >= '\ufe00' ? "" : one.toString();
                // کلمه‌ی سوایپ‌شده یک‌جا پاک می‌شود
                if (!last.isEmpty() && wordBefore(ic).equals(last) && TextUtils.isEmpty(ic.getSelectedText(0))) { ic.deleteSurroundingText(last.length(), 0); dropped = last; }
                else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                break;
            case Board.ENTER: sending(); enter(ic); break;
        }
    }

    /** دو بار فاصله بعد از کلمه، نقطه می‌شود. */
    private static boolean dot(InputConnection ic) {
        CharSequence b = ic.getTextBeforeCursor(2, 0);
        if (b == null || b.length() < 2 || b.charAt(1) != ' ' || !(Character.isLetterOrDigit(b.charAt(0)) || ")»\"".indexOf(b.charAt(0)) >= 0 || Words.mark(b.charAt(0)))) return false;
        ic.beginBatchEdit();
        ic.deleteSurroundingText(1, 0);
        ic.commitText(". ", 1);
        ic.endBatchEdit();
        return true;
    }

    @Override public void eraseWord(boolean back) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || emoji != null && emoji.searching()) return;
        touched = SystemClock.elapsedRealtime();
        erasing = !back;
        if (back) { if (!erased.isEmpty()) ic.commitText(erased.pop(), 1); return; }
        if (dictation.mine(this)) dictation.touch();
        CharSequence s = ic.getTextBeforeCursor(LOOK_BACK, 0);
        if (s == null || !TextUtils.isEmpty(ic.getSelectedText(0))) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); erased.push(""); return; }
        int n = s.length(), i = n;
        while (i > 0 && Character.isWhitespace(s.charAt(i - 1))) i--;
        int end = i;
        while (i > 0 && Words.inWord(s.charAt(i - 1))) i--;
        if (i == end) while (i > 0 && Character.isDigit(s.charAt(i - 1))) i--;
        if (i == end && i > 0) { // علامت یا ایموجی؛ ایموجی چند نویسه است و نصفه نمی‌ماند
            java.text.BreakIterator b = java.text.BreakIterator.getCharacterInstance();
            b.setText(s.subSequence(0, i).toString());
            b.last();
            i = Math.max(0, b.previous());
        }
        if (i == n) { erased.push(""); return; }
        erased.push(s.subSequence(i, n) + (erased.isEmpty() ? dropped : ""));
        dropped = "";
        ic.deleteSurroundingText(n - i, 0);
        ready();
    }

    @Override public void move(boolean right) {
        touched = SystemClock.elapsedRealtime();
        if (dictation.mine(this)) dictation.touch();
        dictation.spoken();
        swiped = "";
        softSpace = false;
        sendDownUpKeyEvents(right ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
    }

    private void enter(InputConnection ic) {
        EditorInfo i = getCurrentInputEditorInfo();
        int a = i.imeOptions & EditorInfo.IME_MASK_ACTION;
        if ((i.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 && a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED) ic.performEditorAction(a);
        else sendKeyChar('\n');
    }

    private void openSettings(String at) {
        startActivity(new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("at", at));
        requestHideSelf(0);
    }

    private void openApp(boolean mic) {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mic", mic));
        requestHideSelf(0);
    }
}

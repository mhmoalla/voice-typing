package ir.moalla.voicetype;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** کیبورد کامل فارسی و انگلیسی، شبیه جیبورد، که میکروفون بزرگش همیشه بالای کلیدهاست. */
public final class VoiceKeyboard extends InputMethodService implements Dictation.Host, Keys.Host {
    private enum Page { LETTERS, SYMBOLS, MORE, NUMBERS, PHONE }

    /** واژه‌نامه‌ها یک بار و بیرون از نخ اصلی خوانده می‌شوند. */
    private static final ExecutorService READER = Executors.newSingleThreadExecutor();
    private static final Words[] WORDS = new Words[2];
    private static final int WORD_MAX = 48, LOOK_BACK = 120;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Dictation dictation;
    private Ui ui;
    private MicBar mic;
    private Keys keys;
    private FrameLayout board;
    private LinearLayout ideas;
    private View emoji, undo, tools;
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
    private volatile int asked;
    private List<String> shown = new ArrayList<>();
    private final Runnable forget = () -> { said = null; changed(); }, think = this::think;

    @Override public void onCreate() {
        super.onCreate();
        Settings.open(this);
        dictation = Dictation.get(this);
        persian = Settings.persian();
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        setInputView(onCreateInputView());
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (!restarting) dictation.fieldChanged(this);
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        int kind = info.inputType & InputType.TYPE_MASK_CLASS, form = info.inputType & InputType.TYPE_MASK_VARIATION;
        boolean text = kind == InputType.TYPE_CLASS_TEXT;
        secret = (text && (form == InputType.TYPE_TEXT_VARIATION_PASSWORD || form == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || form == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
            || (kind == InputType.TYPE_CLASS_NUMBER && form == InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        boolean latin = secret || (text && (form == InputType.TYPE_TEXT_VARIATION_URI || form == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || form == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS));
        helped = text && !latin && (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0;
        learns = helped && Settings.learn() && (Build.VERSION.SDK_INT < 26 || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0);
        int a = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean line = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        keys.enterIcon(line ? R.drawable.ic_enter : a == EditorInfo.IME_ACTION_SEND ? R.drawable.ic_send : a == EditorInfo.IME_ACTION_SEARCH ? R.drawable.ic_search : R.drawable.ic_enter);
        if (!restarting) {
            // نشانی سایت و ایمیل و رمز انگلیسی است؛ زبانی که کاربر برای بقیه‌ی جاها انتخاب کرده عوض نمی‌شود
            persian = !latin && Settings.persian();
            swiped = "";
            softSpace = byHand = false;
            wrong = right = "";
            closeEmoji();
            show(kind == InputType.TYPE_CLASS_PHONE ? Page.PHONE : kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_DATETIME ? Page.NUMBERS : Page.LETTERS);
            if (secret && dictation.mine(this)) dictation.stop();
            if (Settings.autoStart() && !secret && dictation.state() == Dictation.State.IDLE && Dictation.allowed(this)) dictation.start(this);
            else if (!secret && Dictation.allowed(this)) dictation.preload();
        }
        ideas(new ArrayList<>());
        where();
        read();
        capital();
        thinkSoon();
        changed();
    }

    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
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
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- Dictation.Host ----------

    @Override public Conn conn() {
        InputConnection ic = getCurrentInputConnection();
        return ic == null || !getCurrentInputStarted() ? null : new ImeConn(ic, getCurrentInputEditorInfo());
    }

    @Override public void changed() {
        if (mic == null) return;
        boolean busy = dictation.mine(this);
        mic.show(busy ? dictation.state() : Dictation.State.IDLE, said, secret ? "در کادر رمز، میکروفون خاموش است" : null);
        boolean list = !busy && said == null && !secret && !shown.isEmpty();
        ideas.setVisibility(list ? View.VISIBLE : View.GONE);
        undo.setVisibility(list || secret ? View.GONE : View.VISIBLE);
        tools.setVisibility(list || busy ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) mic.getLayoutParams();
        int w = list ? ui.dp(62) : 0;
        if (p.width != w) { p.width = w; p.weight = list ? 0 : 1; mic.setLayoutParams(p); where(); }
    }

    @Override public void message(String text) {
        said = text;
        main.removeCallbacks(forget);
        main.postDelayed(forget, 4500);
        changed();
    }

    // ---------- ظاهر ----------

    @Override public View onCreateInputView() {
        ui = new Ui(this);
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout all = new FrameLayout(this);
        all.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // جای کلیدها مثل کیبوردهای معمولی
        all.setBackgroundColor(ui.board);

        int top = ui.dp(wide ? 42 : 56), side = ui.dp(44), pad = ui.dp(3), key = ui.dp(wide ? 40 : 54);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(pad, 0, pad, 0);
        tools = tool(R.drawable.ic_settings, "تنظیمات", v -> openApp(false));
        undo = tool(R.drawable.ic_undo, "پاک کردن آخرین جمله", v -> dictation.undo(this));
        bar.addView(tools, new LinearLayout.LayoutParams(side, side));
        bar.addView(undo, new LinearLayout.LayoutParams(side, side));
        ideas = new LinearLayout(this);
        ideas.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(ideas, new LinearLayout.LayoutParams(0, -1, 1));
        mic = new MicBar(this, ui, dictation);
        mic.setOnClickListener(v -> {
            if (secret) return;
            Ui.tap(v);
            swiped = "";
            softSpace = byHand = false;
            wrong = right = "";
            if (Dictation.allowed(this)) { said = null; dictation.toggle(this); } else openApp(true);
        });
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(0, ui.dp(wide ? 36 : 46), 1);
        m.setMargins(ui.dp(4), 0, ui.dp(4), 0);
        bar.addView(mic, m);
        all.addView(bar, new FrameLayout.LayoutParams(-1, top));

        keys = new Keys(this, ui, this, key);
        board = new FrameLayout(this);
        FrameLayout.LayoutParams k = new FrameLayout.LayoutParams(-1, -2);
        k.setMargins(pad, top, pad, ui.dp(4));
        all.addView(keys, k);
        all.addView(board, new FrameLayout.LayoutParams(k));
        // هم‌اندازه‌ی کل کیبورد است تا حرف بزرگ‌شده‌ی ردیف بالا هم دیده شود
        all.addView(keys.over(), new FrameLayout.LayoutParams(-1, top + key * 4));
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

    private void where() {
        if (Flavor.TEST) mic.postDelayed(() -> {
            int[] at = new int[2];
            mic.getLocationOnScreen(at);
            Log.i("VoiceType", "MICBAR " + (at[0] + mic.getWidth() / 2) + " " + (at[1] + mic.getHeight() / 2));
        }, 700);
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
        keys.swiping(p == Page.LETTERS && !secret && Settings.swipe());
        keys.show(p == Page.NUMBERS || p == Page.PHONE ? Board.numbers(p == Page.PHONE)
            : p == Page.LETTERS ? Board.letters(persian) : Board.symbols(persian, p == Page.MORE));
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
        if (!helped && !Settings.swipe()) return;
        boolean fa = persian;
        if (words() != null) return;
        String own = fa ? Settings.words() : "";
        READER.execute(() -> {
            synchronized (WORDS) { if (WORDS[fa ? 0 : 1] != null) return; }
            try {
                String lang = fa ? "fa" : "en";
                Words w = new Words(getAssets().open("words/" + lang + ".txt"), getAssets().open("words/" + lang + ".lm"), fa, own);
                File f = learned(this, fa);
                if (f.exists()) w.load(all(f));
                synchronized (WORDS) { WORDS[fa ? 0 : 1] = w; }
                if (Flavor.TEST) Log.i("VoiceType", "WORDS " + lang + " " + w.size());
                main.post(this::thinkSoon);
            } catch (IOException e) { throw new IllegalStateException(e); }
        });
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
            String s = d.fix(w, d.context(textBefore(ic, w.length())));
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
        accept(ic, false);
    }
    /** کلمه‌ای که مکان‌نما ته آن است. */
    private static String wordBefore(InputConnection ic) {
        CharSequence s = ic == null ? null : ic.getTextBeforeCursor(WORD_MAX, 0);
        if (s == null) return "";
        int i = s.length();
        while (i > 0 && (Character.isLetter(s.charAt(i - 1)) || s.charAt(i - 1) == '\u200c' || s.charAt(i - 1) == '\'')) i--;
        return s.subSequence(i, s.length()).toString();
    }

    private void thinkSoon() {
        main.removeCallbacks(think);
        main.postDelayed(think, 60);
    }

    private void think() {
        InputConnection ic = getCurrentInputConnection();
        if (!helped || ic == null || dictation.mine(this)) { ideas(new ArrayList<>()); return; }
        String w = wordBefore(ic);
        if (!swiped.isEmpty() && w.equals(swiped)) return; // پیشنهادهای خود سوایپ می‌مانند
        swiped = "";
        Words d = words();
        int id = ++asked;
        CharSequence before = textBefore(ic, w.length());
        if (!Settings.suggest() || d == null || w.length() >= WORD_MAX || !byHand || w.isEmpty() && before.length() == 0) { ideas(new ArrayList<>()); return; }
        boolean big = !persian && (w.isEmpty() ? keys.shift() == 1 : Character.isUpperCase(w.charAt(0))), fix = Settings.fix();
        READER.execute(() -> {
            int[] c = d.context(before);
            List<String> l = w.isEmpty() ? d.next(c[0], c[1], 3) : d.suggest(w, c, 3);
            if (!w.isEmpty()) {
                // آن‌چه با فاصله نوشته خواهد شد وسط است: درست‌شده‌ی غلط، یا خود نوشته
                String f = fix ? d.fix(w, c) : null;
                if (f != null) { l.remove(f); l.add(0, f); }
            }
            for (int i = 0; i < l.size(); i++) if (big) l.set(i, capital(l.get(i)));
            // آن‌چه خود کاربر نوشته همیشه یکی از گزینه‌هاست
            if (!w.isEmpty() && !l.contains(w)) l.add(Math.min(1, l.size()), w);
            while (l.size() > 3) l.remove(3);
            main.post(() -> { if (id == asked) ideas(l); });
        });
    }
    private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /** بهترین گزینه وسط است، مثل جیبورد. */
    private void ideas(List<String> l) {
        if (ideas == null || l.equals(shown)) return;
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
        boolean swipe = !swiped.isEmpty() && w.equals(swiped);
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

    @Override public void swiping(float[] x, float[] y, int n) {
        Words d = words();
        InputConnection ic = getCurrentInputConnection();
        if (d == null || ic == null) return;
        String letters = persian ? Words.PERSIAN : Words.ENGLISH;
        float[][] c = keys.centers(letters);
        int k = letters.length(), id = ++asked;
        CharSequence before = textBefore(ic, 0);
        READER.execute(() -> {
            if (id != asked) return;
            List<String> l = d.swipe(x, y, n, c[0], c[1], c[0][k], c[1][k], d.context(before), 3);
            main.post(() -> { if (id == asked && !l.isEmpty()) ideas(l); });
        });
    }

    @Override public void swipe(float[] x, float[] y, int n) {
        Words d = words();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (d == null) { read(); message("واژه‌نامه دارد آماده می‌شود؛ یک لحظه بعد دوباره بکشید."); return; }
        String letters = persian ? Words.PERSIAN : Words.ENGLISH;
        float[][] c = keys.centers(letters);
        int k = letters.length();
        List<String> l = d.swipe(x, y, n, c[0], c[1], c[0][k], c[1][k], d.context(textBefore(ic, 0)), 3);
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

    // ---------- ایموجی ----------

    private void toggleEmoji() {
        if (emoji != null) { closeEmoji(); return; }
        List<String> all = Emoji.list();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(ui.board);
        box.setClickable(true);
        GridView g = new GridView(this);
        g.setNumColumns(GridView.AUTO_FIT);
        g.setColumnWidth(ui.dp(44));
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setSelector(ui.press(0, 10, 0));
        g.setAdapter(new ArrayAdapter<String>(this, 0, all) {
            @Override public View getView(int at, View old, ViewGroup parent) {
                TextView t = old instanceof TextView ? (TextView) old : new TextView(VoiceKeyboard.this);
                t.setText(getItem(at));
                t.setTextSize(25);
                t.setTextColor(ui.text);
                t.setGravity(Gravity.CENTER);
                t.setLayoutParams(new AdapterView.LayoutParams(-1, ui.dp(46)));
                return t;
            }
        });
        g.setOnItemClickListener((x, v, at, id) -> { Ui.tap(v); text(all.get(at)); Emoji.used(all.get(at)); });
        box.addView(g, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout foot = new LinearLayout(this);
        TextView back = ui.label(persian ? "الفبا" : "ABC", 15, ui.text, 1);
        back.setGravity(Gravity.CENTER);
        back.setBackground(ui.press(ui.special, 22, 0));
        back.setOnClickListener(v -> { Ui.tap(v); closeEmoji(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ui.dp(84), ui.dp(44));
        p.setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        foot.addView(back, p);
        foot.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        View erase = tool(R.drawable.ic_backspace, "پاک کردن", v -> key(Board.ERASE));
        erase.setBackground(ui.press(ui.special, 9, 0));
        foot.addView(erase, new LinearLayout.LayoutParams(p));
        box.addView(foot);
        emoji = box;
        board.addView(box, new FrameLayout.LayoutParams(-1, keys.getHeight()));
    }

    private void closeEmoji() {
        if (emoji == null) return;
        board.removeView(emoji);
        emoji = null;
    }

    // ---------- کلیدها ----------

    private static boolean spaceBefore(InputConnection ic) {
        CharSequence b = ic.getTextBeforeCursor(1, 0);
        return b != null && b.length() == 1 && b.charAt(0) == ' ';
    }

    @Override public void text(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        boolean mark = s.length() == 1 && ".،؛:؟!,;?".contains(s), letter = Character.isLetter(s.charAt(0));
        if (dictation.mine(this)) dictation.touch();
        if (dictation.spoken() && mark && spaceBefore(ic)) dictation.mark(this, s);
        else {
            boolean after = letter && !swiped.isEmpty() && wordBefore(ic).equals(swiped);
            ic.beginBatchEdit();
            if (mark || after) correct(ic, s); else wrong = right = "";
            if (mark && softSpace && spaceBefore(ic)) ic.deleteSurroundingText(1, 0);
            // حرفی که بعد از یک کلمه‌ی سوایپ‌شده زده می‌شود، شروع کلمه‌ی بعدی است
            ic.commitText(after ? " " + s : s, 1);
            ic.endBatchEdit();
        }
        byHand = true;
        swiped = "";
        softSpace = false;
        if (keys.shift() == 1) keys.shift(0);
    }

    @Override public boolean hold(int code) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showInputMethodPicker();
        return true;
    }

    @Override public void key(int code) {
        InputConnection ic = getCurrentInputConnection();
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
                read();
                capital();
                thinkSoon();
                return;
            case Board.EMOJI: toggleEmoji(); return;
            case Board.SYMBOLS: show(Page.SYMBOLS); return;
            case Board.MORE: show(page == Page.MORE ? Page.SYMBOLS : Page.MORE); return;
            case Board.LETTERS: show(Page.LETTERS); capital(); return;
        }
        if (ic == null) return;
        if (dictation.mine(this)) dictation.touch();
        boolean ours = dictation.spoken() || softSpace; // فاصله همین حالا هم گذاشته شده است
        String last = swiped;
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
                // کلمه‌ی سوایپ‌شده یک‌جا پاک می‌شود
                if (!last.isEmpty() && wordBefore(ic).equals(last) && TextUtils.isEmpty(ic.getSelectedText(0))) ic.deleteSurroundingText(last.length(), 0);
                else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                break;
            case Board.ENTER: enter(ic); break;
        }
    }

    @Override public void move(boolean right) {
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

    private void openApp(boolean mic) {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mic", mic));
        requestHideSelf(0);
    }
}

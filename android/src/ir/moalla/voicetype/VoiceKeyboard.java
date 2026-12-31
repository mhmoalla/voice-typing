package ir.moalla.voicetype;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** کیبورد صوتی: یک میکروفون بزرگ و چند کلیدِ لازم برای درست کردن متن. */
public final class VoiceKeyboard extends InputMethodService implements Dictation.Host {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Dictation dictation;
    private Ui ui;
    private TextView status;
    private ImageView enter;
    private Button button;
    private boolean fresh = true; // همین حالا از کیبورد دیگری به این‌جا آمده‌اند
    private String said;
    private final Runnable forget = () -> { said = null; changed(); };

    @Override public void onCreate() {
        super.onCreate();
        Settings.open(this);
        dictation = Dictation.get(this);
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        setInputView(onCreateInputView());
        changed();
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (!restarting) dictation.fieldChanged(this);
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        int a = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean line = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        enter.setImageResource(line ? R.drawable.ic_enter : a == EditorInfo.IME_ACTION_SEND ? R.drawable.ic_send
            : a == EditorInfo.IME_ACTION_SEARCH ? R.drawable.ic_search : R.drawable.ic_enter);
        boolean begin = fresh && Settings.autoStart() && Dictation.allowed(this);
        fresh = false;
        if (begin && dictation.state() == Dictation.State.IDLE) dictation.start(this);
        else { dictation.preload(); changed(); }
    }

    @Override public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if (dictation.mine(this)) dictation.stop();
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
        if (status == null) return;
        Dictation.State s = dictation.mine(this) ? dictation.state() : Dictation.State.IDLE;
        button.state(s);
        status.setTextColor(said != null ? ui.red : ui.dim);
        status.setText(said != null ? said
            : s == Dictation.State.LISTENING ? (dictation.loading() ? "در حال آماده شدن…  حرف بزنید، چیزی جا نمی‌ماند" : "می‌شنوم…  " + Ui.time(dictation.seconds()))
            : s == Dictation.State.FINISHING ? "در حال نوشتن آخرین جمله…"
            : Dictation.allowed(this) ? "روی میکروفون بزنید و حرف بزنید" : "برای شنیدن، اجازه‌ی میکروفون لازم است");
    }

    @Override public void message(String text) {
        said = text;
        main.removeCallbacks(forget);
        main.postDelayed(forget, 5000);
        changed();
    }

    // ---------- ظاهر ----------

    @Override public View onCreateInputView() {
        ui = new Ui(this);
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // جای کلیدها مثل کیبوردهای معمولی
        all.setBackgroundColor(ui.bg);
        int pad = ui.dp(6);
        all.setPadding(pad, pad, pad, pad);

        LinearLayout top = row();
        top.addView(key(icon(R.drawable.ic_settings, ui.dim), 0, v -> openApp(false), "تنظیمات"), new LinearLayout.LayoutParams(ui.dp(46), ui.dp(42)));
        status = ui.label("", 14, ui.dim, 1);
        status.setGravity(Gravity.CENTER);
        status.setMaxLines(2);
        status.setTextDirection(View.TEXT_DIRECTION_RTL);
        top.addView(status, new LinearLayout.LayoutParams(0, ui.dp(42), 1));
        top.addView(key(icon(R.drawable.ic_undo, ui.dim), 0, v -> dictation.undo(this), "پاک کردن آخرین جمله"), new LinearLayout.LayoutParams(ui.dp(46), ui.dp(42)));
        all.addView(top);

        button = new Button();
        button.setContentDescription("میکروفون");
        button.setOnClickListener(v -> {
            Ui.tap(v);
            if (Dictation.allowed(this)) dictation.toggle(this); else openApp(true);
        });
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        all.addView(button, new LinearLayout.LayoutParams(-1, ui.dp(wide ? 84 : 128)));

        LinearLayout bottom = row();
        add(bottom, key(icon(R.drawable.ic_keyboard, ui.text), ui.key, v -> back(), "کیبورد قبلی"), 1.3f);
        add(bottom, key(letter("؟"), ui.key, v -> dictation.mark(this, "؟"), "علامت سؤال"), 1);
        add(bottom, key(letter("،"), ui.key, v -> dictation.mark(this, "،"), "ویرگول"), 1);
        add(bottom, key(letter("فاصله"), ui.key, v -> type(" "), "فاصله"), 2.6f);
        add(bottom, key(letter("."), ui.key, v -> dictation.mark(this, "."), "نقطه"), 1);
        View erase = key(icon(R.drawable.ic_backspace, ui.text), ui.key, null, "پاک کردن");
        repeat(erase);
        add(bottom, erase, 1.3f);
        enter = icon(R.drawable.ic_enter, Color.WHITE);
        add(bottom, key(enter, ui.accent, v -> enter(), "ورود"), 1.3f);
        all.addView(bottom);

        Window w = getWindow().getWindow();
        if (w != null) {
            w.setNavigationBarColor(ui.bg);
            if (Build.VERSION.SDK_INT >= 26) {
                int f = w.getDecorView().getSystemUiVisibility(), light = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                w.getDecorView().setSystemUiVisibility(ui.dark ? f & ~light : f | light);
            }
        }
        changed();
        return all;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private void add(LinearLayout row, View v, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(50), weight);
        p.setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        row.addView(v, p);
    }

    private ImageView icon(int id, int color) {
        ImageView i = new ImageView(this);
        i.setImageResource(id);
        i.setImageTintList(ColorStateList.valueOf(color));
        return i;
    }

    private TextView letter(String s) {
        TextView t = ui.label(s, s.length() > 1 ? 13 : 20, s.length() > 1 ? ui.faint : ui.text, 1);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private View key(View inside, int fill, View.OnClickListener action, String name) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(ui.press(fill, 10, fill == ui.key && !ui.dark ? ui.line : 0));
        int s = inside instanceof ImageView ? ui.dp(22) : -1;
        f.addView(inside, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        f.setContentDescription(name);
        if (action != null) f.setOnClickListener(v -> { Ui.tap(v); action.onClick(v); });
        return f;
    }

    // ---------- کلیدها ----------

    private void type(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (dictation.mine(this)) dictation.touch();
        ic.commitText(s, 1);
    }

    private void enter() {
        if (dictation.mine(this)) dictation.touch();
        EditorInfo i = getCurrentInputEditorInfo();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        int a = i.imeOptions & EditorInfo.IME_MASK_ACTION;
        if ((i.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 && a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED) ic.performEditorAction(a);
        else sendKeyChar('\n');
    }

    private void repeat(View v) {
        Runnable again = new Runnable() {
            @Override public void run() { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); main.postDelayed(this, 60); }
        };
        v.setOnTouchListener((x, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                Ui.tap(x);
                x.setPressed(true);
                if (dictation.mine(this)) dictation.touch();
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                main.postDelayed(again, 400);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                x.setPressed(false);
                main.removeCallbacks(again);
            }
            return true;
        });
    }

    /** برگشتن به کیبوردی که پیش از این بود. */
    private void back() {
        boolean ok;
        if (Build.VERSION.SDK_INT >= 28) ok = switchToPreviousInputMethod();
        else {
            Window w = getWindow().getWindow();
            IBinder token = w == null ? null : w.getAttributes().token;
            ok = token != null && manager().switchToLastInputMethod(token);
        }
        if (!ok) manager().showInputMethodPicker();
    }

    private InputMethodManager manager() { return (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE); }

    private void openApp(boolean mic) {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mic", mic));
        requestHideSelf(0);
    }

    /** میکروفون بزرگ وسط، با موج صدا در دو طرفش. */
    private final class Button extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Dictation.State state = Dictation.State.IDLE;
        private float smooth;

        Button() { super(VoiceKeyboard.this); }

        void state(Dictation.State s) { state = s; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(ui.dp(39), y - ui.dp(9));
            boolean on = state == Dictation.State.LISTENING;
            double phase = SystemClock.elapsedRealtime() / 1000.0;
            smooth += ((on ? dictation.level() : 0) - smooth) * 0.35f;
            float loud = (float) Math.min(1, Math.sqrt(smooth) * 1.7);
            if (on) {
                p.setColor(ui.accentSoft);
                c.drawCircle(x, y, r + ui.dp(3) + loud * ui.dp(12), p);
                p.setColor(ui.accentText);
                float w = Math.min(ui.dp(104), x - r - ui.dp(28));
                Shapes.wave(c, x - r - ui.dp(18) - w, y, w, ui.dp(44), 11, smooth, phase, p);
                Shapes.wave(c, x + r + ui.dp(18), y, w, ui.dp(44), 11, smooth, phase + 1, p);
            }
            p.setShader(new LinearGradient(x, y - r, x, y + r, ui.dark ? 0xFF7463FF : 0xFF6A56FF, ui.accent, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
            p.setShader(null);
            p.setColor(Color.WHITE);
            if (on) Shapes.stop(c, x, y, r * 0.62f, p);
            else if (state == Dictation.State.FINISHING) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(ui.dp(3));
                float q = r * 0.42f;
                c.drawArc(x - q, y - q, x + q, y + q, (float) (phase * 360 % 360), 270, false, p);
                p.setStyle(Paint.Style.FILL);
            }
            else Shapes.mic(c, x, y, r * 0.98f, p);
            if (state != Dictation.State.IDLE) postInvalidateOnAnimation();
        }
    }
}

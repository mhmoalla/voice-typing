package ir.moalla.voicetype;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings.Secure;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** صفحه‌ی برنامه: راه‌اندازی، جای امتحان، تنظیمات، راهنما و متن‌های قبلی. */
public final class MainActivity extends Activity {
    private Ui ui;
    private LinearLayout page, setup, history;
    private boolean asked;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Settings.open(this);
        build();
        if (getIntent().getBooleanExtra("mic", false)) askMic();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getBooleanExtra("mic", false)) askMic();
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    // برگشتن از پنجره‌ی انتخاب کیبورد، صفحه را از نو باز نمی‌کند و فقط فوکوس برمی‌گردد
    @Override public void onWindowFocusChanged(boolean on) { super.onWindowFocusChanged(on); if (on) refresh(); }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { refresh(); }

    // ---------- وضعیت ----------

    private InputMethodManager keyboards() { return (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE); }

    private boolean keyboardOn() {
        for (InputMethodInfo i : keyboards().getEnabledInputMethodList()) if (i.getPackageName().equals(getPackageName())) return true;
        return false;
    }

    private boolean bubbleOn() {
        String s = Secure.getString(getContentResolver(), Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (s == null) return false;
        ComponentName me = new ComponentName(this, BubbleService.class);
        for (String x : s.split(":")) if (me.equals(ComponentName.unflattenFromString(x))) return true;
        return false;
    }

    private void askMic() {
        if (Dictation.allowed(this)) return;
        // بعد از دو بار رد کردن، اندروید دیگر نمی‌پرسد و باید از تنظیمات روشن شود
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openInfo();
        else requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, 1);
        asked = true;
    }

    private void openInfo() { open(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }

    private void open(Intent i) {
        try { startActivity(i); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "این صفحه در گوشی شما پیدا نشد؛ از تنظیمات گوشی بازش کنید.", Toast.LENGTH_LONG).show(); }
    }

    private void refresh() {
        setup.removeAllViews();
        boolean mic = Dictation.allowed(this), bubble = bubbleOn(), keyboard = keyboardOn();
        if (mic && (bubble || keyboard)) {
            TextView t = ui.label(bubble ? "آماده است. در هر برنامه‌ای کیبورد را باز کنید؛ میکروفون کنار کادر می‌آید." : "آماده است. موقع تایپ، «کیبورد صوتی معلی» را انتخاب کنید.", 15, ui.accentText, 1);
            t.setBackground(ui.round(ui.accentSoft, 14, 0));
            t.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
            setup.addView(t, gap(0));
        }
        setup.addView(step("۱", "اجازه‌ی میکروفون", "تا برنامه صدای شما را بشنود. صدا از گوشی بیرون نمی‌رود.", mic, mic ? null : "اجازه می‌دهم", v -> askMic()), gap(10));

        LinearLayout b = step("۲", "میکروفون شناور (پیشنهادی)",
            "کیبورد همیشگی‌تان عوض نمی‌شود؛ هر جا کیبورد باز شود یک میکروفون کوچک کنار کادر می‌آید. در صفحه‌ی دسترس‌پذیری، «میکروفون شناور تایپ صوتی» را پیدا و روشن کنید. با این دسترسی فقط جای کادر تایپ و متن همان کادر خوانده می‌شود.",
            bubble, bubble ? null : "روشن کردن", v -> open(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        if (!bubble && Build.VERSION.SDK_INT >= 33) {
            TextView t = ui.label("اگر گوشی گفت «تنظیم محدودشده»: یک بار همان کلید را بزنید، بعد این‌جا را لمس کنید، سه‌نقطه‌ی بالای صفحه را بزنید و «اجازه به تنظیمات محدودشده» را انتخاب کنید؛ سپس دوباره روشن کنید.", 13, ui.accentText, 0);
            t.setPadding(0, ui.dp(10), 0, 0);
            t.setOnClickListener(v -> openInfo());
            b.addView(t);
        }
        setup.addView(b, gap(10));

        LinearLayout k = step("۳", "کیبورد صوتی (راه دوم)", "یک کیبورد با میکروفون بزرگ که از دکمه‌ی تعویض کیبورد انتخاب می‌شود. اگر میکروفون شناور را روشن کرده‌اید، به این نیازی نیست.",
            keyboard, keyboard ? "انتخاب کیبورد" : "روشن کردن",
            v -> { if (keyboardOn()) keyboards().showInputMethodPicker(); else open(new Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)); });
        setup.addView(k, gap(10));
        showHistory();
    }

    // ---------- ساختن صفحه ----------

    private void build() {
        ui = new Ui(this);
        Window w = getWindow();
        w.setStatusBarColor(ui.bg);
        w.setNavigationBarColor(ui.bg);
        if (!ui.dark) w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        scroll.setFillViewport(true);
        page = column();
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setTextDirection(View.TEXT_DIRECTION_RTL);
        page.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(40));
        page.setFocusableInTouchMode(true); // کیبورد خودبه‌خود باز نشود
        scroll.addView(page);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        head.addView(logo, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));
        LinearLayout name = column();
        name.setPadding(ui.dp(14), 0, ui.dp(14), 0);
        name.addView(ui.label("تایپ صوتی", 22, ui.text, 2));
        name.addView(ui.label("آکادمی معلی", 14, ui.dim, 1));
        head.addView(name);
        page.addView(head);

        setup = column();
        page.addView(setup, gap(16));

        title("همین‌جا امتحان کنید");
        EditText tryIt = input("این‌جا را لمس کنید و بعد میکروفون را بزنید…", 4);
        page.addView(tryIt, gap(8));

        title("وقتی حرف می‌زنید");
        LinearLayout help = card();
        help(help, "نقطه و ویرگول", "خودش می‌گذارد؛ لازم نیست بگویید.");
        help(help, "«تمام»", "پیام را می‌فرستد و شنیدن را تمام می‌کند. در کادرهایی که دکمه‌ی فرستادن ندارند، به خط بعد می‌رود.");
        help(help, "«ارسال کن»", "می‌فرستد و به شنیدن ادامه می‌دهد.");
        help(help, "«خط جدید» و «پاراگراف جدید»", "به خط بعد می‌رود.");
        help(help, "«پاکش کن»", "آخرین جمله را برمی‌دارد.");
        help(help, "«توقف تایپ»", "شنیدن را تمام می‌کند و چیزی نمی‌فرستد.");
        help(help, "جابه‌جا کردن میکروفون", "با انگشت بکشید؛ جایش به یاد می‌ماند.");
        page.addView(help, gap(8));

        title("تنظیمات");
        LinearLayout set = card();
        toggle(set, "میکروفون شناور نشان داده شود", "bubble", Settings.bubble());
        toggle(set, "دستورهای صوتی مثل «تمام» و «خط جدید»", "commands", Settings.commands());
        toggle(set, "با باز شدن کیبورد صوتی، شنیدن خودش شروع شود", "autoStart", Settings.autoStart());
        toggle(set, "عددها انگلیسی نوشته شوند (123)", "latinDigits", Settings.latinDigits());
        toggle(set, "متن‌ها در تاریخچه‌ی همین گوشی بمانند", "history", Settings.keepHistory());
        TextView stop = ui.label("", 15, ui.text, 0);
        stop.setPadding(0, ui.dp(13), 0, ui.dp(13));
        int[] times = { 10, 30, 60, 180 };
        Runnable show = () -> stop.setText("پایان خودکار بعد از " + TextFix.persianDigits(String.valueOf(Settings.autoStop())) + " ثانیه سکوت  (برای تغییر لمس کنید)");
        stop.setOnClickListener(v -> {
            int i = 0;
            while (i < times.length && times[i] <= Settings.autoStop()) i++;
            Settings.set("autoStop", times[i % times.length]);
            show.run();
        });
        show.run();
        set.addView(stop);
        TextView hint = ui.label("اسم‌ها و واژه‌های خاصی که زیاد می‌گویید (هر کدام در یک خط)؛ برنامه آن‌ها را بهتر می‌شناسد:", 14, ui.dim, 0);
        hint.setPadding(0, ui.dp(8), 0, ui.dp(8));
        set.addView(hint);
        EditText words = input("مثلاً: آکادمی معلی", 2);
        words.setBackground(ui.round(ui.bg, 12, ui.line));
        words.setText(Settings.words());
        words.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { Settings.set("words", e.toString()); }
        });
        set.addView(words);
        page.addView(set, gap(8));

        title("متن‌های قبلی");
        history = column();
        page.addView(history, gap(8));

        LinearLayout safe = new LinearLayout(this);
        safe.setGravity(Gravity.CENTER);
        ImageView lock = new ImageView(this);
        lock.setImageResource(R.drawable.ic_lock);
        lock.setImageTintList(ColorStateList.valueOf(ui.faint));
        safe.addView(lock, new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)));
        TextView t = ui.label("بدون اینترنت کار می‌کند؛ صدا و متن از گوشی بیرون نمی‌رود.", 13, ui.faint, 0);
        t.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        safe.addView(t);
        page.addView(safe, gap(24));
        TextView version = ui.label("نسخه‌ی " + TextFix.persianDigits(Flavor.VERSION), 12, ui.faint, 0);
        version.setGravity(Gravity.CENTER);
        page.addView(version, gap(4));
        setContentView(scroll);
    }

    private void showHistory() {
        history.removeAllViews();
        List<Settings.Item> l = Settings.history();
        if (l.isEmpty()) { history.addView(ui.label("هنوز چیزی نگفته‌اید. متن‌هایی که با صدا می‌نویسید این‌جا می‌مانند تا اگر جایی گم شد، دوباره بردارید.", 14, ui.dim, 0)); return; }
        for (Settings.Item it : l) {
            LinearLayout c = card();
            c.addView(ui.label(it.text, 15, ui.text, 0));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, ui.dp(6), 0, 0);
            row.addView(ui.label(TextFix.persianDigits(DateUtils.getRelativeTimeSpanString(it.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()), 12, ui.faint, 0), new LinearLayout.LayoutParams(0, -2, 1));
            ImageView copy = new ImageView(this);
            copy.setImageResource(R.drawable.ic_copy);
            copy.setImageTintList(ColorStateList.valueOf(ui.accentText));
            copy.setContentDescription("کپی");
            copy.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
            copy.setBackground(ui.press(0, 10, 0));
            copy.setOnClickListener(v -> {
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("", it.text));
                Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show();
            });
            row.addView(copy, new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)));
            c.addView(row);
            history.addView(c, gap(history.getChildCount() == 0 ? 0 : 8));
        }
        TextView clear = ui.label("پاک کردن همه", 14, ui.red, 1);
        clear.setGravity(Gravity.CENTER);
        clear.setPadding(0, ui.dp(14), 0, ui.dp(14));
        clear.setOnClickListener(v -> new android.app.AlertDialog.Builder(this).setMessage("همه‌ی متن‌های قبلی پاک شوند؟ برگشتنی نیست.")
            .setPositiveButton("پاک شوند", (d, x) -> { Settings.clearHistory(); showHistory(); }).setNegativeButton("نه", null).show());
        history.addView(clear);
    }

    // ---------- تکه‌های صفحه ----------

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card() {
        LinearLayout l = column();
        l.setBackground(ui.round(ui.card, 16, ui.line));
        l.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        return l;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = ui.dp(top);
        return p;
    }

    private void title(String s) { page.addView(ui.label(s, 17, ui.text, 2), gap(26)); }

    private LinearLayout step(String number, String title, String about, boolean done, String action, View.OnClickListener go) {
        LinearLayout c = card(), head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View mark;
        if (done) {
            ImageView i = new ImageView(this);
            i.setImageResource(R.drawable.ic_check);
            i.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            i.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
            i.setBackground(ui.round(ui.accent, 14, 0));
            i.setContentDescription("انجام شده");
            mark = i;
        } else {
            TextView t = ui.label(number, 14, ui.accentText, 2);
            t.setGravity(Gravity.CENTER);
            t.setBackground(ui.round(ui.accentSoft, 14, 0));
            mark = t;
        }
        head.addView(mark, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        TextView t = ui.label(title, 16, ui.text, 2);
        t.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        head.addView(t);
        c.addView(head);
        TextView a = ui.label(about, 14, ui.dim, 0);
        a.setPadding(0, ui.dp(8), 0, 0);
        c.addView(a);
        if (action != null) {
            TextView b = ui.label(action, 15, done ? ui.accentText : 0xFFFFFFFF, 2);
            b.setGravity(Gravity.CENTER);
            b.setBackground(ui.press(done ? ui.accentSoft : ui.accent, 12, 0));
            b.setOnClickListener(go);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(48));
            p.topMargin = ui.dp(12);
            c.addView(b, p);
        }
        return c;
    }

    private void help(LinearLayout to, String say, String does) {
        TextView a = ui.label(say, 15, ui.text, 1), b = ui.label(does, 14, ui.dim, 0);
        a.setPadding(0, ui.dp(to.getChildCount() == 0 ? 0 : 12), 0, 0);
        to.addView(a);
        to.addView(b);
    }

    private void toggle(LinearLayout to, String text, String key, boolean on) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextSize(15);
        s.setTextColor(ui.text);
        s.setTypeface(Ui.medium());
        s.setPadding(0, ui.dp(11), 0, ui.dp(11));
        s.setChecked(on);
        int[][] states = { { android.R.attr.state_checked }, { } };
        s.setThumbTintList(new ColorStateList(states, new int[] { ui.accent, ui.faint }));
        s.setTrackTintList(new ColorStateList(states, new int[] { (ui.accent & 0xFFFFFF) | 0x66000000, (ui.faint & 0xFFFFFF) | 0x44000000 }));
        s.setOnCheckedChangeListener((v, x) -> Settings.set(key, x));
        to.addView(s);
    }

    private EditText input(String hint, int lines) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(ui.faint);
        e.setTextColor(ui.text);
        e.setTextSize(16);
        e.setTypeface(Ui.medium());
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setMinLines(lines);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setBackground(ui.round(ui.card, 16, ui.line));
        e.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        return e;
    }
}

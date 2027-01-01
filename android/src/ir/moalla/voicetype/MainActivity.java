package ir.moalla.voicetype;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings.Secure;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** خانه‌ی برنامه: فایلِ ضبط‌شده را متن می‌کند، متن‌های قبلی را نگه می‌دارد، و کیبورد صوتی را روشن یا خاموش می‌کند. */
public final class MainActivity extends Page implements Models.Listener, Notes.Listener {
    /** فهرست که از این بلندتر شد، کادر جست‌وجو می‌آید. */
    private static final int MANY = 6;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable watch = this::watch, next = this::go;
    private LinearLayout board, list;
    private TextView listTitle;
    private EditText search;
    private boolean asked, running, waking;
    private int started;
    private long until;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
        if (getIntent().getBooleanExtra("mic", false)) askMic();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getBooleanExtra("mic", false)) askMic();
    }

    @Override protected void onResume() { super.onResume(); refresh(); showList(); }
    // برگشتن از پنجره‌ی انتخاب کیبورد، صفحه را از نو باز نمی‌کند و فقط فوکوس برمی‌گردد
    @Override public void onWindowFocusChanged(boolean on) { super.onWindowFocusChanged(on); if (on) refresh(); }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { running = false; refresh(); }
    @Override protected void onStart() { super.onStart(); Models.listen(this); Notes.get(this).listen(this); }
    @Override protected void onStop() { Models.forget(this); Notes.get(this).forget(this); super.onStop(); }
    @Override public void modelsChanged() { refresh(); }
    @Override public void notesChanged(Note n) { showList(); }
    @Override protected void onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy(); }

    // ---------- فایل ----------

    private void choose() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "audio/*", "video/*", "application/ogg" }).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, 1); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "برنامه‌ی فایل‌های گوشی پیدا نشد؛ از «هم‌رسانی» کمک بگیرید.", Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int code, int result, Intent i) {
        if (result != RESULT_OK || i == null) return;
        List<Uri> files = new ArrayList<>();
        ClipData c = i.getClipData();
        if (c != null) for (int k = 0; k < c.getItemCount(); k++) files.add(c.getItemAt(k).getUri());
        else if (i.getData() != null) files.add(i.getData());
        Note n = null;
        for (Uri u : files) n = Notes.get(this).add(u, Models.Lang.of(Settings.fileLang() == 0), false);
        if (files.size() == 1) show(n);
    }

    private void show(Note n) { startActivity(new Intent(this, SoundActivity.class).putExtra("id", n.id)); }

    private void showList() {
        list.removeAllViews();
        List<Note> all = Notes.get(this).all();
        boolean many = all.size() >= MANY;
        search.setVisibility(many ? View.VISIBLE : View.GONE);
        String q = many ? TextFix.plain(search.getText().toString()) : "";
        listTitle.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        if (all.isEmpty()) {
            TextView t = ui.label("برای پیام صوتیِ ایتا، تلگرام و مانند آن: روی پیام بزنید، «هم‌رسانی» را انتخاب کنید و بعد «صدا به متن» را.", 14, ui.dim, 0);
            list.addView(t);
            return;
        }
        for (Note n : all) if (q.isEmpty() || TextFix.plain(n.name).contains(q) || TextFix.plain(n.text()).contains(q)) list.addView(row(n), gap(list.getChildCount() == 0 ? 0 : 8));
        if (list.getChildCount() == 0) list.addView(ui.label("چیزی پیدا نشد.", 14, ui.dim, 0));
    }

    private View row(Note n) {
        LinearLayout c = card();
        c.setBackground(ui.press(ui.card, 16, ui.line));
        c.setOnClickListener(v -> show(n));
        TextView name = ui.label(n.name, 16, ui.text, 2);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        c.addView(name);
        String about = state(this, n);
        if (about == null) {
            String s = n.text();
            TextView t = ui.label(s.isEmpty() ? "در این فایل حرفی نشنیدم." : s.length() > 160 ? s.substring(0, 160).replace('\n', ' ') : s.replace('\n', ' '), 14, ui.dim, 0);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(t);
            about = TextFix.persianDigits(DateUtils.getRelativeTimeSpanString(n.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()) + (n.seconds >= 1 ? "  •  " + Note.clock(n.seconds) : "");
        }
        c.addView(ui.label(about, 13, n.state == Note.FAILED ? ui.red : n.state == Note.DONE ? ui.faint : ui.accentText, n.state == Note.DONE ? 0 : 1));
        return c;
    }

    /** وضعیتِ کاری که هنوز تمام نشده، یا null. */
    static String state(android.content.Context c, Note n) {
        if (n.state == Note.DONE) return null;
        if (n.state == Note.FAILED) return n.why;
        if (n.state == Note.WORKING) return "دارم گوش می‌دهم… " + TextFix.persianDigits(String.valueOf((int) (n.progress * 100))) + "٪";
        return n.copying ? "دارم فایل را برمی‌دارم…" : Models.ready(n.lang) ? "در صف" : "منتظرِ دانلودِ زبان " + n.lang.title;
    }

    // ---------- کیبورد ----------

    private InputMethodManager keyboards() { return (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE); }

    private boolean keyboardOn() {
        for (InputMethodInfo i : keyboards().getEnabledInputMethodList()) if (i.getPackageName().equals(getPackageName())) return true;
        return false;
    }

    private ComponentName part() { return new ComponentName(this, VoiceKeyboard.class); }

    /** خاموش که باشد، کیبورد اصلاً در فهرستِ کیبوردهای گوشی نیست. */
    private boolean allowed() { return getPackageManager().getComponentEnabledSetting(part()) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED; }

    private void allow(boolean on) {
        getPackageManager().setComponentEnabledSetting(part(), on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        Settings.set("wantsKeyboard", on);
    }

    /** گوشی کیبورد را در فهرستش می‌شناسد؛ بعد از روشن کردن چند ثانیه طول می‌کشد. */
    private boolean listed() {
        for (InputMethodInfo i : keyboards().getInputMethodList()) if (i.getPackageName().equals(getPackageName())) return true;
        return false;
    }

    private void turn(boolean on) {
        if (on) {
            allow(true);
            waking = true;
            until = SystemClock.elapsedRealtime() + 15 * 1000;
            refresh();
            wake();
            return;
        }
        if (!keyboardOn()) { off(); return; }
        new AlertDialog.Builder(this).setMessage("کیبورد صوتی خاموش شود؟ گوشی به کیبورد دیگرش برمی‌گردد. هر وقت بخواهید از همین‌جا دوباره روشنش کنید.")
            .setPositiveButton("خاموش شود", (d, x) -> off()).setNegativeButton("نه", null).setOnDismissListener(d -> refresh()).show();
    }

    private void off() {
        main.removeCallbacks(watch);
        main.removeCallbacks(next);
        running = waking = false;
        allow(false);
        refresh();
    }

    private void wake() {
        if (!waking) return;
        if (listed() || SystemClock.elapsedRealtime() > until) { waking = false; go(); refresh(); }
        else main.postDelayed(this::wake, 300);
    }

    private void askMic() {
        if (Dictation.allowed(this)) return;
        // بعد از دو بار رد کردن، اندروید دیگر نمی‌پرسد و باید از تنظیمات روشن شود
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openInfo();
        else requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, 1);
        asked = true;
    }

    private void openInfo() { open(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }

    /** کیبوردی که همین حالا همه‌جا بالا می‌آید. */
    private boolean chosen() {
        String s = Secure.getString(getContentResolver(), Secure.DEFAULT_INPUT_METHOD);
        ComponentName c = s == null ? null : ComponentName.unflattenFromString(s);
        return c != null && c.getPackageName().equals(getPackageName());
    }

    /** ۱: روشن کردن کیبورد، ۲: انتخابش، ۳: میکروفون، ۴: آماده. */
    private int stage() { return !keyboardOn() ? 1 : !chosen() ? 2 : !Dictation.allowed(this) ? 3 : 4; }

    /** دکمه‌ی راه‌اندازی یک بار زده می‌شود؛ بقیه‌ی مرحله‌ها خودشان پشت سر هم باز می‌شوند. */
    private void go() {
        int s = stage();
        running = s < 4;
        started = s;
        if (s == 1) {
            open(new Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS));
            Toast.makeText(this, "کلیدِ «کیبورد صوتی معلی» را روشن کنید", Toast.LENGTH_LONG).show();
            until = SystemClock.elapsedRealtime() + 3 * 60 * 1000;
            main.removeCallbacks(watch);
            main.postDelayed(watch, 400);
        }
        else if (s == 2) keyboards().showInputMethodPicker();
        else if (s == 3) askMic();
    }

    /** تا کلید روشن شد، کاربر خودش به برنامه برمی‌گردد و لازم نیست راه برگشت را پیدا کند. */
    private void watch() {
        if (keyboardOn()) startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        else if (SystemClock.elapsedRealtime() < until) main.postDelayed(watch, 300);
    }

    private void refresh() {
        int s = stage();
        boolean on = allowed() && (keyboardOn() || Settings.wantsKeyboard());
        if (running && hasWindowFocus() && s > started) { main.removeCallbacks(next); main.postDelayed(next, 350); }
        board.removeAllViews();
        Switch k = new Switch(this);
        dress(k, "کیبورد صوتی", on);
        k.setTextSize(17);
        k.setTypeface(Ui.bold());
        k.setOnCheckedChangeListener((v, x) -> turn(x));
        board.addView(k);
        if (!on) {
            board.addView(ui.label("هر جا می‌نویسید، به‌جای تایپ حرف بزنید: یک کیبورد کامل فارسی و انگلیسی با میکروفون.", 14, ui.dim, 0));
            return;
        }
        if (waking) { board.addView(ui.label("یک لحظه…", 14, ui.dim, 0)); return; }
        if (s < 4) {
            String[] names = { "روشن کردن در تنظیمات گوشی", "انتخاب کیبورد", "اجازه‌ی میکروفون" };
            for (int i = 0; i < 3; i++) board.addView(line(i + 1, names[i], i + 1 < s, i + 1 == s));
            String[] about = {
                "دکمه را بزنید. در صفحه‌ای که باز می‌شود کلیدِ «کیبورد صوتی معلی» را روشن کنید. گوشی برای هر کیبوردی یک هشدار نشان می‌دهد؛ تأییدش کنید. نوشته و صدای شما از گوشی بیرون نمی‌رود.",
                "در پنجره‌ای که باز می‌شود «کیبورد صوتی معلی» را انتخاب کنید.",
                "تا کیبورد صدای شما را بشنود. صدا از گوشی بیرون نمی‌رود." };
            TextView t = ui.label(about[s - 1], 14, ui.dim, 0);
            t.setPadding(0, ui.dp(10), 0, 0);
            board.addView(t);
            TextView b = button("ادامه", true, v -> go());
            ((LinearLayout.LayoutParams) b.getLayoutParams()).topMargin = ui.dp(14);
            board.addView(b);
        } else board.addView(ui.label("روشن است؛ هر جا بنویسید بالا می‌آید.", 14, ui.accentText, 1));
        LinearLayout row = new LinearLayout(this);
        row.addView(button("تنظیمات و تم", false, v -> startActivity(new Intent(this, SettingsActivity.class))), new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
        p.setMarginStart(ui.dp(10));
        row.addView(button("راهنما", false, v -> startActivity(new Intent(this, KeyboardActivity.class))), p);
        board.addView(row, gap(12));
    }

    // ---------- ساختن صفحه ----------

    private void build() {
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        head.addView(logo, new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)));
        TextView name = ui.label(getString(R.string.app_name), 23, ui.text, 2);
        name.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        head.addView(name);
        page.addView(head);

        LinearLayout c = card();
        c.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        c.addView(ui.label("فایل ضبط‌شده را متن کنید", 18, ui.text, 2));
        c.addView(ui.label("کلاس، جلسه، پیام صوتی یا صدای ویدئو. فایل از گوشی بیرون نمی‌رود.", 14, ui.dim, 0));
        LinearLayout lang = column();
        choice(lang, "", new String[] { "فارسی", "انگلیسی" }, new int[] { 0, 1 }, "fileLang", Settings.fileLang());
        c.addView(lang, gap(12));
        TextView b = button("انتخاب فایل", true, v -> choose());
        ((LinearLayout.LayoutParams) b.getLayoutParams()).topMargin = ui.dp(12);
        c.addView(b);
        page.addView(c, gap(16));

        board = card();
        page.addView(board, gap(12));

        listTitle = title("متن‌های من");
        search = input("جست‌وجو در متن‌ها", 1);
        watch(search, s -> showList());
        page.addView(search, gap(8));
        list = column();
        page.addView(list, gap(10));

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER);
        ImageView academy = new ImageView(this);
        academy.setImageResource(R.drawable.logo_front);
        foot.addView(academy, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        foot.addView(ui.label("آکادمی معلی  •  نسخه‌ی " + TextFix.persianDigits(Flavor.VERSION), 13, ui.faint, 0));
        page.addView(foot, gap(28));
        TextView t = ui.label("اینترنت فقط برای دانلودِ زبان‌هاست؛ صدا و متن از گوشی بیرون نمی‌رود.", 12, ui.faint, 0);
        t.setGravity(Gravity.CENTER);
        page.addView(t);
    }

    private View line(int number, String title, boolean done, boolean now) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, ui.dp(12), 0, 0);
        View mark;
        if (done) {
            ImageView i = new ImageView(this);
            i.setImageResource(R.drawable.ic_check);
            i.setImageTintList(ColorStateList.valueOf(ui.onAccent));
            i.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
            i.setBackground(ui.round(ui.accent, 14, 0));
            i.setContentDescription("انجام شده");
            mark = i;
        } else {
            TextView t = ui.label(TextFix.persianDigits(String.valueOf(number)), 14, now ? ui.accentText : ui.faint, 2);
            t.setGravity(Gravity.CENTER);
            t.setBackground(ui.round(now ? ui.accentSoft : ui.bg, 14, 0));
            mark = t;
        }
        l.addView(mark, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        TextView t = ui.label(title, 16, now ? ui.text : ui.dim, now ? 2 : 1);
        t.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        l.addView(t);
        return l;
    }
}

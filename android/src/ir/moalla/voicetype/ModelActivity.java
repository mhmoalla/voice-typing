package ir.moalla.voicetype;

import android.Manifest;
import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.content.res.ColorStateList;

/** پنجره‌ی راه‌اندازی تایپ صوتی: با اولین لمسِ میکروفون باز می‌شود تا کاربر زبانش را بگیرد. */
public final class ModelActivity extends Activity implements Models.Listener {
    private Ui ui;
    private LinearLayout list;
    private Models.Lang wanted;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Settings.open(this);
        Models.open(this);
        ui = new Ui(this);
        wanted = "en".equals(getIntent().getStringExtra("lang")) ? Models.Lang.EN : Models.Lang.FA;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setTextDirection(View.TEXT_DIRECTION_RTL);
        page.setBackground(ui.round(ui.bg, 24, 0));
        page.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(16));
        page.addView(ui.label("راه‌اندازی تایپ صوتی", 20, ui.text, 2));
        TextView t = ui.label("زبانی را که با آن حرف می‌زنید یک بار دانلود کنید؛ بعد از آن تایپ صوتی بدون اینترنت کار می‌کند. کیبورد روی هر زبانی باشد، میکروفون با همان زبان می‌نویسد.", 15, ui.dim, 0);
        t.setPadding(0, ui.dp(6), 0, ui.dp(4));
        page.addView(t);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        page.addView(list);
        TextView close = ui.label("بستن", 16, ui.accentText, 1);
        close.setGravity(Gravity.CENTER);
        close.setBackground(ui.press(0, 14, 0));
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(48));
        p.topMargin = ui.dp(8);
        page.addView(close, p);
        setContentView(page);
        getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - ui.dp(24), ui.dp(440)), -2);
    }

    @Override protected void onStart() { super.onStart(); Models.listen(this); modelsChanged(); }
    @Override protected void onStop() { Models.forget(this); super.onStop(); }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { modelsChanged(); }

    @Override public void modelsChanged() {
        list.removeAllViews();
        cards(this, ui, list, wanted);
    }

    /** کارتِ هر زبان؛ صفحه‌ی تنظیمات هم همین را نشان می‌دهد. */
    static void cards(Activity a, Ui ui, LinearLayout to, Models.Lang first) {
        for (Models.Lang l : first == Models.Lang.EN ? new Models.Lang[] { Models.Lang.EN, Models.Lang.FA } : Models.Lang.values()) {
            LinearLayout c = new LinearLayout(a);
            c.setOrientation(LinearLayout.VERTICAL);
            boolean ready = Models.ready(l), busy = Models.busy() == l;
            c.setBackground(ui.round(ready ? ui.accentSoft : ui.card, 16, ready ? 0 : ui.line));
            c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout name = new LinearLayout(a);
            name.setOrientation(LinearLayout.VERTICAL);
            name.addView(ui.label(l.title, 18, ui.text, 2));
            String about = ready ? "آماده است" : busy ? "در حال دانلود… " + TextFix.persianDigits(String.valueOf(Models.percent())) + "٪" : TextFix.persianDigits(String.valueOf(l.megabytes)) + " مگابایت";
            name.addView(ui.label(about, 14, ready ? ui.accentText : ui.dim, 1));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView b = ui.label(ready ? "پاک کردن" : busy ? "توقف" : "دانلود", 16, ready || busy ? ui.text : ui.onAccent, 2);
            b.setGravity(Gravity.CENTER);
            b.setBackground(ui.press(ready || busy ? ui.bg : ui.accent, 14, ready || busy ? ui.line : 0));
            b.setAlpha(Models.busy() != null && !busy && !ready ? 0.4f : 1);
            b.setContentDescription(b.getText() + " " + l.title);
            b.setOnClickListener(v -> {
                if (Models.ready(l)) new android.app.AlertDialog.Builder(a).setMessage("مدل " + l.title + " از گوشی پاک شود؟ برای استفاده‌ی دوباره باید دوباره دانلود شود.")
                    .setPositiveButton("پاک شود", (d, x) -> Models.delete(l)).setNegativeButton("نه", null).show();
                else if (Models.busy() == l) Models.cancel();
                else if (Models.busy() == null) {
                    Models.get(l);
                    if (!(a instanceof SoundActivity) && !Dictation.allowed(a)) a.requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, 2);
                }
            });
            row.addView(b, new LinearLayout.LayoutParams(ui.dp(104), ui.dp(48)));
            c.addView(row);
            if (busy) {
                ProgressBar p = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
                p.setMax(100);
                p.setProgress(Models.percent());
                p.setProgressTintList(ColorStateList.valueOf(ui.accent));
                LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(-1, -2);
                q.topMargin = ui.dp(8);
                c.addView(p, q);
            }
            String why = Models.error(l);
            if (why != null) { TextView e = ui.label(why, 14, ui.red, 0); e.setPadding(0, ui.dp(8), 0, 0); c.addView(e); }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = ui.dp(10);
            to.addView(c, p);
        }
    }
}

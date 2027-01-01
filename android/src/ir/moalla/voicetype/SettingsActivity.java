package ir.moalla.voicetype;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** صفحه‌ی تنظیمات؛ از چرخ‌دنده‌ی روی کیبورد هم باز می‌شود. هر تغییری همان لحظه روی کیبورد می‌نشیند. */
public final class SettingsActivity extends Page implements Models.Listener {
    private LinearLayout models, texts;
    private View textsTitle;
    private final List<ThemeCard> cards = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        top("تنظیمات و تم");

        EditText tryIt = input("این‌جا را لمس کنید تا کیبورد باز شود و تغییرها را ببینید", 1);
        page.addView(tryIt, gap(14));

        title("تم کیبورد");
        themes();

        title("اندازه و لمس");
        LinearLayout size = card();
        choice(size, "بلندی کلیدها", new String[] { "کوتاه", "معمولی", "بلند" }, new int[] { 0, 1, 2 }, "height", Settings.height());
        toggle(size, "حرف‌های درشت روی کلیدها", "bigLetters", Settings.bigLetters());
        toggle(size, "ردیف اعراب (فتحه، کسره، ضمه…) بالای حرف‌ها", "marks", Settings.marks());
        toggle(size, "لرزش کوتاه با هر کلید", "vibrate", Settings.vibrate());
        page.addView(size, gap(8));

        title("تایپ صوتی");
        models = column();
        page.addView(models, gap(-2));
        LinearLayout voice = card();
        voice.addView(ui.label("کلمه‌ی پایان", 15, ui.text, 1));
        TextView about = ui.label("وقتی این کلمه را بعد از یک مکث کوتاه بگویید، شنیدن تمام می‌شود و پیام فرستاده می‌شود. «تمام» هم همیشه همین کار را می‌کند.", 14, ui.dim, 0);
        about.setPadding(0, 0, 0, ui.dp(8));
        voice.addView(about);
        EditText end = input("مثلاً: ارسال", 1);
        end.setBackground(ui.round(ui.bg, 12, ui.line));
        end.setContentDescription("کلمه‌ی پایان");
        end.setText(Settings.finishWord());
        watch(end, s -> Settings.finishWord(s.trim()));
        voice.addView(end);
        toggle(voice, "دستورهای صوتی مثل «ارسال» و «خط جدید»", "commands", Settings.commands());
        toggle(voice, "نگه داشتن کلید فاصله برای حرف زدن", "holdSpace", Settings.holdSpace());
        toggle(voice, "تا کیبورد باز شد، شنیدن خودش شروع شود", "listenOnOpen", Settings.autoStart());
        toggle(voice, "عددها انگلیسی نوشته شوند (123)", "latinDigits", Settings.latinDigits());
        choice(voice, "پایان خودکار بعد از چند ثانیه سکوت", new String[] { "۱۰", "۳۰", "۶۰", "۱۸۰" }, new int[] { 10, 30, 60, 180 }, "autoStop", Settings.autoStop());
        TextView hint = ui.label("اسم‌ها و واژه‌های خاصی که زیاد می‌گویید (هر کدام در یک خط)؛ برنامه آن‌ها را بهتر می‌شناسد:", 14, ui.dim, 0);
        hint.setPadding(0, ui.dp(12), 0, ui.dp(8));
        voice.addView(hint);
        EditText words = input("مثلاً: آکادمی معلی", 2);
        words.setBackground(ui.round(ui.bg, 12, ui.line));
        words.setText(Settings.words());
        watch(words, s -> Settings.set("words", s));
        voice.addView(words);
        page.addView(voice, gap(10));

        title("تایپ با دست");
        LinearLayout hand = card();
        toggle(hand, "نوشتن با کشیدن انگشت (سوایپ)", "swipe", Settings.swipe());
        toggle(hand, "پیشنهاد کلمه بالای کیبورد", "suggest", Settings.suggest());
        toggle(hand, "غلط تایپی خودش درست شود (با یک بار پاک کردن برمی‌گردد)", "fix", Settings.fix());
        toggle(hand, "نیم‌فاصله خودش گذاشته شود: «می خواهم» بشود «می‌خواهم»", "halfSpace", Settings.halfSpace());
        toggle(hand, "دو بار زدنِ فاصله، نقطه بگذارد", "dotSpace", Settings.dotSpace());
        toggle(hand, "کلمه‌های شما را یاد بگیرد؛ فقط در همین گوشی. با خاموش کردن، همه فراموش می‌شود", "learn", Settings.learn());
        page.addView(hand, gap(8));

        textsTitle = title("متن‌های آماده");
        texts = card();
        page.addView(texts, gap(8));
        showTexts();

        title("حریم خصوصی");
        LinearLayout safe = card();
        safe.addView(ui.label("صدا و متن شما از گوشی بیرون نمی‌رود. برنامه فقط یک بار، برای دانلودِ زبان‌ها، به اینترنت وصل می‌شود.", 14, ui.dim, 0));
        toggle(safe, "متن‌هایی که می‌گویید در همین گوشی بمانند", "history", Settings.keepHistory());
        toggle(safe, "متن‌هایی که کپی می‌کنید در کیبورد بمانند. با خاموش کردن، همه پاک می‌شوند", "clips-on", Settings.keepClips());
        page.addView(safe, gap(8));

        at(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); at(i); }

    /** از دکمه‌ی «متن آماده‌ی تازه» روی کیبورد آمده است. */
    private void at(Intent i) {
        if (!"texts".equals(i.getStringExtra("at"))) return;
        scroll.postDelayed(() -> scroll.smoothScrollTo(0, textsTitle.getTop() - ui.dp(12)), 250);
        edit(-1);
    }

    @Override protected void onStart() { super.onStart(); Models.listen(this); modelsChanged(); showTexts(); }
    @Override protected void onStop() { Models.forget(this); super.onStop(); }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { modelsChanged(); }

    @Override public void modelsChanged() {
        models.removeAllViews();
        ModelActivity.cards(this, ui, models, Models.Lang.FA);
    }

    @Override void switched(String key, boolean on) {
        if (key.equals("learn") && !on) VoiceKeyboard.forgetWords(this);
        if (key.equals("clips-on") && !on) Settings.list("clips", new ArrayList<>());
        VoiceKeyboard.refresh();
    }

    // ---------- تم ----------

    private void themes() {
        final int columns = 3;
        LinearLayout grid = column(), row = null;
        for (int i = 0; i < Ui.THEMES.length; i++) {
            if (i % columns == 0) { row = new LinearLayout(this); grid.addView(row, gap(i == 0 ? 0 : 8)); }
            Ui.Theme t = Ui.THEMES[i];
            ThemeCard c = new ThemeCard(this, ui, t);
            c.setOnClickListener(v -> {
                Settings.set("theme", t == null ? "" : t.id);
                choose();
                VoiceKeyboard.refresh();
            });
            cards.add(c);
            row.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        }
        for (int i = Ui.THEMES.length; i % columns != 0; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        page.addView(grid, gap(10));
        choose();
    }

    private void choose() { for (int i = 0; i < cards.size(); i++) cards.get(i).chosen((Ui.THEMES[i] == null ? "" : Ui.THEMES[i].id).equals(Settings.theme())); }

    /** چند گزینه کنار هم که فقط یکی روشن است. */
    private void choice(LinearLayout to, String name, String[] words, int[] values, String key, int now) {
        TextView t = ui.label(name, 15, ui.text, 1);
        t.setPadding(0, ui.dp(8), 0, ui.dp(8));
        to.addView(t);
        LinearLayout row = new LinearLayout(this);
        List<TextView> all = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            TextView b = ui.label(words[i], 15, ui.text, 1);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(name + ": " + words[i]);
            int v = values[i];
            b.setOnClickListener(x -> { Settings.set(key, v); paint(all, values, v); VoiceKeyboard.refresh(); });
            all.add(b);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(44), 1);
            if (i > 0) p.setMarginStart(ui.dp(8));
            row.addView(b, p);
        }
        paint(all, values, now);
        to.addView(row);
    }

    private void paint(List<TextView> all, int[] values, int now) {
        for (int i = 0; i < values.length; i++) {
            boolean on = values[i] == now;
            all.get(i).setTextColor(on ? ui.onAccent : ui.text);
            all.get(i).setBackground(ui.press(on ? ui.accent : ui.bg, 12, on ? 0 : ui.line));
            all.get(i).setSelected(on);
        }
    }

    // ---------- متن‌های آماده ----------

    private void showTexts() {
        texts.removeAllViews();
        List<String> l = Settings.list("texts-ready");
        if (l.isEmpty()) texts.addView(ui.label("نشانی، شماره کارت یا سلام و احوال‌پرسی را یک بار این‌جا بنویسید. بعد روی کیبورد، از دکمه‌ی سمت چپ، با یک لمس نوشته می‌شود.", 14, ui.dim, 0));
        for (int i = 0; i < l.size(); i++) {
            int at = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = ui.label(l.get(i), 15, ui.text, 0);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(0, ui.dp(10), 0, ui.dp(10));
            t.setOnClickListener(v -> edit(at));
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView x = new ImageView(this);
            x.setImageResource(R.drawable.ic_close);
            x.setImageTintList(ColorStateList.valueOf(ui.faint));
            x.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
            x.setBackground(ui.press(0, 22, 0));
            x.setContentDescription("پاک کردن این متن");
            x.setOnClickListener(v -> new AlertDialog.Builder(this).setMessage("این متن پاک شود؟")
                .setPositiveButton("پاک شود", (d, k) -> { List<String> n = Settings.list("texts-ready"); if (at < n.size()) n.remove(at); Settings.list("texts-ready", n); showTexts(); })
                .setNegativeButton("نه", null).show());
            row.addView(x, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            texts.addView(row);
        }
        TextView add = button("نوشتن متن تازه", false, v -> edit(-1));
        ((LinearLayout.LayoutParams) add.getLayoutParams()).topMargin = ui.dp(10);
        texts.addView(add);
    }

    /** @param at کدام متن؛ ۱- یعنی متن تازه */
    private void edit(int at) {
        List<String> l = Settings.list("texts-ready");
        EditText e = input("متن را این‌جا بنویسید", 3);
        if (at >= 0) { e.setText(l.get(at)); e.setSelection(e.length()); }
        LinearLayout box = column();
        box.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), 0);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setView(box).setPositiveButton("نگه داشتن", (x, k) -> {
            String s = e.getText().toString().trim();
            List<String> n = Settings.list("texts-ready");
            if (s.isEmpty()) { Toast.makeText(this, "متنی نوشته نشد.", Toast.LENGTH_SHORT).show(); return; }
            if (at >= 0 && at < n.size()) n.set(at, s); else n.add(0, s);
            Settings.list("texts-ready", n);
            showTexts();
        }).setNegativeButton("انصراف", null).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
    }
}

package ir.moalla.voicetype;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** پیام صوتی یا هر فایل صوتی را متن می‌کند؛ از «هم‌رسانی»ِ برنامه‌های دیگر یا با انتخاب فایل. */
public final class SoundActivity extends Page implements Models.Listener, Engine.Reader {
    private LinearLayout box;
    private EditText text;
    private TextView state;
    private ProgressBar bar;
    private Uri file;
    private Models.Lang lang;
    private Engine.Job job;
    private boolean done;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        top("پیام صوتی به متن");
        box = column();
        page.addView(box, gap(14));
        lang = Models.Lang.of(Settings.persian());
        if (!Models.ready(lang) && Models.ready(Models.Lang.of(!Settings.persian()))) lang = Models.Lang.of(!Settings.persian());
        take(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); take(i); }
    @Override protected void onStart() { super.onStart(); Models.listen(this); }
    @Override protected void onStop() { Models.forget(this); super.onStop(); }
    @Override protected void onDestroy() { end(); super.onDestroy(); }

    private void end() { if (job != null) job.cancelled = true; job = null; }

    @SuppressWarnings("deprecation")
    private void take(Intent i) {
        Uri u = Intent.ACTION_SEND.equals(i.getAction()) ? (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM) : i.getData();
        end();
        file = u;
        begin();
    }

    @Override protected void onActivityResult(int code, int result, Intent i) {
        if (result != RESULT_OK || i == null || i.getData() == null) return;
        end();
        file = i.getData();
        begin();
    }

    private void choose() { Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE); try { startActivityForResult(i, 1); } catch (android.content.ActivityNotFoundException e) { open(i); } }

    private void begin() {
        box.removeAllViews();
        if (file == null) {
            box.addView(ui.label("در پیام‌رسان روی پیام صوتی بزنید، «هم‌رسانی» یا «اشتراک‌گذاری» را انتخاب کنید و بعد «پیام صوتی به متن» را بزنید. اگر پیام‌رسانتان این را ندارد، فایل صدا را از همین‌جا انتخاب کنید.", 15, ui.dim, 0));
            TextView b = button("انتخاب فایل صدا", true, v -> choose());
            ((LinearLayout.LayoutParams) b.getLayoutParams()).topMargin = ui.dp(16);
            box.addView(b);
            return;
        }
        if (!Models.ready(lang)) {
            box.addView(ui.label("اول زبانِ این پیام را یک بار دانلود کنید؛ بعد از آن بدون اینترنت کار می‌کند.", 15, ui.dim, 0));
            LinearLayout l = column();
            ModelActivity.cards(this, ui, l, lang);
            box.addView(l);
            return;
        }
        state = ui.label("", 15, ui.dim, 1);
        box.addView(state);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(ui.accent));
        box.addView(bar, gap(6));
        text = input("", 6);
        text.setContentDescription("متن پیام");
        box.addView(text, gap(10));
        LinearLayout row = new LinearLayout(this);
        TextView copy = button("کپی", true, v -> copy(text.getText().toString()));
        TextView share = button("هم‌رسانی", false, v -> open(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.getText().toString()), null)));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, ui.dp(52), 1), s = new LinearLayout.LayoutParams(0, ui.dp(52), 1);
        s.setMarginStart(ui.dp(10));
        row.addView(copy, a);
        row.addView(share, s);
        box.addView(row, gap(12));
        Models.Lang other = lang == Models.Lang.FA ? Models.Lang.EN : Models.Lang.FA;
        TextView again = link("این پیام " + other.title + " است؟ با آن زبان دوباره بشنو", v -> { end(); lang = other; begin(); });
        again.setGravity(Gravity.CENTER);
        box.addView(again);
        TextView next = link("یک فایل دیگر", v -> choose());
        next.setGravity(Gravity.CENTER);
        box.addView(next);
        done = false;
        say(0);
        job = Dictation.get(this).read(file, lang, this);
    }

    private void say(double part) {
        bar.setProgress((int) (part * 1000));
        state.setText("دارم گوش می‌دهم… " + TextFix.persianDigits(String.valueOf((int) (part * 100))) + "٪");
    }

    @Override public void modelsChanged() { if (file != null && job == null && !done) begin(); }

    // ---------- خبرهای موتور ----------

    @Override public void piece(Engine.Job j, String s, double part) {
        if (j != job) return;
        say(part);
        if (!s.isEmpty()) text.append((text.length() == 0 ? "" : " ") + TextFix.clean(s, Settings.latinDigits() || lang == Models.Lang.EN));
    }

    @Override public void over(Engine.Job j, String why) {
        if (j != job) return;
        job = null;
        done = true;
        bar.setVisibility(android.view.View.GONE);
        String t = text.getText().toString().trim();
        if (why != null) Log.w("VoiceType", "sound " + why);
        state.setText(why != null ? "این فایل را نتوانستم بخوانم." : t.isEmpty() ? "در این فایل حرفی نشنیدم." : "آماده است؛ اگر لازم بود همین‌جا درستش کنید.");
        if (Flavor.TEST) Log.i("VoiceType", "SOUND [" + t + "]");
        if (!t.isEmpty()) Settings.remember(t);
    }
}

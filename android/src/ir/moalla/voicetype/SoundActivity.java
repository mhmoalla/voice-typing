package ir.moalla.voicetype;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** متنِ یک فایل صوتی: پیشرفت، پخشِ صدا همراه متن، ویرایش، کپی، هم‌رسانی و ذخیره. از «هم‌رسانی»ِ برنامه‌های دیگر هم باز می‌شود. */
public final class SoundActivity extends Page implements Models.Listener, Notes.Listener {
    private static final float[] SPEEDS = { 1, 1.5f, 2 };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private Note n;
    private TextView name, state;
    private ProgressBar bar;
    private LinearLayout box, text;
    private final List<LinearLayout> rows = new ArrayList<>();
    private int shown = -1, lit = -1;
    private boolean edited, timed;

    private MediaPlayer player;
    private ImageView play;
    private SeekBar seek;
    private TextView clock;
    private int speed;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String id = b != null ? b.getString("id") : getIntent().getStringExtra("id");
        n = id != null ? Notes.get(this).find(id) : take(getIntent());
        if (n == null) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        name = top(n.name);
        box = column();
        page.addView(box, gap(14));
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); if (n != null) b.putString("id", n.id); }

    @SuppressWarnings("deprecation")
    private Note take(Intent i) {
        List<Uri> files = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) { List<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (l != null) files.addAll(l); }
        else if (Intent.ACTION_SEND.equals(i.getAction())) { Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) files.add(u); }
        else if (i.getData() != null) files.add(i.getData());
        Models.Lang lang = Models.Lang.of(Settings.fileLang() == 0), other = lang == Models.Lang.FA ? Models.Lang.EN : Models.Lang.FA;
        if (!Models.ready(lang) && Models.ready(other)) lang = other;
        Note first = null;
        for (Uri u : files) {
            // فایلِ خصوصیِ خودِ برنامه از بیرون پذیرفته نمی‌شود
            if ("file".equals(u.getScheme()) && !Flavor.TEST) continue;
            first = Notes.get(this).add(u, lang, true);
        }
        return files.size() > 1 ? null : first;
    }

    @Override protected void onStart() {
        super.onStart();
        if (n == null) return;
        Models.listen(this);
        Notes.get(this).listen(this);
        WorkService.seen(this);
        notesChanged(n);
    }

    @Override protected void onStop() {
        Models.forget(this);
        Notes.get(this).forget(this);
        if (player != null && player.isPlaying()) pause();
        keep();
        super.onStop();
    }

    @Override protected void onDestroy() { main.removeCallbacksAndMessages(null); silence(); super.onDestroy(); }

    /** ویرایش‌ها ذخیره شوند. */
    private void keep() {
        if (!edited || n == null || n.state != Note.DONE && n.state != Note.FAILED) return;
        edited = false;
        Notes.get(this).save(n);
    }

    @Override public void modelsChanged() { if (n.state == Note.WAITING) build(); }

    @Override public void notesChanged(Note x) {
        if (x != n || isFinishing()) return;
        if (Notes.get(this).find(n.id) == null) { finish(); return; }
        if (n.state != shown || n.state == Note.WAITING) build();
        else if (n.state == Note.WORKING) { say(); fill(); }
    }

    // ---------- صفحه ----------

    private void build() {
        shown = n.state;
        box.removeAllViews();
        rows.clear();
        lit = -1;
        silence();
        if (n.state == Note.WORKING || n.state == Note.WAITING) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (n.state == Note.WAITING && !n.copying && !Models.ready(n.lang)) {
            box.addView(ui.label("اول زبانِ این فایل را یک بار دانلود کنید؛ کار بعد از آن خودش شروع می‌شود و دیگر اینترنت نمی‌خواهد.", 15, ui.dim, 0));
            LinearLayout l = column();
            ModelActivity.cards(this, ui, l, n.lang);
            box.addView(l);
            Models.Lang other = other();
            if (Models.ready(other)) box.addView(link("این فایل " + other.title + " است", v -> Notes.get(this).again(n, other)));
            box.addView(link("حذف", v -> remove()));
            return;
        }
        state = ui.label("", 15, n.state == Note.FAILED ? ui.red : ui.dim, 1);
        box.addView(state);
        if (n.state == Note.WAITING || n.state == Note.WORKING) {
            bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgressTintList(ColorStateList.valueOf(ui.accent));
            box.addView(bar, gap(6));
            if (n.state == Note.WORKING) notices();
        }
        say();
        boolean over = n.state == Note.DONE || n.state == Note.FAILED, some = !n.text().isEmpty();
        if (over) sound();
        if (over && some) {
            LinearLayout row = new LinearLayout(this);
            row.addView(button("کپی", true, v -> copy(n.text())), side(0));
            row.addView(button("هم‌رسانی", false, v -> pick("هم‌رسانی", this::share)), side(10));
            row.addView(button("ذخیره", false, v -> pick("ذخیره در گوشی", this::store)), side(10));
            box.addView(row, gap(12));
        }
        text = card();
        box.addView(text, gap(12));
        fill();
        if (!over) {
            TextView stop = link("توقف", v -> Notes.get(this).cancel(n));
            stop.setGravity(Gravity.CENTER);
            box.addView(stop);
            return;
        }
        if (n.state == Note.FAILED) { TextView again = button("دوباره از اول", !some, v -> Notes.get(this).again(n, n.lang)); ((LinearLayout.LayoutParams) again.getLayoutParams()).topMargin = ui.dp(14); box.addView(again); }
        Models.Lang other = other();
        box.addView(link("این فایل " + other.title + " است؟ با آن زبان دوباره بشنو", v -> {
            if (!some) { Notes.get(this).again(n, other); return; }
            new AlertDialog.Builder(this).setMessage("فایل از اول شنیده شود؟ متنِ الان و ویرایش‌هایش پاک می‌شود.")
                .setPositiveButton("از اول", (d, x) -> { edited = false; Notes.get(this).again(n, other); }).setNegativeButton("نه", null).show();
        }), gap(8));
        box.addView(link("تغییر نام", v -> rename()));
        TextView del = link("حذف", v -> remove());
        del.setTextColor(ui.red);
        box.addView(del);
    }

    private Models.Lang other() { return n.lang == Models.Lang.FA ? Models.Lang.EN : Models.Lang.FA; }

    private LinearLayout.LayoutParams side(int start) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(50), 1);
        p.setMarginStart(ui.dp(start));
        return p;
    }

    private void say() {
        String s = MainActivity.state(this, n);
        if (n.state == Note.WORKING) {
            bar.setProgress((int) (n.progress * 1000));
            long gone = SystemClock.elapsedRealtime() - n.began;
            // تخمین تا وقتی کمی جلو نرفته، بی‌معنی است
            if (n.progress > 0.05 && gone > 8000) {
                int left = (int) Math.round(gone / 60000.0 * (1 - n.progress) / n.progress);
                s += left < 1 ? "  •  کمتر از یک دقیقه مانده" : "  •  حدود " + TextFix.persianDigits(String.valueOf(left)) + " دقیقه مانده";
            }
        }
        state.setText(s != null ? s : n.text().isEmpty() ? "در این فایل حرفی نشنیدم." : "آماده است؛ روی متن بزنید و هر جا لازم بود درستش کنید.");
    }

    /** تکه‌های متن؛ تا کار تمام نشده فقط خواندنی است. */
    private void fill() {
        boolean write = n.state == Note.DONE || n.state == Note.FAILED;
        text.setVisibility(n.parts.isEmpty() ? View.GONE : View.VISIBLE);
        timed = n.seconds > 40 || n.parts.size() > 1;
        for (int i = 0; i < n.parts.size(); i++) {
            Note.Part p = n.parts.get(i);
            if (i < rows.size()) {
                // فقط تکه‌ی آخر در حالِ بلند شدن است
                if (!write) { TextView t = (TextView) rows.get(i).getChildAt(rows.get(i).getChildCount() - 1); if (!t.getText().toString().equals(p.text)) t.setText(p.text); }
                continue;
            }
            LinearLayout r = column();
            r.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
            if (timed) {
                TextView at = ui.label(Note.clock(p.at), 13, ui.accentText, 1);
                at.setPadding(0, ui.dp(4), ui.dp(16), ui.dp(4));
                at.setContentDescription("پخش از " + Note.clock(p.at));
                at.setOnClickListener(v -> from(p.at));
                r.addView(at, new LinearLayout.LayoutParams(-2, -2));
            }
            if (write) {
                EditText e = input("", 2);
                e.setMinLines(1);
                e.setBackground(null);
                e.setPadding(0, 0, 0, 0);
                e.setLineSpacing(0, 1.25f);
                e.setText(p.text);
                e.setContentDescription("متن");
                watch(e, s -> { p.text = s; edited = true; });
                r.addView(e);
            } else {
                TextView t = ui.label(p.text, 16, ui.text, 1);
                t.setLineSpacing(0, 1.25f);
                r.addView(t);
            }
            text.addView(r);
            rows.add(r);
        }
    }

    /** اعلانِ «متن آماده است»، فقط یک بار پرسیده می‌شود. */
    private void notices() {
        if (Build.VERSION.SDK_INT < 33 || Settings.askedNotices() || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        Settings.set("askedNotices", true);
        requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 3);
    }

    // ---------- صدا ----------

    private void sound() {
        FrameLayout at = new FrameLayout(this);
        box.addView(at, gap(10));
        MediaPlayer p = new MediaPlayer();
        player = p;
        try { p.setDataSource(this, Uri.parse(n.uri)); }
        catch (IOException | RuntimeException e) { Log.i("VoiceType", "sound is gone"); silence(); return; } // فایلِ اصلی جابه‌جا یا پاک شده است
        p.setOnErrorListener((x, a, b) -> { if (player == p) { silence(); at.removeAllViews(); } return true; });
        p.setOnCompletionListener(x -> { if (player == p) { play.setImageResource(R.drawable.ic_play); light(-1); } });
        p.setOnPreparedListener(x -> { if (player == p) controls(at, p); });
        p.prepareAsync();
    }

    private void controls(FrameLayout at, MediaPlayer p) {
        LinearLayout l = new LinearLayout(this);
        l.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // نوارِ پخش همه‌جا از چپ به راست است
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBackground(ui.round(ui.card, 16, ui.line));
        l.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
        play = new ImageView(this);
        play.setImageResource(R.drawable.ic_play);
        play.setImageTintList(ColorStateList.valueOf(ui.onAccent));
        play.setBackground(ui.press(ui.accent, 22, 0));
        play.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
        play.setContentDescription("پخش و مکث");
        play.setOnClickListener(v -> { if (p.isPlaying()) pause(); else go(); });
        l.addView(play, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        seek = new SeekBar(this);
        seek.setMax(Math.max(1, p.getDuration()));
        seek.setProgressTintList(ColorStateList.valueOf(ui.accent));
        seek.setThumbTintList(ColorStateList.valueOf(ui.accent));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int ms, boolean mine) { if (mine) { p.seekTo(ms); time(); } }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        l.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        clock = ui.label("", 13, ui.dim, 1);
        l.addView(clock);
        TextView fast = ui.label("", 14, ui.accentText, 2);
        fast.setGravity(Gravity.CENTER);
        fast.setBackground(ui.press(0, 12, 0));
        fast.setContentDescription("تندیِ پخش");
        speed = 0;
        fast.setText("۱×");
        fast.setOnClickListener(v -> {
            speed = (speed + 1) % SPEEDS.length;
            fast.setText(speed == 0 ? "۱×" : speed == 1 ? "۱٫۵×" : "۲×");
            if (p.isPlaying()) pace();
        });
        l.addView(fast, new LinearLayout.LayoutParams(ui.dp(50), ui.dp(44)));
        at.addView(l);
        time();
    }

    private void pace() { try { player.setPlaybackParams(player.getPlaybackParams().setSpeed(SPEEDS[speed])); } catch (RuntimeException e) { Log.w("VoiceType", "speed", e); } }

    private void go() {
        player.start();
        pace();
        play.setImageResource(R.drawable.ic_pause);
        main.removeCallbacks(tick);
        tick();
    }

    private void pause() { player.pause(); play.setImageResource(R.drawable.ic_play); }

    private void from(double s) {
        if (player == null || play == null) return;
        player.seekTo((int) (s * 1000));
        go();
    }

    private void tick() {
        if (player == null || !player.isPlaying()) return;
        time();
        int now = player.getCurrentPosition(), at = -1;
        for (int i = 0; i < n.parts.size(); i++) if (n.parts.get(i).at * 1000 <= now + 200) at = i;
        light(at);
        main.postDelayed(tick, 250);
    }

    /** تکه‌ای که الان پخش می‌شود پررنگ است. */
    private void light(int i) {
        if (!timed || i == lit) return;
        if (lit >= 0 && lit < rows.size()) rows.get(lit).setBackground(null);
        if (i >= 0 && i < rows.size()) rows.get(i).setBackground(ui.round(ui.accentSoft, 10, 0));
        lit = i;
    }

    private void time() {
        int ms = player.getCurrentPosition();
        seek.setProgress(ms);
        clock.setText(Note.clock(ms / 1000.0) + " / " + Note.clock(player.getDuration() / 1000.0));
    }

    private void silence() {
        main.removeCallbacks(tick);
        if (player != null) player.release();
        player = null;
        play = null;
    }

    // ---------- بیرون بردن ----------

    private interface Out { void with(boolean times); }

    private void pick(String title, Out to) {
        if (!timed) { to.with(false); return; }
        new AlertDialog.Builder(this).setTitle(title).setItems(new String[] { "فقط متن", "متن با زمان هر بخش" }, (d, i) -> to.with(i == 1)).show();
    }

    private void share(boolean times) { open(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, times ? n.timed() : n.text()), null)); }

    private void store(boolean times) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, n.name + ".txt");
        try { startActivityForResult(i, times ? 5 : 4); } catch (ActivityNotFoundException e) { open(i); }
    }

    @Override protected void onActivityResult(int code, int result, Intent i) {
        if (result != RESULT_OK || i == null || i.getData() == null || n == null) return;
        try (OutputStream o = getContentResolver().openOutputStream(i.getData())) {
            if (o == null) throw new IOException("empty");
            o.write((code == 5 ? n.timed() : n.text()).getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "ذخیره شد", Toast.LENGTH_SHORT).show();
        } catch (IOException | RuntimeException e) { Log.w("VoiceType", "save", e); Toast.makeText(this, "ذخیره نشد؛ جای دیگری را امتحان کنید.", Toast.LENGTH_LONG).show(); }
    }

    private void rename() {
        EditText e = input("نام", 1);
        e.setText(n.name);
        FrameLayout f = new FrameLayout(this);
        f.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        f.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle("نام این متن").setView(f).setPositiveButton("ذخیره", (d, x) -> {
            String s = e.getText().toString().trim();
            if (s.isEmpty()) return;
            n.name = s;
            name.setText(s);
            Notes.get(this).save(n);
        }).setNegativeButton("نه", null).show();
    }

    private void remove() {
        new AlertDialog.Builder(this).setMessage("این متن حذف شود؟ برگشتنی نیست. فایلِ صدای خودتان در گوشی می‌ماند.")
            .setPositiveButton("حذف شود", (d, x) -> { Notes.get(this).delete(n); finish(); }).setNegativeButton("نه", null).show();
    }
}

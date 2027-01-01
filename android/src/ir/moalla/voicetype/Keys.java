package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** کلیدهای کیبورد: کشیدن و لمس. تند زدن با دو انگشت هم درست ثبت می‌شود. */
final class Keys extends View {
    interface Host {
        void text(String s);
        void key(int code);
        /** کلیدی که با نگه داشتن کار دیگری می‌کند. */
        boolean hold(int code);
        /** انگشت روی حرف‌ها کشیده شد (سوایپ). */
        void swipe(float[] x, float[] y, float[] t, int n);
        /** انگشت هنوز در راه است؛ کلمه‌ی تا این‌جا نشان داده می‌شود. */
        void swiping(float[] x, float[] y, float[] t, int n);
        /** مکان‌نما با کشیدن انگشت روی کلید فاصله جابه‌جا می‌شود. */
        void move(boolean right);
        /** از روی پاک‌کن به چپ کشیده شد: یک کلمه‌ی دیگر پاک شود؛ اگر برگشت، همان کلمه برگردد. */
        void eraseWord(boolean back);
        /** کلید فاصله نگه داشته شد (true) یا رها شد (false). @return کیبورد توانست بشنود */
        boolean talk(boolean on);
        /** فاصله فقط کمی دیر رها شد: شنیدن بی‌سروصدا کنار گذاشته شود. */
        void talkDropped();
    }

    /** انگشتی که روی کلیدی است. */
    private static final class Finger {
        Board.Key key;
        float x, y, from;
        boolean open, moved, done, swipe, talk;
        int choice, n, erased;
        long told, since;
        float[] px = new float[64], py = new float[64], pt = new float[64];
    }

    private static final int LONG_MS = 330, TALK_MS = 380;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Host host;
    private final Ui ui;
    private final int rowHeight;
    private final float big = Settings.bigLetters() ? 1.25f : 1;
    private final HashMap<String, Path> marks = new HashMap<>();
    private final Path drawn = new Path();
    private final Matrix matrix = new Matrix();
    private boolean marksOpen;
    private final SparseArray<Finger> fingers = new SparseArray<>();
    private final Over over;
    private List<List<Board.Key>> rows = new ArrayList<>();
    private Drawable erase, enter, shiftIcon, emoji, globe;
    private boolean swiping;
    /** ۰: کوچک، ۱: یک حرف بزرگ، ۲: قفل. */
    private int shift;
    private int held;
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            // بعد از حدود یک ثانیه و نیم، کلمه‌به‌کلمه
            if (++held <= 22) host.key(Board.ERASE); else host.eraseWord(false);
            main.postDelayed(this, held < 22 ? 55 : 190);
        }
    };

    Keys(Context c, Ui ui, Host host, int rowHeight) {
        super(c);
        this.ui = ui;
        this.host = host;
        this.rowHeight = rowHeight;
        over = new Over(c);
        erase = c.getDrawable(R.drawable.ic_backspace).mutate();
        shiftIcon = c.getDrawable(R.drawable.ic_shift).mutate();
        emoji = c.getDrawable(R.drawable.ic_emoji).mutate();
        globe = c.getDrawable(R.drawable.ic_globe).mutate();
        enterIcon(R.drawable.ic_enter);
    }

    /** سوایپ فقط روی صفحه‌ی حرف‌ها معنی دارد. */
    void swiping(boolean on) { swiping = on; }

    /** وسط کلیدِ هر حرف به همان ترتیب؛ آخرِ هر آرایه اندازه‌ی کلید است. */
    float[][] centers(String letters) {
        int n = letters.length();
        float[][] c = new float[2][n + 1];
        for (List<Board.Key> row : rows) for (Board.Key k : row) {
            int i = k.code == Board.TEXT ? letters.indexOf(k.text) : -1;
            if (i < 0) continue;
            c[0][i] = (k.left + k.right) / 2;
            c[1][i] = (k.top + k.bottom) / 2;
            c[0][n] = k.right - k.left;
            c[1][n] = rowHeight;
        }
        return c;
    }

    /** لایه‌ای که حرف بزرگ‌شده و حرف‌های بیشتر رویش کشیده می‌شود. */
    View over() { return over; }

    void show(List<List<Board.Key>> b) {
        cancel();
        if (rows.size() != b.size()) requestLayout();
        rows = b;
        marksOpen = b.size() > 4;
        place();
        invalidate();
    }

    void shift(int s) { if (shift != s) { shift = s; invalidate(); } }
    int shift() { return shift; }
    void enterIcon(int id) { enter = getContext().getDrawable(id).mutate(); invalidate(); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), rowHeight * Math.max(4, rows.size())); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { place(); }

    private void place() {
        int w = getWidth();
        if (w == 0) return;
        StringBuilder where = new StringBuilder("KEYS");
        int[] at = new int[2];
        getLocationOnScreen(at);
        for (int i = 0; i < rows.size(); i++) {
            float sum = 0, x = 0;
            for (Board.Key k : rows.get(i)) sum += k.weight;
            for (Board.Key k : rows.get(i)) {
                k.left = x;
                x += k.weight / sum * w;
                k.right = x;
                k.top = i * rowHeight;
                k.bottom = k.top + rowHeight;
                if (Flavor.TEST && k.code >= 0) where.append(' ').append(k.code == 0 ? k.text : "#" + k.code).append('@').append((int) (at[0] + (k.left + k.right) / 2)).append(',').append((int) (at[1] + (k.top + k.bottom) / 2));
            }
        }
        if (Flavor.TEST) Log.i("VoiceType", where.toString());
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (Flavor.TEST) postDelayed(this::place, 1200); }
    @Override protected void onDetachedFromWindow() { cancel(); super.onDetachedFromWindow(); }

    private String shown(String s) { return shift > 0 ? s.toUpperCase(Locale.ENGLISH) : s; }

    // ---------- کشیدن ----------

    @Override protected void onDraw(Canvas c) {
        float mx = ui.dp(2.5f), my = ui.dp(3.5f), round = ui.dp(9);
        for (List<Board.Key> row : rows) for (Board.Key k : row) {
            if (k.code < 0) continue;
            boolean down = false;
            for (int i = 0; i < fingers.size(); i++) if (fingers.valueAt(i).key == k && !fingers.valueAt(i).swipe) down = true;
            boolean plain = k.code == Board.TEXT || k.code == Board.SPACE;
            r.set(k.left + mx, k.top + my, k.right - mx, k.bottom - my);
            round = k.code == Board.ENTER || k.code == Board.SYMBOLS || k.code == Board.LETTERS ? r.height() / 2 : ui.dp(9);
            if (!ui.dark) {
                p.setColor(0x22000000);
                r.offset(0, ui.dp(1));
                c.drawRoundRect(r, round, round, p);
                r.offset(0, -ui.dp(1));
            }
            p.setColor(k.code == Board.ENTER ? ui.accent : k.code == Board.SHIFT && shift > 0 || k.code == Board.MARKS && marksOpen ? ui.accentSoft : plain ? ui.key : ui.special);
            c.drawRoundRect(r, round, round, p);
            if (ui.outlined && k.code != Board.ENTER) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(ui.dp(1));
                p.setColor(0xFF9A9A9A);
                c.drawRoundRect(r, round, round, p);
                p.setStyle(Paint.Style.FILL);
            }
            if (down) { p.setColor(ui.dark ? 0x30FFFFFF : 0x1C000000); c.drawRoundRect(r, round, round, p); }
            float x = r.centerX(), y = r.centerY();
            if (k.code == Board.ERASE) icon(c, erase, x, y, ui.text);
            else if (k.code == Board.ENTER) icon(c, enter, x, y, ui.onAccent);
            else if (k.code == Board.EMOJI) icon(c, emoji, x, y, ui.text);
            else if (k.code == Board.LANG) icon(c, globe, x, y, ui.text);
            else if (k.code == Board.SHIFT) {
                icon(c, shiftIcon, x, y, shift > 0 ? ui.accentText : ui.text);
                if (shift == 2) { p.setColor(ui.accentText); c.drawRect(x - ui.dp(6), y + ui.dp(11), x + ui.dp(6), y + ui.dp(13), p); }
            }
            else if (k.code == Board.TEXT && Words.mark(k.text.charAt(0))) mark(c, k.text, x, y, r.width(), r.height(), ui.text, ui.faint);
            else if (k.code == Board.MARKS) {
                label(c, "ب", x, y + ui.dp(5), ui.dp(19), ui.text);
                sign(c, "\u064e", x + ui.dp(1), y - ui.dp(10), ui.dp(16), ui.dp(8), ui.accentText);
            }
            else if (k.code == Board.HALF_SPACE) {
                String[] s = k.label.split("\n");
                label(c, s[0], x, y - ui.dp(8), ui.dp(12.5f), ui.text);
                label(c, s[1], x, y + ui.dp(8), ui.dp(12.5f), ui.text);
            }
            else {
                boolean letter = k.code == Board.TEXT, hint = letter && k.more.length > 0 && hinted(k);
                label(c, letter ? shown(k.label) : k.label, hint ? x - ui.dp(1) : x, hint ? y + ui.dp(3) : y, ui.dp(letter ? 21 * big : k.code == Board.SPACE ? 13 : 15), k.code == Board.SPACE ? ui.faint : ui.text);
                if (hint) label(c, k.more[0], r.right - ui.dp(6), r.top + ui.dp(7.5f), ui.dp(big > 1 ? 11 : 10), ui.faint);
            }
        }
    }

    private static boolean hinted(Board.Key k) { return Character.isDigit(k.more[0].charAt(0)) || "آئؤ؟?".contains(k.more[0]); }

    private void icon(Canvas c, Drawable d, float x, float y, int color) {
        int h = ui.dp(11);
        d.setTint(color);
        d.setBounds((int) x - h, (int) y - h, (int) x + h, (int) y + h);
        d.draw(c);
    }

    /** خودِ اعراب، درشت؛ کرسیِ کم‌رنگ نشان می‌دهد بالای حرف می‌نشیند یا پایین آن. */
    private void mark(Canvas c, String s, float x, float y, float w, float h, int color, int seat) {
        boolean under = s.equals("\u0650") || s.equals("\u064d"), two = s.length() > 1;
        float line = under ? y - h * 0.2f : y + h * 0.27f;
        p.setColor(seat);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(ui.dp(2.2f));
        c.drawLine(x - w * 0.26f, line, x + w * 0.26f, line, p);
        sign(c, s, x, under ? y + h * 0.17f : y - h * 0.1f, w * 0.66f, h * (two ? 0.5f : 0.38f), color);
    }

    /** شکلِ اعراب از قلم برداشته و تا اندازه‌ی این کادر بزرگ می‌شود؛ در خود قلم خیلی ریز است. */
    private void sign(Canvas c, String s, float x, float y, float w, float h, int color) {
        Path m = marks.get(s);
        if (m == null) {
            p.setTypeface(Ui.bold());
            p.setTextSize(200);
            p.setTextAlign(Paint.Align.LEFT);
            m = new Path();
            Path all = new Path(), one = new Path();
            RectF seat = new RectF(), part = new RectF();
            p.getTextPath("\u0640", 0, 1, 0, 0, all);
            all.computeBounds(seat, true);
            p.getTextPath("\u0640" + s, 0, s.length() + 1, 0, 0, all);
            // فقط خط‌هایی که بالا یا پایینِ کرسی‌اند؛ خودِ کرسی کنار می‌رود
            PathMeasure each = new PathMeasure(all, false);
            do {
                one.reset();
                each.getSegment(0, each.getLength(), one, true);
                one.close();
                one.computeBounds(part, true);
                if (part.top > seat.centerY() || part.bottom < seat.centerY()) m.addPath(one);
            } while (each.nextContour());
            marks.put(s, m);
        }
        RectF b = new RectF();
        m.computeBounds(b, true);
        if (b.isEmpty()) return;
        float q = Math.min(w / b.width(), h / b.height());
        matrix.setTranslate(-b.centerX(), -b.centerY());
        matrix.postScale(q, q);
        matrix.postTranslate(x, y);
        m.transform(matrix, drawn);
        p.setColor(color);
        c.drawPath(drawn, p);
    }

    private void label(Canvas c, String s, float x, float y, float size, int color) {
        p.setTypeface(Ui.medium());
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size);
        float room = r.width() - ui.dp(4), wide = p.measureText(s);
        if (s.length() > 1 && wide > room) p.setTextSize(size * room / wide);
        p.setColor(color);
        c.drawText(s, x, y - (p.ascent() + p.descent()) / 2, p);
    }

    // ---------- لمس ----------

    @Override public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                for (int k = 0; k < fingers.size(); k++) if ((fingers.valueAt(k).swipe || fingers.valueAt(k).talk) && !fingers.valueAt(k).done) return true; // وسط سوایپ، تماسِ کف دست نادیده گرفته می‌شود
                // انگشت دوم که پایین آمد، حرفِ انگشت اول نوشته می‌شود تا ترتیب حرف‌ها به هم نخورد
                for (int k = 0; k < fingers.size(); k++) finish(fingers.valueAt(k));
                down(id, e.getX(i), e.getY(i), e.getEventTime());
                break;
            case MotionEvent.ACTION_MOVE:
                for (int k = 0; k < e.getPointerCount(); k++) {
                    Finger f = fingers.get(e.getPointerId(k));
                    if (f == null) continue;
                    for (int q = 0; q < e.getHistorySize(); q++) move(f, e.getHistoricalX(k, q), e.getHistoricalY(k, q), e.getHistoricalEventTime(q));
                    move(f, e.getX(k), e.getY(k), e.getEventTime());
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                Finger f = fingers.get(id);
                if (f != null) {
                    if (f.swipe && !f.done) point(f, e.getX(i), e.getY(i), e.getEventTime());
                    else if (f.key.code == Board.ERASE) move(f, e.getX(i), e.getY(i), e.getEventTime()); // تکه‌ی آخرِ کشیدن هم حساب است
                    finish(f);
                    fingers.remove(id);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                cancel();
                break;
        }
        invalidate();
        over.invalidate();
        return true;
    }

    private Board.Key at(float x, float y) {
        Board.Key best = null;
        float near = Float.MAX_VALUE;
        for (List<Board.Key> row : rows) for (Board.Key k : row) {
            if (k.code < 0) continue;
            float dx = Math.max(0, Math.max(k.left - x, x - k.right)), dy = Math.max(0, Math.max(k.top - y, y - k.bottom)), d = dx * dx + dy * dy;
            if (d < near) { near = d; best = k; }
        }
        return best;
    }

    private void down(int id, float x, float y, long time) {
        Finger f = new Finger();
        f.key = at(x, y);
        if (f.key == null) return;
        f.x = f.from = x;
        f.y = y;
        f.since = time;
        point(f, x, y, time);
        fingers.put(id, f);
        Ui.tap(this);
        if (f.key.code == Board.ERASE) { f.done = true; held = 0; host.key(Board.ERASE); main.postDelayed(repeat, 380); }
        else if (f.key.code == Board.SPACE) main.postDelayed(() -> {
            if (f.done || f.moved || fingers.indexOfValue(f) < 0) return;
            Ui.tap(this);
            f.talk = host.talk(true);
        }, TALK_MS);
        else if (f.key.code == Board.LANG) main.postDelayed(() -> {
            if (!f.done && fingers.indexOfValue(f) >= 0 && host.hold(Board.LANG)) { f.done = true; Ui.tap(this); }
        }, 500);
        else if (f.key.more.length > 0) main.postDelayed(() -> {
            if (f.done || f.swipe || fingers.indexOfValue(f) < 0) return;
            f.open = true;
            choose(f);
            Ui.tap(this);
            over.invalidate();
        }, LONG_MS);
    }

    private void move(Finger f, float x, float y, long time) {
        f.x = x;
        f.y = y;
        if (f.talk) return;
        if (f.key.code == Board.ERASE) {
            int want = Math.max(0, (int) ((f.from - x) / ui.dp(26)));
            if (want != f.erased) main.removeCallbacks(repeat);
            while (f.erased < want) { f.erased++; Ui.tap(this); host.eraseWord(false); }
            while (f.erased > want) { f.erased--; host.eraseWord(true); }
            return;
        }
        if (f.open) { choose(f); return; }
        if (f.key.code == Board.SPACE) {
            float step = ui.dp(11);
            if (!f.moved && Math.abs(x - f.from) < ui.dp(18)) return;
            f.moved = true;
            while (Math.abs(x - f.from) >= step) { boolean right = x > f.from; host.move(right); f.from += right ? step : -step; }
            return;
        }
        if (f.done || f.key.code != Board.TEXT) return;
        point(f, x, y, time);
        if (f.swipe) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - f.told > 90) { f.told = now; host.swiping(java.util.Arrays.copyOf(f.px, f.n), java.util.Arrays.copyOf(f.py, f.n), java.util.Arrays.copyOf(f.pt, f.n), f.n); }
            return;
        }
        if (swiping && Character.isLetter(f.key.text.charAt(0)) && Math.hypot(x - f.px[0], y - f.py[0]) > (f.key.right - f.key.left) * 0.85f) { f.swipe = true; return; }
        // انگشتی که کمی لغزیده همان حرف را می‌نویسد
        float slack = ui.dp(12);
        if (x < f.key.left - slack || x > f.key.right + slack || y < f.key.top - slack || y > f.key.bottom + slack) {
            Board.Key k = at(x, y);
            if (k != null && k.code == Board.TEXT) f.key = k;
        }
    }

    private static void point(Finger f, float x, float y, long time) {
        if (f.n == f.px.length) { f.px = java.util.Arrays.copyOf(f.px, f.n * 2); f.py = java.util.Arrays.copyOf(f.py, f.n * 2); f.pt = java.util.Arrays.copyOf(f.pt, f.n * 2); }
        f.px[f.n] = x;
        f.pt[f.n] = time - f.since;
        f.py[f.n++] = y;
    }

    private void finish(Finger f) {
        if (f.key.code == Board.ERASE) main.removeCallbacks(repeat);
        if (f.done) return;
        f.done = true;
        if (f.talk) {
            if (android.os.SystemClock.uptimeMillis() - f.since > TALK_MS + 350) host.talk(false);
            else { host.talkDropped(); host.key(Board.SPACE); }
        }
        else if (f.swipe) host.swipe(f.px, f.py, f.pt, f.n);
        else if (f.open) host.text(shown(f.key.more[f.choice]));
        else if (f.key.code == Board.TEXT) host.text(shown(f.key.text));
        else if (!f.moved) host.key(f.key.code);
        f.open = false;
    }

    private void cancel() {
        main.removeCallbacks(repeat);
        for (int i = 0; i < fingers.size(); i++) { Finger f = fingers.valueAt(i); if (f.talk && !f.done) host.talk(false); f.done = true; }
        fingers.clear();
        over.invalidate();
    }

    private float cell() { return Math.max(ui.dp(42), getWidth() / 11f); }

    /** سمت چپِ ردیفِ حرف‌های بیشتر. */
    private float start(Board.Key k) {
        float wide = cell() * k.more.length, x = (k.left + k.right) / 2 - cell() / 2;
        return Math.max(ui.dp(4), Math.min(x, getWidth() - wide - ui.dp(4)));
    }

    private void choose(Finger f) { f.choice = Math.max(0, Math.min(f.key.more.length - 1, (int) ((f.x - start(f.key)) / cell()))); }

    private final class Over extends View {
        Over(Context c) { super(c); }

        /** تا بقیه‌ی کیبورد اندازه نگرفته جایی نمی‌خواهد؛ وگرنه کیبورد کلِ صفحه را می‌گیرد. */
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getMode(h) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(h) : 0); }

        @Override public boolean onTouchEvent(MotionEvent e) { return false; }

        /** ردِ انگشت؛ هر چه عقب‌تر، باریک‌تر و کم‌رنگ‌تر. */
        private void trail(Canvas c, Finger f, float x, float y) {
            float left = getWidth() * 0.9f, all = left;
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(ui.accent);
            for (int i = f.n - 1; i > 0 && left > 0; i--) {
                float q = left / all;
                p.setAlpha((int) (40 + 170 * q));
                p.setStrokeWidth(ui.dp(3) + ui.dp(6) * q);
                c.drawLine(x + f.px[i - 1], y + f.py[i - 1], x + f.px[i], y + f.py[i], p);
                left -= (float) Math.hypot(f.px[i] - f.px[i - 1], f.py[i] - f.py[i - 1]);
            }
        }

        @Override protected void onDraw(Canvas c) {
            float shiftY = Keys.this.getTop(), shiftX = Keys.this.getLeft(), h = rowHeight, round = ui.dp(10);
            for (int i = 0; i < fingers.size(); i++) {
                Finger f = fingers.valueAt(i);
                if (f.done || f.key.code != Board.TEXT) continue;
                if (f.swipe) { trail(c, f, shiftX, shiftY); continue; }
                float bottom = shiftY + f.key.top + ui.dp(2), top = bottom - h;
                int n = f.open ? f.key.more.length : 1;
                float w = f.open ? cell() : f.key.right - f.key.left + ui.dp(10), x = shiftX + (f.open ? start(f.key) : (f.key.left + f.key.right) / 2 - w / 2);
                r.set(x, top, x + w * n, bottom);
                p.setColor(0x33000000);
                r.offset(0, ui.dp(2));
                c.drawRoundRect(r, round, round, p);
                r.offset(0, -ui.dp(2));
                p.setColor(ui.popup);
                c.drawRoundRect(r, round, round, p);
                for (int k = 0; k < n; k++) {
                    boolean on = f.open && k == f.choice;
                    if (on) {
                        p.setColor(ui.accent);
                        r.set(x + w * k + ui.dp(3), top + ui.dp(3), x + w * (k + 1) - ui.dp(3), bottom - ui.dp(3));
                        c.drawRoundRect(r, round, round, p);
                    }
                    String s = f.open ? f.key.more[k] : f.key.label;
                    int color = on ? ui.onAccent : ui.text;
                    r.set(x + w * k, top, x + w * (k + 1), bottom);
                    if (Words.mark(s.charAt(0))) mark(c, s, r.centerX(), r.centerY(), w, h, color, on ? ui.onAccent : ui.faint);
                    else label(c, shown(s), r.centerX(), r.centerY(), ui.dp(26 * big), color);
                }
            }
        }
    }
}

package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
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
        void swipe(float[] x, float[] y, int n);
        /** انگشت هنوز در راه است؛ کلمه‌ی تا این‌جا نشان داده می‌شود. */
        void swiping(float[] x, float[] y, int n);
        /** مکان‌نما با کشیدن انگشت روی کلید فاصله جابه‌جا می‌شود. */
        void move(boolean right);
    }

    /** انگشتی که روی کلیدی است. */
    private static final class Finger { Board.Key key; float x, y, from; boolean open, moved, done, swipe; int choice, n; long told; float[] px = new float[64], py = new float[64]; }

    private static final int LONG_MS = 330;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Host host;
    private final Ui ui;
    private final int rowHeight;
    private final SparseArray<Finger> fingers = new SparseArray<>();
    private final Over over;
    private List<List<Board.Key>> rows = new ArrayList<>();
    private Drawable erase, enter, shiftIcon, emoji, globe;
    private boolean swiping;
    /** ۰: کوچک، ۱: یک حرف بزرگ، ۲: قفل. */
    private int shift;
    private final Runnable repeat = new Runnable() {
        @Override public void run() { host.key(Board.ERASE); main.postDelayed(this, 55); }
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
        rows = b;
        place();
        invalidate();
    }

    void shift(int s) { if (shift != s) { shift = s; invalidate(); } }
    int shift() { return shift; }
    void enterIcon(int id) { enter = getContext().getDrawable(id).mutate(); invalidate(); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), rowHeight * 4); }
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
            p.setColor(k.code == Board.ENTER ? ui.accent : k.code == Board.SHIFT && shift > 0 ? ui.accentSoft : plain ? ui.key : ui.special);
            c.drawRoundRect(r, round, round, p);
            if (down) { p.setColor(ui.dark ? 0x30FFFFFF : 0x1C000000); c.drawRoundRect(r, round, round, p); }
            float x = r.centerX(), y = r.centerY();
            if (k.code == Board.ERASE) icon(c, erase, x, y, ui.text);
            else if (k.code == Board.ENTER) icon(c, enter, x, y, Color.WHITE);
            else if (k.code == Board.EMOJI) icon(c, emoji, x, y, ui.text);
            else if (k.code == Board.LANG) icon(c, globe, x, y, ui.text);
            else if (k.code == Board.SHIFT) {
                icon(c, shiftIcon, x, y, shift > 0 ? ui.accentText : ui.text);
                if (shift == 2) { p.setColor(ui.accentText); c.drawRect(x - ui.dp(6), y + ui.dp(11), x + ui.dp(6), y + ui.dp(13), p); }
            }
            else {
                boolean letter = k.code == Board.TEXT, hint = letter && k.more.length > 0 && hinted(k);
                label(c, letter ? shown(k.label) : k.label, hint ? x - ui.dp(1) : x, hint ? y + ui.dp(3) : y, ui.dp(letter ? 21 : k.code == Board.HALF_SPACE ? 10 : k.code == Board.SPACE ? 13 : 15), k.code == Board.SPACE ? ui.faint : ui.text);
                if (hint) label(c, k.more[0], r.right - ui.dp(6), r.top + ui.dp(7), ui.dp(9), ui.faint);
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
                for (int k = 0; k < fingers.size(); k++) if (fingers.valueAt(k).swipe && !fingers.valueAt(k).done) return true; // وسط سوایپ، تماسِ کف دست نادیده گرفته می‌شود
                // انگشت دوم که پایین آمد، حرفِ انگشت اول نوشته می‌شود تا ترتیب حرف‌ها به هم نخورد
                for (int k = 0; k < fingers.size(); k++) finish(fingers.valueAt(k));
                down(id, e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int k = 0; k < e.getPointerCount(); k++) {
                    Finger f = fingers.get(e.getPointerId(k));
                    if (f == null) continue;
                    for (int q = 0; q < e.getHistorySize(); q++) move(f, e.getHistoricalX(k, q), e.getHistoricalY(k, q));
                    move(f, e.getX(k), e.getY(k));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                Finger f = fingers.get(id);
                if (f != null) { finish(f); fingers.remove(id); }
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

    private void down(int id, float x, float y) {
        Finger f = new Finger();
        f.key = at(x, y);
        if (f.key == null) return;
        f.x = f.from = x;
        f.y = y;
        point(f, x, y);
        fingers.put(id, f);
        Ui.tap(this);
        if (f.key.code == Board.ERASE) { f.done = true; host.key(Board.ERASE); main.postDelayed(repeat, 380); }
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

    private void move(Finger f, float x, float y) {
        f.x = x;
        f.y = y;
        if (f.open) { choose(f); return; }
        if (f.key.code == Board.SPACE) {
            float step = ui.dp(11);
            if (!f.moved && Math.abs(x - f.from) < ui.dp(18)) return;
            f.moved = true;
            while (Math.abs(x - f.from) >= step) { boolean right = x > f.from; host.move(right); f.from += right ? step : -step; }
            return;
        }
        if (f.done || f.key.code != Board.TEXT) return;
        point(f, x, y);
        if (f.swipe) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - f.told > 90) { f.told = now; host.swiping(java.util.Arrays.copyOf(f.px, f.n), java.util.Arrays.copyOf(f.py, f.n), f.n); }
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

    private static void point(Finger f, float x, float y) {
        if (f.n == f.px.length) { f.px = java.util.Arrays.copyOf(f.px, f.n * 2); f.py = java.util.Arrays.copyOf(f.py, f.n * 2); }
        f.px[f.n] = x;
        f.py[f.n++] = y;
    }

    private void finish(Finger f) {
        if (f.key.code == Board.ERASE) main.removeCallbacks(repeat);
        if (f.done) return;
        f.done = true;
        if (f.swipe) host.swipe(f.px, f.py, f.n);
        else if (f.open) host.text(shown(f.key.more[f.choice]));
        else if (f.key.code == Board.TEXT) host.text(shown(f.key.text));
        else if (!f.moved) host.key(f.key.code);
        f.open = false;
    }

    private void cancel() {
        main.removeCallbacks(repeat);
        for (int i = 0; i < fingers.size(); i++) fingers.valueAt(i).done = true;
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
                p.setColor(ui.dark ? 0xFF484B54 : Color.WHITE);
                c.drawRoundRect(r, round, round, p);
                for (int k = 0; k < n; k++) {
                    boolean on = f.open && k == f.choice;
                    if (on) {
                        p.setColor(ui.accent);
                        r.set(x + w * k + ui.dp(3), top + ui.dp(3), x + w * (k + 1) - ui.dp(3), bottom - ui.dp(3));
                        c.drawRoundRect(r, round, round, p);
                    }
                    label(c, shown(f.open ? f.key.more[k] : f.key.label), x + w * (k + 0.5f), (top + bottom) / 2, ui.dp(26), on ? Color.WHITE : ui.text);
                }
            }
        }
    }
}

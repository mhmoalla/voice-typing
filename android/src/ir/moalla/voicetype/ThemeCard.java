package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** عکس کوچکی از کیبورد با رنگ‌های یک تم، برای انتخاب کردنش. */
final class ThemeCard extends View {
    private static final String[] ROWS = { "ضثقفعهخ", "شسیبلات", "زرذدپوچ" };
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Ui app;
    private final Ui.Theme t, other;
    private final String name;
    private boolean on;

    /** @param t null یعنی «مثل گوشی»: نیمی روشن و نیمی تیره */
    ThemeCard(Context c, Ui app, Ui.Theme t) {
        super(c);
        this.app = app;
        this.t = t == null ? Ui.theme(c, "light") : t;
        other = t == null ? Ui.theme(c, "dark") : null;
        name = t == null ? "مثل گوشی" : t.name;
        setContentDescription("تم " + name);
    }

    void chosen(boolean on) {
        this.on = on;
        setSelected(on);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) { int x = MeasureSpec.getSize(w); setMeasuredDimension(x, x * 7 / 10 + app.dp(28)); }

    @Override protected void onDraw(Canvas c) {
        float gap = app.dp(3), w = getWidth(), h = getHeight() - app.dp(28), round = app.dp(12);
        board(c, t, gap, w - gap, h, round);
        if (other != null) {
            c.save();
            c.clipRect(0, 0, w / 2, h);
            board(c, other, gap, w - gap, h, round);
            c.restore();
        }
        r.set(gap, gap, w - gap, h - gap);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(app.dp(on ? 3 : 1));
        p.setColor(on ? app.accentText : app.line);
        c.drawRoundRect(r, round, round, p);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(on ? Ui.bold() : Ui.medium());
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(app.dp(14));
        p.setColor(on ? app.accentText : app.text);
        c.drawText((on ? "✓ " : "") + name, w / 2, h + app.dp(18), p);
    }

    private void board(Canvas c, Ui.Theme t, float left, float right, float h, float round) {
        float top = left, pad = app.dp(6), m = app.dp(1.3f), high = (h - 2 * top - 2 * pad) / 5, wide = (right - left - 2 * pad) / 7;
        r.set(left, top, right, h - top);
        p.setColor(t.board);
        c.drawRoundRect(r, round, round, p);
        r.set(right - pad - m - wide * 1.5f, top + pad, right - pad - m, top + pad + high - 2 * m);
        p.setColor(t.accent);
        c.drawRoundRect(r, high / 2, high / 2, p);
        p.setTypeface(Ui.medium());
        p.setTextAlign(Paint.Align.CENTER);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 7; x++) {
            boolean space = y == 3 && x >= 2 && x <= 4, enter = y == 3 && x == 6;
            if (space && x > 2) continue;
            float a = left + pad + x * wide + m, b = top + pad + (y + 1) * high + m;
            r.set(a, b, a + wide * (space ? 3 : 1) - 2 * m, b + high - 2 * m);
            p.setColor(enter ? t.accent : y == 3 && !space ? t.special : t.key);
            c.drawRoundRect(r, app.dp(3), app.dp(3), p);
            if (t.id.equals("clear") && !enter) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(app.dp(0.8f)); p.setColor(0xFF8A8A8A); c.drawRoundRect(r, app.dp(3), app.dp(3), p); p.setStyle(Paint.Style.FILL); }
            if (y == 3) continue;
            p.setColor(t.text);
            p.setTextSize(high * 0.5f);
            c.drawText(ROWS[y].substring(x, x + 1), r.centerX(), r.centerY() - (p.ascent() + p.descent()) / 2, p);
        }
    }
}

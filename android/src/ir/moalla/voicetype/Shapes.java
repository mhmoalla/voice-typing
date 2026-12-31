package ir.moalla.voicetype;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** شکل‌هایی که هم در میکروفون شناور و هم در کیبورد کشیده می‌شوند. */
final class Shapes {
    private static final RectF R = new RectF();
    private static final Path P = new Path();

    /** میکروفون خطی، هم‌شکلِ نسخه‌ی ویندوز. s: اندازه‌ی کل. */
    static void mic(Canvas c, float x, float y, float s, Paint p) {
        float u = s / 24;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.9f * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        R.set(x - 3.2f * u, y - 9.5f * u, x + 3.2f * u, y + 2.2f * u);
        c.drawRoundRect(R, 3.2f * u, 3.2f * u, p);
        P.reset();
        R.set(x - 6.8f * u, y - 7.6f * u, x + 6.8f * u, y + 6f * u);
        P.addArc(R, 0, 180);
        c.drawPath(P, p);
        c.drawLine(x, y + 6f * u, x, y + 9.4f * u, p);
        p.setStyle(Paint.Style.FILL);
    }

    static void stop(Canvas c, float x, float y, float s, Paint p) {
        R.set(x - s / 2, y - s / 2, x + s / 2, y + s / 2);
        c.drawRoundRect(R, s * 0.26f, s * 0.26f, p);
    }

    /** موج زنده‌ی صدا. level بین صفر و یک است و phase با زمان جلو می‌رود. */
    static void wave(Canvas c, float x, float y, float width, float height, int bars, float level, double phase, Paint p) {
        float gap = width / bars, w = gap * 0.5f;
        float loud = (float) Math.min(1, Math.sqrt(level) * 1.7);
        for (int i = 0; i < bars; i++) {
            double middle = 1 - Math.abs(i - (bars - 1) / 2.0) / bars; // وسط بلندتر است
            double move = 0.55 + 0.45 * Math.sin(phase * 9 + i * 1.9);
            float h = (float) Math.max(w, height * loud * middle * move);
            float cx = x + gap * (i + 0.5f);
            R.set(cx - w / 2, y - h / 2, cx + w / 2, y + h / 2);
            c.drawRoundRect(R, w / 2, w / 2, p);
        }
    }

    private Shapes() { }
}

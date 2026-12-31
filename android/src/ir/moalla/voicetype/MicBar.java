package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** دکمه‌ی بزرگ میکروفون بالای کیبورد؛ موقع شنیدن موج صدا و زمان را نشان می‌دهد. */
final class MicBar extends View {
    private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Ui ui;
    private final Dictation d;
    private Dictation.State state = Dictation.State.IDLE;
    private String said, off;
    private float smooth;

    MicBar(Context c, Ui ui, Dictation d) {
        super(c);
        this.ui = ui;
        this.d = d;
        p.setTypeface(Ui.medium());
        p.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * @param said پیامی که چند ثانیه به‌جای نوشته‌ی همیشگی می‌آید
     * @param off  علتِ خاموش بودن میکروفون در این کادر؛ null یعنی روشن است
     */
    void show(Dictation.State state, String said, String off) {
        this.state = state;
        this.said = said;
        this.off = off;
        setContentDescription(state == Dictation.State.LISTENING ? "پایان تایپ صوتی" : "شروع تایپ صوتی");
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), mid = h / 2;
        boolean on = state == Dictation.State.LISTENING, quiet = off != null || (said != null && !on);
        r.set(0, 0, w, h);
        if (quiet) p.setColor(off != null ? ui.special : ui.accentSoft);
        else p.setShader(new LinearGradient(0, 0, 0, h, ui.dark ? 0xFF7160FF : 0xFF6350FF, ui.accent, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, mid, mid, p);
        p.setShader(null);
        if (quiet) { words(c, off != null ? off : said, w / 2, mid, w - ui.dp(24), 13.5f, off != null ? ui.faint : ui.accentText); return; }

        double phase = SystemClock.elapsedRealtime() / 1000.0;
        float knob = mid - ui.dp(5), kx = w - mid; // دکمه سمت راست است تا زیر شست باشد
        p.setColor(Color.WHITE);
        if (state == Dictation.State.IDLE) {
            String s = "بزنید و حرف بزنید";
            p.setTextSize(ui.dp(16));
            float wide = p.measureText(s), icon = ui.dp(26), gap = ui.dp(8);
            boolean fits = wide + icon + gap < w - ui.dp(24);
            float right = fits ? (w + wide + icon + gap) / 2 : (w + icon) / 2;
            Shapes.mic(c, right - icon / 2, mid, icon, p);
            if (fits) words(c, s, right - icon - gap - wide / 2, mid, wide + 2, 16, Color.WHITE);
            return;
        }
        c.drawCircle(kx, mid, knob, p);
        p.setColor(ui.accent);
        if (on) Shapes.stop(c, kx, mid, knob * 0.85f, p);
        else {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(2.5f));
            float q = knob * 0.5f;
            c.drawArc(kx - q, mid - q, kx + q, mid + q, (float) (phase * 360 % 360), 270, false, p);
            p.setStyle(Paint.Style.FILL);
        }
        float left = ui.dp(54), right = kx - knob - ui.dp(12);
        if (!on || d.loading()) words(c, on ? "آماده می‌شوم؛ حرف بزنید" : "در حال نوشتن…", (ui.dp(14) + right) / 2, mid, right - ui.dp(14), 14, Color.WHITE);
        else {
            smooth += (d.level() - smooth) * 0.35f;
            p.setColor(Color.WHITE);
            Shapes.wave(c, left, mid, right - left, h * 0.62f, Math.max(7, (int) ((right - left) / ui.dp(8))), smooth, phase, p);
            words(c, Ui.time(d.seconds()), ui.dp(30), mid, ui.dp(50), 14, Color.WHITE);
        }
        postInvalidateOnAnimation();
    }

    private void words(Canvas c, String s, float x, float y, float wide, float size, int color) {
        p.setTextSize(ui.dp(size));
        while (p.measureText(s) > wide && p.getTextSize() > ui.dp(10)) p.setTextSize(p.getTextSize() - ui.dp(0.5f) - 0.5f);
        p.setColor(color);
        String t = TextUtils.ellipsize(s, p, wide, TextUtils.TruncateAt.END).toString();
        c.drawText(t, x, y - (p.ascent() + p.descent()) / 2, p);
    }
}

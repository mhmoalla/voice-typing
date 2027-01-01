package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * دکمه‌ی میکروفونِ کیبورد، همیشه گوشه‌ی راست: خاموش یک دکمه‌ی جمع‌وجور هم‌رنگِ تم است؛
 * موقع شنیدن باز می‌شود و موج صدا، زمان و دکمه‌ی پایان را همان‌جا زیر انگشت نشان می‌دهد.
 */
final class MicBar extends View {
    /** پهنای دکمه‌ی خاموش. */
    static final int WIDE = 60;
    private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Ui ui;
    private final Dictation d;
    private Dictation.State state = Dictation.State.IDLE;
    private String said;
    private boolean off;
    private int progress = -1;
    private float smooth;

    MicBar(Context c, Ui ui, Dictation d) {
        super(c);
        this.ui = ui;
        this.d = d;
        p.setTypeface(Ui.medium());
        p.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * @param said     پیام یا راهنمایی که موقع شنیدن کنار موج می‌آید
     * @param off      میکروفون در این کادر خاموش است
     * @param progress درصدِ دانلودِ مدل؛ ۱- یعنی چیزی دانلود نمی‌شود
     */
    void show(Dictation.State state, String said, boolean off, int progress) {
        this.state = state;
        this.said = said;
        this.off = off;
        this.progress = progress;
        setContentDescription(state == Dictation.State.LISTENING ? "پایان تایپ صوتی" : off ? "میکروفون در این کادر خاموش است" : "شروع تایپ صوتی");
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), mid = h / 2, kx = w - ui.dp(WIDE) / 2f;
        r.set(0, 0, w, h);
        if (state == Dictation.State.IDLE) {
            p.setColor(off ? ui.special : ui.accentSoft);
            c.drawRoundRect(r, mid, mid, p);
            if (ui.outlined) {
                float line = ui.dp(1.5f);
                r.inset(line / 2, line / 2);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(line);
                p.setColor(ui.accent);
                c.drawRoundRect(r, mid, mid, p);
                p.setStyle(Paint.Style.FILL);
            }
            p.setColor(off ? ui.faint : ui.accentText);
            if (progress < 0) Shapes.mic(c, kx, mid, ui.dp(26), p);
            else words(c, TextFix.persianDigits(String.valueOf(progress)) + "٪", kx, mid, w - ui.dp(12), 15, ui.accentText);
            return;
        }
        boolean on = state == Dictation.State.LISTENING;
        p.setShader(new LinearGradient(0, 0, 0, h, Ui.mix(ui.accent, 0xFFFFFFFF, 0.13f), ui.accent, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, mid, mid, p);
        p.setShader(null);
        double phase = SystemClock.elapsedRealtime() / 1000.0;
        float knob = mid - ui.dp(5);
        p.setColor(ui.onAccent);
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
        String s = !on ? "در حال نوشتن…" : d.loading() ? "آماده می‌شوم؛ حرف بزنید" : null;
        if (s != null) words(c, s, (ui.dp(14) + right) / 2, mid, right - ui.dp(14), 14, ui.onAccent);
        else {
            smooth += (d.level() - smooth) * 0.35f;
            p.setColor(ui.onAccent);
            if (said != null) { // موجِ کوتاه، و راهنما کنارش
                float wave = ui.dp(40);
                Shapes.wave(c, right - wave, mid, wave, h * 0.6f, 5, smooth, phase, p);
                words(c, said, (ui.dp(14) + right - wave - ui.dp(8)) / 2, mid, right - wave - ui.dp(22), 14.5f, ui.onAccent);
            } else {
                Shapes.wave(c, left, mid, right - left, h * 0.62f, Math.max(7, (int) ((right - left) / ui.dp(8))), smooth, phase, p);
                words(c, Ui.time(d.seconds()), ui.dp(30), mid, ui.dp(50), 14, ui.onAccent);
            }
        }
        postInvalidateOnAnimation();
    }

    private void words(Canvas c, String s, float x, float y, float wide, float size, int color) {
        p.setTextSize(ui.dp(size));
        while (p.measureText(s) > wide && p.getTextSize() > ui.dp(11)) p.setTextSize(p.getTextSize() - ui.dp(0.5f) - 0.5f);
        p.setColor(color);
        String t = TextUtils.ellipsize(s, p, wide, TextUtils.TruncateAt.END).toString();
        c.drawText(t, x, y - (p.ascent() + p.descent()) / 2, p);
    }
}

package ir.moalla.voicetype;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** میکروفون شناور: خاموش یک نشان کوچک است؛ موقع شنیدن کپسول بنفش با موج زنده، زمان و دکمه‌ی پایان. */
final class Bubble extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private Ui ui;
    private Dictation d;
    private Dictation.State state = Dictation.State.IDLE;

    Bubble(Context c) {
        super(c);
        restyle();
        setLayerType(LAYER_TYPE_SOFTWARE, null); // سایه‌ی نرم در همه‌ی اندرویدها
    }

    void restyle() { ui = new Ui(getContext()); invalidate(); }

    void show(Dictation d, Dictation.State s) {
        this.d = d;
        if (state != s) {
            state = s;
            setContentDescription(s == Dictation.State.LISTENING ? "پایان تایپ صوتی" : "شروع تایپ صوتی");
        }
        invalidate();
    }

    int wide() { return ui.dp(state == Dictation.State.IDLE ? 48 : 136); }
    int high() { return ui.dp(48); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(wide(), high()); }

    @Override protected void onDraw(Canvas c) {
        float pad = ui.dp(5), h = getHeight() - 2 * pad, mid = getHeight() / 2f;
        r.set(pad, pad, getWidth() - pad, getHeight() - pad);
        boolean on = state != Dictation.State.IDLE;
        p.setStyle(Paint.Style.FILL);
        p.setColor(on ? ui.accent : ui.card);
        p.setShadowLayer(ui.dp(3), 0, ui.dp(1), 0x50000000);
        float corner = on ? h / 2 : ui.dp(12);
        c.drawRoundRect(r, corner, corner, p);
        p.clearShadowLayer();
        if (!on) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, ui.dp(1)));
            p.setColor(ui.line);
            c.drawRoundRect(r, corner, corner, p);
            p.setColor(ui.accentText);
            Shapes.mic(c, getWidth() / 2f, mid, ui.dp(24), p);
            return;
        }
        double phase = SystemClock.elapsedRealtime() / 1000.0;
        boolean listening = state == Dictation.State.LISTENING;
        // چپ: دکمه‌ی پایان، وسط: موج، راست: زمان
        float knob = h / 2 - ui.dp(4), kx = pad + h / 2;
        p.setColor(Color.WHITE);
        c.drawCircle(kx, mid, knob, p);
        p.setColor(ui.accent);
        if (listening) Shapes.stop(c, kx, mid, ui.dp(11), p);
        else {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(2.4f));
            r.set(kx - ui.dp(7), mid - ui.dp(7), kx + ui.dp(7), mid + ui.dp(7));
            c.drawArc(r, (float) (phase * 360 % 360), 270, false, p);
            p.setStyle(Paint.Style.FILL);
        }
        p.setColor(Color.WHITE);
        float from = pad + h + ui.dp(4);
        if (d != null) {
            Shapes.wave(c, from, mid, ui.dp(42), h * 0.62f, 7, listening ? d.level() : 0, phase, p);
            p.setTypeface(Ui.medium());
            p.setTextSize(ui.dp(13));
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(Ui.time(d.seconds()), from + ui.dp(42) + ui.dp(18), mid + ui.dp(4.5f), p);
        }
        if (!listening) postInvalidateDelayed(30);
    }
}

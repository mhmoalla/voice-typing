package ir.moalla.voicetype;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.TextView;

/** رنگ‌ها (از لوگوی آکادمی معلی، همان رنگ‌های نسخه‌ی ویندوز)، قلم و شکل‌ها. */
final class Ui {
    final boolean dark;
    final int bg, card, line, text, dim, faint, key, board, special, accent, accentText, accentSoft, red;
    private final Context c;
    private static Typeface regular, medium, bold;

    Ui(Context c) {
        this.c = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = col("#1C1D20", "#F4F5F7");
        card = col("#2A2C31", "#FFFFFF");
        line = col("#383A41", "#E2E5EA");
        text = col("#F2F3F5", "#1D2026");
        dim = col("#B4B8C0", "#5B626E");
        faint = col("#868A94", "#747A85");
        key = col("#34363C", "#FFFFFF");
        // کیبورد: مثل جیبورد، کلید سفید روی زمینه‌ی کم‌رنگ و کلیدهای کناری رنگی، این‌جا با بنفشِ لوگو
        board = col("#1B1B1F", "#ECEDF6");
        special = col("#46464F", "#DADCF4");
        accent = col("#5B47F7", "#4F39F6");
        accentText = col("#ACA2FF", "#4531DE");
        accentSoft = col("#2C2A4D", "#ECEAFF");
        red = col("#F0575C", "#D9363E");
        if (regular == null) {
            regular = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Regular.ttf");
            medium = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Medium.ttf");
            bold = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Bold.ttf");
        }
    }

    private int col(String d, String l) { return Color.parseColor(dark ? d : l); }

    static Typeface medium() { return medium; }

    int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    TextView label(String s, float size, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(weight == 2 ? bold : weight == 1 ? medium : regular);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    GradientDrawable round(int fill, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    /** زمینه‌ای که با لمس موج می‌اندازد. */
    Drawable press(int fill, float radius, int stroke) {
        int wave = (text & 0x00FFFFFF) | 0x22000000;
        return new RippleDrawable(ColorStateList.valueOf(wave), round(fill, radius, stroke), round(Color.WHITE, radius, 0));
    }

    static void tap(View v) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }

    static String time(int seconds) { return TextFix.persianDigits(seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60); }
}

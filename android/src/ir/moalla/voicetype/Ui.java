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
    /** یک تمِ کیبورد: زمینه، کلید، کلیدهای کناری، نوشته، نوشته‌ی کم‌رنگ، رنگ اصلی، نوشته‌ی روی رنگ اصلی. */
    static final class Theme {
        final String id, name;
        final boolean dark;
        final int board, key, special, text, faint, accent, onAccent;
        Theme(String id, String name, boolean dark, int board, int key, int special, int text, int faint, int accent, int onAccent) {
            this.id = id; this.name = name; this.dark = dark;
            this.board = board; this.key = key; this.special = special; this.text = text; this.faint = faint; this.accent = accent; this.onAccent = onAccent;
        }
    }

    private static final Theme
        LIGHT = new Theme("light", "روشن", false, 0xFFECEDF6, 0xFFFFFFFF, 0xFFDADCF4, 0xFF1D2026, 0xFF636974, 0xFF4F39F6, 0xFFFFFFFF),
        DARK = new Theme("dark", "تیره", true, 0xFF1B1B1F, 0xFF34363C, 0xFF46464F, 0xFFF2F3F5, 0xFFA3A7B1, 0xFF5B47F7, 0xFFFFFFFF);
    static final Theme[] THEMES = {
        null, // مثل خود گوشی
        LIGHT, DARK,
        new Theme("night", "شبِ سیاه", true, 0xFF000000, 0xFF1C1C20, 0xFF2C2C33, 0xFFF2F3F5, 0xFFA0A4AE, 0xFF6352F8, 0xFFFFFFFF),
        new Theme("sky", "آسمانی", false, 0xFFDDEBF8, 0xFFFFFFFF, 0xFFBFD9F0, 0xFF12263A, 0xFF4C6175, 0xFF1467B8, 0xFFFFFFFF),
        new Theme("sea", "دریای شب", true, 0xFF0E1F30, 0xFF1F3A54, 0xFF2D4F70, 0xFFEAF4FC, 0xFF9DB6CC, 0xFF1F7AD1, 0xFFFFFFFF),
        new Theme("leaf", "سبز", false, 0xFFE2EEE2, 0xFFFFFFFF, 0xFFC4DDC6, 0xFF17291B, 0xFF50654F, 0xFF25753A, 0xFFFFFFFF),
        new Theme("rose", "گلبهی", false, 0xFFF9E6EA, 0xFFFFFFFF, 0xFFF1CAD3, 0xFF33181F, 0xFF785560, 0xFFB4335A, 0xFFFFFFFF),
        new Theme("paper", "کاغذی", false, 0xFFEFE6D5, 0xFFFFFBF2, 0xFFDDCDB0, 0xFF33291A, 0xFF6C5D45, 0xFF8A5A14, 0xFFFFFFFF),
        new Theme("clear", "پررنگ و خوانا", true, 0xFF000000, 0xFF000000, 0xFF2A2A2A, 0xFFFFFFFF, 0xFFFFE066, 0xFFFFD400, 0xFF000000),
    };

    final boolean dark;
    final int bg, card, line, text, dim, faint, key, board, special, accent, accentText, accentSoft, onAccent, red, popup;
    /** تمِ پررنگ دور کلیدها خط می‌کشد. */
    final boolean outlined;
    private final Context c;
    private static Typeface regular, medium, bold;

    Ui(Context c) { this(c, null); }

    /** رنگ‌های کیبورد، با تمی که کاربر انتخاب کرده است. */
    static Ui keyboard(Context c) { return new Ui(c, theme(c, Settings.theme())); }

    static Theme theme(Context c, String id) {
        for (Theme t : THEMES) if (t != null && t.id.equals(id)) return t;
        return night(c) ? DARK : LIGHT;
    }

    private static boolean night(Context c) { return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }

    private Ui(Context c, Theme t) {
        this.c = c;
        boolean own = t != null && t != LIGHT && t != DARK;
        dark = t == null ? night(c) : t.dark;
        if (t == null) t = dark ? DARK : LIGHT;
        bg = col("#1C1D20", "#F4F5F7");
        card = col("#2A2C31", "#FFFFFF");
        dim = col("#B4B8C0", "#5B626E");
        red = col("#F0575C", "#D9363E");
        text = t.text;
        faint = t.faint;
        key = t.key;
        board = t.board;
        special = t.special;
        accent = t.accent;
        onAccent = t.onAccent;
        outlined = t.id.equals("clear");
        line = own ? mix(t.board, t.text, 0.16f) : col("#383A41", "#E2E5EA");
        accentText = own ? dark ? mix(t.accent, 0xFFFFFFFF, outlined ? 0 : 0.55f) : t.accent : col("#ACA2FF", "#4531DE");
        accentSoft = own ? outlined ? 0xFF332B00 : mix(t.board, t.accent, dark ? 0.35f : 0.16f) : col("#2C2A4D", "#ECEAFF");
        popup = dark ? outlined ? 0xFF2A2A2A : mix(t.key, 0xFFFFFFFF, 0.12f) : 0xFFFFFFFF;
        if (regular == null) {
            regular = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Regular.ttf");
            medium = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Medium.ttf");
            bold = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Bold.ttf");
        }
    }

    private int col(String d, String l) { return Color.parseColor(dark ? d : l); }

    static int mix(int a, int b, float q) {
        return Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * q), Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * q), Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * q));
    }

    static Typeface medium() { return medium; }
    static Typeface bold() { return bold; }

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

    static void tap(View v) { if (Settings.vibrate()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }

    /** چند وقت پیش؛ همیشه فارسی، حتی اگر زبان گوشی چیز دیگری باشد. */
    static String ago(long time) {
        long m = Math.max(0, System.currentTimeMillis() - time) / 60000;
        String s = m < 1 ? "همین حالا" : m < 60 ? m + " دقیقه پیش" : m < 24 * 60 ? m / 60 + " ساعت پیش" : m < 30 * 24 * 60 ? m / (24 * 60) + " روز پیش" : m / (30 * 24 * 60) + " ماه پیش";
        return TextFix.persianDigits(s);
    }

    static String time(int seconds) { return TextFix.persianDigits(seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60); }
}

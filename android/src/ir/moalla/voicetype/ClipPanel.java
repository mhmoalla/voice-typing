package ir.moalla.voicetype;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** صفحه‌ی «متن‌ها» روی کیبورد: کپی‌شده‌ها، متن‌های آماده و گفته‌ها؛ هر کدام با یک لمس نوشته می‌شود. */
final class ClipPanel extends LinearLayout {
    interface Host {
        void put(String s);
        void paste();
        void closePanel();
        /** باز کردن صفحه‌ی تنظیمات برای نوشتنِ متن آماده‌ی تازه. */
        void newText();
    }

    private static final String[] TABS = { "کپی‌شده", "متن‌های آماده", "گفته‌ها" };
    private static int tab;
    private final Ui ui;
    private final Host host;
    private final LinearLayout tabs, list;
    private final ScrollView scroll;

    ClipPanel(Context c, Ui ui, Host host) {
        super(c);
        this.ui = ui;
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(ui.board);
        setClickable(true);
        tabs = new LinearLayout(c);
        tabs.setLayoutDirection(LAYOUT_DIRECTION_RTL);
        addView(tabs, new LayoutParams(-1, ui.dp(46)));
        scroll = new ScrollView(c);
        list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        list.setLayoutDirection(LAYOUT_DIRECTION_RTL);
        list.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(4));
        scroll.addView(list);
        addView(scroll, new LayoutParams(-1, 0, 1));
        fill();
    }

    private void fill() {
        tabs.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int at = i;
            TextView t = ui.label(TABS[i], 15, i == tab ? ui.accentText : ui.text, i == tab ? 2 : 1);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine();
            t.setBackground(ui.press(i == tab ? ui.accentSoft : 0, 20, 0));
            t.setSelected(i == tab);
            t.setOnClickListener(v -> { Ui.tap(v); tab = at; fill(); scroll.scrollTo(0, 0); });
            LayoutParams p = new LayoutParams(0, -1, i == 1 ? 1.35f : 1);
            p.setMargins(ui.dp(2), ui.dp(4), ui.dp(2), ui.dp(4));
            tabs.addView(t, p);
        }
        tabs.addView(icon(R.drawable.ic_keyboard, "برگشتن به حرف‌ها", v -> host.closePanel()), new LayoutParams(ui.dp(46), -1));

        list.removeAllViews();
        List<String> l = new ArrayList<>();
        if (tab == 2) for (Settings.Item i : Settings.history()) l.add(i.text);
        else l = Settings.list(tab == 0 ? "clips" : "texts-ready");
        if (tab == 0) button(R.drawable.ic_paste, "جای‌گذاریِ آخرین کپی", v -> host.paste());
        if (tab == 1) button(R.drawable.ic_add, "نوشتن متن آماده‌ی تازه", v -> host.newText());
        if (l.isEmpty()) {
            TextView t = ui.label(tab == 0 ? Settings.keepClips() ? "هر متنی که کپی کنید این‌جا می‌ماند." : "نگه داشتنِ کپی‌ها در تنظیمات خاموش است."
                : tab == 1 ? "نشانی، شماره کارت یا سلام و احوال‌پرسی را یک بار بنویسید و بعد با یک لمس بفرستید." : "متن‌هایی که با صدا می‌نویسید این‌جا می‌مانند.", 15, ui.text, 0);
            t.setGravity(Gravity.CENTER);
            t.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), 0);
            list.addView(t);
        }
        for (String s : l) row(s);
    }

    private void button(int icon, String s, OnClickListener go) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER);
        row.setBackground(ui.press(ui.special, 10, 0));
        ImageView i = new ImageView(getContext());
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(ui.text));
        row.addView(i, new LayoutParams(ui.dp(20), ui.dp(20)));
        TextView t = ui.label(s, 15, ui.text, 1);
        t.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        row.addView(t);
        row.setOnClickListener(v -> { Ui.tap(v); go.onClick(v); });
        LayoutParams p = new LayoutParams(-1, ui.dp(44));
        p.bottomMargin = ui.dp(5);
        list.addView(row, p);
    }

    private void row(String s) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(ui.press(ui.key, 10, ui.outlined ? ui.line : 0));
        TextView t = ui.label(s.trim(), 16, ui.text, 0);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        t.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        t.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        row.addView(t, new LayoutParams(0, -2, 1));
        if (tab != 1) row.addView(icon(R.drawable.ic_pin, "نگه داشتن در متن‌های آماده", v -> {
            List<String> l = Settings.list("texts-ready");
            if (!l.contains(s)) l.add(0, s);
            Settings.list("texts-ready", l);
            tab = 1;
            fill();
        }), new LayoutParams(ui.dp(42), ui.dp(44)));
        if (tab != 2) row.addView(icon(R.drawable.ic_close, "برداشتن از فهرست", v -> {
            List<String> l = Settings.list(tab == 0 ? "clips" : "texts-ready");
            l.remove(s);
            Settings.list(tab == 0 ? "clips" : "texts-ready", l);
            fill();
        }), new LayoutParams(ui.dp(42), ui.dp(44)));
        row.setMinimumHeight(ui.dp(46));
        row.setOnClickListener(v -> { Ui.tap(v); host.put(s); });
        LayoutParams p = new LayoutParams(-1, -2);
        p.bottomMargin = ui.dp(5);
        list.addView(row, p);
    }

    private View icon(int id, String name, OnClickListener go) {
        ImageView i = new ImageView(getContext());
        i.setImageResource(id);
        i.setImageTintList(ColorStateList.valueOf(ui.faint));
        i.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int p = ui.dp(11);
        i.setPadding(p, p, p, p);
        i.setBackground(ui.press(0, 20, 0));
        i.setContentDescription(name);
        i.setOnClickListener(v -> { Ui.tap(v); go.onClick(v); });
        return i;
    }
}

package ir.moalla.voicetype;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** صفحه‌ی ایموجی روی کیبورد: دسته‌ها، آخرین‌ها و جست‌وجو با نام فارسی. */
final class EmojiPanel extends LinearLayout {
    interface Host {
        void put(String s);
        void key(int code);
        void closePanel();
        void searchEmoji();
    }

    /** دسته‌ای که آخرین بار باز بوده؛ ۱- یعنی آخرین‌ها. */
    private static int tab = -2;
    private final Ui ui;
    private final Host host;
    private final LinearLayout tabs;
    private final GridView grid;
    // جست‌وجو
    private final StringBuilder query = new StringBuilder();
    private TextView typed;
    private LinearLayout found;
    private HorizontalScrollView scroll;

    EmojiPanel(Context c, Ui ui, Host host) {
        super(c);
        this.ui = ui;
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(ui.board);
        setClickable(true);
        tabs = new LinearLayout(c);
        tabs.setLayoutDirection(LAYOUT_DIRECTION_RTL);
        addView(tabs, new LayoutParams(-1, ui.dp(42)));
        grid = new GridView(c);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(ui.dp(46));
        grid.setSelector(android.R.color.transparent);
        addView(grid, new LayoutParams(-1, 0, 1));
        if (tab == -2) tab = Emoji.list(-1).isEmpty() ? 0 : -1;
        fill();
    }

    private void fill() {
        tabs.removeAllViews();
        tabs.addView(icon(R.drawable.ic_search, "جست‌وجوی ایموجی", v -> host.searchEmoji()), new LayoutParams(0, -1, 1.2f));
        for (int i = -1; i < Emoji.count(); i++) {
            int at = i;
            TextView t = ui.label(i < 0 ? "🕘" : Emoji.icon(i), 19, ui.text, 0);
            t.setGravity(Gravity.CENTER);
            t.setBackground(ui.press(i == tab ? ui.accentSoft : 0, 14, 0));
            t.setContentDescription(i < 0 ? "آخرین‌ها" : Emoji.title(i));
            t.setSelected(i == tab);
            t.setOnClickListener(v -> { Ui.tap(v); tab = at; fill(); });
            tabs.addView(t, new LayoutParams(0, -1, 1));
        }
        tabs.addView(icon(R.drawable.ic_backspace, "پاک کردن", v -> host.key(Board.ERASE)), new LayoutParams(0, -1, 1.2f));
        tabs.addView(icon(R.drawable.ic_keyboard, "برگشتن به حرف‌ها", v -> host.closePanel()), new LayoutParams(0, -1, 1.2f));
        List<String> l = Emoji.list(tab);
        grid.setAdapter(new ArrayAdapter<String>(getContext(), 0, l) {
            @Override public View getView(int i, View old, ViewGroup to) {
                TextView t = old instanceof TextView ? (TextView) old : ui.label("", 26, ui.text, 0);
                t.setGravity(Gravity.CENTER);
                t.setMinHeight(ui.dp(46));
                t.setText(getItem(i));
                return t;
            }
        });
        grid.setOnItemClickListener((g, v, i, id) -> { Ui.tap(v); pick(l.get(i)); });
    }

    private void pick(String e) { host.put(e); Emoji.used(e); }

    private View icon(int id, String name, OnClickListener go) {
        ImageView i = new ImageView(getContext());
        i.setImageResource(id);
        i.setImageTintList(ColorStateList.valueOf(ui.text));
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10));
        i.setBackground(ui.press(0, 14, 0));
        i.setContentDescription(name);
        i.setOnClickListener(v -> { Ui.tap(v); go.onClick(v); });
        return i;
    }

    // ---------- جست‌وجو؛ کلیدها برای نوشتنِ نام باز می‌مانند و ایموجی‌ها بالای آن‌ها می‌آیند ----------

    boolean searching() { return typed != null; }

    View search() {
        LinearLayout bar = new LinearLayout(getContext());
        bar.setLayoutDirection(LAYOUT_DIRECTION_RTL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        typed = ui.label("", 16, ui.text, 1);
        typed.setSingleLine();
        typed.setGravity(Gravity.CENTER);
        typed.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        typed.setMinWidth(ui.dp(64));
        typed.setBackground(ui.round(ui.key, 18, ui.line));
        bar.addView(typed, new LayoutParams(-2, ui.dp(36)));
        scroll = new HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        found = new LinearLayout(getContext());
        scroll.addView(found);
        bar.addView(scroll, new LayoutParams(0, -1, 1));
        bar.addView(icon(R.drawable.ic_close, "بستن جست‌وجو", v -> host.closePanel()), new LayoutParams(ui.dp(38), ui.dp(44)));
        show();
        return bar;
    }

    void type(String s) { query.append(s); show(); }

    /** کلیدهایی که هنگام جست‌وجو کار دیگری می‌کنند. */
    void key(int code) {
        if (code == Board.SPACE) query.append(' ');
        else if (code == Board.ERASE && query.length() > 0) query.setLength(query.length() - 1);
        else if (code == Board.ENTER || code == Board.EMOJI || code == Board.ERASE) { host.closePanel(); return; }
        else return;
        show();
    }

    private void show() {
        boolean empty = query.toString().trim().isEmpty();
        typed.setText(empty ? "مثلاً گل" : query);
        typed.setTextColor(empty ? ui.faint : ui.text);
        found.removeAllViews();
        List<String> l = Emoji.find(query.toString());
        for (String e : l) {
            TextView t = ui.label(e, 25, ui.text, 0);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(v -> { Ui.tap(v); pick(e); });
            found.addView(t, new LayoutParams(ui.dp(44), -1));
        }
        if (l.isEmpty() && !empty) {
            TextView t = ui.label("پیدا نشد", 14, ui.faint, 0);
            t.setGravity(Gravity.CENTER);
            found.addView(t, new LayoutParams(ui.dp(80), -1));
        }
        scroll.post(() -> scroll.fullScroll(FOCUS_RIGHT));
        if (Flavor.TEST) android.util.Log.i("VoiceType", "EMOJI " + l.size());
    }
}

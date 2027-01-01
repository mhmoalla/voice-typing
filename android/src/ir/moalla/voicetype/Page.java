package ir.moalla.voicetype;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** پایه‌ی صفحه‌های برنامه: یک ستونِ لغزان و تکه‌هایی که در همه‌ی صفحه‌ها یک شکل‌اند. */
abstract class Page extends Activity {
    Ui ui;
    LinearLayout page;
    ScrollView scroll;

    interface Said { void text(String s); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Settings.open(this);
        Models.open(this);
        ui = new Ui(this);
        Window w = getWindow();
        w.setStatusBarColor(ui.bg);
        w.setNavigationBarColor(ui.bg);
        if (!ui.dark) w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        scroll.setFillViewport(true);
        page = column();
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        page.setTextDirection(View.TEXT_DIRECTION_RTL);
        page.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(40));
        page.setFocusableInTouchMode(true); // کیبورد خودبه‌خود باز نشود
        scroll.addView(page);
        setContentView(scroll);
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout l = column();
        l.setBackground(ui.round(ui.card, 16, ui.line));
        l.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        return l;
    }

    LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = ui.dp(top);
        return p;
    }

    TextView title(String s) {
        TextView t = ui.label(s, 17, ui.text, 2);
        page.addView(t, gap(26));
        return t;
    }

    /** بالای صفحه‌های دوم: دکمه‌ی برگشت و نام صفحه. */
    TextView top(String name) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setImageTintList(ColorStateList.valueOf(ui.text));
        back.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
        back.setBackground(ui.press(0, 22, 0));
        back.setContentDescription("برگشت");
        back.setOnClickListener(v -> finish());
        l.addView(back, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        TextView t = ui.label(name, 21, ui.text, 2);
        t.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(l);
        return t;
    }

    TextView button(String s, boolean main, View.OnClickListener go) {
        TextView b = ui.label(s, main ? 17 : 15, main ? ui.onAccent : ui.accentText, main ? 2 : 1);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ui.press(main ? ui.accent : ui.accentSoft, 14, 0));
        b.setOnClickListener(go);
        b.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(main ? 54 : 48)));
        return b;
    }

    TextView link(String s, View.OnClickListener go) {
        TextView t = ui.label(s, 14, ui.accentText, 1);
        t.setPadding(0, ui.dp(12), 0, ui.dp(8));
        t.setOnClickListener(go);
        return t;
    }

    void help(LinearLayout to, String say, String does) {
        TextView a = ui.label(say, 15, ui.text, 1), b = ui.label(does, 14, ui.dim, 0);
        a.setPadding(0, ui.dp(to.getChildCount() == 0 ? 0 : 12), 0, 0);
        to.addView(a);
        to.addView(b);
    }

    void toggle(LinearLayout to, String text, String key, boolean on) {
        Switch s = new Switch(this);
        dress(s, text, on);
        s.setOnCheckedChangeListener((v, x) -> { Settings.set(key, x); switched(key, x); });
        to.addView(s);
    }

    /** ظاهرِ یک کلیدِ روشن و خاموش. */
    void dress(Switch s, String text, boolean on) {
        s.setText(text);
        s.setTextSize(15);
        s.setTextColor(ui.text);
        s.setTypeface(Ui.medium());
        s.setPadding(0, ui.dp(11), 0, ui.dp(11));
        s.setChecked(on);
        int[][] states = { { android.R.attr.state_checked }, { } };
        s.setThumbTintList(new ColorStateList(states, new int[] { ui.accent, ui.faint }));
        s.setTrackTintList(new ColorStateList(states, new int[] { (ui.accent & 0xFFFFFF) | 0x66000000, (ui.faint & 0xFFFFFF) | 0x44000000 }));
    }

    void choice(LinearLayout to, String name, String[] words, int[] values, String key, int now) {
        if (!name.isEmpty()) {
            TextView t = ui.label(name, 15, ui.text, 1);
            t.setPadding(0, ui.dp(8), 0, ui.dp(8));
            to.addView(t);
        }
        LinearLayout row = new LinearLayout(this);
        List<TextView> all = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            TextView b = ui.label(words[i], 15, ui.text, 1);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(name.isEmpty() ? words[i] : name + ": " + words[i]);
            int v = values[i];
            b.setOnClickListener(x -> { Settings.set(key, v); paint(all, values, v); VoiceKeyboard.refresh(); });
            all.add(b);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(44), 1);
            if (i > 0) p.setMarginStart(ui.dp(8));
            row.addView(b, p);
        }
        paint(all, values, now);
        to.addView(row);
    }

    private void paint(List<TextView> all, int[] values, int now) {
        for (int i = 0; i < values.length; i++) {
            boolean on = values[i] == now;
            all.get(i).setTextColor(on ? ui.onAccent : ui.text);
            all.get(i).setBackground(ui.press(on ? ui.accent : ui.bg, 12, on ? 0 : ui.line));
            all.get(i).setSelected(on);
        }
    }

    /** کلیدی در صفحه عوض شد. */
    void switched(String key, boolean on) { }

    EditText input(String hint, int lines) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(ui.faint);
        e.setTextColor(ui.text);
        e.setTextSize(16);
        e.setTypeface(Ui.medium());
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (lines > 1 ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setMinLines(lines);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setBackground(ui.round(ui.card, 16, ui.line));
        e.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        return e;
    }

    static void watch(EditText e, Said said) {
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable t) { said.text(t.toString()); }
        });
    }

    void copy(String s) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("", s));
        Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show();
    }

    void open(Intent i) {
        try { startActivity(i); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "این صفحه در گوشی شما پیدا نشد؛ از تنظیمات گوشی بازش کنید.", Toast.LENGTH_LONG).show(); }
    }
}

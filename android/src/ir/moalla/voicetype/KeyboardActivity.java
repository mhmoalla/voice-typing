package ir.moalla.voicetype;

import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings.Secure;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** راهنمای کیبورد صوتی: جای امتحان، کارهایی که بلد است، میکروفون شناور و گفته‌های قبلی. */
public final class KeyboardActivity extends Page {
    private LinearLayout extra, history;
    private TextView finish;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        top("راهنمای کیبورد");

        title("همین‌جا امتحان کنید");
        EditText tryIt = input("این‌جا را لمس کنید و بعد میکروفون را بزنید…", 4);
        page.addView(tryIt, gap(8));

        title("نوشتن با دست");
        LinearLayout board = card();
        help(board, "نوشتن با کشیدن انگشت", "انگشتتان را بی‌آن‌که بردارید از حرف اول تا آخرِ کلمه بکشید. اگر کلمه‌ی دیگری آمد، از بالای کیبورد درستش را بزنید.");
        help(board, "نگه داشتن کلید", "«آ» روی ا، «ئ» روی ی، «ؤ» روی و، و عددها روی ردیف بالا.");
        help(board, "کره‌ی کنار فاصله", "فارسی و انگلیسی را عوض می‌کند. اگر نگهش دارید، کیبوردهای دیگرِ گوشی را نشان می‌دهد.");
        help(board, "نگه داشتن کلید فاصله", "تا نگهش داشته‌اید حرف بزنید؛ رها که کنید، متن نوشته شده است. کشیدن روی همین کلید، مکان‌نما را جابه‌جا می‌کند.");
        help(board, "درست کردن یک کلمه", "روی کلمه‌ی اشتباه در متن بزنید؛ کلمه‌های نزدیک بالای کیبورد می‌آیند و با یک لمس عوض می‌شود.");
        help(board, "کشیدن از دکمه‌ی پاک‌کن به چپ", "کلمه‌به‌کلمه پاک می‌کند. اگر انگشت را برگردانید، کلمه‌ها هم برمی‌گردند.");
        help(board, "کلید اعراب", "فتحه و کسره و ضمه را بالای حرف‌ها باز می‌کند؛ درشت و خوانا.");
        help(board, "دکمه‌ی گوشه‌ی چپ", "متن‌های کپی‌شده، متن‌های آماده و گفته‌های قبلی.");
        page.addView(board, gap(8));

        title("وقتی حرف می‌زنید");
        LinearLayout help = card();
        help(help, "نقطه و ویرگول", "خودش می‌گذارد؛ لازم نیست بگویید.");
        finish = ui.label("", 15, ui.text, 1);
        finish.setPadding(0, ui.dp(12), 0, 0);
        help.addView(finish);
        help.addView(ui.label( "پیام را می‌فرستد و شنیدن را تمام می‌کند. در کادرهایی که دکمه‌ی فرستادن ندارند، به خط بعد می‌رود.", 14, ui.dim, 0));
        help(help, "«ارسال کن»", "می‌فرستد و به شنیدن ادامه می‌دهد.");
        help(help, "«خط جدید» و «پاراگراف جدید»", "به خط بعد می‌رود.");
        help(help, "«پاکش کن»", "آخرین جمله را برمی‌دارد.");
        help(help, "«توقف تایپ»", "شنیدن را تمام می‌کند و چیزی نمی‌فرستد.");
        page.addView(help, gap(8));

        title("راه دوم: میکروفون شناور");
        extra = card();
        page.addView(extra, gap(8));

        title("گفته‌های قبلی");
        history = column();
        page.addView(history, gap(8));

    }

    @Override protected void onResume() {
        super.onResume();
        String f = Settings.finishWord().trim();
        finish.setText(f.isEmpty() || TextFix.done(f) ? "«تمام»" : "«" + f + "» یا «تمام»، بعد از یک مکث کوتاه");
        showBubble();
        showHistory();
    }

    private boolean bubbleOn() {
        String s = Secure.getString(getContentResolver(), Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (s == null) return false;
        ComponentName me = new ComponentName(this, BubbleService.class);
        for (String x : s.split(":")) if (me.equals(ComponentName.unflattenFromString(x))) return true;
        return false;
    }

    private void openInfo() { open(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }

    /** راه دوم، برای کسی که نمی‌خواهد کیبوردش عوض شود. */
    private void showBubble() {
        extra.removeAllViews();
        boolean on = bubbleOn();
        extra.addView(ui.label("کیبورد خودتان می‌ماند و هر جا باز شود، یک میکروفون کوچک کنار کادر می‌آید. این راه یک دسترسی از بخش «دسترس‌پذیری» گوشی می‌خواهد که در هر گوشی جای دیگری است؛ اگر کیبورد بالا را روشن کرده‌اید، به آن نیازی ندارید.", 14, ui.dim, 0));
        if (on) { toggle(extra, "میکروفون شناور نشان داده شود", "bubble", Settings.bubble()); return; }
        extra.addView(link("باز کردن صفحه‌ی دسترس‌پذیری", v -> open(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        extra.addView(ui.label("معمولاً داخل «برنامه‌های دانلودشده» یا «سرویس‌های نصب‌شده»، با نام «میکروفون شناور تایپ صوتی».", 13, ui.faint, 0));
        if (Build.VERSION.SDK_INT >= 33) extra.addView(link("گوشی گفت «تنظیم محدودشده»؟ این‌جا را بزنید، بعد سه‌نقطه‌ی بالا و «اجازه به تنظیمات محدودشده»", v -> openInfo()));
    }

    private void showHistory() {
        history.removeAllViews();
        List<Settings.Item> l = Settings.history();
        if (l.isEmpty()) { history.addView(ui.label("هنوز چیزی نگفته‌اید. متن‌هایی که با صدا می‌نویسید این‌جا می‌مانند تا اگر جایی گم شد، دوباره بردارید.", 14, ui.dim, 0)); return; }
        for (Settings.Item it : l) {
            LinearLayout c = card();
            c.addView(ui.label(it.text, 15, ui.text, 0));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, ui.dp(6), 0, 0);
            row.addView(ui.label(TextFix.persianDigits(DateUtils.getRelativeTimeSpanString(it.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()), 12, ui.faint, 0), new LinearLayout.LayoutParams(0, -2, 1));
            ImageView copy = new ImageView(this);
            copy.setImageResource(R.drawable.ic_copy);
            copy.setImageTintList(ColorStateList.valueOf(ui.accentText));
            copy.setContentDescription("کپی");
            copy.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
            copy.setBackground(ui.press(0, 10, 0));
            copy.setOnClickListener(v -> copy(it.text));
            row.addView(copy, new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)));
            c.addView(row);
            history.addView(c, gap(history.getChildCount() == 0 ? 0 : 8));
        }
        TextView clear = ui.label("پاک کردن همه", 14, ui.red, 1);
        clear.setGravity(Gravity.CENTER);
        clear.setPadding(0, ui.dp(14), 0, ui.dp(14));
        clear.setOnClickListener(v -> new android.app.AlertDialog.Builder(this).setMessage("همه‌ی متن‌های قبلی پاک شوند؟ برگشتنی نیست.")
            .setPositiveButton("پاک شوند", (d, x) -> { Settings.clearHistory(); showHistory(); }).setNegativeButton("نه", null).show());
        history.addView(clear);
    }
}

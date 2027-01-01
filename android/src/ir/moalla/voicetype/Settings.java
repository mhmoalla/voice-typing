package ir.moalla.voicetype;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** تنظیمات و تاریخچه؛ فقط روی همین گوشی می‌ماند. */
final class Settings {
    static final class Item { long time; String text; }
    private static final int MAX_HISTORY = 50;
    private static SharedPreferences p;

    static void open(Context c) { if (p == null) p = c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE); TextFix.finishWord = TextFix.plain(finishWord()); }

    static boolean commands() { return p.getBoolean("commands", true); }
    static boolean latinDigits() { return p.getBoolean("latinDigits", false); }
    static boolean bubble() { return p.getBoolean("bubble", true); }
    static boolean autoStart() { return p.getBoolean("listenOnOpen", false); }
    static boolean swipe() { return p.getBoolean("swipe", true); }
    static boolean suggest() { return p.getBoolean("suggest", true); }
    static boolean fix() { return p.getBoolean("fix", true); }
    static boolean learn() { return p.getBoolean("learn", true); }
    /** تمِ کیبورد؛ خالی یعنی مثل خود گوشی. */
    static String theme() { return p.getString("theme", ""); }
    /** کلمه‌ای که شنیدن را تمام می‌کند و پیام را می‌فرستد؛ «تمام» هم همیشه همین کار را می‌کند. */
    static String finishWord() { return p.getString("finishWord", "ارسال"); }
    static void finishWord(String s) { set("finishWord", s); TextFix.finishWord = TextFix.plain(s); }
    static boolean halfSpace() { return p.getBoolean("halfSpace", true); }
    static boolean dotSpace() { return p.getBoolean("dotSpace", true); }
    static boolean holdSpace() { return p.getBoolean("holdSpace", true); }
    static boolean keepClips() { return p.getBoolean("clips-on", true); }
    /** چند بار راهنمای کوچک نشان داده شده است. */
    static int tips() { return p.getInt("tips", 0); }
    static boolean vibrate() { return p.getBoolean("vibrate", true); }
    /** ۰: کوتاه، ۱: معمولی، ۲: بلند. */
    static int height() { return p.getInt("height", 1); }
    /** نوشته‌ی کلیدها درشت باشد. */
    static boolean bigLetters() { return p.getBoolean("bigLetters", false); }
    /** ردیفِ اعراب بالای حرف‌ها باز است. */
    static boolean marks() { return p.getBoolean("marks", false); }
    /** هر چه اگر عوض شود کیبورد باید از نو ساخته شود. */
    static String look() { return theme() + height() + bigLetters() + marks(); }
    /** زبانِ فایل‌های صوتی: ۰ فارسی، ۱ انگلیسی. */
    static int fileLang() { return p.getInt("fileLang", 0); }
    /** کاربر خواسته کیبورد روشن باشد ولی راه‌اندازی‌اش هنوز تمام نشده. */
    static boolean wantsKeyboard() { return p.getBoolean("wantsKeyboard", false); }
    static boolean askedNotices() { return p.getBoolean("askedNotices", false); }
    static boolean persian() { return p.getBoolean("persian", true); }
    static String emoji() { return p.getString("emoji", ""); }
    static boolean keepHistory() { return p.getBoolean("history", true); }
    /** ثانیه‌ی سکوت که بعد از آن شنیدن خودش تمام می‌شود. */
    static int autoStop() { return p.getInt("autoStop", 30); }
    static String words() { return p.getString("words", ""); }
    /** موتور یک بار از صحبت عقب مانده؛ از آن به بعد سبک‌تر کار می‌کند. */
    static boolean lowCpu() { return p.getBoolean("lowCpu", false); }
    static int bubbleX() { return p.getInt("bubbleX", 0); }
    static int bubbleY() { return p.getInt("bubbleY", 0); }

    static void set(String key, boolean v) { p.edit().putBoolean(key, v).apply(); }
    static void set(String key, int v) { p.edit().putInt(key, v).apply(); }
    static void set(String key, String v) { p.edit().putString(key, v).apply(); }
    static void bubbleAt(int x, int y) { p.edit().putInt("bubbleX", x).putInt("bubbleY", y).apply(); }

    /** فهرست‌های کاربر: «clips» کپی‌شده‌ها و «texts-ready» متن‌های آماده. */
    static List<String> list(String key) {
        List<String> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
        } catch (JSONException e) { p.edit().remove(key).apply(); }
        return l;
    }
    static void list(String key, List<String> l) { p.edit().putString(key, new JSONArray(l).toString()).apply(); }

    static List<Item> history() {
        List<Item> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("texts", "[]"));
            for (int i = 0; i < a.length(); i++) {
                Item it = new Item();
                it.time = a.getJSONObject(i).getLong("t");
                it.text = a.getJSONObject(i).getString("s");
                l.add(it);
            }
        } catch (JSONException e) { clearHistory(); }
        return l;
    }

    static void remember(String text) {
        if (!keepHistory()) return;
        try {
            JSONArray a = new JSONArray();
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("s", text));
            for (Item it : history()) {
                if (a.length() >= MAX_HISTORY) break;
                a.put(new JSONObject().put("t", it.time).put("s", it.text));
            }
            p.edit().putString("texts", a.toString()).apply();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    static void clearHistory() { p.edit().remove("texts").apply(); }

    private Settings() { }
}

package ir.moalla.voicetype;

import java.util.ArrayList;
import java.util.List;

/** چیدمان کلیدها: فارسی، انگلیسی، علامت‌ها و صفحه‌ی عدد. */
final class Board {
    static final int TEXT = 0, SHIFT = 1, ERASE = 2, ENTER = 3, LANG = 4, SYMBOLS = 5, MORE = 6, LETTERS = 7, SPACE = 8, HALF_SPACE = 9, EMOJI = 10;

    static final class Key {
        int code;
        String text = "", label;
        /** حرف‌هایی که با نگه داشتن کلید می‌آیند. */
        String[] more = { };
        float weight = 1;
        // جای کلید روی صفحه؛ Keys پر می‌کند
        float left, top, right, bottom;
    }

    static List<List<Key>> letters(boolean persian) {
        List<List<Key>> b = new ArrayList<>();
        if (persian) {
            b.add(row("ض:۱ ص:۲ ث:۳ ق:۴ ف:۵ غ:۶ ع:۷ ه:۸,ۀ,ة خ:۹ ح:۰ ج"));
            b.add(row("ش س ی:ئ,ي,ى ب ل ا:آ,أ,إ,ء ت:ة ن م ک:ك گ"));
            b.add(row("ظ ط ژ ز ر ذ د پ و:ؤ چ"));
            b.get(2).add(key(ERASE, "", 1));
            b.add(bottom(true, "؟۱۲۳", SYMBOLS));
        } else {
            b.add(row("q:1 w:2 e:3 r:4 t:5 y:6 u:7 i:8 o:9 p:0"));
            b.add(row("a s d f g h j k l"));
            b.get(1).add(0, gap());
            b.get(1).add(gap());
            b.add(row("z x c v b n m"));
            b.get(2).add(0, key(SHIFT, "", 1.5f));
            b.get(2).add(key(ERASE, "", 1.5f));
            b.add(bottom(false, "?123", SYMBOLS));
        }
        return b;
    }

    static List<List<Key>> symbols(boolean persian, boolean second) {
        List<List<Key>> b = new ArrayList<>();
        if (second) {
            b.add(row("~ ` | • √ π ÷ × ° ^"));
            b.add(row("$ € £ ﷼ = { } \\ … –"));
            b.add(row(persian ? "% ٫ [ ] < > —" : "٪ © [ ] < > —"));
        } else {
            b.add(row(persian ? "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰" : "1 2 3 4 5 6 7 8 9 0"));
            b.add(row(persian ? "@ # ٪ & - + ( ) / _" : "@ # % & - + ( ) / _"));
            b.add(row(persian ? "* « » : ؛ ! ؟" : "* \" ' : ; ! ?"));
        }
        b.get(2).add(0, key(MORE, second ? (persian ? "۱۲۳" : "123") : "=\\<", 1.5f));
        b.get(2).add(key(ERASE, "", 1.5f));
        b.add(bottom(persian, persian ? "الفبا" : "ABC", LETTERS));
        return b;
    }

    static List<List<Key>> numbers(boolean phone) {
        List<List<Key>> b = new ArrayList<>();
        b.add(row("1 2 3 +"));
        b.add(row("4 5 6 -"));
        b.add(row("7 8 9"));
        b.get(2).add(key(ERASE, "", 1));
        b.add(row(phone ? "* 0 #" : ". 0 ,"));
        b.get(3).add(key(ENTER, "", 1));
        return b;
    }

    private static List<Key> bottom(boolean persian, String name, int code) {
        List<Key> r = new ArrayList<>();
        r.add(key(code, name, 1.5f));
        r.addAll(row(persian ? "،:؛,:,!,؟" : ",:;,:,!,?"));
        r.add(key(EMOJI, "", 1));
        r.add(key(LANG, "", 1));
        r.add(key(SPACE, persian ? "فارسی" : "English", persian ? 3.3f : 4));
        if (persian) r.add(key(HALF_SPACE, "نیم‌فاصله", 1.2f));
        r.addAll(row(persian ? ".:؟,!,…,«,»" : ".:?,!,…,',\""));
        r.add(key(ENTER, "", 1.5f));
        return r;
    }

    private static List<Key> row(String s) {
        List<Key> l = new ArrayList<>();
        for (String t : s.split(" ")) {
            Key k = new Key();
            k.text = k.label = t.substring(0, 1);
            if (t.length() > 2) k.more = t.substring(2).split(",");
            l.add(k);
        }
        return l;
    }

    private static Key key(int code, String label, float weight) {
        Key k = new Key();
        k.code = code;
        k.label = label;
        k.weight = weight;
        return k;
    }

    private static Key gap() { return key(-1, "", 0.5f); }

    private Board() { }
}

package ir.moalla.voicetype;

import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.TreeMap;

/** دو واژه‌نامه را روی متنی که هیچ‌کدام ندیده‌اند می‌سنجد:  TextTest <fa|en> <آزمون> <پوشه>... */
final class TextTest {
    public static void main(String[] a) throws Exception {
        for (String dir : Arrays.copyOfRange(a, 2, a.length)) {
            Words w = new Words(new FileInputStream(dir + "/" + a[0] + ".txt"), new FileInputStream(dir + "/" + a[0] + ".lm"), a[0].equals("fa"), "");
            TreeMap<String, int[]> all = new TreeMap<>();
            for (String l : Files.readAllLines(Paths.get(a[1]), StandardCharsets.UTF_8)) {
                int tab = l.indexOf('\t');
                int[] n = all.computeIfAbsent(l.substring(0, tab), k -> new int[4]);
                String before = "";
                for (String t : l.substring(tab + 1).split(" ")) {
                    String x = t.startsWith("~") ? t.substring(1) : t;
                    if (x.equals("?") || x.equals(".") || x.isEmpty()) { before += ". "; continue; }
                    n[0]++;
                    if (w.has(x)) n[1]++;
                    if (n[0] % 12 == 0 && n[2] < 3000) {
                        n[2]++;
                        int[] c = w.context(before);
                        for (String y : w.next(c[0], c[1], 3)) if (Words.plain(y).equalsIgnoreCase(Words.plain(x))) { n[3]++; break; }
                    }
                    before += x + " ";
                }
            }
            for (String k : all.keySet()) { int[] n = all.get(k); System.out.printf("%s %s %s: %d words known, covers %.2f%% of %d, next word in three %.1f%%%n", dir, a[0], k, w.size(), 100.0 * n[1] / n[0], n[0], 100.0 * n[3] / n[2]); }
        }
    }
}

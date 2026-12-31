// مرتب کردن سبکِ متن پیش از تایپ. مدل خودش نیم‌فاصله و نقطه‌گذاری می‌گذارد؛
// این‌جا فقط چیزهایی درست می‌شود که بی‌خطرند و معنی جمله را عوض نمی‌کنند.
using System;
using System.Collections.Generic;
using System.Text;
using System.Text.RegularExpressions;

namespace VoiceType
{
    static class TextFix
    {
        static readonly Regex spaces = new Regex(@"[ \t]{2,}", RegexOptions.Compiled);
        static readonly Regex beforeMark = new Regex(@"[ \t]+(?=[،؛؟!\?\.,:;](?:\s|$))", RegexOptions.Compiled);
        static readonly Regex afterMark = new Regex(@"(?<=[،؛])(?=[^\s\d۰-۹»""\)])", RegexOptions.Compiled);
        static readonly Regex sentenceEnd = new Regex(@"(?<=[\.!\?؟…])\s+", RegexOptions.Compiled);

        public static string Clean(string t, string lang, bool latinDigits)
        {
            if (string.IsNullOrEmpty(t)) return "";
            t = t.Trim();
            if (lang != "fa") return spaces.Replace(t, " ");

            StringBuilder b = new StringBuilder(t.Length);
            for (int i = 0; i < t.Length; i++)
            {
                char c = t[i];
                switch (c)
                {
                    case '\u064A': case '\u0649': c = '\u06CC'; break;               // ي و ى عربی ← ی
                    case '\u0643': c = '\u06A9'; break;                              // ك عربی ← ک
                    case ',': if (AfterPersian(b) && !DigitAt(t, i + 1)) c = '،'; break;
                    case ';': if (AfterPersian(b)) c = '؛'; break;
                    case '?': if (AfterPersian(b)) c = '؟'; break;
                }
                if (c >= '\u0660' && c <= '\u0669') c = (char)(c - 0x0660 + 0x06F0);  // رقم عربی ← رقم فارسی
                b.Append(c);
            }
            t = latinDigits ? LatinDigits(b.ToString()) : PersianDigits(b.ToString());
            t = beforeMark.Replace(t, "");
            t = afterMark.Replace(t, " ");
            return spaces.Replace(t, " ").Trim();
        }

        static bool AfterPersian(StringBuilder b)
        {
            for (int i = b.Length - 1; i >= 0; i--)
            {
                char c = b[i];
                if (c == ' ') continue;
                return (c >= '\u0600' && c <= '\u06FF') || c == '\u200C';
            }
            return false;
        }

        static bool DigitAt(string t, int i)
        {
            return i < t.Length && ((t[i] >= '0' && t[i] <= '9') || (t[i] >= '۰' && t[i] <= '۹'));
        }

        static bool LatinLetter(string t, int i)
        {
            return i >= 0 && i < t.Length && ((t[i] >= 'a' && t[i] <= 'z') || (t[i] >= 'A' && t[i] <= 'Z'));
        }

        /// <summary>123 ← ۱۲۳، مگر وقتی عدد به حرف لاتین چسبیده باشد (مثل mp3 یا A4).</summary>
        static string PersianDigits(string t)
        {
            char[] a = t.ToCharArray();
            for (int i = 0; i < a.Length; i++)
            {
                if (a[i] < '0' || a[i] > '9') continue;
                int end = i;
                while (end + 1 < a.Length && a[end + 1] >= '0' && a[end + 1] <= '9') end++;
                if (!LatinLetter(t, i - 1) && !LatinLetter(t, end + 1))
                    for (int k = i; k <= end; k++) a[k] = (char)(a[k] - '0' + '۰');
                i = end;
            }
            return new string(a);
        }

        static string LatinDigits(string t)
        {
            char[] a = t.ToCharArray();
            for (int i = 0; i < a.Length; i++)
            {
                if (a[i] >= '۰' && a[i] <= '۹') a[i] = (char)(a[i] - '۰' + '0');
                else if (a[i] == '\u066B') a[i] = '.';   // ممیز
                else if (a[i] == '\u066C') a[i] = ',';   // جداکننده‌ی هزارگان
            }
            return new string(a);
        }

        /// <summary>جمله‌ها را جدا می‌کند تا دستور صوتیِ چسبیده به جمله‌ی قبل هم دیده شود.</summary>
        public static List<string> Sentences(string t)
        {
            List<string> l = new List<string>();
            foreach (string s in sentenceEnd.Split(t ?? ""))
                if (s.Trim().Length > 0) l.Add(s.Trim());
            return l;
        }

        /// <summary>متن بدون نقطه‌گذاری و با حروف یکسان؛ برای مقایسه با دستورهای صوتی.</summary>
        public static string Plain(string t)
        {
            StringBuilder b = new StringBuilder();
            foreach (char c in t.ToLowerInvariant())
            {
                if (char.IsLetterOrDigit(c)) b.Append(c == 'ي' || c == 'ى' ? 'ی' : c == 'ك' ? 'ک' : c);
                else if ((char.IsWhiteSpace(c) || c == '\u200c') && b.Length > 0 && b[b.Length - 1] != ' ') b.Append(' ');
            }
            return b.ToString().Trim();
        }
    }
}

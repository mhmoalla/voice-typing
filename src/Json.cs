// خواننده‌ی کوچک JSON برای رویدادهای موتور؛ به‌جای کتابخانه‌ی سنگین System.Web
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;

namespace VoiceType
{
    static class Json
    {
        /// <summary>خروجی: Dictionary، List، string، double، bool یا null.</summary>
        public static object Parse(string s)
        {
            int i = 0;
            return Value(s, ref i);
        }

        static void Space(string s, ref int i)
        {
            while (i < s.Length && char.IsWhiteSpace(s[i])) i++;
        }

        static object Value(string s, ref int i)
        {
            Space(s, ref i);
            if (i >= s.Length) throw new FormatException("JSON ناقص است");
            char c = s[i];
            if (c == '{')
            {
                Dictionary<string, object> d = new Dictionary<string, object>();
                i++;
                Space(s, ref i);
                if (s[i] == '}') { i++; return d; }
                while (true)
                {
                    Space(s, ref i);
                    string k = Text(s, ref i);
                    Space(s, ref i);
                    i++; // :
                    d[k] = Value(s, ref i);
                    Space(s, ref i);
                    if (s[i++] == '}') return d;
                }
            }
            if (c == '[')
            {
                List<object> l = new List<object>();
                i++;
                Space(s, ref i);
                if (s[i] == ']') { i++; return l; }
                while (true)
                {
                    l.Add(Value(s, ref i));
                    Space(s, ref i);
                    if (s[i++] == ']') return l;
                }
            }
            if (c == '"') return Text(s, ref i);
            if (c == 't') { i += 4; return true; }
            if (c == 'f') { i += 5; return false; }
            if (c == 'n') { i += 4; return null; }
            int from = i;
            while (i < s.Length && "+-0123456789.eE".IndexOf(s[i]) >= 0) i++;
            if (i == from) throw new FormatException("JSON نامعتبر است");
            return double.Parse(s.Substring(from, i - from), CultureInfo.InvariantCulture);
        }

        static string Text(string s, ref int i)
        {
            StringBuilder b = new StringBuilder();
            i++; // "
            while (s[i] != '"')
            {
                char c = s[i++];
                if (c != '\\') { b.Append(c); continue; }
                c = s[i++];
                switch (c)
                {
                    case 'n': b.Append('\n'); break;
                    case 'r': b.Append('\r'); break;
                    case 't': b.Append('\t'); break;
                    case 'b': b.Append('\b'); break;
                    case 'f': b.Append('\f'); break;
                    case 'u': b.Append((char)int.Parse(s.Substring(i, 4), NumberStyles.HexNumber)); i += 4; break;
                    default: b.Append(c); break;
                }
            }
            i++;
            return b.ToString();
        }
    }
}

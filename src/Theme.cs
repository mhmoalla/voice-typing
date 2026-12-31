// رنگ‌ها (از لوگوی آکادمی معلی)، قلم و آیکون‌ها. پنجره‌ی اصلی از پوسته‌ی روشن یا تیره‌ی ویندوز پیروی می‌کند؛ نوار میکروفون همیشه تیره است.
using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Shapes;
using Microsoft.Win32;
using Path = System.Windows.Shapes.Path;

namespace VoiceType
{
    class Palette
    {
        public readonly bool Dark;
        readonly Dictionary<string, string> hex = new Dictionary<string, string>();
        readonly Dictionary<string, Brush> brushes = new Dictionary<string, Brush>();
        ResourceDictionary styles;

        public Palette(bool dark)
        {
            Dark = dark;
            string[] keys = { "Bg", "Side", "Card", "Line", "Text", "Dim", "Faint", "Field", "FieldLine", "Hover", "Press", "NavOn", "Menu",
                              "SwitchOff", "Accent", "AccentHover", "AccentPress", "AccentText", "AccentSoft", "Tip", "TipText", "Red", "RedSoft" };
            string[] d = { "#1C1D20", "#232428", "#2A2C31", "#383A41", "#F2F3F5", "#B4B8C0", "#868A94", "#1F2024", "#484B54", "#34363C", "#3E4148", "#34363C", "#2A2C31",
                           "#5A5E68", "#5B47F7", "#6C5AFB", "#4B38DE", "#ACA2FF", "#2C2A4D", "#3A3D45", "#F2F3F5", "#F0575C", "#45262A" };
            string[] l = { "#F4F5F7", "#EBEDF0", "#FFFFFF", "#E2E5EA", "#1D2026", "#5B626E", "#8B919C", "#FFFFFF", "#CBD0D8", "#ECEEF2", "#DFE2E8", "#DDE1E7", "#FFFFFF",
                           "#B6BCC6", "#4F39F6", "#4330DC", "#3827BD", "#4531DE", "#ECEAFF", "#2B2E35", "#FFFFFF", "#D9363E", "#FCE9EA" };
            for (int i = 0; i < keys.Length; i++) hex[keys[i]] = dark ? d[i] : l[i];
        }

        public Brush this[string key]
        {
            get
            {
                Brush b;
                if (!brushes.TryGetValue(key, out b)) brushes[key] = b = Ui.B(hex[key]);
                return b;
            }
        }

        public Color Color(string key) { return (Color)ColorConverter.ConvertFromString(hex[key]); }

        /// <summary>ظاهر دکمه‌ها و کادرها با رنگ‌های همین پوسته.</summary>
        public ResourceDictionary Styles
        {
            get
            {
                if (styles != null) return styles;
                string xaml;
                using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("Styles.xaml"))
                using (StreamReader r = new StreamReader(s, Encoding.UTF8)) xaml = r.ReadToEnd();
                foreach (KeyValuePair<string, string> k in hex) xaml = xaml.Replace("$" + k.Key + "$", k.Value);
                styles = (ResourceDictionary)XamlReader.Parse(xaml);
                foreach (Type t in new[] { typeof(ToolTip), typeof(ContextMenu) })
                {
                    Style st = (Style)styles[t];
                    st.Setters.Add(new Setter(Control.FontFamilyProperty, Ui.Font));
                    st.Setters.Add(new Setter(FrameworkElement.FlowDirectionProperty, FlowDirection.RightToLeft));
                }
                return styles;
            }
        }
    }

    static class Ui
    {
        /// <summary>قلم وزیرمتن که همراه برنامه است؛ اگر نبود، قلم ویندوز.</summary>
        public static readonly FontFamily Font = LoadFont();
        public static readonly Palette DarkTheme = new Palette(true), LightTheme = new Palette(false);

        static FontFamily LoadFont()
        {
            string dir = Pack.Fonts;
            if (Directory.Exists(dir) && Directory.GetFiles(dir, "Vazirmatn*.ttf").Length > 0)
                return new FontFamily(new Uri(dir + System.IO.Path.DirectorySeparatorChar), "./#Vazirmatn, Segoe UI");
            return new FontFamily("Vazirmatn, Segoe UI");
        }

        /// <summary>پوسته‌ای که کاربر در ویندوز انتخاب کرده است.</summary>
        /// <summary>فقط برای آزمایش: پوسته را دستی انتخاب می‌کند.</summary>
        internal static Palette Force;

        public static Palette Windows
        {
            get
            {
                if (Force != null) return Force;
                try
                {
                    using (RegistryKey k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"))
                    {
                        object v = k == null ? null : k.GetValue("AppsUseLightTheme");
                        if (v is int && (int)v == 0) return DarkTheme;
                    }
                }
                catch (System.Security.SecurityException) { }
                return LightTheme;
            }
        }

        public static Brush B(string hex)
        {
            SolidColorBrush b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
            b.Freeze();
            return b;
        }

        // رنگ‌های نوار میکروفون (همیشه تیره)
        public static readonly Brush Back = B("#F21B1C1F"), Line = B("#40FFFFFF"), Text = B("#F4F5F7"), Dim = B("#A6ABB5"),
            Hover = B("#33FFFFFF"), Red = B("#E5484D"), Brand = B("#5B47F7"), Grey = B("#4A4D55"), Clear = Brushes.Transparent;

        public const string MicIcon = "M12,14 A3,3 0 0 0 15,11 V5 A3,3 0 0 0 9,5 V11 A3,3 0 0 0 12,14 Z M17.3,11 A5.3,5.3 0 0 1 6.7,11 H5 A7,7 0 0 0 11,17.92 V21 H13 V17.92 A7,7 0 0 0 19,11 Z";
        public const string StopIcon = "M8,6.5 H16 A1.5,1.5 0 0 1 17.5,8 V16 A1.5,1.5 0 0 1 16,17.5 H8 A1.5,1.5 0 0 1 6.5,16 V8 A1.5,1.5 0 0 1 8,6.5 Z";
        public const string GearIcon = "M3,6 H13 V8 H3 Z M17,6 H21 V8 H17 Z M14,4 H16 V10 H14 Z M3,16 H7 V18 H3 Z M11,16 H21 V18 H11 Z M8,14 H10 V20 H8 Z";
        public const string CloseIcon = "M6.4,5 L12,10.6 L17.6,5 L19,6.4 L13.4,12 L19,17.6 L17.6,19 L12,13.4 L6.4,19 L5,17.6 L10.6,12 L5,6.4 Z";
        public const string HomeIcon = "M12,3.2 L2.8,11.4 H5.4 V20 H10.2 V14.4 H13.8 V20 H18.6 V11.4 H21.2 Z";
        public const string ListIcon = "M4,6 H6 V8 H4 Z M8.5,6 H20 V8 H8.5 Z M4,11 H6 V13 H4 Z M8.5,11 H20 V13 H8.5 Z M4,16 H6 V18 H4 Z M8.5,16 H20 V18 H8.5 Z";
        public const string ClockIcon = "M12,3 A9,9 0 1 0 12,21 A9,9 0 1 0 12,3 Z M12,5 A7,7 0 1 1 12,19 A7,7 0 1 1 12,5 Z M11.1,7.5 H12.9 V11.6 L16,13.5 L15.1,15 L11.1,12.6 Z";
        public const string CopyIcon = "M9,3 H19 A1,1 0 0 1 20,4 V16 H18 V5 H9 Z M5,7 H15 A1,1 0 0 1 16,8 V20 A1,1 0 0 1 15,21 H5 A1,1 0 0 1 4,20 V8 A1,1 0 0 1 5,7 Z M6,9 V19 H14 V9 Z";
        public const string FileIcon = "M6,2 H14 L20,8 V21 A1,1 0 0 1 19,22 H6 A1,1 0 0 1 5,21 V3 A1,1 0 0 1 6,2 Z M7,4 V20 H18 V9 H13 V4 Z M9,14 H10.4 V17 H9 Z M11.3,12 H12.7 V18.4 H11.3 Z M13.6,13.4 H15 V17.4 H13.6 Z";
        public const string FolderIcon = "M4,5 H10 L12,7 H20 A1,1 0 0 1 21,8 V19 A1,1 0 0 1 20,20 H4 A1,1 0 0 1 3,19 V6 A1,1 0 0 1 4,5 Z M5,9 V18 H19 V9 Z";
        public const string AgainIcon = "M12,5 V2 L7,6.5 L12,11 V7 A5.5,5.5 0 1 1 6.5,12.5 H4.5 A7.5,7.5 0 1 0 12,5 Z";
        public const string CheckIcon = "M9.2,16.2 L5,12 L3.6,13.4 L9.2,19 L20.4,7.8 L19,6.4 Z";
        public const string LockIcon = "M7,10 V8 A5,5 0 0 1 17,8 V10 H18 A1,1 0 0 1 19,11 V20 A1,1 0 0 1 18,21 H6 A1,1 0 0 1 5,20 V11 A1,1 0 0 1 6,10 Z M9,10 H15 V8 A3,3 0 0 0 9,8 Z";
        public const string TrashIcon = "M9,3 H15 V5 H20 V7 H4 V5 H9 Z M6,9 H18 L17,21 H7 Z";
        public const string PowerIcon = "M11,3 H13 V12 H11 Z M7.1,6.2 L8.5,7.6 A5.5,5.5 0 1 0 15.5,7.6 L16.9,6.2 A7.5,7.5 0 1 1 7.1,6.2 Z";

        public static Path Icon(string data, double size, Brush fill)
        {
            Path p = new Path();
            p.Data = Geometry.Parse(data);
            p.Fill = fill;
            p.Width = p.Height = size;
            p.Stretch = Stretch.Uniform;
            p.IsHitTestVisible = false;
            p.FlowDirection = FlowDirection.LeftToRight; // آیکون‌ها در چیدمان راست‌به‌چپ آینه نشوند
            return p;
        }

        public static TextBlock T(string text, double size, Brush color)
        {
            return new TextBlock { Text = text, FontSize = size, Foreground = color, TextWrapping = TextWrapping.Wrap };
        }

        public static TextBlock T(string text, double size, Brush color, FontWeight weight)
        {
            TextBlock t = T(text, size, color);
            t.FontWeight = weight;
            return t;
        }
    }
}

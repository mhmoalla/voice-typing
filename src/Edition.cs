// دو نسخه از یک کد ساخته می‌شود: کامل (فارسی + انگلیسی) و «فقط فارسی»
using System.Reflection;

#if FA_ONLY
[assembly: AssemblyTitle("تایپ صوتی فارسی")]
[assembly: AssemblyProduct("تایپ صوتی فارسی")]
#else
[assembly: AssemblyTitle("تایپ صوتی")]
[assembly: AssemblyProduct("تایپ صوتی")]
#endif
[assembly: AssemblyDescription("تایپ صوتی آفلاین با مدل TinyASR")]
[assembly: AssemblyCompany("آکادمی معلی")]
[assembly: AssemblyVersion("2.1.0.0")]

namespace VoiceType
{
    static class Edition
    {
#if FA_ONLY
        public static readonly bool FaOnly = true;
        /// <summary>شناسه‌ی جدا تا این نسخه مستقل از نسخه‌ی کامل کار کند.</summary>
        public static readonly string Id = "VoiceTypeFa";
        public static readonly string Name = "تایپ صوتی فارسی";
#else
        public static readonly bool FaOnly = false;
        public static readonly string Id = "VoiceType";
        public static readonly string Name = "تایپ صوتی";
#endif
        public const string Version = "۲٫۱";
        public const string Maker = "آکادمی معلی";
    }
}

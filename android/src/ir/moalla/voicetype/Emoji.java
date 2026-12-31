package ir.moalla.voicetype;

import android.graphics.Paint;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** ایموجی‌های پرکاربرد؛ آن‌هایی که گوشی بلد نیست نشان داده نمی‌شوند. */
final class Emoji {
    private static final String ALL =
        "😂 ❤️ 😍 🙏 😊 👍 🌹 😘 🥰 😁 😅 🤣 😭 🌸 💐 👏 😉 🤲 ✨ 🎉 "
        + "😀 😃 😄 😆 🙂 🙃 😇 🤩 😗 😚 😙 😋 😛 😜 🤪 😝 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 🤥 😌 😔 😪 😴 😷 🤒 🤕 🤧 🥵 🥶 😵 🤯 🥳 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 "
        + "👌 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 👋 💪 ✊ 👊 🤛 🤜 🤝 👐 🙌 ✍️ 👀 🙈 🙉 🙊 🧕 👶 👧 👦 👩 👨 👵 👴 👨‍👩‍👧‍👦 🤷‍♀️ 🤷‍♂️ 🤦‍♀️ 🤦‍♂️ "
        + "🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💯 💥 💫 💦 "
        + "🌷 🌺 🌻 🌼 🥀 🍀 🌿 🌱 🌳 🌴 🍁 🍂 🌙 ⭐ 🌟 ☀️ ⛅ ☁️ 🌧️ ⛈️ ❄️ ☃️ 🌈 🔥 💧 🌊 🌍 "
        + "🐣 🐥 🐦 🕊️ 🦋 🐝 🐞 🐱 🐶 🐰 🦊 🐻 🐼 🦁 🐮 🐑 🐴 🐟 🐬 "
        + "🍎 🍉 🍇 🍓 🍒 🍑 🍊 🍋 🍌 🥭 🍅 🥒 🥕 🌽 🍞 🧀 🍳 🍕 🍔 🍟 🍗 🍚 🍰 🎂 🍩 🍪 🍫 🍬 🍦 ☕ 🍵 🧃 "
        + "🎁 🎈 🎊 🏆 🥇 ⚽ 🏀 🏐 🎯 🎨 🎤 🎧 🎵 🎶 📷 📱 💻 📞 📚 📖 ✏️ 📝 📌 📎 📅 ⏰ ⌛ 💡 🔔 🔑 🔒 🛒 💰 💳 💊 🩺 "
        + "🚗 🚌 🚕 🚲 ✈️ 🚀 🚢 🏠 🏫 🏥 🕌 🕋 🏖️ ⛰️ 🗺️ "
        + "✅ ☑️ ✔️ ❌ ❗ ❓ ‼️ ⚠️ 🚫 ➕ ➖ ➡️ ⬅️ ⬆️ ⬇️ 🔴 🟢 🔵 🟡 ⚫ ⚪ 🇮🇷 🇵🇸 🇮🇶 🇱🇧";

    static List<String> list() {
        LinkedHashSet<String> s = new LinkedHashSet<>();
        for (String e : Settings.emoji().split(" ")) if (!e.isEmpty()) s.add(e);
        Paint p = new Paint();
        for (String e : ALL.split(" ")) if (p.hasGlyph(e)) s.add(e);
        return new ArrayList<>(s);
    }

    /** ایموجی‌های تازه‌استفاده‌شده دفعه‌ی بعد اول فهرست‌اند. */
    static void used(String e) {
        StringBuilder b = new StringBuilder(e);
        int n = 1;
        for (String x : Settings.emoji().split(" ")) if (!x.isEmpty() && !x.equals(e) && n++ < 16) b.append(' ').append(x);
        Settings.set("emoji", b.toString());
    }

    private Emoji() { }
}

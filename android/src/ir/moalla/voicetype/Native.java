package ir.moalla.voicetype;

import android.content.res.AssetManager;

/** تابع‌های موتور گفتار (android/jni/voice.c). همه فقط از نخ موتور صدا زده می‌شوند. */
final class Native {
    static { System.loadLibrary("voice"); }

    static native long load(AssetManager assets, String asr, String vad);
    static native void free(long model);
    static native void threads(long model, int count);
    static native int bigCores();

    static native long sessionNew(long model, byte[] lang, boolean lowCpu);
    static native byte[] sessionPush(long session, float[] pcm);
    static native byte[] sessionFinish(long session);
    static native void sessionContext(long session, byte[] words);
    static native void sessionFree(long session);

    static native long fileNew(long model, byte[] lang, int beam);
    static native void fileContext(long file, byte[] words);
    static native void filePush(long file, float[] pcm);
    static native void fileFinish(long file);
    static native byte[] fileNext(long file);
    static native void fileFree(long file);

    private Native() { }
}

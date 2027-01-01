// پل بین جاوا و موتور TinyASR. متن‌ها به شکل بایت‌های UTF-8 رد و بدل می‌شوند.
#define _GNU_SOURCE
#include <fcntl.h>
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include "tinyasr.h"

#define FN(r, name) JNIEXPORT r JNICALL Java_ir_moalla_voicetype_Native_##name

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

static void fail(JNIEnv *e, const char *why) {
    jclass c = (*e)->FindClass(e, "java/lang/IllegalStateException");
    if (c) (*e)->ThrowNew(e, c, why);
}

static jbyteArray out(JNIEnv *e, const char *s) {
    if (!s) return NULL;
    jsize n = (jsize)strlen(s);
    jbyteArray a = (*e)->NewByteArray(e, n);
    if (a) (*e)->SetByteArrayRegion(e, a, 0, n, (const jbyte *)s);
    return a;
}

// رونوشتی که با صفر تمام می‌شود؛ آزاد کردنش با صدازننده است
static char *in(JNIEnv *e, jbyteArray a) {
    if (!a) return NULL;
    jsize n = (*e)->GetArrayLength(e, a);
    char *s = malloc((size_t)n + 1);
    if (!s) return NULL;
    (*e)->GetByteArrayRegion(e, a, 0, n, (jbyte *)s);
    s[n] = 0;
    return s;
}

// فایل را یک‌جا به حافظه نگاشت می‌کند؛ موتور از رویش رونوشت خودش را برمی‌دارد
static void *map(JNIEnv *e, jstring path, size_t *n) {
    const char *p = (*e)->GetStringUTFChars(e, path, NULL);
    int f = p ? open(p, O_RDONLY | O_CLOEXEC) : -1;
    if (p) (*e)->ReleaseStringUTFChars(e, path, p);
    if (f < 0) return NULL;
    struct stat s;
    void *m = fstat(f, &s) == 0 && s.st_size > 0 ? mmap(NULL, *n = (size_t)s.st_size, PROT_READ, MAP_PRIVATE, f, 0) : MAP_FAILED;
    close(f);
    return m == MAP_FAILED ? NULL : m;
}

FN(jlong, load)(JNIEnv *e, jclass k, jstring asr, jstring vad) {
    size_t an = 0, vn = 0;
    void *a = map(e, asr, &an), *v = map(e, vad, &vn);
    char err[512] = "model file is missing";
    tinyasr_models *r = NULL;
    if (a && v) r = tinyasr_load(a, an, v, vn, err, sizeof err);
    if (a) munmap(a, an);
    if (v) munmap(v, vn);
    if (!r) fail(e, err);
    return (jlong)(intptr_t)r;
}

FN(void, free)(JNIEnv *e, jclass k, jlong m) { tinyasr_free((tinyasr_models *)(intptr_t)m); }
FN(void, threads)(JNIEnv *e, jclass k, jlong m, jint n) { tinyasr_set_threads((tinyasr_models *)(intptr_t)m, (uint32_t)n); }

// نخِ صدازننده را روی هسته‌های قوی گوشی می‌نشاند و تعدادشان را برمی‌گرداند (صفر: معلوم نشد)
FN(jint, bigCores)(JNIEnv *e, jclass k) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, &set); big++; }
    // یک هسته‌ی تنها ممکن است دست برنامه‌ی دیگری باشد؛ در آن حالت انتخاب با خود اندروید می‌ماند
    if (big > 1) sched_setaffinity(0, sizeof set, &set);
    return big;
}

FN(jlong, sessionNew)(JNIEnv *e, jclass k, jlong m, jbyteArray lang, jboolean low) {
    char err[512] = "session";
    char *l = in(e, lang);
    tinyasr_session *s = tinyasr_session_new((tinyasr_models *)(intptr_t)m, l, now, 0, low ? 1 : 0, err, sizeof err);
    free(l);
    if (!s) fail(e, err);
    return (jlong)(intptr_t)s;
}

FN(jbyteArray, sessionPush)(JNIEnv *e, jclass k, jlong s, jfloatArray pcm) {
    jsize n = (*e)->GetArrayLength(e, pcm);
    jfloat *x = (*e)->GetFloatArrayElements(e, pcm, NULL);
    if (!x) return NULL;
    const char *r = tinyasr_session_push((tinyasr_session *)(intptr_t)s, x, (size_t)n);
    (*e)->ReleaseFloatArrayElements(e, pcm, x, JNI_ABORT);
    return out(e, r);
}

FN(jbyteArray, sessionFinish)(JNIEnv *e, jclass k, jlong s) { return out(e, tinyasr_session_finish((tinyasr_session *)(intptr_t)s)); }

FN(void, sessionContext)(JNIEnv *e, jclass k, jlong s, jbyteArray words) {
    char *w = in(e, words);
    tinyasr_session_set_context((tinyasr_session *)(intptr_t)s, w, NULL, NULL, 0);
    free(w);
}

FN(void, sessionFree)(JNIEnv *e, jclass k, jlong s) { tinyasr_session_free((tinyasr_session *)(intptr_t)s); }

FN(jlong, fileNew)(JNIEnv *e, jclass k, jlong m, jbyteArray lang, jint beam) {
    char err[256];
    char *l = in(e, lang);
    tinyasr_file *f = tinyasr_file_new((tinyasr_models *)(intptr_t)m, l, (uint32_t)beam, err, sizeof err);
    free(l);
    return (jlong)(intptr_t)f;
}

FN(void, fileContext)(JNIEnv *e, jclass k, jlong f, jbyteArray words) {
    char *w = in(e, words);
    tinyasr_file_set_context((tinyasr_file *)(intptr_t)f, w, NULL, NULL, 0);
    free(w);
}

FN(void, filePush)(JNIEnv *e, jclass k, jlong f, jfloatArray pcm) {
    jsize n = (*e)->GetArrayLength(e, pcm);
    jfloat *x = (*e)->GetFloatArrayElements(e, pcm, NULL);
    if (!x) return;
    tinyasr_file_push((tinyasr_file *)(intptr_t)f, x, (size_t)n);
    (*e)->ReleaseFloatArrayElements(e, pcm, x, JNI_ABORT);
}

FN(void, fileFinish)(JNIEnv *e, jclass k, jlong f) { tinyasr_file_finish((tinyasr_file *)(intptr_t)f); }
FN(jbyteArray, fileNext)(JNIEnv *e, jclass k, jlong f) { return out(e, tinyasr_file_next((tinyasr_file *)(intptr_t)f)); }
FN(void, fileFree)(JNIEnv *e, jclass k, jlong f) { tinyasr_file_free((tinyasr_file *)(intptr_t)f); }

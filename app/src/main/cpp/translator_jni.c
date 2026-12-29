/* JNI for translator.c. A library of its own: its llama.cpp is newer than the one of the commands, and knows the neural unit of the phone. */
#include <jni.h>
#include <android/log.h>
#include <stdlib.h>

#include "llama.h"
#include "translator.h"

static void quiet(enum ggml_log_level level, const char *text, void *data) {
    (void)data;
    if (level == GGML_LOG_LEVEL_ERROR || level == GGML_LOG_LEVEL_WARN) __android_log_write(ANDROID_LOG_WARN, "Translator", text);
}

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_translate_NativeTranslator_nativeOpen(JNIEnv *env, jclass c, jstring path, jstring device, jint threads) {
    (void)c;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    const char *d = device ? (*env)->GetStringUTFChars(env, device, NULL) : NULL;
    llama_log_set(quiet, NULL);
    translator_t *t = device && !d ? NULL : translator_open(p, d, threads);
    if (d) (*env)->ReleaseStringUTFChars(env, device, d);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong)(intptr_t)t;
}

typedef struct { JNIEnv *env; jobject to; jmethodID on; } ear_t;

static bool hear(void *data, const char *text, int len) {
    ear_t *e = data;
    jbyteArray bytes = (*e->env)->NewByteArray(e->env, len);
    if (!bytes) return false;
    (*e->env)->SetByteArrayRegion(e->env, bytes, 0, len, (const jbyte *)text);
    jboolean more = (*e->env)->CallBooleanMethod(e->env, e->to, e->on, bytes);
    (*e->env)->DeleteLocalRef(e->env, bytes);
    return more && !(*e->env)->ExceptionCheck(e->env);
}

/* The translation as UTF-8 bytes; null: it failed, or [to] said to end. */
JNIEXPORT jbyteArray JNICALL
Java_com_davnozdu_openvision_translate_NativeTranslator_nativeRun(JNIEnv *env, jclass c, jlong h, jbyteArray ask, jobject to) {
    (void)c;
    ear_t e = {env, to, (*env)->GetMethodID(env, (*env)->GetObjectClass(env, to), "on", "([B)Z")};
    if (!h || !e.on) return NULL;
    jsize n = (*env)->GetArrayLength(env, ask);
    char *text = malloc((size_t)n + 1);
    if (!text) return NULL;
    (*env)->GetByteArrayRegion(env, ask, 0, n, (jbyte *)text);
    char *out = NULL;
    int len = translator_run((translator_t *)(intptr_t)h, text, n, &out, hear, &e);
    free(text);
    jbyteArray answer = NULL;
    if (len >= 0 && !(*env)->ExceptionCheck(env) && (answer = (*env)->NewByteArray(env, len))) (*env)->SetByteArrayRegion(env, answer, 0, len, (const jbyte *)out);
    free(out);
    return answer;
}

JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_translate_NativeTranslator_nativeClose(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    translator_close((translator_t *)(intptr_t)h);
}

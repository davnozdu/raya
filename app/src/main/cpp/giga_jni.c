/* JNI for GigaAM: one phrase at a time, the search over several guesses is in Kotlin (speech/Guesses.kt). */
#define _GNU_SOURCE
#include <jni.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

#include "cores.h"
#include "gigaam/gigaam.h"

typedef struct {
    gigaam *model;
    float *frames; /* [count][GIGAAM_HID], of the phrase being recognised */
    int count;
} giga_t;

JNIEXPORT jlong JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativeOpen(JNIEnv *env, jclass c, jstring path, jint threads) {
    (void)c;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    char err[256] = "";
    giga_t *g = calloc(1, sizeof *g);
    pin_to_fastest(); /* its own threads are started by the opening */
    if (g) g->model = gigaam_open(p, threads, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (!g || !g->model) { free(g); return 0; }
    return (jlong)(intptr_t)g;
}

JNIEXPORT jint JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativeWords(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    return gigaam_vocab_size(((giga_t *)(intptr_t)h)->model);
}

/* 16 kHz mono PCM16; returns the number of frames or -1. */
JNIEXPORT jint JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativeHear(JNIEnv *env, jclass c, jlong h, jshortArray pcm, jint n) {
    (void)c;
    giga_t *g = (giga_t *)(intptr_t)h;
    free(g->frames); g->frames = NULL; g->count = 0;
    if (n <= 0 || n > (*env)->GetArrayLength(env, pcm)) return -1;
    jshort *s = malloc((size_t)n * sizeof *s);
    float *f = malloc((size_t)n * sizeof *f), *enc = NULL;
    int count = -1;
    if (s && f) {
        (*env)->GetShortArrayRegion(env, pcm, 0, n, s);
        for (int i = 0; i < n; i++) f[i] = (float)s[i] / 32768.0f;
        count = gigaam_encode(g->model, f, (size_t)n, &enc);
        if (count > 0) {
            g->frames = malloc((size_t)count * GIGAAM_HID * sizeof(float));
            if (!g->frames || gigaam_project(g->model, enc, count, g->frames)) count = -1;
        }
    }
    free(s); free(f); free(enc);
    g->count = count > 0 ? count : 0;
    return count;
}

/* state: h, c and the projection, GIGAAM_HID each; changed in place. */
JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativePredict(JNIEnv *env, jclass c, jlong h, jint token, jfloatArray state) {
    (void)c;
    giga_t *g = (giga_t *)(intptr_t)h;
    if (token < 0 || token >= gigaam_vocab_size(g->model) || (*env)->GetArrayLength(env, state) != 3 * GIGAAM_HID) return;
    float s[3 * GIGAAM_HID];
    (*env)->GetFloatArrayRegion(env, state, 0, 3 * GIGAAM_HID, s);
    gigaam_predict(g->model, token, s, s + GIGAAM_HID, s + 2 * GIGAAM_HID);
    (*env)->SetFloatArrayRegion(env, state, 0, 3 * GIGAAM_HID, s);
}

/* Logarithms of the probabilities of every token at this frame. */
JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativeJoint(JNIEnv *env, jclass c, jlong h, jint frame, jfloatArray state, jfloatArray out) {
    (void)c;
    giga_t *g = (giga_t *)(intptr_t)h;
    int n = gigaam_vocab_size(g->model);
    if (frame < 0 || frame >= g->count || n > 4096 || (*env)->GetArrayLength(env, out) != n || (*env)->GetArrayLength(env, state) != 3 * GIGAAM_HID) return;
    float pred[GIGAAM_HID], l[4096];
    (*env)->GetFloatArrayRegion(env, state, 2 * GIGAAM_HID, GIGAAM_HID, pred);
    gigaam_joint(g->model, g->frames + (size_t)frame * GIGAAM_HID, pred, l);
    float max = -INFINITY, sum = 0;
    for (int i = 0; i < n; i++) if (l[i] > max) max = l[i];
    for (int i = 0; i < n; i++) if (l[i] > max - 20.0f) sum += expf(l[i] - max);
    float norm = max + logf(sum);
    for (int i = 0; i < n; i++) l[i] -= norm;
    (*env)->SetFloatArrayRegion(env, out, 0, n, l);
}

JNIEXPORT void JNICALL
Java_com_davnozdu_openvision_speech_NativeGiga_nativeClose(JNIEnv *env, jclass c, jlong h) {
    (void)env; (void)c;
    giga_t *g = (giga_t *)(intptr_t)h;
    if (!g) return;
    gigaam_close(g->model);
    free(g->frames);
    free(g);
}

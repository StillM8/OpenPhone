/* Writes speech down with TinyASR. One call, one recording: the model is loaded, used and let go. */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"

typedef struct { tinyasr_models *models; int big; } ear;

/* The fast cores only: a step waits for its slowest part. */
static int fast(void) {
    int cap[64], n = 0, max = 0, big = 0; cpu_set_t set; CPU_ZERO(&set);
    for (; n < 64; n++) {
        char path[64]; snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r"); if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f); if (cap[n] > max) max = cap[n];
    }
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 7) { CPU_SET(i, &set); big++; }
    if (big) sched_setaffinity(0, sizeof set, &set);
    return big ? (big > 4 ? 4 : big) : 2;
}

static void fail(JNIEnv *env, const char *why) { (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), why); }

JNIEXPORT jlong JNICALL Java_com_stillm8_openphone_TinyEar_open(JNIEnv *env, jclass c, jstring model, jstring quiet) {
    char err[256] = "";
    const char *m = (*env)->GetStringUTFChars(env, model, NULL), *q = (*env)->GetStringUTFChars(env, quiet, NULL);
    ear *e = calloc(1, sizeof *e); e->models = tinyasr_load_file(m, q, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, model, m); (*env)->ReleaseStringUTFChars(env, quiet, q);
    if (!e->models) { free(e); fail(env, err); return 0; }
    return (jlong) e;
}

/* JSON pieces, one per line, as bytes: Java's own UTF-8 is not the usual one. */
JNIEXPORT jbyteArray JNICALL Java_com_stillm8_openphone_TinyEar_write(JNIEnv *env, jclass c, jlong at, jfloatArray sound, jstring lang) {
    ear *e = (ear *) at; char err[256] = "";
    cpu_set_t before; sched_getaffinity(0, sizeof before, &before);
    tinyasr_set_threads(e->models, fast());
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    tinyasr_file *f = tinyasr_file_new(e->models, l, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (!f) { sched_setaffinity(0, sizeof before, &before); fail(env, err); return NULL; }
    jsize n = (*env)->GetArrayLength(env, sound); jfloat *x = (*env)->GetFloatArrayElements(env, sound, NULL);
    tinyasr_file_push(f, x, n); (*env)->ReleaseFloatArrayElements(env, sound, x, JNI_ABORT);
    char *all = NULL; size_t used = 0; const char *j; int ended = 0;
    for (;;) {
        j = tinyasr_file_next(f);
        if (!j) { if (ended) break; tinyasr_file_finish(f); ended = 1; continue; }
        size_t k = strlen(j); all = realloc(all, used + k + 1); memcpy(all + used, j, k); used += k; all[used++] = '\n';
    }
    tinyasr_file_free(f); sched_setaffinity(0, sizeof before, &before);
    jbyteArray out = (*env)->NewByteArray(env, (jsize) used);
    if (used) (*env)->SetByteArrayRegion(env, out, 0, (jsize) used, (const jbyte *) all);
    free(all); return out;
}

JNIEXPORT void JNICALL Java_com_stillm8_openphone_TinyEar_close(JNIEnv *env, jclass c, jlong at) { ear *e = (ear *) at; if (e) { tinyasr_free(e->models); free(e); } }

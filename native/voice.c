/* Speaks with NeuTTS Mini. Built-in voices only: nothing here can copy a voice. */
#include <jni.h>
#include <stdlib.h>
#include "neutts.h"

typedef struct { neutts_model *model; neutts_voice *voice; } mouth;
typedef struct { JNIEnv *env; jobject to; jmethodID on; } heard;

static void fail(JNIEnv *env) { (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), neutts_last_error()); }
static char *utf(JNIEnv *env, jbyteArray a) { jsize n = (*env)->GetArrayLength(env, a); char *s = malloc(n + 1); (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *) s); s[n] = 0; return s; }

JNIEXPORT jlong JNICALL Java_com_stillm8_openphone_Mouth_open(JNIEnv *env, jclass c, jbyteArray folder, jbyteArray backbone, jbyteArray decoder, jbyteArray voice, jbyteArray said, jbyteArray lang) {
    char *d = utf(env, folder), *b = utf(env, backbone), *k = utf(env, decoder), *v = utf(env, voice), *s = utf(env, said), *l = utf(env, lang);
    neutts_options o = neutts_options_default(); o.data_dir = d; o.telemetry = 0;
    mouth *m = calloc(1, sizeof *m);
    int ok = neutts_model_open(b, k, &o, &m->model) == NEUTTS_OK && neutts_voice_open(m->model, v, s, l, &m->voice) == NEUTTS_OK;
    if (!ok) { fail(env); if (m->model) neutts_model_close(m->model); free(m); m = NULL; }
    free(d); free(b); free(k); free(v); free(s); free(l);
    return (jlong) m;
}

static int piece(const float *x, size_t n, void *user) {
    heard *h = user; JNIEnv *env = h->env;
    jfloatArray a = (*env)->NewFloatArray(env, (jsize) n); if (!a) return 0;
    (*env)->SetFloatArrayRegion(env, a, 0, (jsize) n, x);
    jboolean on = (*env)->CallBooleanMethod(env, h->to, h->on, a); (*env)->DeleteLocalRef(env, a);
    return !(*env)->ExceptionCheck(env) && on;
}

/* Hands over sound at 24 kHz as it is made, until [to] says it is enough. */
JNIEXPORT void JNICALL Java_com_stillm8_openphone_Mouth_say(JNIEnv *env, jclass c, jlong at, jbyteArray text, jbyteArray lang, jobject to) {
    mouth *m = (mouth *) at; char *t = utf(env, text), *l = utf(env, lang);
    neutts_stream_options o = neutts_stream_options_default(); o.sentences = 1;
    heard h = { env, to, (*env)->GetMethodID(env, (*env)->GetObjectClass(env, to), "onSound", "([F)Z") };
    if (h.on && neutts_synthesize_stream_ex(m->model, m->voice, t, l, 0, &o, piece, NULL, NULL, &h, NULL) != NEUTTS_OK && !(*env)->ExceptionCheck(env)) fail(env);
    free(t); free(l);
}

JNIEXPORT void JNICALL Java_com_stillm8_openphone_Mouth_close(JNIEnv *env, jclass c, jlong at) { mouth *m = (mouth *) at; if (m) { neutts_voice_close(m->voice); neutts_model_close(m->model); free(m); } }

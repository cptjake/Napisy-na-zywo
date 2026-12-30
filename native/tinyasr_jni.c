/* JNI bindings for org.vosk.livesubtitle.TinyAsr. Build with build.sh. */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "tinyasr.h"

#define MAX_THREADS 4

typedef struct {
    tinyasr_models *models;
    tinyasr_session *session;
    cpu_set_t affinity; /* of the calling thread, before it was pinned */
    int pinned;
} recognizer;

static double monotonic(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

/* Returns the number of big cores, or 0 if unknown. As recommended in tinyasr.h. */
static int pin_to_big_cores(void) {
    int capacity[CPU_SETSIZE], count = 0, max = 0, big = 0;
    for (; count < CPU_SETSIZE; count++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", count);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &capacity[count]) != 1) capacity[count] = 0;
        fclose(f);
        if (capacity[count] > max) max = capacity[count];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < count; i++) {
        if (max > 0 && capacity[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    return big > 0 && sched_setaffinity(0, sizeof set, &set) == 0 ? big : 0;
}

static void release(recognizer *r) {
    tinyasr_session_free(r->session);
    tinyasr_free(r->models);
    if (r->pinned) sched_setaffinity(0, sizeof r->affinity, &r->affinity);
    free(r);
}

/* UTF-8 bytes, because NewStringUTF expects a different encoding. */
static jbyteArray bytes(JNIEnv *env, const char *text) {
    if (text == NULL) text = "[]";
    jsize length = (jsize) strlen(text);
    jbyteArray result = (*env)->NewByteArray(env, length);
    if (result != NULL) (*env)->SetByteArrayRegion(env, result, 0, length, (const jbyte *) text);
    return result;
}

JNIEXPORT jlong JNICALL Java_org_vosk_livesubtitle_TinyAsr_open(JNIEnv *env, jclass type, jstring model, jstring vad,
                                                                jstring language) {
    char error[512] = "";
    recognizer *r = calloc(1, sizeof *r);
    if (r == NULL) return 0;
    const char *model_path = (*env)->GetStringUTFChars(env, model, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, vad, NULL);
    const char *code = (*env)->GetStringUTFChars(env, language, NULL);
    r->models = tinyasr_load_file(model_path, vad_path, error, sizeof error);
    if (r->models != NULL) {
        int big = sched_getaffinity(0, sizeof r->affinity, &r->affinity) == 0 ? pin_to_big_cores() : 0;
        r->pinned = big > 0;
        tinyasr_set_threads(r->models, big > MAX_THREADS ? MAX_THREADS : big > 0 ? big : 1);
        r->session = tinyasr_session_new(r->models, code, monotonic, 0, 1, error, sizeof error);
    }
    (*env)->ReleaseStringUTFChars(env, model, model_path);
    (*env)->ReleaseStringUTFChars(env, vad, vad_path);
    (*env)->ReleaseStringUTFChars(env, language, code);
    if (r->session == NULL) {
        release(r);
        jclass exception = (*env)->FindClass(env, "java/io/IOException");
        if (exception != NULL) (*env)->ThrowNew(env, exception, error);
        return 0;
    }
    return (jlong) (intptr_t) r;
}

JNIEXPORT jbyteArray JNICALL Java_org_vosk_livesubtitle_TinyAsr_push(JNIEnv *env, jclass type, jlong handle,
                                                                     jfloatArray samples, jint count) {
    recognizer *r = (recognizer *) (intptr_t) handle;
    jfloat *data = (*env)->GetFloatArrayElements(env, samples, NULL);
    if (data == NULL) return NULL;
    const char *events = tinyasr_session_push(r->session, data, (size_t) count);
    (*env)->ReleaseFloatArrayElements(env, samples, data, JNI_ABORT);
    return bytes(env, events);
}

JNIEXPORT jbyteArray JNICALL Java_org_vosk_livesubtitle_TinyAsr_finish(JNIEnv *env, jclass type, jlong handle) {
    return bytes(env, tinyasr_session_finish(((recognizer *) (intptr_t) handle)->session));
}

JNIEXPORT void JNICALL Java_org_vosk_livesubtitle_TinyAsr_close(JNIEnv *env, jclass type, jlong handle) {
    release((recognizer *) (intptr_t) handle);
}

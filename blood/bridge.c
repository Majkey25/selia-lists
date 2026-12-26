#include <jni.h>
#include "seliaink.h"

JNIEXPORT jint JNICALL Java_cz_teply_sheetset_pdf_InkKernel_version(JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    return 1;
}

// A null box requests a hit test. Otherwise update the four bounds on success only.
JNIEXPORT jint JNICALL Java_cz_teply_sheetset_pdf_InkKernel_query(
    JNIEnv *env, jobject self, jfloatArray path, jdouble width, jdouble height,
    jdouble half, jboolean marker, jdouble x, jdouble y, jdouble radius, jdoubleArray box) {
    (void)self;
    if (!path) return 0;
    jdouble bounds[4];
    if (box) {
        if ((*env)->GetArrayLength(env, box) != 4) return 0;
        (*env)->GetDoubleArrayRegion(env, box, 0, 4, bounds);
        if ((*env)->ExceptionCheck(env)) return 0;
    }
    jsize n = (*env)->GetArrayLength(env, path);
    jfloat *p = (*env)->GetFloatArrayElements(env, path, NULL);
    if (!p) return 0;
    jint result = ink_query(p, n, width, height, half, marker == JNI_TRUE,
                            x, y, radius, bounds, box ? 4 : 0);
    (*env)->ReleaseFloatArrayElements(env, path, p, JNI_ABORT);
    if (box && result == 1) (*env)->SetDoubleArrayRegion(env, box, 0, 4, bounds);
    return result;
}

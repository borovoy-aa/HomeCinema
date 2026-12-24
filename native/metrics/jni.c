#include <jni.h>
#include <stdint.h>
#include <stddef.h>

/* Exactly one native call per Java sample. No new JVM/Android thread. */
extern int32_t node01_collect_cpu(uint32_t uid, int64_t *out, size_t capacity);
JNIEXPORT jlongArray JNICALL Java_dev_hck_homecinema_NativeMetrics_collectNative
(JNIEnv *env, jclass cls, jint uid) {
    (void)cls;
    if (uid < 0) return NULL;
    int64_t triples[512*3]={0};
    int32_t count=node01_collect_cpu((uint32_t)uid,triples,512);
    if (count<0 || count>512) return NULL;
    jlongArray array=(*env)->NewLongArray(env,(jsize)(count*3));
    if (array==NULL) return NULL;
    if(count>0) {
        jlong copy[512*3];
        for(int32_t i=0;i<count*3;i++) copy[i]=(jlong)triples[i];
        (*env)->SetLongArrayRegion(env,array,0,(jsize)(count*3),copy);
    }
    return array;
}

/* Bounded metadata scan. No thread/network and no JVM pin held during blocking I/O. */
extern int32_t node01_scan_torrent(const uint8_t *bytes, size_t size, int32_t *out, size_t capacity);
JNIEXPORT jintArray JNICALL Java_dev_hck_homecinema_NativeTorrent_scanNative
(JNIEnv *env, jclass cls, jbyteArray input) {
    (void)cls;
    if (input == NULL) return NULL;
    jsize size = (*env)->GetArrayLength(env, input);
    if (size < 1 || size > 1024*1024) return NULL;
    jbyte *bytes = (*env)->GetByteArrayElements(env, input, NULL);
    if (bytes == NULL) return NULL;
    int32_t rows[514];
    int32_t count = node01_scan_torrent((const uint8_t *)bytes, (size_t)size, rows, 514);
    (*env)->ReleaseByteArrayElements(env, input, bytes, JNI_ABORT);
    if (count < 0 || count > 514 || count%2 != 0) return NULL;
    jintArray result = (*env)->NewIntArray(env, (jsize)count);
    if (result && count) {
        jint copy[514];
        for (int32_t i=0;i<count;i++) copy[i]=(jint)rows[i];
        (*env)->SetIntArrayRegion(env,result,0,(jsize)count,copy);
    }
    return result;
}

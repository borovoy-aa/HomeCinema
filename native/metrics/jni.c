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

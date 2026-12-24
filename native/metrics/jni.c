#include <jni.h>
#include <stdint.h>
#include <stddef.h>

/* Exactly one native call per Java sample. No new JVM/Android thread. */
extern int32_t node01_collect_cpu(uint32_t uid, int64_t *out, size_t capacity);
JNIEXPORT jlongArray JNICALL Java_dev_hck_homecinema_NativeMetrics_collectNative
(JNIEnv *env, jclass cls, jint uid) {
    (void)cls;
    if (uid < 0) return NULL;
    int64_t rows[512*5]={0};
    int32_t count=node01_collect_cpu((uint32_t)uid,rows,512);
    if (count<0 || count>512) return NULL;
    jlongArray array=(*env)->NewLongArray(env,(jsize)(count*5));
    if (array==NULL) return NULL;
    if(count>0) {
        jlong copy[512*5];
        for(int32_t i=0;i<count*5;i++) copy[i]=(jlong)rows[i];
        (*env)->SetLongArrayRegion(env,array,0,(jsize)(count*5),copy);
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

/* Resource classification: compact integer flags, no allocation or extra workers. */
extern uint32_t node01_health(uint32_t previous, int32_t temp, int32_t thermal,
    int32_t ram, int32_t low, int32_t disk, int32_t battery, int32_t charging, int32_t cpu);
JNIEXPORT jint JNICALL Java_dev_hck_homecinema_HealthPolicy_evaluateNative
(JNIEnv *env, jclass cls, jint previous, jint temp, jint thermal, jint ram, jint low,
 jint disk, jint battery, jint charging, jint cpu) {
    (void)env; (void)cls;
    return (jint)node01_health((uint32_t)previous,temp,thermal,ram,low,disk,battery,charging,cpu);
}

/* On-demand bounded TV resource parser (does not execute remote commands). */
extern int32_t node01_tv_toolbox(const uint8_t *input, size_t len, uint8_t *out, size_t cap);
JNIEXPORT jbyteArray JNICALL Java_dev_hck_homecinema_TvToolbox_parseNative
(JNIEnv *env, jclass cls, jbyteArray input) {
    (void)cls;
    if (input==NULL) return NULL;
    jsize len=(*env)->GetArrayLength(env,input);
    if (len<1||len>65536) return NULL;
    uint8_t out[65536];
    jbyte *bytes=(*env)->GetByteArrayElements(env,input,NULL);
    if(bytes==NULL)return NULL;
    int32_t size=node01_tv_toolbox((const uint8_t *)bytes,(size_t)len,out,sizeof out);
    (*env)->ReleaseByteArrayElements(env,input,bytes,JNI_ABORT);
    if(size<0||size>65536)return NULL;
    jbyteArray result=(*env)->NewByteArray(env,(jsize)size);
    if(result&&size)(*env)->SetByteArrayRegion(env,result,0,(jsize)size,(const jbyte *)out);
    return result;
}

extern int32_t node01_tv_key(int32_t index);
JNIEXPORT jint JNICALL Java_dev_hck_homecinema_TvToolbox_keyNative
(JNIEnv *env, jclass cls, jint index) {
    (void)env; (void)cls;
    return (jint)node01_tv_key(index);
}

/* The write gate is evaluated against the live, bounded package snapshot. */
extern int32_t node01_tv_change_check(const uint8_t *input,size_t len);
JNIEXPORT jint JNICALL Java_dev_hck_homecinema_TvChange_checkNative
(JNIEnv *env,jclass cls,jbyteArray input){
    (void)cls;if(!input)return -1;
    jsize len=(*env)->GetArrayLength(env,input);if(len<1||len>65536)return -1;
    jbyte *bytes=(*env)->GetByteArrayElements(env,input,NULL);if(!bytes)return -1;
    int32_t state=node01_tv_change_check((const uint8_t *)bytes,(size_t)len);
    (*env)->ReleaseByteArrayElements(env,input,bytes,JNI_ABORT);
    return (jint)state;
}

extern int32_t node01_pulse(const uint8_t *input,size_t len,int64_t now,uint8_t *out,size_t cap);
JNIEXPORT jbyteArray JNICALL Java_dev_hck_homecinema_PulseReport_analyzeNative
(JNIEnv *env,jclass cls,jbyteArray input,jlong now){
    (void)cls;if(!input)return NULL;
    jsize len=(*env)->GetArrayLength(env,input);if(len<1||len>132000)return NULL;
    uint8_t out[24576];jbyte *bytes=(*env)->GetByteArrayElements(env,input,NULL);if(!bytes)return NULL;
    int32_t size=node01_pulse((const uint8_t*)bytes,(size_t)len,(int64_t)now,out,sizeof out);
    (*env)->ReleaseByteArrayElements(env,input,bytes,JNI_ABORT);
    if(size<0||size>24576)return NULL;
    jbyteArray result=(*env)->NewByteArray(env,(jsize)size);
    if(result&&size)(*env)->SetByteArrayRegion(env,result,0,(jsize)size,(const jbyte*)out);
    return result;
}

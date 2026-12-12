#include <jni.h>
#include <stdint.h>

#define MINIMP3_IMPLEMENTATION
#define MINIMP3_ONLY_MP3
#include "third_party/minimp3/minimp3.h"

// Decode only packaged, mono DefineSound payloads. Skip in PCM space so the
// decoder gets the same bit reservoir and filter history as the Flash clip.
JNIEXPORT jshortArray JNICALL
Java_com_genius_raidenx_FlashMusic_decodeWindow(JNIEnv *env, jclass cls, jbyteArray data,
                                               jint rate, jint seek, jint count) {
    if (seek < 0 || count <= 0 || count > 22050 * 120) return NULL;
    jsize bytes = (*env)->GetArrayLength(env, data);
    jshortArray result = (*env)->NewShortArray(env, count);
    if (!result) return NULL;
    jbyte *input = (*env)->GetByteArrayElements(env, data, NULL);
    if (!input) return NULL;
    mp3dec_t decoder;
    mp3dec_init(&decoder);
    int pos = 0, written = 0;
    while (pos < bytes && written < count) {
        mp3dec_frame_info_t info = {0};
        mp3d_sample_t pcm[MINIMP3_MAX_SAMPLES_PER_FRAME];
        int n = mp3dec_decode_frame(&decoder, (const uint8_t *) input + pos, bytes - pos, pcm, &info);
        if (info.frame_bytes <= 0 || n <= 0 || info.channels != 1 || info.hz != rate) break;
        pos += info.frame_bytes;
        int skip = seek < n ? seek : n;
        seek -= skip;
        n -= skip;
        if (n > count - written) n = count - written;
        if (n > 0) {
            (*env)->SetShortArrayRegion(env, result, written, n, pcm + skip);
            if ((*env)->ExceptionCheck(env)) break;
            written += n;
        }
    }
    (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
    return written == count ? result : NULL;
}

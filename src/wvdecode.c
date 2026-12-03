#include <jni.h>
#include <wavpack.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
static int le(FILE *f, uint32_t v, int n) { for (int i=0;i<n;i++) if (fputc((v>>(8*i))&255,f)==EOF) return 0; return 1; }
static int header(FILE *f, uint32_t rate, int ch, uint32_t bytes) { return fwrite("RIFF",1,4,f)==4 && le(f,bytes+36,4) && fwrite("WAVEfmt ",1,8,f)==8 && le(f,16,4) && le(f,1,2) && le(f,ch,2) && le(f,rate,4) && le(f,rate*ch*2,4) && le(f,ch*2,2) && le(f,16,2) && fwrite("data",1,4,f)==4 && le(f,bytes,4); }
static int16_t pcm(int32_t x, int bits, int floating) {
    double v;
    if (floating) { float sample; memcpy(&sample,&x,4); v=(double)sample*32768.0; }
    else v=ldexp((double)x,16-bits);
    if (!isfinite(v)) return 0;
    if (v>=32767) return 32767;
    if (v<=-32768) return -32768;
    return (int16_t)lrint(v);
}
static const char *decode_wv(const char *input, const char *output) {
    char err[128];
    WavpackContext *w=WavpackOpenFileInput(input,err,OPEN_WVC|OPEN_NORMALIZE|OPEN_DSD_AS_PCM,0);
    if (!w) return "Cannot open WavPack file";
    int ch=WavpackGetNumChannels(w), bits=WavpackGetBitsPerSample(w), floating=WavpackGetMode(w)&MODE_FLOAT;
    uint32_t rate=WavpackGetSampleRate(w);
    int outch=ch>2?1:ch;
    const char *failure=NULL;
    FILE *f=NULL;
    int32_t *buffer=NULL;
    uint8_t *out=NULL;
    uint64_t frames=0;
    const uint64_t limit=536870912;
    if (ch<1 || ch>32 || bits<1 || bits>32 || rate<1 || rate>192000) { failure="Unsupported WavPack channel count, bit depth or sample rate (maximum 192 kHz)"; goto done; }
    int64_t expected=WavpackGetNumSamples64(w);
    if (expected>0 && (uint64_t)expected>limit/(outch*2)) { failure="Decoded ringtone would exceed 512 MiB"; goto done; }
    buffer=malloc(4096u*ch*sizeof(*buffer)); out=malloc(4096u*outch*2);
    if (!buffer || !out) { failure="Out of memory"; goto done; }
    f=fopen(output,"wb"); if (!f || !header(f,rate,outch,0)) { failure="Cannot create WAV output"; goto done; }
    for (;;) {
        uint32_t n=WavpackUnpackSamples(w,buffer,4096);
        if (!n) break;
        if ((frames+n)*outch*2>limit) { failure="Decoded ringtone exceeds 512 MiB"; goto done; }
        for (uint32_t i=0;i<n;i++) for (int j=0;j<outch;j++) {
            int sample=0;
            if (ch>2) { for (int k=0;k<ch;k++) sample+=pcm(buffer[i*ch+k],bits,floating); sample/=ch; }
            else sample=pcm(buffer[i*ch+j],bits,floating);
            uint16_t s=(uint16_t)(int16_t)sample; size_t p=(i*outch+j)*2; out[p]=s&255; out[p+1]=s>>8;
        }
        if (fwrite(out,1,n*outch*2,f)!=n*outch*2) { failure="Cannot write WAV output"; goto done; }
        frames+=n;
    }
    if (!frames || WavpackGetNumErrors(w) || (expected>=0 && frames!=(uint64_t)expected)) { failure="Incomplete or damaged WavPack audio"; goto done; }
    if (fseek(f,0,SEEK_SET) || !header(f,rate,outch,(uint32_t)(frames*outch*2)) || fflush(f)) failure="Cannot finalize WAV output";
    done:
    if (f && fclose(f) && !failure) failure="Cannot close WAV output";
    free(buffer); free(out); WavpackCloseFile(w); return failure;
}
static char *path_bytes(JNIEnv *env, jbyteArray data) {
    jsize n=(*env)->GetArrayLength(env,data);
    char *s=malloc((size_t)n+1); if (!s) return NULL;
    (*env)->GetByteArrayRegion(env,data,0,n,(jbyte*)s);
    if ((*env)->ExceptionCheck(env) || memchr(s,0,n)) { free(s); return NULL; }
    s[n]=0; return s;
}
JNIEXPORT jstring JNICALL Java_mit_ringtoneassigner_q7m4k2_NativeDecoder_decode(JNIEnv *env,jobject self,jbyteArray in,jbyteArray out) {
    (void)self;
    char *a=path_bytes(env,in),*b=path_bytes(env,out);
    const char *error=a&&b?decode_wv(a,b):"Invalid path or insufficient memory";
    free(a); free(b);
    if ((*env)->ExceptionCheck(env)) return NULL;
    return error?(*env)->NewStringUTF(env,error):NULL;
}
#ifdef TEST_MAIN
int main(int argc,char **argv) { if(argc!=3) return 2; const char *error=decode_wv(argv[1],argv[2]); if(error) { fprintf(stderr,"%s\n",error); return 1; } return 0; }
#endif

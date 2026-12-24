#include "menu.h"
#include <stsvita_glue.h>
#include <ohaudio/native_audiostreambuilder.h>
#include <ohaudio/native_audiorenderer.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>
#include <math.h>
#include <stdatomic.h>
#define STB_VORBIS_NO_PUSHDATA_API
#include <stb_vorbis.c>
#include "music_buffer.h"
#include "sound_cache.h"

// Only the game thread opens files and allocates PCM. The audio callback just mixes.
enum { RATE=44100, MAX_CLIPS=768, MAX_VOICES=32 };
typedef struct {
    char *path;
    int16_t *pcm;
    int frames,channels,rate;
    stb_vorbis *stream;
    MusicBuffer buffer;
} Clip;
typedef struct {
    Clip *clip;
    double pos;
    float volume,pitch,pan;
    bool active,loop,music;
    int id;
    bool paused;
} Voice;
static Clip clips[MAX_CLIPS];
static Voice voices[MAX_VOICES];
static SoundEntry sounds[MAX_CLIPS];
static uint64_t sound_bytes, use_clock;
enum { SOUND_BUDGET=16*1024*1024 };
static pthread_mutex_t mux=PTHREAD_MUTEX_INITIALIZER;
static OH_AudioRenderer *renderer;
static atomic_bool suspended;
static atomic_uint music_frames,sfx_frames;
static int serial;
static int16_t quantize(float x) {
    return x>32767 ? 32767 : x< -32768 ? -32768 : (int16_t)x;
}
static OH_AudioData_Callback_Result render(OH_AudioRenderer *r,void *data,void *dst,int32_t len) {
    memset(dst,0,len);
    if (atomic_load(&suspended) || pthread_mutex_trylock(&mux))
        return AUDIO_DATA_CALLBACK_RESULT_VALID;
    int16_t *pcm=dst;
    unsigned m=0,s=0;
    for (int i=0;i<MAX_VOICES;i++) {
        Voice *v=&voices[i];
        if (!v->active || !v->clip) continue;
        Clip *c=v->clip;
        double step=(double)c->rate/RATE*v->pitch;
        float left=v->volume*(v->pan>0 ? 1-v->pan:1);
        float right=v->volume*(v->pan<0 ? 1+v->pan:1);
        if (c->stream) {
            MusicBuffer *b=&c->buffer;
            for (int j=0; j<len/4; j++) {
                if (music_complete(b,v->loop)) {
                    v->active=false;
                    b->rewind=true;
                    break;
                }
                if (!b->count) break; // temporary underrun; never signal completion
                int16_t *src=c->pcm+b->head*2;
                float l=src[0]*left, h=src[1]*right;
                pcm[j*2]=quantize(pcm[j*2]+l);
                pcm[j*2+1]=quantize(pcm[j*2+1]+h);
                if (fabsf(l)+fabsf(h)>1) m++;
                music_consume(b,v->loop);
            }
            continue;
        }
        for (int j=0; j<len/4; j++) {
            if (v->pos>=c->frames) {
                if (!v->loop) {v->active=false;v->pos=0;break;}
                v->pos=fmod(v->pos,c->frames);
            }
            int index=(int)v->pos;
            float frac=v->pos-index;
            int16_t *a=c->pcm+index*c->channels;
            int16_t *b=index+1<c->frames ? a+c->channels:a;
            int ch=c->channels-1;
            float l=(a[0]+frac*(b[0]-a[0]))*left;
            float h=(a[ch]+frac*(b[ch]-a[ch]))*right;
            pcm[2*j]=quantize(pcm[2*j]+l);
            pcm[2*j+1]=quantize(pcm[2*j+1]+h);
            if (fabsf(l)+fabsf(h)>1) {if (v->music) m++; else s++;}
            v->pos+=step;
        }
    }
    pthread_mutex_unlock(&mux);
    atomic_fetch_add(&music_frames,m);
    atomic_fetch_add(&sfx_frames,s);
    return AUDIO_DATA_CALLBACK_RESULT_VALID;
}

static bool start_output(void) {
    if (renderer) return true;
    OH_AudioStreamBuilder *b=NULL;
    int rc=OH_AudioStreamBuilder_Create(&b,AUDIOSTREAM_TYPE_RENDERER);
    if (!rc) rc=OH_AudioStreamBuilder_SetSamplingRate(b,RATE);
    if (!rc) rc=OH_AudioStreamBuilder_SetChannelCount(b,2);
    if (!rc) rc=OH_AudioStreamBuilder_SetSampleFormat(b,AUDIOSTREAM_SAMPLE_S16LE);
    if (!rc) rc=OH_AudioStreamBuilder_SetRendererInfo(b,AUDIOSTREAM_USAGE_GAME);
    if (!rc) rc=OH_AudioStreamBuilder_SetRendererWriteDataCallback(b,render,NULL);
    if (!rc) rc=OH_AudioStreamBuilder_GenerateRenderer(b,&renderer);
    if (b) OH_AudioStreamBuilder_Destroy(b);
    if (!rc) rc=OH_AudioRenderer_Start(renderer);
    LOG("OHAudio start rc=%{public}d",rc);
    if (rc && renderer) {OH_AudioRenderer_Release(renderer);renderer=NULL;}
    return rc==0;
}
void audio_suspend(bool pause) { atomic_store(&suspended,pause); }
static void release_clip(Clip *c) {
    SoundEntry *entry=&sounds[c-clips];
    sound_bytes-=entry->bytes;
    *entry=(SoundEntry){0};
    if (c->stream) stb_vorbis_close(c->stream);
    free(c->pcm);
    free(c->path);
    *c=(Clip){0};
}
void audio_release(void) {
    if (renderer) {
        OH_AudioRenderer_Stop(renderer);
        OH_AudioRenderer_Release(renderer);
        renderer=NULL;
    }
    for (int i=1;i<MAX_CLIPS;++i) release_clip(&clips[i]);
}
// The game thread owns clip storage and voice assignment. The mixer can
// finish a voice during eviction but cannot start one or change its clip.
static void trim_sounds(void) {
    for (int i=1;i<MAX_CLIPS;i++) sounds[i].pinned=false;
    pthread_mutex_lock(&mux);
    for (int i=0;i<MAX_VOICES;i++) {
        Voice *v=&voices[i];
        if (v->clip && (v->active || v->paused || v->music))
            sounds[v->clip-clips].pinned=true;
    }
    pthread_mutex_unlock(&mux);
    while (sound_bytes>SOUND_BUDGET) {
        int slot=oldest_idle(sounds,MAX_CLIPS);
        if (!slot) break;
        Clip *c=&clips[slot];
        pthread_mutex_lock(&mux);
        for (int i=0;i<MAX_VOICES;i++)
            if (voices[i].clip==c) voices[i]=(Voice){0};
        pthread_mutex_unlock(&mux);
        free(c->pcm);
        c->pcm=NULL;
        c->frames=0;
        sound_bytes-=sounds[slot].bytes;
        sounds[slot]=(SoundEntry){0};
    }
}
void stsv_sound_pump(void) {
    static unsigned retry;
    if (sound_bytes>SOUND_BUDGET && !retry) {
        trim_sounds();
        retry=30;
    }
    if (retry) --retry;
    static unsigned reported;
    if (!renderer) return;
    unsigned m=atomic_load(&music_frames),s=atomic_load(&sfx_frames);
    unsigned flags=(m>4096 ? 1:0)|(s>256 ? 2:0);
    if (reported!=flags) {
        reported=flags;
        int64_t written=0;
        OH_AudioRenderer_GetFramesWritten(renderer,&written);
        LOG("OHAudio written=%{public}lld nonzero music=%{public}u sfx=%{public}u",
            (long long)written,m,s);
    }
}
static int reserve_clip(void) {
    for (int i=1;i<MAX_CLIPS;++i) if (!clips[i].path && !clips[i].pcm) return i;
    return 0;
}
static bool decoded(Clip *c) {
    if (c->frames>0 && c->pcm && c->channels>=1 && c->channels<=2 && c->rate>0) return true;
    free(c->pcm);
    c->pcm=NULL;
    return false;
}
static bool load_pcm(Clip *c) {
    if (c->pcm) return true;
    if (!c->path) return false;
    c->frames=stb_vorbis_decode_filename(c->path,&c->channels,&c->rate,&c->pcm);
    return decoded(c);
}
int32_t stsv_sound_load_path(const void *bytes,int32_t len) {
    int slot=reserve_clip();
    if (!slot || len<=0) return 0;
    clips[slot].path=strndup(bytes,len);
    return clips[slot].path ? slot:0;
}
static uint16_t le16(const uint8_t *p) {return p[0]|p[1]<<8;}
static uint32_t le32(const uint8_t *p) {return le16(p)|((uint32_t)le16(p+2)<<16);}
int32_t stsv_sound_load(const void *bytes,int32_t len) {
    int slot=reserve_clip();
    if (!slot || len<12) return 0;
    const uint8_t *p=bytes;
    Clip *c=clips+slot;
    if (!memcmp(p,"RIFF",4) && !memcmp(p+8,"WAVE",4)) {
        // Original UI click/hover WAVs contain broadcast metadata before the data chunk.
        for (size_t off=12;off+8<=len;) {
            uint32_t n=le32(p+off+4);
            const uint8_t *v=p+off+8;
            if (off+8+n>len) return 0;
            if (!memcmp(p+off,"fmt ",4) && n>=16) {
                if (le16(v)!=1 || le16(v+14)!=16) return 0;
                c->channels=le16(v+2);c->rate=le32(v+4);
            } else if (!memcmp(p+off,"data",4) && c->channels>0) {
                c->frames=n/2/c->channels;
                c->pcm=malloc(n);
                if (c->pcm) memcpy(c->pcm,v,n);
                break;
            }
            off+=8+n+(n&1);
        }
    } else c->frames=stb_vorbis_decode_memory(bytes,len,&c->channels,&c->rate,&c->pcm);
    return decoded(c) ? slot:0;
}
void stsv_sound_free(int32_t slot) {
    if (slot<=0 || slot>=MAX_CLIPS) return;
    Clip *c=clips+slot;
    pthread_mutex_lock(&mux);
    for (int i=0;i<MAX_VOICES;i++) if (voices[i].clip==c) voices[i]=(Voice){0};
    pthread_mutex_unlock(&mux);
    release_clip(c);
}
static Voice *get(int id) {
    if (id<=0) return NULL;
    Voice *v=&voices[id%MAX_VOICES];
    return v->id==id ? v:NULL;
}
static int open_voice(int slot,float vol,float pitch,float pan,bool loop,bool music) {
    if (slot<=0 || slot>=MAX_CLIPS || !load_pcm(clips+slot)) return -1;
    Clip *clip=&clips[slot];
    if (!music && clip->path && !clip->stream) {
        SoundEntry *entry=&sounds[slot];
        if (!entry->bytes) {
            entry->bytes=(uint64_t)clip->frames*clip->channels*sizeof(int16_t);
            sound_bytes+=entry->bytes;
        }
        entry->last_use=++use_clock;
    }
    if (!start_output()) return -1;
    int id=-1;
    pthread_mutex_lock(&mux);
    for (int i=0;i<MAX_VOICES;i++) {
        Voice *v=&voices[++serial%MAX_VOICES];
        if (v->music || v->active || v->paused) continue;
        id=serial;
        *v=(Voice){clips+slot,0,vol,pitch,pan,!music,loop,music,id,false};
        break;
    }
    pthread_mutex_unlock(&mux);
    return id;
}
int32_t stsv_sound_play(int32_t b,float v,float p,float pan,int32_t loop) {
    return open_voice(b,v,p,pan,loop,false);
}
#define CHANGE(id,expr) do { pthread_mutex_lock(&mux); Voice *v=get(id); \
    if (v) { expr; } pthread_mutex_unlock(&mux); } while(0)
void stsv_sound_stop(int32_t s) {CHANGE(s,v->paused=v->active=false;v->pos=0);}
void stsv_sound_pause(int32_t s) {CHANGE(s,if (v->active) {v->active=false;v->paused=true;});}
void stsv_sound_resume(int32_t s) {CHANGE(s,v->paused=false;v->active=true);}
void stsv_sound_set_volume(int32_t s,float volume) {CHANGE(s,v->volume=volume);}
void stsv_sound_set_pitch(int32_t s,float pitch) {CHANGE(s,v->pitch=pitch);}
void stsv_sound_set_looping(int32_t s,int32_t loop) {CHANGE(s,v->loop=loop);}
static int64_t music(int slot) {
    int id=open_voice(slot,1,1,0,false,true);
    if (id>0) return id;
    stsv_sound_free(slot);
    return 0;
}
int64_t stsv_music_open(const void *data,int32_t len) {return music(stsv_sound_load(data,len));}
// The supplied desktop tracks are 44.1 kHz stereo. Retain the old converter
// for other sample rates, channel counts and memory-backed clips.
int64_t stsv_music_open_path(const void *data,int32_t len) {
    int slot=stsv_sound_load_path(data,len);
    if (!slot) return 0;
    Clip *c=clips+slot;
    stb_vorbis *decoder=stb_vorbis_open_filename(c->path,NULL,NULL);
    if (decoder) {
        stb_vorbis_info info=stb_vorbis_get_info(decoder);
        unsigned frames=stb_vorbis_stream_length_in_samples(decoder);
        if (info.channels==2 && info.sample_rate==RATE && frames && stb_vorbis_seek_start(decoder)) {
            c->pcm=malloc(MUSIC_CAPACITY*2*sizeof(int16_t));
            if (!c->pcm) {
                stb_vorbis_close(decoder);
                stsv_sound_free(slot);
                return 0;
            }
            c->stream=decoder;
            c->buffer.duration=frames;
            c->rate=RATE;
            c->channels=2;
            LOG("[music] stream frames=%{public}u bufferBytes=%{public}u",frames,(unsigned)(MUSIC_CAPACITY*4));
        } else stb_vorbis_close(decoder);
    }
    return music(slot);
}

// One game-thread producer. The renderer consumes only the published prefix.
// Keep file I/O, decoding, seeking and allocation off the audio callback.
static void refill(Clip *c,bool loop,unsigned budget) {
    MusicBuffer *b=&c->buffer;
    bool retried=false;
    while (budget) {
        pthread_mutex_lock(&mux);
        unsigned tail=music_tail(b), room=music_room(b);
        bool done=b->rewind || (b->eof && !loop);
        pthread_mutex_unlock(&mux);
        if (done || !room) break;
        if (room>DECODE_BLOCK) room=DECODE_BLOCK;
        if (room>budget) room=budget;
        int n=stb_vorbis_get_samples_short_interleaved(c->stream,2,c->pcm+tail*2,room*2);
        if (n<=0 && loop && !retried && stb_vorbis_seek_start(c->stream)) {
            retried=true;
            continue;
        }
        pthread_mutex_lock(&mux);
        b->eof=n<=0;
        if (n>0) b->count+=(unsigned)n;
        pthread_mutex_unlock(&mux);
        if (n<=0) break;
        budget-=n;
        retried=false;
    }
}
void stsv_music_free(int64_t h) {
    int slot=0;
    CHANGE(h,slot=(int)(v->clip-clips));
    stsv_sound_free(slot);
}
void stsv_music_play(int64_t h) {
    Clip *c=NULL;
    bool loop=false,rewind=false;
    CHANGE(h,c=v->clip;loop=v->loop;rewind=c->buffer.rewind);
    if (c && c->stream) {
        if (rewind) {
            if (!stb_vorbis_seek_start(c->stream)) return;
            CHANGE(h,music_reset(&c->buffer));
        }
        refill(c,loop,RATE);
    }
    stsv_sound_resume(h);
}
void stsv_music_pause(int64_t h) {stsv_sound_pause(h);}
void stsv_music_stop(int64_t h) {
    CHANGE(h,v->active=false;v->pos=0;v->clip->buffer.rewind=true);
}
void stsv_music_update(int64_t h) {
    Clip *c=NULL;
    bool loop=false;
    CHANGE(h,if (v->active && v->clip->stream && v->clip->buffer.count<=MUSIC_CAPACITY-DECODE_BLOCK) {
        c=v->clip; loop=v->loop;
    });
    if (c) refill(c,loop,DECODE_BLOCK);
}
int32_t stsv_music_is_playing(int64_t h) {
    int playing=0;
    CHANGE(h,playing=v->active);
    return playing;
}
void stsv_music_set_volume(int64_t h,float volume) {stsv_sound_set_volume(h,volume);}
void stsv_music_set_looping(int64_t h,int32_t loop) {stsv_sound_set_looping(h,loop);}

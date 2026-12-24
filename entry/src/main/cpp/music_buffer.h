#pragma once
#include <stdbool.h>
#include <stdint.h>

// Offsets and lengths are stereo frames, not samples.
enum { MUSIC_CAPACITY=131072, DECODE_BLOCK=4096 };
typedef struct {
    unsigned head, count, position, duration;
    bool rewind, eof;
} MusicBuffer;

static inline unsigned music_tail(const MusicBuffer *b) {
    return (b->head+b->count)%MUSIC_CAPACITY;
}
static inline unsigned music_room(const MusicBuffer *b) {
    unsigned contiguous=MUSIC_CAPACITY-music_tail(b);
    unsigned free_frames=MUSIC_CAPACITY-b->count;
    return contiguous<free_frames ? contiguous:free_frames;
}
static inline bool music_complete(const MusicBuffer *b,bool loop) {
    return (!loop && b->position>=b->duration) || (b->eof && !b->count);
}
static inline void music_consume(MusicBuffer *b,bool loop) {
    b->head=(b->head+1)%MUSIC_CAPACITY;
    --b->count;
    if (++b->position==b->duration && loop) b->position=0;
}
static inline void music_reset(MusicBuffer *b) {
    unsigned duration=b->duration;
    *b=(MusicBuffer){.duration=duration};
}

#pragma once
#include <stdbool.h>
#include <stdint.h>

// One owner from DOWN to UP. Only successive motion samples can be merged.
typedef enum { IDLE, PRESS, DRAG, RELEASE, CANCEL } TouchPhase;
typedef struct { int x, y; TouchPhase phase; } Touch;
enum { CAPACITY = 64 };
typedef struct {
    Touch events[CAPACITY], current;
    unsigned first, count;
    int32_t owner;
    bool active;
} TouchQueue;

static inline int coordinate(float point, uint64_t extent, int pixels) {
    if (!(point > 0) || !extent || pixels < 1) return 0;
    double result = (double)point * pixels / extent;
    return result < pixels ? (int)result : pixels - 1;
}

static inline void cancel_touch(TouchQueue *q) {
    q->active = false;
    q->first = 0;
    q->count = 1;
    // Release outside every hit box. Never confirm the last hovered button.
    q->events[0] = (Touch){-32768, -32768, CANCEL};
}

static inline void enqueue_touch(TouchQueue *q, int32_t id, Touch t) {
    if (t.phase == CANCEL) { cancel_touch(q); return; }
    if (t.phase == PRESS) {
        if (q->active) return;
        q->owner = id;
        q->active = true;
    } else {
        if (!q->active || id != q->owner) return;
        if (t.phase == RELEASE) q->active = false;
    }
    unsigned next = (q->first + q->count) % CAPACITY;
    unsigned last = (next + CAPACITY - 1) % CAPACITY;
    if (t.phase == DRAG && q->count && q->events[last].phase == DRAG) {
        q->events[last] = t;
        return;
    }
    if (q->count == CAPACITY) { cancel_touch(q); return; }
    q->events[next] = t;
    q->count++;
}

// Fast swipes may arrive as DOWN, UP with no MOVE. Give the game a frame
// at the final drag point so its targeting and drop-zone state can catch up.
static inline void finish_touch(TouchQueue *q,int32_t id,Touch up,int threshold) {
    if (!q->active || id!=q->owner) return;
    Touch last=q->count ? q->events[(q->first+q->count-1)%CAPACITY] : q->current;
    int64_t dx=(int64_t)up.x-last.x, dy=(int64_t)up.y-last.y;
    if (dx*dx+dy*dy >= (int64_t)threshold*threshold)
        enqueue_touch(q,id,(Touch){up.x,up.y,DRAG});
    enqueue_touch(q,id,up);
}

static inline bool advance_touch(TouchQueue *q) {
    if (q->current.phase == CANCEL) q->current.phase = IDLE;
    if (q->count) {
        q->current = q->events[q->first];
        q->first = (q->first + 1) % CAPACITY;
        q->count--;
    }
    return q->current.phase == PRESS || q->current.phase == DRAG;
}

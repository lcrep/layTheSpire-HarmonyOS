#pragma once
#include <stdint.h>
#include <stdbool.h>

// Only reloadable file-backed sound effects enter this cache.
typedef struct {
    uint64_t bytes, last_use;
    bool pinned;
} SoundEntry;

static inline int oldest_idle(const SoundEntry *entries,int count) {
    int victim=0; // slot zero is reserved
    for (int i=1;i<count;i++) {
        if (!entries[i].bytes || entries[i].pinned) continue;
        if (!victim || entries[i].last_use<entries[victim].last_use) victim=i;
    }
    return victim;
}

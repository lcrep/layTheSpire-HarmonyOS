#include "../entry/src/main/cpp/touch.h"
#include "../entry/src/main/cpp/music_buffer.h"
#include "../entry/src/main/cpp/sound_cache.h"
#define CHECK(condition) do { if (!(condition)) return __LINE__; } while (0)

int main(void) {
    static SoundEntry cache[]={{0},{100,1,true},{50,4,false},{100,3,false},{0,2,false}};
    CHECK(oldest_idle(cache,5)==3);
    cache[3].last_use=5;
    CHECK(oldest_idle(cache,5)==2);
    cache[2].bytes=0;
    cache[3].pinned=true;
    CHECK(oldest_idle(cache,5)==0);
    cache[1].pinned=false;
    CHECK(oldest_idle(cache,5)==1);
    static TouchQueue q;
    CHECK(coordinate(1422,2844,2844)==1422);
    CHECK(coordinate(630,1260,720)==360);
    CHECK(coordinate(2844,2844,2844)==2843);
    CHECK(coordinate(-8,1920,1280)==0);
    enqueue_touch(&q, 3, (Touch){10,20,PRESS});
    enqueue_touch(&q, 7, (Touch){0,0,PRESS});
    enqueue_touch(&q, 7, (Touch){0,0,RELEASE});
    for(int i=0;i<150;i++) enqueue_touch(&q,3,(Touch){i,50,DRAG});
    enqueue_touch(&q,3,(Touch){160,60,RELEASE});
    CHECK(q.count==3);
    CHECK(advance_touch(&q) && q.current.x==10);
    CHECK(advance_touch(&q) && q.current.x==149);
    CHECK(!advance_touch(&q) && q.current.x==160 && q.current.y==60);
    CHECK(!advance_touch(&q));
    for(int i=0;i<100;i++) {
        enqueue_touch(&q,0,(Touch){i,2,PRESS});
        CHECK(advance_touch(&q) && advance_touch(&q));
        enqueue_touch(&q,0,(Touch){i,2,RELEASE});
        CHECK(!advance_touch(&q) && q.current.x==i);
    }
    enqueue_touch(&q,1,(Touch){12,6,PRESS});
    CHECK(advance_touch(&q));
    cancel_touch(&q);
    enqueue_touch(&q,1,(Touch){33,2,DRAG});
    CHECK(!advance_touch(&q) && q.current.phase==CANCEL && q.current.x<0 && q.count==0);
    CHECK(!advance_touch(&q) && q.current.phase==IDLE);
    enqueue_touch(&q,4,(Touch){50,800,PRESS});
    finish_touch(&q,5,(Touch){40,20,RELEASE},30);
    CHECK(q.count==1 && q.active);
    finish_touch(&q,4,(Touch){650,230,RELEASE},30);
    CHECK(advance_touch(&q) && q.current.y==800);
    CHECK(advance_touch(&q) && q.current.phase==DRAG && q.current.y==230);
    CHECK(!advance_touch(&q) && q.current.phase==RELEASE);
    enqueue_touch(&q,3,(Touch){300,90,PRESS});
    finish_touch(&q,3,(Touch){301,92,RELEASE},30);
    CHECK(q.count==2 && advance_touch(&q) && !advance_touch(&q));
    for(int i=0;i<=CAPACITY;i++) enqueue_touch(&q,1,(Touch){0,3,i%2 ? RELEASE : PRESS});
    CHECK(!advance_touch(&q) && !q.active && q.current.phase==CANCEL);
    MusicBuffer b={.head=MUSIC_CAPACITY-1,.duration=3};
    CHECK(music_room(&b)==1 && !music_complete(&b,false));
    b.count=3;
    music_consume(&b,false);
    CHECK(b.head==0 && music_tail(&b)==2 && b.count==2 && b.position==1);
    b.eof=true;
    CHECK(!music_complete(&b,false));
    music_consume(&b,false);
    music_consume(&b,false);
    CHECK(music_complete(&b,false));
    b.rewind=true;
    music_reset(&b);
    CHECK(!b.rewind && !b.eof && !b.count && !b.head && !b.position && b.duration==3);
    b.count=MUSIC_CAPACITY;
    CHECK(!music_room(&b));
    for (int i=0;i<6;i++) music_consume(&b,true);
    CHECK(!music_complete(&b,true) && b.position==0 && music_room(&b)==6);
    b.count=0;
    CHECK(!music_complete(&b,false));
    b.eof=true;
    CHECK(music_complete(&b,false));
    return 0;
}

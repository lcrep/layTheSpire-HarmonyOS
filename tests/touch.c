#include "../entry/src/main/cpp/touch.h"
#define CHECK(condition) do { if (!(condition)) return __LINE__; } while (0)

int main(void) {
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
    for(int i=0;i<=CAPACITY;i++) enqueue_touch(&q,1,(Touch){0,3,i%2 ? RELEASE : PRESS});
    CHECK(!advance_touch(&q) && !q.active && q.current.phase==CANCEL);
    return 0;
}

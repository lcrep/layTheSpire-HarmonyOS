#include "menu.h"
#include <stsvita_glue.h>
#include <ace/xcomponent/native_interface_xcomponent.h>
#include <native_window/external_window.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <pthread.h>
#include <string.h>
#include <unistd.h>
#include <errno.h>
#include <stdatomic.h>
#include <time.h>
#include <sys/resource.h>

extern int menu_start(int argc,char **argv);

static pthread_mutex_t lock=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t ready=PTHREAD_COND_INITIALIZER;
static NativeResourceManager *resources;
static char root[512];
static bool started;
enum { PREPARING=0, RUNNING=1, MISSING=-1, FAILED=-2, DONE=2 };
static atomic_int state;
static void *window;
static unsigned generation, attached;
static EGLDisplay display=EGL_NO_DISPLAY;
static EGLSurface surface=EGL_NO_SURFACE;
static EGLContext context=EGL_NO_CONTEXT;
static EGLConfig config;

int32_t menu_path_byte(int32_t i) {
    return i>=0 && i<sizeof(root) ? (unsigned char)root[i]:0;
}

#include "touch.h"
static TouchQueue touches;
static bool background;
static atomic_bool trim_requested;
int32_t sts_cancelled(void) { return touches.current.phase==CANCEL; }
int32_t sts_trim_requested(void) { return atomic_exchange(&trim_requested,false); }
static int view_width, view_height, game_width, game_height;

// Game layout and font atlases are initialized once per process.
int32_t sts_width(void) { return game_width; }
int32_t sts_height(void) { return game_height; }

static void touch(OH_NativeXComponent *c,void *w) {
    OH_NativeXComponent_TouchEvent e;
    if (OH_NativeXComponent_GetTouchEvent(c,w,&e)) return;
    TouchPhase phase;
    switch (e.type) {
        case OH_NATIVEXCOMPONENT_DOWN: phase=PRESS; break;
        case OH_NATIVEXCOMPONENT_MOVE: phase=DRAG; break;
        case OH_NATIVEXCOMPONENT_UP: phase=RELEASE; break;
        case OH_NATIVEXCOMPONENT_CANCEL: phase=CANCEL; break;
        default: return;
    }
    pthread_mutex_lock(&lock);
    if (!background && window==w && game_width && game_height) {
        Touch t={coordinate(e.x,view_width,game_width),
                 coordinate(e.y,view_height,game_height),phase};
        if (phase==RELEASE) finish_touch(&touches,e.id,t,game_height/36+1);
        else enqueue_touch(&touches,e.id,t);
    }
    pthread_mutex_unlock(&lock);
}
int32_t stsv_touch_count(void) {
    pthread_mutex_lock(&lock);
    bool down=advance_touch(&touches);
    pthread_mutex_unlock(&lock);
    return down;
}
int32_t stsv_touch_x(int32_t finger) {return touches.current.x;}
int32_t stsv_touch_y(int32_t finger) {return touches.current.y;}

static bool init_gl(void) {
    display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if(!eglInitialize(display,NULL,NULL)||!eglBindAPI(EGL_OPENGL_ES_API))return false;
    EGLint cfg[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
    EGLint ctx[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},n=0;
    if(!eglChooseConfig(display,cfg,&config,1,&n)||!n)return false;
    context=eglCreateContext(display,config,EGL_NO_CONTEXT,ctx);
    return context!=EGL_NO_CONTEXT;
}
static void detach(void) {
    if (surface) {
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        eglDestroySurface(display,surface);
        surface=EGL_NO_SURFACE;
    }
}
// Called only on the game thread, with lock held. Keep the context across surface changes.
static bool bind_surface(void) {
    if (surface && generation==attached) return true;
    detach();
    while (!window) pthread_cond_wait(&ready,&lock);
    int width=game_width ? game_width : view_width;
    int height=game_height ? game_height : view_height;
    if (OH_NativeWindow_NativeWindowHandleOpt(window,SET_BUFFER_GEOMETRY,width,height)) {
        LOG("Cannot set buffer geometry");
        return false;
    }
    surface=eglCreateWindowSurface(display,config,(EGLNativeWindowType)window,NULL);
    if (!surface || !eglMakeCurrent(display,surface,surface,context)) return false;
    attached=generation;
    eglSwapInterval(display,1);
    EGLint w=0,h=0;
    eglQuerySurface(display,surface,EGL_WIDTH,&w);
    eglQuerySurface(display,surface,EGL_HEIGHT,&h);
    if (w<=0 || h<=0 || (game_width && (w!=game_width || h!=game_height))) {
        LOG("Unexpected framebuffer %{public}d x %{public}d",w,h);
        detach();
        return false;
    }
    game_width=w;
    game_height=h;
    LOG("EGL size %{public}d x %{public}d",w,h);
    return true;
}
void stsv_set_vsync(int32_t enabled) {eglSwapInterval(display,enabled?1:0);}
// Rolling 600-frame histogram; ignore time spent waiting for a surface or resume.
static uint64_t prev_us;
static void sample_frame(void) {
    static unsigned buckets[251], samples, long_frames;
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC,&now);
    uint64_t us=(uint64_t)now.tv_sec*1000000 + now.tv_nsec/1000;
    uint64_t last=prev_us;
    prev_us=us;
    if (!last) return;
    unsigned ms=(unsigned)((us-last+500)/1000);
    ++buckets[ms<250 ? ms:250];
    if (ms>33) ++long_frames;
    if (++samples!=600) return;
    unsigned p50=0,p95=0;
    for(unsigned i=0,n=0;i<=250;i++) {
        if(n<300) p50=i;
        if(n<570) p95=i;
        n+=buckets[i];
    }
    struct rusage usage={0};
    getrusage(RUSAGE_SELF,&usage);
    LOG("[perf] frames=600 p50ms=%{public}u p95ms=%{public}u over33ms=%{public}u maxrss=%{public}ld",
        p50,p95,long_frames,(long)usage.ru_maxrss);
    samples=long_frames=0;
    memset(buckets,0,sizeof buckets);
}
void stsv_swap_buffers(void) {
    static unsigned frame;
    if (frame<5 || !(frame%600)) {
        LOG("frame=%{public}u glError=%{public}x",frame,glGetError());
    }
    ++frame;
    pthread_mutex_lock(&lock);
    if (background || !window || generation!=attached) prev_us=0;
    while (background || !window) pthread_cond_wait(&ready,&lock);
    bool bound=bind_surface();
    pthread_mutex_unlock(&lock);
    if (bound && eglSwapBuffers(display,surface)) {
        if (state==PREPARING) state=RUNNING;
        sample_frame();
    } else {
        LOG("swap error %{public}x",eglGetError());
        detach();
        usleep(50000);
    }
}

static void *run_game(void *arg) {
    bool ok=menu_assets(resources,root);
    OH_ResourceManager_ReleaseNativeResourceManager(resources);
    resources=NULL;
    if (!ok) {state=MISSING;LOG("Cannot install assets, errno=%{public}d",errno);return NULL;}
    pthread_mutex_lock(&lock);
    bool bound=init_gl() && bind_surface();
    pthread_mutex_unlock(&lock);
    if (!bound) {state=FAILED;LOG("EGL bind failed %{public}x",eglGetError());return NULL;}
    char *argv[]={"slaythespire",NULL};
    LOG("TeaVM C start");
    menu_start(1,argv);
    state=state==RUNNING ? DONE : FAILED;
    audio_release();
    LOG("TeaVM returned");
    detach();
    eglDestroyContext(display,context);
    return NULL;
}
static napi_value start(napi_env env,napi_callback_info info) {
    size_t argc=2,len=0;
    napi_value args[2],result;
    napi_get_undefined(env,&result);
    if (started || napi_get_cb_info(env,info,&argc,args,NULL,NULL)!=napi_ok || argc!=2) return result;
    if (napi_get_value_string_utf8(env,args[1],root,sizeof(root),&len)!=napi_ok ||
        !len || len>=sizeof(root)-1) return result;
    resources=OH_ResourceManager_InitNativeResourceManager(env,args[0]);
    if (!resources) {state=FAILED;LOG("Invalid resource manager");return result;}
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr,16*1024*1024);
    pthread_attr_setdetachstate(&attr,PTHREAD_CREATE_DETACHED);
    pthread_t tid;
    int rc=pthread_create(&tid,&attr,run_game,NULL);
    pthread_attr_destroy(&attr);
    started=rc==0;
    if (!started) {state=FAILED;OH_ResourceManager_ReleaseNativeResourceManager(resources);}
    LOG("Game thread rc=%{public}d dir=%{public}s",rc,root);
    return result;
}
static void created(OH_NativeXComponent *c,void *w) {
    uint64_t width=0,height=0;
    if (OH_NativeXComponent_GetXComponentSize(c,w,&width,&height) || !width || !height) return;
    pthread_mutex_lock(&lock);
    if (window) cancel_touch(&touches);
    view_width=(int)width;
    view_height=(int)height;
    window=w;
    ++generation;
    pthread_cond_broadcast(&ready);
    pthread_mutex_unlock(&lock);
    LOG("Surface %{public}d x %{public}d",(int)width,(int)height);
}
static void changed(OH_NativeXComponent *c,void *w) {created(c,w);}
static void destroyed(OH_NativeXComponent *c,void *w) {
    pthread_mutex_lock(&lock);
    if (w==window) {window=NULL;++generation;cancel_touch(&touches);}
    pthread_mutex_unlock(&lock);
}
static OH_NativeXComponent_Callback callbacks={created,changed,destroyed,touch};
static napi_value suspend_game(napi_env env,napi_callback_info info) {
    napi_value args[1],result;
    size_t argc=1;
    bool paused=false;
    napi_get_cb_info(env,info,&argc,args,NULL,NULL);
    if (argc && napi_get_value_bool(env,args[0],&paused)==napi_ok) {
        pthread_mutex_lock(&lock);
        if (background!=paused) {
            background=paused;
            if (paused) cancel_touch(&touches);
            else pthread_cond_broadcast(&ready);
            atomic_store(&trim_requested,true);
            audio_suspend(paused);
        }
        pthread_mutex_unlock(&lock);
    }
    napi_get_undefined(env,&result);
    return result;
}
static napi_value status(napi_env env,napi_callback_info info) {
    napi_value value;
    napi_create_int32(env,atomic_load(&state),&value);
    return value;
}
static napi_value init(napi_env env,napi_value exports) {
    napi_value nv;OH_NativeXComponent *c=NULL;
    napi_property_descriptor api={"start",NULL,start,NULL,NULL,NULL,napi_default,NULL};
    napi_define_properties(env,exports,1,&api);
    napi_property_descriptor visibility={"suspend",NULL,suspend_game,NULL,NULL,NULL,napi_default,NULL};
    napi_define_properties(env,exports,1,&visibility);
    napi_property_descriptor query={"status",NULL,status,NULL,NULL,NULL,napi_default,NULL};
    napi_define_properties(env,exports,1,&query);
    keyboard_register(env,exports);
    if (napi_get_named_property(env,exports,OH_NATIVE_XCOMPONENT_OBJ,&nv)==napi_ok &&
        napi_unwrap(env,nv,(void**)&c)==napi_ok && c) {
        int rc=OH_NativeXComponent_RegisterCallback(c,&callbacks);
        LOG("XComponent registered=%{public}d",rc);
    }
    return exports;
}
static napi_module mod={.nm_version=1,.nm_register_func=init,.nm_modname="slaythespire"};
__attribute__((constructor)) static void reg(void) {napi_module_register(&mod);}

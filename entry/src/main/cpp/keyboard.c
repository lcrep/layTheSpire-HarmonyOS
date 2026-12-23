#include "menu.h"
#include <stsvita_glue.h>
#include <pthread.h>
#include <string.h>
#include <uchar.h>

// The TeaVM thread polls the same API that normally fronts the platform keyboard.
static pthread_mutex_t guard=PTHREAD_MUTEX_INITIALIZER;
static enum { IDLE, REQUEST, EDITING, COMMITTED, CANCELLED } state;
static char16_t text[65];
static size_t length;
int32_t stsv_ime_open(void *title,void *initial,int32_t cap) {
    pthread_mutex_lock(&guard);
    length=0;
    while (length<64 && length<cap && ((char16_t *)initial)[length]) ++length;
    memcpy(text,initial,length*sizeof(char16_t));
    state=REQUEST;
    pthread_mutex_unlock(&guard);
    LOG("Keyboard requested");
    return 0;
}
int32_t stsv_ime_poll(void) {
    pthread_mutex_lock(&guard);
    int status=state==COMMITTED ? 1 : state==CANCELLED ? -1 : 0;
    if (status) state=IDLE;
    pthread_mutex_unlock(&guard);
    return status;
}
int32_t stsv_ime_result(void *out,int32_t cap) {
    pthread_mutex_lock(&guard);
    size_t n=length<cap ? length : cap;
    memcpy(out,text,n*sizeof(char16_t));
    pthread_mutex_unlock(&guard);
    return n;
}
int32_t stsv_ime_active(void) {
    pthread_mutex_lock(&guard);
    int ret=state==REQUEST || state==EDITING;
    pthread_mutex_unlock(&guard);
    return ret;
}
static napi_value request(napi_env env,napi_callback_info info) {
    napi_value result;
    napi_get_undefined(env,&result);
    pthread_mutex_lock(&guard);
    if (state==REQUEST) {
        napi_create_string_utf16(env,text,length,&result);
        state=EDITING;
    }
    pthread_mutex_unlock(&guard);
    return result;
}
static napi_value commit(napi_env env,napi_callback_info info) {
    size_t n=1;
    napi_value args[1],result;
    napi_get_undefined(env,&result);
    napi_get_cb_info(env,info,&n,args,NULL,NULL);
    pthread_mutex_lock(&guard);
    if (state==EDITING) {
        state=n && napi_get_value_string_utf16(env,args[0],text,65,&length)==napi_ok &&
            length ? COMMITTED : CANCELLED;
    }
    pthread_mutex_unlock(&guard);
    return result;
}
void keyboard_register(napi_env env,napi_value exports) {
    napi_property_descriptor api[]={
        {"nameRequest",NULL,request,NULL,NULL,NULL,napi_default,NULL},
        {"nameResult",NULL,commit,NULL,NULL,NULL,napi_default,NULL}};
    napi_define_properties(env,exports,2,api);
}

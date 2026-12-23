#include "menu.h"
#include <stsvita_glue.h>
#include <stsv_gl.h>
#include <string.h>
#include <time.h>

void menu_before_init(void) {}
void teavm_initFiber(void) {}
void teavm_interrupt(void) {}
void teavm_waitFor(int64_t ms) {
    if (ms<=0) return;
    struct timespec delay={ms/1000,(ms%1000)*1000000L};
    nanosleep(&delay,NULL);
}

// Route only the game's console through HiLog, leaving ArkUI's file descriptors alone.
void teavm_logchar(int32_t c) {
    static char line[1900];
    static size_t used;
    if (c!='\r' && c!='\n') line[used++]=(char)c;
    if (used && (c=='\n' || used==sizeof(line)-1)) {
        line[used]=0;
        LOG("%{public}s",line);
        used=0;
    }
}

void stsv_glShaderSource(int shader,const void *ptr) {
    const char *src=ptr;
    GLint type=0;
    glGetShaderiv(shader,GL_SHADER_TYPE,&type);
    const char *prefix=type==GL_FRAGMENT_SHADER && !strstr(src,"#version") ?
        "precision mediump float;\n":"";
    const char *parts[]={prefix,src};
    glShaderSource(shader,2,parts,NULL);
}

void stsv_gfx_init(void) {}
int32_t stsv_is_host_harness(void) {return 0;}
int32_t stsv_ctrl_buttons(void) {return 0;}
float stsv_ctrl_axis(int32_t axis) {return 0;}
int32_t stsv_rear_tap(void) {return 0;}


// Desktop atlases may specify a mipmap minification mode for magnification too.
// ES only accepts GL_NEAREST or GL_LINEAR for the latter.
extern void __real_glTexParameterf(GLenum target, GLenum name, GLfloat param);
void __wrap_glTexParameterf(GLenum target, GLenum name, GLfloat param) {
    if (name==GL_TEXTURE_MAG_FILTER) {
        if (param==GL_LINEAR_MIPMAP_NEAREST || param==GL_LINEAR_MIPMAP_LINEAR)
            param=GL_LINEAR;
        if (param==GL_NEAREST_MIPMAP_NEAREST || param==GL_NEAREST_MIPMAP_LINEAR)
            param=GL_NEAREST;
    }
    __real_glTexParameterf(target,name,param);
}

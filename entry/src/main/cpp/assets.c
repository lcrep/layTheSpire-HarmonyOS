#include "menu.h"
#include <rawfile/raw_file.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

// Raw resources may be compressed in the HAP. Read in bounded chunks on the game thread.
typedef struct { FILE *loose; RawFile *raw; } Input;
static bool read_all(Input *file, void *data, size_t size) {
    if (file->loose) return fread(data,1,size,file->loose)==size;
    while (size) {
        int got = OH_ResourceManager_ReadRawFile(file->raw, data, size);
        if (got<=0 || (size_t)got>size) return false;
        size-=got;
        data=(char *)data+got;
    }
    return true;
}

static bool ensure_dir(const char *path) {
    return mkdir(path,0700)==0 || errno==EEXIST;
}

static bool unpack(Input *file, const char *root) {
    char path[1024];
    uint32_t header, n, size;
    if (!read_all(file,&header,4) || header!=0x02340001) return false;
    int prefix=snprintf(path,sizeof(path),"%s/assets/",root);
    if (prefix<=0 || prefix>=sizeof(path)-1) return false;
    int count=0;
    while (read_all(file,&n,4)) {
        if (!n) {
            LOG("Extracted %{public}d files",count);
            return count==3412;
        }
        if (n>=sizeof(path)-prefix || !read_all(file,&size,4) ||
            !read_all(file,path+prefix,n)) return false;
        path[prefix+n]=0;
        char *name=path+prefix;
        if (strlen(name)!=n || name[0]=='/' || strstr(name,"..") || strchr(name,'\\')) return false;
        for(char *s=name; (s=strchr(s,'/')); ++s) {
            *s=0;
            if (!ensure_dir(path)) return false;
            *s='/';
        }
        FILE *out=fopen(path,"wb");
        if (!out) return false;
        char buf[65536];
        while (size) {
            size_t step=size>sizeof(buf)?sizeof(buf):size;
            if (!read_all(file,buf,step) || fwrite(buf,1,step,out)!=step) {
                fclose(out);
                return false;
            }
            size-=step;
        }
        if (fclose(out)) return false;
        count++;
    }
    return false;
}

bool menu_assets(NativeResourceManager *mgr,const char *dir) {
    char path[1024];
    if (!ensure_dir(dir)) return false;
    snprintf(path,sizeof(path),"%s/preferences",dir);
    if (!ensure_dir(path)) return false;
    snprintf(path,sizeof(path),"%s/preferences/STSGameplaySettings",dir);
    FILE *prefs=fopen(path,"wx");
    if (prefs) {
        fputs("{\"LANGUAGE\":\"ZHS\"}",prefs);
        fclose(prefs);
    }
    snprintf(path,sizeof(path),"%s/assets",dir);
    if (!ensure_dir(path)) return false;
    snprintf(path,sizeof(path),"%s/assets/.complete-66a83e62-v1",dir);
    if (!access(path,F_OK)) return true;
    LOG("Installing v2.3.4 assets");
    char blob[1024];
    snprintf(blob,sizeof(blob),"%s/desktop.bin",dir);
    Input file={.loose=fopen(blob,"rb")};
    if (!file.loose) file.raw=OH_ResourceManager_OpenRawFile(mgr,"desktop.bin");
    if (!file.loose && !file.raw) { LOG("Missing desktop.bin in filesDir");return false; }
    bool ok=unpack(&file,dir);
    if (file.loose) fclose(file.loose);
    if (file.raw) OH_ResourceManager_CloseRawFile(file.raw);
    if (!ok) return false;
    FILE *marker=fopen(path,"wb");
    return marker && fclose(marker)==0;
}

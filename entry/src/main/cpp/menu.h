#pragma once
#include <napi/native_api.h>
#include <hilog/log.h>
#include <rawfile/raw_file_manager.h>
#include <stdint.h>
#include <stdbool.h>
#define LOG(...) OH_LOG_Print(LOG_APP,LOG_INFO,0x1011,"StsHarmony",__VA_ARGS__)
bool menu_assets(NativeResourceManager *mgr,const char *dir);
void keyboard_register(napi_env env,napi_value exports);
void audio_release(void);
void audio_suspend(bool pause);

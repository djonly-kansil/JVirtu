#ifndef VA_LOG_H
#define VA_LOG_H

#include <android/log.h>

#define VA_LOG_TAG "VA++"

#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, VA_LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, VA_LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, VA_LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, VA_LOG_TAG, __VA_ARGS__)

#endif // VA_LOG_H

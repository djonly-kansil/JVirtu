#include <jni.h>
#include <string>

#include "io_hooks.h"
#include "io_redirect.h"
#include "runtime_bridge.h"
#include "va_log.h"

namespace {

constexpr const char* kNativeEngineClass = "com/lody/virtual/client/NativeEngine";

std::string jstring_to_std(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char* utf = env->GetStringUTFChars(value, nullptr);
    if (utf == nullptr) {
        return {};
    }
    std::string out(utf);
    env->ReleaseStringUTFChars(value, utf);
    return out;
}

void nativeLaunchEngine(JNIEnv* env,
                        jclass /*clazz*/,
                        jobjectArray methods,
                        jstring host_package_name,
                        jboolean is_art,
                        jint api_level,
                        jint camera_method_type) {
    va::runtime::launch_engine(env,
                               methods,
                               jstring_to_std(env, host_package_name),
                               is_art == JNI_TRUE,
                               static_cast<int>(api_level),
                               static_cast<int>(camera_method_type));
}

void nativeMark(JNIEnv* /*env*/, jclass /*clazz*/) {
    LOGD("nativeMark invoked (rules=%zu, ioEnabled=%d)",
         va::IORedirector::instance().rule_count(),
         va::IORedirector::instance().is_enabled() ? 1 : 0);
}

jstring nativeReverseRedirectedPath(JNIEnv* env, jclass /*clazz*/, jstring redirected_path) {
    if (redirected_path == nullptr) {
        return nullptr;
    }
    std::string input = jstring_to_std(env, redirected_path);
    std::string reversed = va::IORedirector::instance().reverse_redirect_path(input);
    return env->NewStringUTF(reversed.c_str());
}

jstring nativeGetRedirectedPath(JNIEnv* env, jclass /*clazz*/, jstring org_path) {
    if (org_path == nullptr) {
        return nullptr;
    }
    std::string input = jstring_to_std(env, org_path);
    std::string mapped = va::IORedirector::instance().redirect_path(input);
    return env->NewStringUTF(mapped.c_str());
}

void nativeIORedirect(JNIEnv* env, jclass /*clazz*/, jstring orig_path, jstring new_path) {
    std::string orig = jstring_to_std(env, orig_path);
    std::string target = jstring_to_std(env, new_path);
    if (orig.empty() || target.empty()) {
        return;
    }
    va::IORedirector::instance().add_redirect(orig, target);
}

void nativeIOWhitelist(JNIEnv* env, jclass /*clazz*/, jstring path) {
    std::string p = jstring_to_std(env, path);
    if (p.empty()) {
        return;
    }
    va::IORedirector::instance().add_whitelist(p);
}

void nativeIOForbid(JNIEnv* env, jclass /*clazz*/, jstring path) {
    std::string p = jstring_to_std(env, path);
    if (p.empty()) {
        return;
    }
    va::IORedirector::instance().add_forbid(p);
}

void nativeEnableIORedirect(JNIEnv* env,
                            jclass /*clazz*/,
                            jstring self_so_path,
                            jint api_level,
                            jint preview_api_level) {
    std::string so_path = jstring_to_std(env, self_so_path);
    va::runtime::update_io_api_levels(static_cast<int>(api_level),
                                      static_cast<int>(preview_api_level));
    int patched = va::hooks::install_io_hooks(so_path);
    LOGI("nativeEnableIORedirect complete (api=%d, preview=%d, patched=%d, so=%s)",
         static_cast<int>(api_level),
         static_cast<int>(preview_api_level),
         patched,
         so_path.c_str());
}

void disableJit(JNIEnv* /*env*/, jclass /*clazz*/, jint api_level) {
    va::runtime::try_disable_jit(static_cast<int>(api_level));
}

const JNINativeMethod kNativeMethods[] = {
    {"nativeLaunchEngine", "([Ljava/lang/Object;Ljava/lang/String;ZII)V",
     reinterpret_cast<void*>(&nativeLaunchEngine)},
    {"nativeMark", "()V",
     reinterpret_cast<void*>(&nativeMark)},
    {"nativeReverseRedirectedPath", "(Ljava/lang/String;)Ljava/lang/String;",
     reinterpret_cast<void*>(&nativeReverseRedirectedPath)},
    {"nativeGetRedirectedPath", "(Ljava/lang/String;)Ljava/lang/String;",
     reinterpret_cast<void*>(&nativeGetRedirectedPath)},
    {"nativeIORedirect", "(Ljava/lang/String;Ljava/lang/String;)V",
     reinterpret_cast<void*>(&nativeIORedirect)},
    {"nativeIOWhitelist", "(Ljava/lang/String;)V",
     reinterpret_cast<void*>(&nativeIOWhitelist)},
    {"nativeIOForbid", "(Ljava/lang/String;)V",
     reinterpret_cast<void*>(&nativeIOForbid)},
    {"nativeEnableIORedirect", "(Ljava/lang/String;II)V",
     reinterpret_cast<void*>(&nativeEnableIORedirect)},
    {"disableJit", "(I)V",
     reinterpret_cast<void*>(&disableJit)},
};

} // namespace

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    JNIEnv* env = nullptr;
    if (vm == nullptr || vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }

    jclass cls = env->FindClass(kNativeEngineClass);
    if (cls == nullptr) {
        LOGE("JNI_OnLoad: cannot find %s", kNativeEngineClass);
        return JNI_ERR;
    }

    constexpr jint kCount = static_cast<jint>(sizeof(kNativeMethods) / sizeof(kNativeMethods[0]));
    if (env->RegisterNatives(cls, kNativeMethods, kCount) != JNI_OK) {
        env->DeleteLocalRef(cls);
        LOGE("JNI_OnLoad: RegisterNatives failed for %s", kNativeEngineClass);
        return JNI_ERR;
    }
    env->DeleteLocalRef(cls);

    if (!va::runtime::init_runtime_bridge(env)) {
        LOGW("JNI_OnLoad: runtime bridge initialization incomplete");
    }

    LOGI("libva++.so loaded and %d native methods registered", static_cast<int>(kCount));
    return JNI_VERSION_1_6;
}

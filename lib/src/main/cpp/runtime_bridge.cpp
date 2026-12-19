#include "runtime_bridge.h"

#include <dlfcn.h>
#include <mutex>

#include "va_log.h"

namespace va::runtime {

namespace {

constexpr const char* kNativeEngineClass = "com/lody/virtual/client/NativeEngine";

std::mutex g_config_mutex;
EngineConfig g_config;

JavaVM* g_vm = nullptr;
jclass g_native_engine_cls = nullptr;
jmethodID g_on_kill_process = nullptr;
jmethodID g_on_get_calling_uid = nullptr;
jmethodID g_on_get_uid = nullptr;
jmethodID g_on_open_dex_file_native = nullptr;

thread_local bool g_in_callback = false;

class ScopedJniEnv {
public:
    ScopedJniEnv() : env_(nullptr), attached_(false) {
        if (g_vm == nullptr) {
            return;
        }
        jint status = g_vm->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_1_6);
        if (status == JNI_OK) {
            return;
        }
        if (status == JNI_EDETACHED) {
            JavaVMAttachArgs args;
            args.version = JNI_VERSION_1_6;
            args.name = "va-native-cb";
            args.group = nullptr;
            if (g_vm->AttachCurrentThread(&env_, &args) == JNI_OK) {
                attached_ = true;
            } else {
                env_ = nullptr;
            }
        }
    }

    ~ScopedJniEnv() {
        if (attached_ && g_vm != nullptr) {
            g_vm->DetachCurrentThread();
        }
    }

    JNIEnv* get() const { return env_; }

private:
    JNIEnv* env_;
    bool attached_;
};

class CallbackGuard {
public:
    CallbackGuard() : entered_(!g_in_callback) {
        if (entered_) {
            g_in_callback = true;
        }
    }
    ~CallbackGuard() {
        if (entered_) {
            g_in_callback = false;
        }
    }
    bool entered() const { return entered_; }

private:
    bool entered_;
};

void clear_pending_exception(JNIEnv* env, const char* context) {
    if (env->ExceptionCheck()) {
        LOGW("JNI exception in %s; clearing to keep host process alive", context);
        env->ExceptionClear();
    }
}

} // namespace

bool init_runtime_bridge(JNIEnv* env) {
    if (env == nullptr) {
        return false;
    }
    if (env->GetJavaVM(&g_vm) != JNI_OK || g_vm == nullptr) {
        LOGE("Failed to acquire JavaVM in init_runtime_bridge");
        return false;
    }

    jclass local_cls = env->FindClass(kNativeEngineClass);
    if (local_cls == nullptr) {
        clear_pending_exception(env, "FindClass(NativeEngine)");
        LOGE("Class not found: %s", kNativeEngineClass);
        return false;
    }

    if (g_native_engine_cls != nullptr) {
        env->DeleteGlobalRef(g_native_engine_cls);
        g_native_engine_cls = nullptr;
    }
    g_native_engine_cls = static_cast<jclass>(env->NewGlobalRef(local_cls));
    env->DeleteLocalRef(local_cls);

    if (g_native_engine_cls == nullptr) {
        LOGE("Failed to create global ref for NativeEngine");
        return false;
    }

    g_on_kill_process = env->GetStaticMethodID(g_native_engine_cls, "onKillProcess", "(II)V");
    clear_pending_exception(env, "GetStaticMethodID(onKillProcess)");

    g_on_get_calling_uid = env->GetStaticMethodID(g_native_engine_cls, "onGetCallingUid", "(I)I");
    clear_pending_exception(env, "GetStaticMethodID(onGetCallingUid)");

    g_on_get_uid = env->GetStaticMethodID(g_native_engine_cls, "onGetUid", "(I)I");
    clear_pending_exception(env, "GetStaticMethodID(onGetUid)");

    g_on_open_dex_file_native = env->GetStaticMethodID(
        g_native_engine_cls, "onOpenDexFileNative", "([Ljava/lang/String;)V");
    clear_pending_exception(env, "GetStaticMethodID(onOpenDexFileNative)");

    LOGI("Runtime bridge initialized (kill=%d, callingUid=%d, uid=%d, openDex=%d)",
         g_on_kill_process != nullptr ? 1 : 0,
         g_on_get_calling_uid != nullptr ? 1 : 0,
         g_on_get_uid != nullptr ? 1 : 0,
         g_on_open_dex_file_native != nullptr ? 1 : 0);
    return true;
}

void launch_engine(JNIEnv* env,
                   jobjectArray methods,
                   const std::string& host_package,
                   bool is_art,
                   int api_level,
                   int camera_method_type) {
    jsize method_count = (methods != nullptr) ? env->GetArrayLength(methods) : 0;

    {
        std::lock_guard<std::mutex> lock(g_config_mutex);
        g_config.host_package = host_package;
        g_config.is_art = is_art;
        g_config.api_level = api_level;
        g_config.camera_method_type = camera_method_type;
        g_config.launched = true;
    }

    LOGI("Engine launched: host=%s art=%d api=%d cameraType=%d methods=%d",
         host_package.c_str(),
         is_art ? 1 : 0,
         api_level,
         camera_method_type,
         static_cast<int>(method_count));
    LOGI("Note: OS/kernel Binder calling UID (sender_euid) and first-party GMS signature "
         "checks cannot be bypassed from non-root user-space; native engine enforces "
         "process-local I/O redirection, path isolation, and dlopen hook propagation.");
}

void update_io_api_levels(int api_level, int preview_api_level) {
    std::lock_guard<std::mutex> lock(g_config_mutex);
    g_config.api_level = api_level;
    g_config.preview_api_level = preview_api_level;
    g_config.io_enabled = true;
}

const EngineConfig& get_config() {
    return g_config;
}

void notify_kill_process(int pid, int signal) {
    if (g_native_engine_cls == nullptr || g_on_kill_process == nullptr) {
        return;
    }
    CallbackGuard guard;
    if (!guard.entered()) {
        return;
    }
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (env == nullptr) {
        return;
    }
    env->CallStaticVoidMethod(g_native_engine_cls, g_on_kill_process,
                              static_cast<jint>(pid), static_cast<jint>(signal));
    clear_pending_exception(env, "onKillProcess");
}

int query_virtual_calling_uid(int origin_uid) {
    if (g_native_engine_cls == nullptr || g_on_get_calling_uid == nullptr) {
        return origin_uid;
    }
    CallbackGuard guard;
    if (!guard.entered()) {
        return origin_uid;
    }
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (env == nullptr) {
        return origin_uid;
    }
    jint result = env->CallStaticIntMethod(
        g_native_engine_cls, g_on_get_calling_uid, static_cast<jint>(origin_uid));
    if (env->ExceptionCheck()) {
        clear_pending_exception(env, "onGetCallingUid");
        return origin_uid;
    }
    return static_cast<int>(result);
}

int query_virtual_uid(int uid) {
    if (g_native_engine_cls == nullptr || g_on_get_uid == nullptr) {
        return uid;
    }
    CallbackGuard guard;
    if (!guard.entered()) {
        return uid;
    }
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (env == nullptr) {
        return uid;
    }
    jint result = env->CallStaticIntMethod(
        g_native_engine_cls, g_on_get_uid, static_cast<jint>(uid));
    if (env->ExceptionCheck()) {
        clear_pending_exception(env, "onGetUid");
        return uid;
    }
    return static_cast<int>(result);
}

bool notify_open_dex_file_native(const std::string& dex_path, std::string& in_out_odex_path) {
    if (g_native_engine_cls == nullptr || g_on_open_dex_file_native == nullptr) {
        return false;
    }
    CallbackGuard guard;
    if (!guard.entered()) {
        return false;
    }
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (env == nullptr) {
        return false;
    }

    jclass string_cls = env->FindClass("java/lang/String");
    if (string_cls == nullptr) {
        clear_pending_exception(env, "FindClass(String)");
        return false;
    }

    jobjectArray params = env->NewObjectArray(2, string_cls, nullptr);
    env->DeleteLocalRef(string_cls);
    if (params == nullptr) {
        clear_pending_exception(env, "NewObjectArray");
        return false;
    }

    jstring j_dex = env->NewStringUTF(dex_path.c_str());
    env->SetObjectArrayElement(params, 0, j_dex);
    env->DeleteLocalRef(j_dex);

    if (!in_out_odex_path.empty()) {
        jstring j_odex = env->NewStringUTF(in_out_odex_path.c_str());
        env->SetObjectArrayElement(params, 1, j_odex);
        env->DeleteLocalRef(j_odex);
    }

    env->CallStaticVoidMethod(g_native_engine_cls, g_on_open_dex_file_native, params);
    bool updated = false;
    if (env->ExceptionCheck()) {
        clear_pending_exception(env, "onOpenDexFileNative");
    } else {
        auto j_out = static_cast<jstring>(env->GetObjectArrayElement(params, 1));
        if (j_out != nullptr) {
            const char* utf = env->GetStringUTFChars(j_out, nullptr);
            if (utf != nullptr) {
                std::string new_odex(utf);
                env->ReleaseStringUTFChars(j_out, utf);
                if (new_odex != in_out_odex_path) {
                    in_out_odex_path = std::move(new_odex);
                    updated = true;
                }
            }
            env->DeleteLocalRef(j_out);
        }
    }

    env->DeleteLocalRef(params);
    return updated;
}

void try_disable_jit(int api_level) {
    void* art_handle = dlopen("libart.so", RTLD_NOLOAD | RTLD_NOW);
    if (art_handle == nullptr) {
        LOGI("try_disable_jit(api=%d): libart.so not directly accessible in this linker namespace",
             api_level);
        return;
    }

    // Check presence of ART JIT symbol without mutating private ART C++ struct layouts
    // whose offsets vary across OEM builds and Android 10-15 APEX updates.
    void* jit_sym = dlsym(art_handle, "_ZN3art3jit3Jit14AddNativeClassEPNS_6ThreadEPNS_6mirror5ClassE");
    if (jit_sym == nullptr) {
        jit_sym = dlsym(art_handle, "art_quick_to_interpreter_bridge");
    }
    LOGI("try_disable_jit(api=%d): ART handle loaded (probe=%d); skipping unsafe private "
         "JIT struct patching to preserve stability on modern Android runtimes",
         api_level,
         jit_sym != nullptr ? 1 : 0);
    dlclose(art_handle);
}

} // namespace va::runtime

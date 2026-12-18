#include <algorithm>
#include <jni.h>
#include <string>
#include <vector>

#include "io_redirector.h"
#include "plt_hook.h"

namespace {

std::string jstringToStd(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

std::vector<std::string> jstringArrayToVector(JNIEnv* env, jobjectArray arr) {
    std::vector<std::string> result;
    if (arr == nullptr) return result;
    const jsize len = env->GetArrayLength(arr);
    result.reserve(static_cast<size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
        result.push_back(jstringToStd(env, item));
        if (item != nullptr) env->DeleteLocalRef(item);
    }
    return result;
}

const char* currentAbiName() {
#if defined(__aarch64__)
    return "arm64-v8a";
#elif defined(__arm__)
    return "armeabi-v7a";
#elif defined(__x86_64__)
    return "x86_64";
#elif defined(__i386__)
    return "x86";
#else
    return "unknown";
#endif
}

} // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) {
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeGetVersion(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return env->NewStringUTF("jvirtu-native/2.0-plt");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeGetAbi(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return env->NewStringUTF(currentAbiName());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeConfigureRules(
    JNIEnv* env,
    jobject /*thiz*/,
    jobjectArray protectedPrefixes,
    jobjectArray sourcePrefixes,
    jobjectArray targetPrefixes
) {
    auto guards = jstringArrayToVector(env, protectedPrefixes);
    auto sources = jstringArrayToVector(env, sourcePrefixes);
    auto targets = jstringArrayToVector(env, targetPrefixes);

    const size_t count = std::min(sources.size(), targets.size());
    std::vector<jvirtu::RedirectRule> rules;
    rules.reserve(count);
    for (size_t i = 0; i < count; ++i) {
        rules.push_back(jvirtu::RedirectRule{std::move(sources[i]), std::move(targets[i])});
    }

    jvirtu::IoRedirector::instance().configure(std::move(guards), std::move(rules));
    return static_cast<jint>(jvirtu::IoRedirector::instance().ruleCount());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeInstallIoHooks(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    auto result = jvirtu::PltHookEngine::instance().installIoHooks();
    return static_cast<jint>(result.hookedSlots);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeTranslatePath(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring inputPath
) {
    std::string input = jstringToStd(env, inputPath);
    std::string translated;
    if (!jvirtu::IoRedirector::instance().translate(input.c_str(), translated)) {
        return nullptr;
    }
    return env->NewStringUTF(translated.c_str());
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeGetHookStats(
    JNIEnv* env,
    jobject /*thiz*/
) {
    auto status = jvirtu::PltHookEngine::instance().status();
    jint values[3] = {
        status.installed ? 1 : 0,
        status.hookedSlots,
        static_cast<jint>(jvirtu::IoRedirector::instance().ruleCount()),
    };
    jintArray out = env->NewIntArray(3);
    if (out != nullptr) {
        env->SetIntArrayRegion(out, 0, 3, values);
    }
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_core_virtual_NativeIoBridge_nativeExemptHiddenApis(
    JNIEnv* env,
    jobject /*thiz*/
) {
    if (env == nullptr) return JNI_FALSE;

    jclass vmRuntimeClass = env->FindClass("dalvik/system/VMRuntime");
    if (vmRuntimeClass == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }

    jmethodID getRuntimeMethod = env->GetStaticMethodID(
        vmRuntimeClass,
        "getRuntime",
        "()Ldalvik/system/VMRuntime;"
    );
    if (getRuntimeMethod == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(vmRuntimeClass);
        return JNI_FALSE;
    }

    jobject runtime = env->CallStaticObjectMethod(vmRuntimeClass, getRuntimeMethod);
    if (runtime == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(vmRuntimeClass);
        return JNI_FALSE;
    }

    jmethodID setExemptionsMethod = env->GetMethodID(
        vmRuntimeClass,
        "setHiddenApiExemptions",
        "([Ljava/lang/String;)V"
    );
    if (setExemptionsMethod == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(runtime);
        env->DeleteLocalRef(vmRuntimeClass);
        return JNI_FALSE;
    }

    jclass stringClass = env->FindClass("java/lang/String");
    jstring prefixAll = env->NewStringUTF("L");
    jobjectArray exemptions = env->NewObjectArray(1, stringClass, prefixAll);
    if (exemptions == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        if (prefixAll != nullptr) env->DeleteLocalRef(prefixAll);
        if (stringClass != nullptr) env->DeleteLocalRef(stringClass);
        env->DeleteLocalRef(runtime);
        env->DeleteLocalRef(vmRuntimeClass);
        return JNI_FALSE;
    }

    env->CallVoidMethod(runtime, setExemptionsMethod, exemptions);
    const bool ok = !env->ExceptionCheck();
    if (!ok) {
        env->ExceptionClear();
    }

    env->DeleteLocalRef(exemptions);
    env->DeleteLocalRef(prefixAll);
    env->DeleteLocalRef(stringClass);
    env->DeleteLocalRef(runtime);
    env->DeleteLocalRef(vmRuntimeClass);
    return ok ? JNI_TRUE : JNI_FALSE;
}

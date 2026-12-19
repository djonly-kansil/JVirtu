#ifndef VA_RUNTIME_BRIDGE_H
#define VA_RUNTIME_BRIDGE_H

#include <jni.h>
#include <string>

namespace va::runtime {

struct EngineConfig {
    std::string host_package;
    bool is_art = true;
    int api_level = 0;
    int preview_api_level = 0;
    int camera_method_type = 0;
    bool launched = false;
    bool io_enabled = false;
};

/**
 * Initializes the JNI runtime bridge (caches JavaVM, NativeEngine class ref,
 * and static callback method IDs). Must be called from JNI_OnLoad.
 */
bool init_runtime_bridge(JNIEnv* env);

/**
 * Stores runtime engine configuration received from NativeEngine.nativeLaunchEngine
 * and verifies callback availability.
 */
void launch_engine(JNIEnv* env,
                   jobjectArray methods,
                   const std::string& host_package,
                   bool is_art,
                   int api_level,
                   int camera_method_type);

void update_io_api_levels(int api_level, int preview_api_level);

const EngineConfig& get_config();

/**
 * Invokes NativeEngine.onKillProcess(int pid, int signal) safely from any thread.
 */
void notify_kill_process(int pid, int signal);

/**
 * Invokes NativeEngine.onGetCallingUid(int originUid) safely from any thread.
 * Returns originUid if bridge is unavailable or an error occurs.
 */
int query_virtual_calling_uid(int origin_uid);

/**
 * Invokes NativeEngine.onGetUid(int uid) safely from any thread.
 * Returns uid if bridge is unavailable or an error occurs.
 */
int query_virtual_uid(int uid);

/**
 * Invokes NativeEngine.onOpenDexFileNative(String[] params) so Java can redirect
 * the output odex path when applicable.
 */
bool notify_open_dex_file_native(const std::string& dex_path, std::string& in_out_odex_path);

/**
 * Safely probes ART runtime state for JIT disabling without dereferencing
 * unstable private ART struct layouts across Android versions.
 */
void try_disable_jit(int api_level);

} // namespace va::runtime

#endif // VA_RUNTIME_BRIDGE_H

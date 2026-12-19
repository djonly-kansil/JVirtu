#ifndef VA_ELF_HOOK_H
#define VA_ELF_HOOK_H

#include <cstddef>
#include <string>

namespace va {

struct PltHookEntry {
    const char* symbol_name;
    void* replacement;
    void** original_out;
};

/**
 * Registers a list of PLT/GOT symbol hooks and applies them to all currently
 * loaded ELF shared objects (skipping libva++, linker, libc, and vdso).
 *
 * Returns the number of GOT slots patched on the initial pass.
 */
int register_and_install_plt_hooks(const std::string& self_so_path,
                                   const PltHookEntry* entries,
                                   size_t count);

/**
 * Re-applies registered PLT/GOT hooks to any newly loaded ELF objects
 * (called automatically after dlopen / android_dlopen_ext).
 */
int refresh_plt_hooks();

} // namespace va

#endif // VA_ELF_HOOK_H

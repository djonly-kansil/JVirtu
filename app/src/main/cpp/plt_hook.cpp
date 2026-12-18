#include "plt_hook.h"
#include "io_redirector.h"

#include <android/log.h>
#include <cerrno>
#include <cstdarg>
#include <cstring>
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <mutex>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_map>

#define LOG_TAG "JVirtuNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace jvirtu {

namespace {

#if defined(__LP64__)
using ElfEhdr = Elf64_Ehdr;
using ElfPhdr = Elf64_Phdr;
using ElfDyn = Elf64_Dyn;
using ElfSym = Elf64_Sym;
using ElfRel = Elf64_Rel;
using ElfRela = Elf64_Rela;
#define ELF_R_SYM(val) ELF64_R_SYM(val)
#else
using ElfEhdr = Elf32_Ehdr;
using ElfPhdr = Elf32_Phdr;
using ElfDyn = Elf32_Dyn;
using ElfSym = Elf32_Sym;
using ElfRel = Elf32_Rel;
using ElfRela = Elf32_Rela;
#define ELF_R_SYM(val) ELF32_R_SYM(val)
#endif

static std::mutex g_hookMutex;

// --- Hooked POSIX / libc I/O Wrappers ---

int hook_open(const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0
#ifdef O_TMPFILE
        || (flags & O_TMPFILE) == O_TMPFILE
#endif
    ) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }

    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;

    if ((flags & O_CREAT) != 0
#ifdef O_TMPFILE
        || (flags & O_TMPFILE) == O_TMPFILE
#endif
    ) {
        return open(target, flags, mode);
    }
    return open(target, flags);
}

int hook_openat(int dirfd, const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0
#ifdef O_TMPFILE
        || (flags & O_TMPFILE) == O_TMPFILE
#endif
    ) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }

    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;

    if ((flags & O_CREAT) != 0
#ifdef O_TMPFILE
        || (flags & O_TMPFILE) == O_TMPFILE
#endif
    ) {
        return openat(dirfd, target, flags, mode);
    }
    return openat(dirfd, target, flags);
}

int hook_access(const char* pathname, int mode) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return access(target, mode);
}

int hook_faccessat(int dirfd, const char* pathname, int mode, int flags) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return faccessat(dirfd, target, mode, flags);
}

int hook_fstatat(int dirfd, const char* pathname, struct stat* statbuf, int flags) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return fstatat(dirfd, target, statbuf, flags);
}

int hook_mkdir(const char* pathname, mode_t mode) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return mkdir(target, mode);
}

int hook_mkdirat(int dirfd, const char* pathname, mode_t mode) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return mkdirat(dirfd, target, mode);
}

int hook_unlink(const char* pathname) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return unlink(target);
}

int hook_unlinkat(int dirfd, const char* pathname, int flags) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return unlinkat(dirfd, target, flags);
}

int hook_rename(const char* oldpath, const char* newpath) {
    std::string redOld;
    std::string redNew;
    const char* targetOld = IoRedirector::instance().translate(oldpath, redOld)
        ? redOld.c_str()
        : oldpath;
    const char* targetNew = IoRedirector::instance().translate(newpath, redNew)
        ? redNew.c_str()
        : newpath;
    return rename(targetOld, targetNew);
}

int hook_renameat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath) {
    std::string redOld;
    std::string redNew;
    const char* targetOld = IoRedirector::instance().translate(oldpath, redOld)
        ? redOld.c_str()
        : oldpath;
    const char* targetNew = IoRedirector::instance().translate(newpath, redNew)
        ? redNew.c_str()
        : newpath;
    return renameat(olddirfd, targetOld, newdirfd, targetNew);
}

ssize_t hook_readlinkat(int dirfd, const char* pathname, char* buf, size_t bufsiz) {
    std::string redirected;
    const char* target = IoRedirector::instance().translate(pathname, redirected)
        ? redirected.c_str()
        : pathname;
    return readlinkat(dirfd, target, buf, bufsiz);
}

const std::unordered_map<std::string, void*>& hookSymbolTable() {
    static const std::unordered_map<std::string, void*> table = {
        {"open", reinterpret_cast<void*>(&hook_open)},
        {"open64", reinterpret_cast<void*>(&hook_open)},
        {"openat", reinterpret_cast<void*>(&hook_openat)},
        {"openat64", reinterpret_cast<void*>(&hook_openat)},
        {"__openat", reinterpret_cast<void*>(&hook_openat)},
        {"access", reinterpret_cast<void*>(&hook_access)},
        {"faccessat", reinterpret_cast<void*>(&hook_faccessat)},
        {"fstatat", reinterpret_cast<void*>(&hook_fstatat)},
        {"fstatat64", reinterpret_cast<void*>(&hook_fstatat)},
        {"mkdir", reinterpret_cast<void*>(&hook_mkdir)},
        {"mkdirat", reinterpret_cast<void*>(&hook_mkdirat)},
        {"unlink", reinterpret_cast<void*>(&hook_unlink)},
        {"unlinkat", reinterpret_cast<void*>(&hook_unlinkat)},
        {"rename", reinterpret_cast<void*>(&hook_rename)},
        {"renameat", reinterpret_cast<void*>(&hook_renameat)},
        {"readlinkat", reinterpret_cast<void*>(&hook_readlinkat)},
    };
    return table;
}

bool patchGotSlot(void** slotAddr, void* replacement) {
    if (slotAddr == nullptr || *slotAddr == replacement) {
        return false;
    }

    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return false;

    const uintptr_t addr = reinterpret_cast<uintptr_t>(slotAddr);
    const uintptr_t pageStart = addr & ~(static_cast<uintptr_t>(pageSize) - 1);

    if (mprotect(reinterpret_cast<void*>(pageStart), static_cast<size_t>(pageSize), PROT_READ | PROT_WRITE) != 0) {
        return false;
    }

    *slotAddr = replacement;
    __builtin___clear_cache(
        reinterpret_cast<char*>(slotAddr),
        reinterpret_cast<char*>(slotAddr) + sizeof(void*)
    );
    return true;
}

struct IterationContext {
    int patchedCount = 0;
};

int onSharedObjectVisited(struct dl_phdr_info* info, size_t /*size*/, void* data) {
    auto* ctx = static_cast<IterationContext*>(data);
    const char* libName = info->dlpi_name;
    if (libName == nullptr || libName[0] == '\0') {
        return 0;
    }

    // Never hook ourselves, linker, or vDSO to guarantee recursion safety.
    if (std::strstr(libName, "libjvirtu-native.so") != nullptr ||
        std::strstr(libName, "libc.so") != nullptr ||
        std::strstr(libName, "linker") != nullptr ||
        std::strstr(libName, "[vdso]") != nullptr) {
        return 0;
    }

    const ElfDyn* dyn = nullptr;
    for (Elf32_Half i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfDyn*>(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == nullptr) return 0;

    const char* strTab = nullptr;
    const ElfSym* symTab = nullptr;
    uintptr_t jmpRelAddr = 0;
    size_t jmpRelSize = 0;
    decltype(dyn->d_un.d_val) pltRelType = 0;

    for (; dyn->d_tag != DT_NULL; ++dyn) {
        switch (dyn->d_tag) {
            case DT_STRTAB:
                strTab = reinterpret_cast<const char*>(dyn->d_un.d_ptr);
                break;
            case DT_SYMTAB:
                symTab = reinterpret_cast<const ElfSym*>(dyn->d_un.d_ptr);
                break;
            case DT_JMPREL:
                jmpRelAddr = static_cast<uintptr_t>(dyn->d_un.d_ptr);
                break;
            case DT_PLTRELSZ:
                jmpRelSize = static_cast<size_t>(dyn->d_un.d_val);
                break;
            case DT_PLTREL:
                pltRelType = dyn->d_un.d_val;
                break;
            default:
                break;
        }
    }

    if (strTab == nullptr || symTab == nullptr || jmpRelAddr == 0 || jmpRelSize == 0) {
        return 0;
    }

    // Some Android ELF headers encode dynamic table pointers as relative offsets before relocation.
    const auto base = info->dlpi_addr;
    if (reinterpret_cast<uintptr_t>(strTab) < base) {
        strTab = reinterpret_cast<const char*>(base + reinterpret_cast<uintptr_t>(strTab));
    }
    if (reinterpret_cast<uintptr_t>(symTab) < base) {
        symTab = reinterpret_cast<const ElfSym*>(base + reinterpret_cast<uintptr_t>(symTab));
    }
    if (jmpRelAddr < base) {
        jmpRelAddr += base;
    }

    const auto& table = hookSymbolTable();

    if (pltRelType == DT_RELA) {
        const size_t count = jmpRelSize / sizeof(ElfRela);
        const auto* relas = reinterpret_cast<const ElfRela*>(jmpRelAddr);
        for (size_t i = 0; i < count; ++i) {
            const auto symIdx = ELF_R_SYM(relas[i].r_info);
            const char* symName = strTab + symTab[symIdx].st_name;
            auto it = table.find(symName);
            if (it != table.end()) {
                auto** slot = reinterpret_cast<void**>(base + relas[i].r_offset);
                if (patchGotSlot(slot, it->second)) {
                    ctx->patchedCount++;
                }
            }
        }
    } else if (pltRelType == DT_REL) {
        const size_t count = jmpRelSize / sizeof(ElfRel);
        const auto* rels = reinterpret_cast<const ElfRel*>(jmpRelAddr);
        for (size_t i = 0; i < count; ++i) {
            const auto symIdx = ELF_R_SYM(rels[i].r_info);
            const char* symName = strTab + symTab[symIdx].st_name;
            auto it = table.find(symName);
            if (it != table.end()) {
                auto** slot = reinterpret_cast<void**>(base + rels[i].r_offset);
                if (patchGotSlot(slot, it->second)) {
                    ctx->patchedCount++;
                }
            }
        }
    }

    return 0;
}

} // namespace

PltHookEngine& PltHookEngine::instance() {
    static PltHookEngine inst;
    return inst;
}

HookInstallResult PltHookEngine::installIoHooks() {
    std::lock_guard<std::mutex> lock(g_hookMutex);
    IterationContext ctx;
    dl_iterate_phdr(onSharedObjectVisited, &ctx);
    installed_ = true;
    hookedSlots_ += ctx.patchedCount;
    LOGI("PLT/GOT I/O hooks pass complete: newly patched=%d total=%d", ctx.patchedCount, hookedSlots_);
    return HookInstallResult{installed_, hookedSlots_};
}

HookInstallResult PltHookEngine::status() const {
    std::lock_guard<std::mutex> lock(g_hookMutex);
    return HookInstallResult{installed_, hookedSlots_};
}

} // namespace jvirtu

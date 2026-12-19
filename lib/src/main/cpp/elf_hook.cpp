#include "elf_hook.h"

#include "va_log.h"

#include <dlfcn.h>
#include <elf.h>
#include <link.h>
#include <pthread.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#if defined(__LP64__)
#define VA_R_SYM(info)  ELF64_R_SYM(info)
#define VA_R_TYPE(info) ELF64_R_TYPE(info)
#else
#define VA_R_SYM(info)  ELF32_R_SYM(info)
#define VA_R_TYPE(info) ELF32_R_TYPE(info)
#endif

namespace va {

namespace {

pthread_mutex_t g_hook_lock = PTHREAD_MUTEX_INITIALIZER;
std::string g_self_so_path;
uintptr_t g_self_base = 0;
std::vector<PltHookEntry> g_entries;

void self_marker_symbol() {}

bool ends_with(const std::string& s, const char* suffix) {
    size_t slen = std::strlen(suffix);
    if (s.size() < slen) {
        return false;
    }
    return s.compare(s.size() - slen, slen, suffix) == 0;
}

bool should_skip_object(const char* dlpi_name, uintptr_t base_addr) {
    if (base_addr == 0 || (g_self_base != 0 && base_addr == g_self_base)) {
        return true;
    }
    if (dlpi_name == nullptr || dlpi_name[0] == '\0') {
        return false;
    }
    std::string name(dlpi_name);
    if (!g_self_so_path.empty() && name == g_self_so_path) {
        return true;
    }
    // Skip dynamic linker, vdso, our own library, and core libc to avoid self-recursion.
    if (ends_with(name, "/libva++.so") || name == "libva++.so"
            || ends_with(name, "/linker") || ends_with(name, "/linker64")
            || ends_with(name, "/libc.so") || name == "libc.so"
            || ends_with(name, "/libdl.so") || name == "libdl.so"
            || name.find("vdso") != std::string::npos) {
        return true;
    }
    return false;
}

int get_memory_prot(uintptr_t addr) {
    FILE* fp = std::fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return PROT_READ;
    }
    char line[512];
    int prot = PROT_READ;
    while (std::fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long start = 0;
        unsigned long end = 0;
        char perms[8] = {0};
        if (std::sscanf(line, "%lx-%lx %4s", &start, &end, perms) == 3) {
            if (addr >= start && addr < end) {
                prot = 0;
                if (perms[0] == 'r') prot |= PROT_READ;
                if (perms[1] == 'w') prot |= PROT_WRITE;
                if (perms[2] == 'x') prot |= PROT_EXEC;
                break;
            }
        }
    }
    std::fclose(fp);
    return prot;
}

bool is_patchable_reloc_type(uintptr_t r_type) {
#if defined(__aarch64__)
    return r_type == R_AARCH64_JUMP_SLOT || r_type == R_AARCH64_GLOB_DAT;
#elif defined(__arm__)
    return r_type == R_ARM_JUMP_SLOT || r_type == R_ARM_GLOB_DAT;
#elif defined(__x86_64__)
    return r_type == R_X86_64_JUMP_SLOT || r_type == R_X86_64_GLOB_DAT;
#elif defined(__i386__)
    return r_type == R_386_JMP_SLOT || r_type == R_386_GLOB_DAT;
#else
    return false;
#endif
}

uintptr_t normalize_dyn_ptr(uintptr_t base_addr, uintptr_t raw_ptr) {
    if (raw_ptr == 0) {
        return 0;
    }
    return (raw_ptr < base_addr) ? (base_addr + raw_ptr) : raw_ptr;
}

bool patch_got_slot(void** slot, void* replacement, void** original_out) {
    if (slot == nullptr || replacement == nullptr) {
        return false;
    }
    void* current = __atomic_load_n(slot, __ATOMIC_RELAXED);
    if (current == replacement) {
        return false;
    }

    const long page_size_raw = sysconf(_SC_PAGESIZE);
    const uintptr_t page_size = page_size_raw > 0 ? static_cast<uintptr_t>(page_size_raw) : 4096;
    const uintptr_t slot_addr = reinterpret_cast<uintptr_t>(slot);
    const uintptr_t page_start = slot_addr & ~(page_size - 1);

    const int orig_prot = get_memory_prot(slot_addr);
    const bool need_mprotect = (orig_prot & PROT_WRITE) == 0;
    if (need_mprotect) {
        if (mprotect(reinterpret_cast<void*>(page_start), page_size,
                     orig_prot | PROT_READ | PROT_WRITE) != 0) {
            return false;
        }
    }

    if (original_out != nullptr && *original_out == nullptr && current != nullptr) {
        *original_out = current;
    }
    __atomic_store_n(slot, replacement, __ATOMIC_RELEASE);

    if (need_mprotect) {
        mprotect(reinterpret_cast<void*>(page_start), page_size, orig_prot);
    }
    return true;
}

template <typename RelType>
int patch_reloc_table(uintptr_t base_addr,
                      const RelType* relocs,
                      size_t reloc_bytes,
                      const ElfW(Sym)* symtab,
                      const char* strtab) {
    if (relocs == nullptr || reloc_bytes == 0 || symtab == nullptr || strtab == nullptr) {
        return 0;
    }
    int patched = 0;
    const size_t count = reloc_bytes / sizeof(RelType);
    for (size_t i = 0; i < count; ++i) {
        const auto r_type = VA_R_TYPE(relocs[i].r_info);
        if (!is_patchable_reloc_type(r_type)) {
            continue;
        }
        const auto sym_idx = VA_R_SYM(relocs[i].r_info);
        if (sym_idx == 0) {
            continue;
        }
        const ElfW(Sym)& sym = symtab[sym_idx];
        const char* sym_name = strtab + sym.st_name;
        if (sym_name == nullptr || sym_name[0] == '\0') {
            continue;
        }
        for (const auto& entry : g_entries) {
            if (std::strcmp(sym_name, entry.symbol_name) == 0) {
                void** slot = reinterpret_cast<void**>(base_addr + relocs[i].r_offset);
                if (patch_got_slot(slot, entry.replacement, entry.original_out)) {
                    ++patched;
                }
                break;
            }
        }
    }
    return patched;
}

int phdr_callback(struct dl_phdr_info* info, size_t size, void* data) {
    int* total_patched = static_cast<int*>(data);
    const uintptr_t base_addr = static_cast<uintptr_t>(info->dlpi_addr);
    if (should_skip_object(info->dlpi_name, base_addr)) {
        return 0;
    }

    const ElfW(Dyn)* dyn = nullptr;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const ElfW(Dyn)*>(base_addr + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == nullptr) {
        return 0;
    }

    uintptr_t symtab_ptr = 0;
    uintptr_t strtab_ptr = 0;
    uintptr_t jmprel_ptr = 0;
    size_t jmprel_sz = 0;
    int plt_rel_type = 0;
    uintptr_t rela_ptr = 0;
    size_t rela_sz = 0;
    uintptr_t rel_ptr = 0;
    size_t rel_sz = 0;

    for (; dyn->d_tag != DT_NULL; ++dyn) {
        switch (dyn->d_tag) {
            case DT_SYMTAB:
                symtab_ptr = dyn->d_un.d_ptr;
                break;
            case DT_STRTAB:
                strtab_ptr = dyn->d_un.d_ptr;
                break;
            case DT_JMPREL:
                jmprel_ptr = dyn->d_un.d_ptr;
                break;
            case DT_PLTRELSZ:
                jmprel_sz = static_cast<size_t>(dyn->d_un.d_val);
                break;
            case DT_PLTREL:
                plt_rel_type = static_cast<int>(dyn->d_un.d_val);
                break;
            case DT_RELA:
                rela_ptr = dyn->d_un.d_ptr;
                break;
            case DT_RELASZ:
                rela_sz = static_cast<size_t>(dyn->d_un.d_val);
                break;
            case DT_REL:
                rel_ptr = dyn->d_un.d_ptr;
                break;
            case DT_RELSZ:
                rel_sz = static_cast<size_t>(dyn->d_un.d_val);
                break;
            default:
                break;
        }
    }

    const ElfW(Sym)* symtab = reinterpret_cast<const ElfW(Sym)*>(normalize_dyn_ptr(base_addr, symtab_ptr));
    const char* strtab = reinterpret_cast<const char*>(normalize_dyn_ptr(base_addr, strtab_ptr));
    if (symtab == nullptr || strtab == nullptr) {
        return 0;
    }

    int patched = 0;
    if (jmprel_ptr != 0 && jmprel_sz > 0) {
        const uintptr_t table = normalize_dyn_ptr(base_addr, jmprel_ptr);
        if (plt_rel_type == DT_RELA) {
            patched += patch_reloc_table(base_addr, reinterpret_cast<const ElfW(Rela)*>(table),
                                         jmprel_sz, symtab, strtab);
        } else if (plt_rel_type == DT_REL) {
            patched += patch_reloc_table(base_addr, reinterpret_cast<const ElfW(Rel)*>(table),
                                         jmprel_sz, symtab, strtab);
        }
    }
    if (rela_ptr != 0 && rela_sz > 0) {
        patched += patch_reloc_table(base_addr,
                                     reinterpret_cast<const ElfW(Rela)*>(normalize_dyn_ptr(base_addr, rela_ptr)),
                                     rela_sz, symtab, strtab);
    }
    if (rel_ptr != 0 && rel_sz > 0) {
        patched += patch_reloc_table(base_addr,
                                     reinterpret_cast<const ElfW(Rel)*>(normalize_dyn_ptr(base_addr, rel_ptr)),
                                     rel_sz, symtab, strtab);
    }

    *total_patched += patched;
    return 0;
}

} // namespace

int register_and_install_plt_hooks(const std::string& self_so_path,
                                   const PltHookEntry* entries,
                                   size_t count) {
    pthread_mutex_lock(&g_hook_lock);
    g_self_so_path = self_so_path;

    Dl_info self_info{};
    if (dladdr(reinterpret_cast<const void*>(&self_marker_symbol), &self_info) != 0) {
        g_self_base = reinterpret_cast<uintptr_t>(self_info.dli_fbase);
    }

    g_entries.clear();
    g_entries.reserve(count);
    for (size_t i = 0; i < count; ++i) {
        g_entries.push_back(entries[i]);
    }

    int patched = 0;
    dl_iterate_phdr(phdr_callback, &patched);
    pthread_mutex_unlock(&g_hook_lock);

    LOGI("ELF PLT/GOT hooks installed (%zu symbols, %d GOT slots patched)", count, patched);
    return patched;
}

int refresh_plt_hooks() {
    pthread_mutex_lock(&g_hook_lock);
    if (g_entries.empty()) {
        pthread_mutex_unlock(&g_hook_lock);
        return 0;
    }
    int patched = 0;
    dl_iterate_phdr(phdr_callback, &patched);
    pthread_mutex_unlock(&g_hook_lock);
    if (patched > 0) {
        LOGD("ELF PLT/GOT hooks refreshed for newly loaded libs (%d slots patched)", patched);
    }
    return patched;
}

} // namespace va

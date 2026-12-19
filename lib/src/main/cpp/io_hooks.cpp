#include "io_hooks.h"

#include <android/dlext.h>
#include <cerrno>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <mutex>
#include <signal.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#include "elf_hook.h"
#include "io_redirect.h"
#include "path_utils.h"
#include "runtime_bridge.h"
#include "va_log.h"

namespace va::hooks {

namespace {

using fn_open_t = int (*)(const char*, int, ...);
using fn_openat_t = int (*)(int, const char*, int, ...);
using fn_creat_t = int (*)(const char*, mode_t);
using fn_fopen_t = FILE* (*)(const char*, const char*);
using fn_freopen_t = FILE* (*)(const char*, const char*, FILE*);
using fn_stat_t = int (*)(const char*, void*);
using fn_fstatat_t = int (*)(int, const char*, void*, int);
using fn_access_t = int (*)(const char*, int);
using fn_faccessat_t = int (*)(int, const char*, int, int);
using fn_statfs_t = int (*)(const char*, void*);
using fn_utimensat_t = int (*)(int, const char*, const struct timespec[2], int);
using fn_mkdir_t = int (*)(const char*, mode_t);
using fn_mkdirat_t = int (*)(int, const char*, mode_t);
using fn_rmdir_t = int (*)(const char*);
using fn_unlink_t = int (*)(const char*);
using fn_unlinkat_t = int (*)(int, const char*, int);
using fn_rename_t = int (*)(const char*, const char*);
using fn_renameat_t = int (*)(int, const char*, int, const char*);
using fn_renameat2_t = int (*)(int, const char*, int, const char*, unsigned int);
using fn_symlink_t = int (*)(const char*, const char*);
using fn_symlinkat_t = int (*)(const char*, int, const char*);
using fn_link_t = int (*)(const char*, const char*);
using fn_linkat_t = int (*)(int, const char*, int, const char*, int);
using fn_readlink_t = ssize_t (*)(const char*, char*, size_t);
using fn_readlinkat_t = ssize_t (*)(int, const char*, char*, size_t);
using fn_chmod_t = int (*)(const char*, mode_t);
using fn_fchmodat_t = int (*)(int, const char*, mode_t, int);
using fn_chown_t = int (*)(const char*, uid_t, gid_t);
using fn_fchownat_t = int (*)(int, const char*, uid_t, gid_t, int);
using fn_truncate_t = int (*)(const char*, off_t);
using fn_truncate64_t = int (*)(const char*, int64_t);
using fn_chdir_t = int (*)(const char*);
using fn_opendir_t = void* (*)(const char*);
using fn_getcwd_t = char* (*)(char*, size_t);
using fn_dlopen_t = void* (*)(const char*, int);
using fn_android_dlopen_ext_t = void* (*)(const char*, int, const android_dlextinfo*);
using fn_kill_t = int (*)(pid_t, int);

fn_open_t g_orig_open = nullptr;
fn_open_t g_orig_open64 = nullptr;
fn_openat_t g_orig_openat = nullptr;
fn_openat_t g_orig_openat64 = nullptr;
fn_creat_t g_orig_creat = nullptr;
fn_creat_t g_orig_creat64 = nullptr;
fn_fopen_t g_orig_fopen = nullptr;
fn_freopen_t g_orig_freopen = nullptr;
fn_stat_t g_orig_stat = nullptr;
fn_stat_t g_orig_lstat = nullptr;
fn_fstatat_t g_orig_fstatat = nullptr;
fn_fstatat_t g_orig_fstatat64 = nullptr;
fn_access_t g_orig_access = nullptr;
fn_faccessat_t g_orig_faccessat = nullptr;
fn_statfs_t g_orig_statfs = nullptr;
fn_statfs_t g_orig_statfs64 = nullptr;
fn_statfs_t g_orig_statvfs = nullptr;
fn_utimensat_t g_orig_utimensat = nullptr;
fn_mkdir_t g_orig_mkdir = nullptr;
fn_mkdirat_t g_orig_mkdirat = nullptr;
fn_rmdir_t g_orig_rmdir = nullptr;
fn_unlink_t g_orig_unlink = nullptr;
fn_unlinkat_t g_orig_unlinkat = nullptr;
fn_rename_t g_orig_rename = nullptr;
fn_renameat_t g_orig_renameat = nullptr;
fn_renameat2_t g_orig_renameat2 = nullptr;
fn_symlink_t g_orig_symlink = nullptr;
fn_symlinkat_t g_orig_symlinkat = nullptr;
fn_link_t g_orig_link = nullptr;
fn_linkat_t g_orig_linkat = nullptr;
fn_readlink_t g_orig_readlink = nullptr;
fn_readlinkat_t g_orig_readlinkat = nullptr;
fn_chmod_t g_orig_chmod = nullptr;
fn_fchmodat_t g_orig_fchmodat = nullptr;
fn_chown_t g_orig_chown = nullptr;
fn_fchownat_t g_orig_fchownat = nullptr;
fn_chown_t g_orig_lchown = nullptr;
fn_truncate_t g_orig_truncate = nullptr;
fn_truncate64_t g_orig_truncate64 = nullptr;
fn_chdir_t g_orig_chdir = nullptr;
fn_opendir_t g_orig_opendir = nullptr;
fn_getcwd_t g_orig_getcwd = nullptr;
fn_dlopen_t g_orig_dlopen = nullptr;
fn_android_dlopen_ext_t g_orig_android_dlopen_ext = nullptr;
fn_kill_t g_orig_kill = nullptr;

std::mutex g_install_mutex;
bool g_installed = false;

inline bool open_flags_take_mode(int flags) {
    if ((flags & O_CREAT) != 0) {
        return true;
    }
#ifdef O_TMPFILE
    if ((flags & O_TMPFILE) == O_TMPFILE) {
        return true;
    }
#endif
    return false;
}

inline RedirectResult eval_path(const char* raw_path, std::string& out_path) {
    if (raw_path == nullptr || raw_path[0] == '\0') {
        return RedirectResult::PASSTHROUGH;
    }
    if (!IORedirector::instance().is_enabled()) {
        return RedirectResult::PASSTHROUGH;
    }
    std::string input = (raw_path[0] == '/')
        ? std::string(raw_path)
        : resolve_at_path(AT_FDCWD, raw_path, g_orig_readlink, g_orig_getcwd);
    return IORedirector::instance().evaluate(input, out_path);
}

inline RedirectResult eval_at_path(int dirfd, const char* raw_path, std::string& out_path) {
    if (raw_path == nullptr || raw_path[0] == '\0') {
        return RedirectResult::PASSTHROUGH;
    }
    if (!IORedirector::instance().is_enabled()) {
        return RedirectResult::PASSTHROUGH;
    }
    std::string resolved = resolve_at_path(dirfd, raw_path, g_orig_readlink, g_orig_getcwd);
    return IORedirector::instance().evaluate(resolved, out_path);
}

inline const char* choose_path(RedirectResult res, const char* orig, const std::string& mapped) {
    return (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED)
        ? mapped.c_str()
        : orig;
}

ssize_t rewrite_readlink_result(ssize_t len, char* buf, size_t bufsiz) {
    if (len <= 0 || buf == nullptr || bufsiz == 0) {
        return len;
    }
    std::string raw_target(buf, static_cast<size_t>(len));
    std::string virtual_target = IORedirector::instance().reverse_redirect_path(raw_target);
    if (virtual_target == raw_target) {
        return len;
    }
    size_t copy_len = virtual_target.size() < bufsiz ? virtual_target.size() : bufsiz;
    std::memcpy(buf, virtual_target.data(), copy_len);
    return static_cast<ssize_t>(copy_len);
}

int va_hook_open(const char* pathname, int flags, ...) {
    bool has_mode = open_flags_take_mode(flags);
    mode_t mode = 0;
    if (has_mode) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }

    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return has_mode ? g_orig_open(pathname, flags, mode) : g_orig_open(pathname, flags);
    }

    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    const char* target = choose_path(res, pathname, mapped);
    return has_mode ? g_orig_open(target, flags, mode) : g_orig_open(target, flags);
}

int va_hook_open64(const char* pathname, int flags, ...) {
    bool has_mode = open_flags_take_mode(flags);
    mode_t mode = 0;
    if (has_mode) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }

    fn_open_t fn = g_orig_open64 != nullptr ? g_orig_open64 : g_orig_open;
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return has_mode ? fn(pathname, flags, mode) : fn(pathname, flags);
    }

    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    const char* target = choose_path(res, pathname, mapped);
    return has_mode ? fn(target, flags, mode) : fn(target, flags);
}

int va_hook_openat(int dirfd, const char* pathname, int flags, ...) {
    bool has_mode = open_flags_take_mode(flags);
    mode_t mode = 0;
    if (has_mode) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }

    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return has_mode ? g_orig_openat(dirfd, pathname, flags, mode)
                        : g_orig_openat(dirfd, pathname, flags);
    }

    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return has_mode ? g_orig_openat(AT_FDCWD, mapped.c_str(), flags, mode)
                        : g_orig_openat(AT_FDCWD, mapped.c_str(), flags);
    }
    return has_mode ? g_orig_openat(dirfd, pathname, flags, mode)
                    : g_orig_openat(dirfd, pathname, flags);
}

int va_hook_openat64(int dirfd, const char* pathname, int flags, ...) {
    bool has_mode = open_flags_take_mode(flags);
    mode_t mode = 0;
    if (has_mode) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }

    fn_openat_t fn = g_orig_openat64 != nullptr ? g_orig_openat64 : g_orig_openat;
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return has_mode ? fn(dirfd, pathname, flags, mode) : fn(dirfd, pathname, flags);
    }

    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return has_mode ? fn(AT_FDCWD, mapped.c_str(), flags, mode)
                        : fn(AT_FDCWD, mapped.c_str(), flags);
    }
    return has_mode ? fn(dirfd, pathname, flags, mode) : fn(dirfd, pathname, flags);
}

int va_hook_creat(const char* pathname, mode_t mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_creat(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_creat(choose_path(res, pathname, mapped), mode);
}

int va_hook_creat64(const char* pathname, mode_t mode) {
    fn_creat_t fn = g_orig_creat64 != nullptr ? g_orig_creat64 : g_orig_creat;
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return fn(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return fn(choose_path(res, pathname, mapped), mode);
}

FILE* va_hook_fopen(const char* pathname, const char* mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_fopen(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return nullptr;
    }
    return g_orig_fopen(choose_path(res, pathname, mapped), mode);
}

FILE* va_hook_freopen(const char* pathname, const char* mode, FILE* stream) {
    HookGuard guard;
    if (!guard.entered() || pathname == nullptr || !IORedirector::instance().is_enabled()) {
        return g_orig_freopen(pathname, mode, stream);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return nullptr;
    }
    return g_orig_freopen(choose_path(res, pathname, mapped), mode, stream);
}

int va_hook_stat(const char* pathname, void* statbuf) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_stat(pathname, statbuf);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_stat(choose_path(res, pathname, mapped), statbuf);
}

int va_hook_lstat(const char* pathname, void* statbuf) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_lstat(pathname, statbuf);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_lstat(choose_path(res, pathname, mapped), statbuf);
}

int va_hook_fstatat(int dirfd, const char* pathname, void* statbuf, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_fstatat(dirfd, pathname, statbuf, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_fstatat(AT_FDCWD, mapped.c_str(), statbuf, flags);
    }
    return g_orig_fstatat(dirfd, pathname, statbuf, flags);
}

int va_hook_fstatat64(int dirfd, const char* pathname, void* statbuf, int flags) {
    fn_fstatat_t fn = g_orig_fstatat64 != nullptr ? g_orig_fstatat64 : g_orig_fstatat;
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return fn(dirfd, pathname, statbuf, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return fn(AT_FDCWD, mapped.c_str(), statbuf, flags);
    }
    return fn(dirfd, pathname, statbuf, flags);
}

int va_hook_access(const char* pathname, int mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_access(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_access(choose_path(res, pathname, mapped), mode);
}

int va_hook_faccessat(int dirfd, const char* pathname, int mode, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_faccessat(dirfd, pathname, mode, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_faccessat(AT_FDCWD, mapped.c_str(), mode, flags);
    }
    return g_orig_faccessat(dirfd, pathname, mode, flags);
}

int va_hook_statfs(const char* pathname, void* buf) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_statfs(pathname, buf);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_statfs(choose_path(res, pathname, mapped), buf);
}

int va_hook_statfs64(const char* pathname, void* buf) {
    fn_statfs_t fn = g_orig_statfs64 != nullptr ? g_orig_statfs64 : g_orig_statfs;
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return fn(pathname, buf);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return fn(choose_path(res, pathname, mapped), buf);
}

int va_hook_statvfs(const char* pathname, void* buf) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_statvfs(pathname, buf);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_statvfs(choose_path(res, pathname, mapped), buf);
}

int va_hook_utimensat(int dirfd, const char* pathname, const struct timespec times[2], int flags) {
    HookGuard guard;
    if (!guard.entered() || pathname == nullptr || !IORedirector::instance().is_enabled()) {
        return g_orig_utimensat(dirfd, pathname, times, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_utimensat(AT_FDCWD, mapped.c_str(), times, flags);
    }
    return g_orig_utimensat(dirfd, pathname, times, flags);
}

int va_hook_mkdir(const char* pathname, mode_t mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_mkdir(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_mkdir(choose_path(res, pathname, mapped), mode);
}

int va_hook_mkdirat(int dirfd, const char* pathname, mode_t mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_mkdirat(dirfd, pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_mkdirat(AT_FDCWD, mapped.c_str(), mode);
    }
    return g_orig_mkdirat(dirfd, pathname, mode);
}

int va_hook_rmdir(const char* pathname) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_rmdir(pathname);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_rmdir(choose_path(res, pathname, mapped));
}

int va_hook_unlink(const char* pathname) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_unlink(pathname);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_unlink(choose_path(res, pathname, mapped));
}

int va_hook_unlinkat(int dirfd, const char* pathname, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_unlinkat(dirfd, pathname, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_unlinkat(AT_FDCWD, mapped.c_str(), flags);
    }
    return g_orig_unlinkat(dirfd, pathname, flags);
}

int va_hook_rename(const char* oldpath, const char* newpath) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_rename(oldpath, newpath);
    }
    std::string mapped_old, mapped_new;
    RedirectResult res_old = eval_path(oldpath, mapped_old);
    RedirectResult res_new = eval_path(newpath, mapped_new);
    if (res_old == RedirectResult::FORBIDDEN || res_new == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_rename(choose_path(res_old, oldpath, mapped_old),
                         choose_path(res_new, newpath, mapped_new));
}

int va_hook_renameat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_renameat(olddirfd, oldpath, newdirfd, newpath);
    }
    std::string mapped_old, mapped_new;
    RedirectResult res_old = eval_at_path(olddirfd, oldpath, mapped_old);
    RedirectResult res_new = eval_at_path(newdirfd, newpath, mapped_new);
    if (res_old == RedirectResult::FORBIDDEN || res_new == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    int o_fd = (res_old == RedirectResult::REDIRECTED || res_old == RedirectResult::WHITELISTED)
        ? AT_FDCWD : olddirfd;
    int n_fd = (res_new == RedirectResult::REDIRECTED || res_new == RedirectResult::WHITELISTED)
        ? AT_FDCWD : newdirfd;
    return g_orig_renameat(o_fd, choose_path(res_old, oldpath, mapped_old),
                           n_fd, choose_path(res_new, newpath, mapped_new));
}

int va_hook_renameat2(int olddirfd, const char* oldpath,
                      int newdirfd, const char* newpath, unsigned int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_renameat2(olddirfd, oldpath, newdirfd, newpath, flags);
    }
    std::string mapped_old, mapped_new;
    RedirectResult res_old = eval_at_path(olddirfd, oldpath, mapped_old);
    RedirectResult res_new = eval_at_path(newdirfd, newpath, mapped_new);
    if (res_old == RedirectResult::FORBIDDEN || res_new == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    int o_fd = (res_old == RedirectResult::REDIRECTED || res_old == RedirectResult::WHITELISTED)
        ? AT_FDCWD : olddirfd;
    int n_fd = (res_new == RedirectResult::REDIRECTED || res_new == RedirectResult::WHITELISTED)
        ? AT_FDCWD : newdirfd;
    return g_orig_renameat2(o_fd, choose_path(res_old, oldpath, mapped_old),
                            n_fd, choose_path(res_new, newpath, mapped_new), flags);
}

int va_hook_symlink(const char* target, const char* linkpath) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_symlink(target, linkpath);
    }
    std::string mapped_target, mapped_link;
    RedirectResult res_target = eval_path(target, mapped_target);
    RedirectResult res_link = eval_path(linkpath, mapped_link);
    if (res_target == RedirectResult::FORBIDDEN || res_link == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_symlink(choose_path(res_target, target, mapped_target),
                          choose_path(res_link, linkpath, mapped_link));
}

int va_hook_symlinkat(const char* target, int newdirfd, const char* linkpath) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_symlinkat(target, newdirfd, linkpath);
    }
    std::string mapped_target, mapped_link;
    RedirectResult res_target = eval_path(target, mapped_target);
    RedirectResult res_link = eval_at_path(newdirfd, linkpath, mapped_link);
    if (res_target == RedirectResult::FORBIDDEN || res_link == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    int l_fd = (res_link == RedirectResult::REDIRECTED || res_link == RedirectResult::WHITELISTED)
        ? AT_FDCWD : newdirfd;
    return g_orig_symlinkat(choose_path(res_target, target, mapped_target),
                            l_fd, choose_path(res_link, linkpath, mapped_link));
}

int va_hook_link(const char* oldpath, const char* newpath) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_link(oldpath, newpath);
    }
    std::string mapped_old, mapped_new;
    RedirectResult res_old = eval_path(oldpath, mapped_old);
    RedirectResult res_new = eval_path(newpath, mapped_new);
    if (res_old == RedirectResult::FORBIDDEN || res_new == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_link(choose_path(res_old, oldpath, mapped_old),
                       choose_path(res_new, newpath, mapped_new));
}

int va_hook_linkat(int olddirfd, const char* oldpath,
                   int newdirfd, const char* newpath, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_linkat(olddirfd, oldpath, newdirfd, newpath, flags);
    }
    std::string mapped_old, mapped_new;
    RedirectResult res_old = eval_at_path(olddirfd, oldpath, mapped_old);
    RedirectResult res_new = eval_at_path(newdirfd, newpath, mapped_new);
    if (res_old == RedirectResult::FORBIDDEN || res_new == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    int o_fd = (res_old == RedirectResult::REDIRECTED || res_old == RedirectResult::WHITELISTED)
        ? AT_FDCWD : olddirfd;
    int n_fd = (res_new == RedirectResult::REDIRECTED || res_new == RedirectResult::WHITELISTED)
        ? AT_FDCWD : newdirfd;
    return g_orig_linkat(o_fd, choose_path(res_old, oldpath, mapped_old),
                         n_fd, choose_path(res_new, newpath, mapped_new), flags);
}

ssize_t va_hook_readlink(const char* pathname, char* buf, size_t bufsiz) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_readlink(pathname, buf, bufsiz);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    ssize_t n = g_orig_readlink(choose_path(res, pathname, mapped), buf, bufsiz);
    if (n <= 0) {
        return n;
    }
    int saved_errno = errno;
    ssize_t rewritten = rewrite_readlink_result(n, buf, bufsiz);
    errno = saved_errno;
    return rewritten;
}

ssize_t va_hook_readlinkat(int dirfd, const char* pathname, char* buf, size_t bufsiz) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_readlinkat(dirfd, pathname, buf, bufsiz);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    int fd = (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED)
        ? AT_FDCWD : dirfd;
    ssize_t n = g_orig_readlinkat(fd, choose_path(res, pathname, mapped), buf, bufsiz);
    if (n <= 0) {
        return n;
    }
    int saved_errno = errno;
    ssize_t rewritten = rewrite_readlink_result(n, buf, bufsiz);
    errno = saved_errno;
    return rewritten;
}

int va_hook_chmod(const char* pathname, mode_t mode) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_chmod(pathname, mode);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_chmod(choose_path(res, pathname, mapped), mode);
}

int va_hook_fchmodat(int dirfd, const char* pathname, mode_t mode, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_fchmodat(dirfd, pathname, mode, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_fchmodat(AT_FDCWD, mapped.c_str(), mode, flags);
    }
    return g_orig_fchmodat(dirfd, pathname, mode, flags);
}

int va_hook_chown(const char* pathname, uid_t owner, gid_t group) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_chown(pathname, owner, group);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_chown(choose_path(res, pathname, mapped), owner, group);
}

int va_hook_fchownat(int dirfd, const char* pathname, uid_t owner, gid_t group, int flags) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_fchownat(dirfd, pathname, owner, group, flags);
    }
    std::string mapped;
    RedirectResult res = eval_at_path(dirfd, pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return g_orig_fchownat(AT_FDCWD, mapped.c_str(), owner, group, flags);
    }
    return g_orig_fchownat(dirfd, pathname, owner, group, flags);
}

int va_hook_lchown(const char* pathname, uid_t owner, gid_t group) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_lchown(pathname, owner, group);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_lchown(choose_path(res, pathname, mapped), owner, group);
}

int va_hook_truncate(const char* pathname, off_t length) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_truncate(pathname, length);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_truncate(choose_path(res, pathname, mapped), length);
}

int va_hook_truncate64(const char* pathname, int64_t length) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_truncate64(pathname, length);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_truncate64(choose_path(res, pathname, mapped), length);
}

int va_hook_chdir(const char* pathname) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_chdir(pathname);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return -1;
    }
    return g_orig_chdir(choose_path(res, pathname, mapped));
}

void* va_hook_opendir(const char* pathname) {
    HookGuard guard;
    if (!guard.entered() || !IORedirector::instance().is_enabled()) {
        return g_orig_opendir(pathname);
    }
    std::string mapped;
    RedirectResult res = eval_path(pathname, mapped);
    if (res == RedirectResult::FORBIDDEN) {
        errno = EACCES;
        return nullptr;
    }
    return g_orig_opendir(choose_path(res, pathname, mapped));
}

void* va_hook_dlopen(const char* filename, int flags) {
    HookGuard guard;
    if (!guard.entered()) {
        return g_orig_dlopen(filename, flags);
    }

    const char* target = filename;
    std::string mapped;
    if (filename != nullptr && filename[0] == '/' && IORedirector::instance().is_enabled()) {
        RedirectResult res = eval_path(filename, mapped);
        if (res == RedirectResult::FORBIDDEN) {
            LOGW("dlopen blocked by forbid rule: %s", filename);
            return nullptr;
        }
        target = choose_path(res, filename, mapped);
    }

    void* handle = g_orig_dlopen(target, flags);
    if (handle != nullptr) {
        refresh_plt_hooks();
    }
    return handle;
}

void* va_hook_android_dlopen_ext(const char* filename,
                                 int flags,
                                 const android_dlextinfo* extinfo) {
    HookGuard guard;
    if (!guard.entered()) {
        return g_orig_android_dlopen_ext(filename, flags, extinfo);
    }

    const char* target = filename;
    std::string mapped;
    if (filename != nullptr && filename[0] == '/' && IORedirector::instance().is_enabled()) {
        RedirectResult res = eval_path(filename, mapped);
        if (res == RedirectResult::FORBIDDEN) {
            LOGW("android_dlopen_ext blocked by forbid rule: %s", filename);
            return nullptr;
        }
        target = choose_path(res, filename, mapped);
    }

    void* handle = g_orig_android_dlopen_ext(target, flags, extinfo);
    if (handle != nullptr) {
        refresh_plt_hooks();
    }
    return handle;
}

int va_hook_kill(pid_t pid, int sig) {
    HookGuard guard;
    if (guard.entered() && (pid == getpid() || sig == SIGKILL || sig == SIGTERM || sig == SIGABRT)) {
        runtime::notify_kill_process(static_cast<int>(pid), sig);
    }
    return g_orig_kill(pid, sig);
}

template <typename FnPtr>
void resolve_symbol(void* handle, const char* name, FnPtr& out) {
    void* sym = dlsym(handle, name);
    if (sym == nullptr) {
        sym = dlsym(RTLD_NEXT, name);
    }
    if (sym == nullptr) {
        sym = dlsym(RTLD_DEFAULT, name);
    }
    out = reinterpret_cast<FnPtr>(sym);
}

} // namespace

int install_io_hooks(const std::string& self_so_path) {
    std::lock_guard<std::mutex> lock(g_install_mutex);
    if (g_installed) {
        int added = refresh_plt_hooks();
        LOGI("I/O hooks already installed; refreshed %d GOT slots", added);
        return added;
    }

    // Resolve original libc and libdl symbols BEFORE patching any GOT slot.
    void* libc = dlopen("libc.so", RTLD_NOW | RTLD_NOLOAD);
    if (libc == nullptr) {
        libc = RTLD_DEFAULT;
    }
    void* libdl = dlopen("libdl.so", RTLD_NOW | RTLD_NOLOAD);
    if (libdl == nullptr) {
        libdl = RTLD_DEFAULT;
    }

    resolve_symbol(libc, "open", g_orig_open);
    resolve_symbol(libc, "open64", g_orig_open64);
    resolve_symbol(libc, "openat", g_orig_openat);
    resolve_symbol(libc, "openat64", g_orig_openat64);
    resolve_symbol(libc, "creat", g_orig_creat);
    resolve_symbol(libc, "creat64", g_orig_creat64);
    resolve_symbol(libc, "fopen", g_orig_fopen);
    resolve_symbol(libc, "freopen", g_orig_freopen);
    resolve_symbol(libc, "stat", g_orig_stat);
    resolve_symbol(libc, "lstat", g_orig_lstat);
    resolve_symbol(libc, "fstatat", g_orig_fstatat);
    resolve_symbol(libc, "fstatat64", g_orig_fstatat64);
    resolve_symbol(libc, "access", g_orig_access);
    resolve_symbol(libc, "faccessat", g_orig_faccessat);
    resolve_symbol(libc, "statfs", g_orig_statfs);
    resolve_symbol(libc, "statfs64", g_orig_statfs64);
    resolve_symbol(libc, "statvfs", g_orig_statvfs);
    resolve_symbol(libc, "utimensat", g_orig_utimensat);
    resolve_symbol(libc, "mkdir", g_orig_mkdir);
    resolve_symbol(libc, "mkdirat", g_orig_mkdirat);
    resolve_symbol(libc, "rmdir", g_orig_rmdir);
    resolve_symbol(libc, "unlink", g_orig_unlink);
    resolve_symbol(libc, "unlinkat", g_orig_unlinkat);
    resolve_symbol(libc, "rename", g_orig_rename);
    resolve_symbol(libc, "renameat", g_orig_renameat);
    resolve_symbol(libc, "renameat2", g_orig_renameat2);
    resolve_symbol(libc, "symlink", g_orig_symlink);
    resolve_symbol(libc, "symlinkat", g_orig_symlinkat);
    resolve_symbol(libc, "link", g_orig_link);
    resolve_symbol(libc, "linkat", g_orig_linkat);
    resolve_symbol(libc, "readlink", g_orig_readlink);
    resolve_symbol(libc, "readlinkat", g_orig_readlinkat);
    resolve_symbol(libc, "chmod", g_orig_chmod);
    resolve_symbol(libc, "fchmodat", g_orig_fchmodat);
    resolve_symbol(libc, "chown", g_orig_chown);
    resolve_symbol(libc, "fchownat", g_orig_fchownat);
    resolve_symbol(libc, "lchown", g_orig_lchown);
    resolve_symbol(libc, "truncate", g_orig_truncate);
    resolve_symbol(libc, "truncate64", g_orig_truncate64);
    resolve_symbol(libc, "chdir", g_orig_chdir);
    resolve_symbol(libc, "opendir", g_orig_opendir);
    resolve_symbol(libc, "getcwd", g_orig_getcwd);
    resolve_symbol(libc, "kill", g_orig_kill);

    resolve_symbol(libdl, "dlopen", g_orig_dlopen);
    resolve_symbol(libdl, "android_dlopen_ext", g_orig_android_dlopen_ext);

    if (libc != RTLD_DEFAULT) {
        dlclose(libc);
    }
    if (libdl != RTLD_DEFAULT) {
        dlclose(libdl);
    }

    PltHookEntry entries[48];
    size_t n = 0;
    auto push = [&](const char* sym, void* rep, auto& orig_ptr) {
        if (orig_ptr != nullptr) {
            entries[n++] = {sym, rep, nullptr};
        }
    };

    push("open", reinterpret_cast<void*>(&va_hook_open), g_orig_open);
    push("open64", reinterpret_cast<void*>(&va_hook_open64), g_orig_open64);
    push("openat", reinterpret_cast<void*>(&va_hook_openat), g_orig_openat);
    push("openat64", reinterpret_cast<void*>(&va_hook_openat64), g_orig_openat64);
    push("creat", reinterpret_cast<void*>(&va_hook_creat), g_orig_creat);
    push("creat64", reinterpret_cast<void*>(&va_hook_creat64), g_orig_creat64);
    push("fopen", reinterpret_cast<void*>(&va_hook_fopen), g_orig_fopen);
    push("freopen", reinterpret_cast<void*>(&va_hook_freopen), g_orig_freopen);
    push("stat", reinterpret_cast<void*>(&va_hook_stat), g_orig_stat);
    push("lstat", reinterpret_cast<void*>(&va_hook_lstat), g_orig_lstat);
    push("fstatat", reinterpret_cast<void*>(&va_hook_fstatat), g_orig_fstatat);
    push("fstatat64", reinterpret_cast<void*>(&va_hook_fstatat64), g_orig_fstatat64);
    push("access", reinterpret_cast<void*>(&va_hook_access), g_orig_access);
    push("faccessat", reinterpret_cast<void*>(&va_hook_faccessat), g_orig_faccessat);
    push("statfs", reinterpret_cast<void*>(&va_hook_statfs), g_orig_statfs);
    push("statfs64", reinterpret_cast<void*>(&va_hook_statfs64), g_orig_statfs64);
    push("statvfs", reinterpret_cast<void*>(&va_hook_statvfs), g_orig_statvfs);
    push("utimensat", reinterpret_cast<void*>(&va_hook_utimensat), g_orig_utimensat);
    push("mkdir", reinterpret_cast<void*>(&va_hook_mkdir), g_orig_mkdir);
    push("mkdirat", reinterpret_cast<void*>(&va_hook_mkdirat), g_orig_mkdirat);
    push("rmdir", reinterpret_cast<void*>(&va_hook_rmdir), g_orig_rmdir);
    push("unlink", reinterpret_cast<void*>(&va_hook_unlink), g_orig_unlink);
    push("unlinkat", reinterpret_cast<void*>(&va_hook_unlinkat), g_orig_unlinkat);
    push("rename", reinterpret_cast<void*>(&va_hook_rename), g_orig_rename);
    push("renameat", reinterpret_cast<void*>(&va_hook_renameat), g_orig_renameat);
    push("renameat2", reinterpret_cast<void*>(&va_hook_renameat2), g_orig_renameat2);
    push("symlink", reinterpret_cast<void*>(&va_hook_symlink), g_orig_symlink);
    push("symlinkat", reinterpret_cast<void*>(&va_hook_symlinkat), g_orig_symlinkat);
    push("link", reinterpret_cast<void*>(&va_hook_link), g_orig_link);
    push("linkat", reinterpret_cast<void*>(&va_hook_linkat), g_orig_linkat);
    push("readlink", reinterpret_cast<void*>(&va_hook_readlink), g_orig_readlink);
    push("readlinkat", reinterpret_cast<void*>(&va_hook_readlinkat), g_orig_readlinkat);
    push("chmod", reinterpret_cast<void*>(&va_hook_chmod), g_orig_chmod);
    push("fchmodat", reinterpret_cast<void*>(&va_hook_fchmodat), g_orig_fchmodat);
    push("chown", reinterpret_cast<void*>(&va_hook_chown), g_orig_chown);
    push("fchownat", reinterpret_cast<void*>(&va_hook_fchownat), g_orig_fchownat);
    push("lchown", reinterpret_cast<void*>(&va_hook_lchown), g_orig_lchown);
    push("truncate", reinterpret_cast<void*>(&va_hook_truncate), g_orig_truncate);
    push("truncate64", reinterpret_cast<void*>(&va_hook_truncate64), g_orig_truncate64);
    push("chdir", reinterpret_cast<void*>(&va_hook_chdir), g_orig_chdir);
    push("opendir", reinterpret_cast<void*>(&va_hook_opendir), g_orig_opendir);
    push("dlopen", reinterpret_cast<void*>(&va_hook_dlopen), g_orig_dlopen);
    push("android_dlopen_ext", reinterpret_cast<void*>(&va_hook_android_dlopen_ext), g_orig_android_dlopen_ext);
    push("kill", reinterpret_cast<void*>(&va_hook_kill), g_orig_kill);

    int patched = register_and_install_plt_hooks(self_so_path, entries, n);
    IORedirector::instance().set_enabled(true);
    g_installed = true;

    LOGI("Installed %zu I/O & runtime hook symbols (%d GOT slots patched, rules=%zu)",
         n, patched, IORedirector::instance().rule_count());
    return patched;
}

} // namespace va::hooks

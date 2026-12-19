#ifndef VA_PATH_UTILS_H
#define VA_PATH_UTILS_H

#include <cstddef>
#include <sys/types.h>
#include <string>

namespace va {

/**
 * Lexically normalizes a POSIX path (collapses duplicate slashes, resolves "."
 * and "..") without issuing filesystem syscalls so it is safe to call from
 * inside libc I/O hooks.
 */
std::string normalize_path(const std::string& path);

/**
 * Resolves a possibly-relative path against {@code dirfd} (or AT_FDCWD).
 * Uses raw /proc/self/fd/<fd> readlink via syscall-safe helper pointer when
 * needed so hooked readlink is bypassed.
 */
std::string resolve_at_path(int dirfd, const char* path,
                            ssize_t (*raw_readlink)(const char*, char*, size_t),
                            char* (*raw_getcwd)(char*, size_t));

/**
 * Returns true if {@code path} matches {@code prefix} on a path-segment boundary
 * (e.g. "/data/data/pkg" matches "/data/data/pkg" and "/data/data/pkg/files",
 * but NOT "/data/data/pkg2").
 */
bool path_starts_with_boundary(const std::string& path, const std::string& prefix);

/**
 * Ensures a path is normalized with no trailing slash except for root "/".
 */
std::string strip_trailing_slash(const std::string& path);

/**
 * Ensures a directory prefix ends with a single '/'.
 */
std::string ensure_trailing_slash(const std::string& path);

} // namespace va

#endif // VA_PATH_UTILS_H

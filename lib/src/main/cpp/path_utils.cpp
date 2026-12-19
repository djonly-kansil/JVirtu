#include "path_utils.h"

#include <fcntl.h>
#include <linux/limits.h>
#include <cstdio>
#include <cstring>
#include <vector>

namespace va {

std::string normalize_path(const std::string& input) {
    if (input.empty()) {
        return "";
    }

    const bool absolute = (input[0] == '/');
    std::vector<std::string> parts;
    parts.reserve(16);

    size_t i = 0;
    const size_t n = input.size();
    while (i < n) {
        while (i < n && input[i] == '/') {
            ++i;
        }
        if (i >= n) {
            break;
        }
        size_t start = i;
        while (i < n && input[i] != '/') {
            ++i;
        }
        std::string segment = input.substr(start, i - start);
        if (segment == ".") {
            continue;
        }
        if (segment == "..") {
            if (!parts.empty() && parts.back() != "..") {
                parts.pop_back();
            } else if (!absolute) {
                parts.push_back("..");
            }
            continue;
        }
        parts.push_back(std::move(segment));
    }

    std::string result;
    if (absolute) {
        result.push_back('/');
    }
    for (size_t idx = 0; idx < parts.size(); ++idx) {
        if (idx > 0) {
            result.push_back('/');
        }
        result += parts[idx];
    }
    if (result.empty()) {
        return absolute ? "/" : ".";
    }
    return result;
}

std::string resolve_at_path(int dirfd, const char* path,
                            ssize_t (*raw_readlink)(const char*, char*, size_t),
                            char* (*raw_getcwd)(char*, size_t)) {
    if (path == nullptr || path[0] == '\0') {
        return "";
    }
    if (path[0] == '/') {
        return normalize_path(path);
    }

    std::string base;
    if (dirfd == AT_FDCWD) {
        if (raw_getcwd != nullptr) {
            char cwd[PATH_MAX];
            if (raw_getcwd(cwd, sizeof(cwd)) != nullptr) {
                base = cwd;
            }
        }
    } else if (dirfd >= 0 && raw_readlink != nullptr) {
        char proc_fd[64];
        std::snprintf(proc_fd, sizeof(proc_fd), "/proc/self/fd/%d", dirfd);
        char target[PATH_MAX];
        ssize_t len = raw_readlink(proc_fd, target, sizeof(target) - 1);
        if (len > 0) {
            target[len] = '\0';
            base.assign(target, static_cast<size_t>(len));
        }
    }

    if (base.empty()) {
        return normalize_path(path);
    }
    if (base.back() != '/') {
        base.push_back('/');
    }
    base += path;
    return normalize_path(base);
}

bool path_starts_with_boundary(const std::string& path, const std::string& prefix) {
    if (prefix.empty() || path.size() < prefix.size()) {
        return false;
    }
    if (prefix == "/") {
        return !path.empty() && path[0] == '/';
    }
    if (path.compare(0, prefix.size(), prefix) != 0) {
        return false;
    }
    if (path.size() == prefix.size()) {
        return true;
    }
    if (prefix.back() == '/') {
        return true;
    }
    return path[prefix.size()] == '/';
}

std::string strip_trailing_slash(const std::string& path) {
    std::string out = normalize_path(path);
    while (out.size() > 1 && out.back() == '/') {
        out.pop_back();
    }
    return out;
}

std::string ensure_trailing_slash(const std::string& path) {
    std::string out = normalize_path(path);
    if (!out.empty() && out.back() != '/') {
        out.push_back('/');
    }
    return out;
}

} // namespace va

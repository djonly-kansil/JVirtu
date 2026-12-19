#include "io_redirect.h"

#include "path_utils.h"
#include "va_log.h"

#include <algorithm>

namespace va {

namespace {
thread_local bool t_in_hook = false;

bool match_rule_prefix(const std::string& path, const RedirectRule& rule) {
    if (rule.is_directory) {
        std::string dir_no_slash = strip_trailing_slash(rule.orig);
        return path_starts_with_boundary(path, dir_no_slash);
    }
    return path == rule.orig;
}

bool match_rule_target(const std::string& path, const RedirectRule& rule) {
    if (rule.is_directory) {
        std::string target_no_slash = strip_trailing_slash(rule.target);
        return path_starts_with_boundary(path, target_no_slash);
    }
    return path == rule.target;
}

std::string replace_prefix(const std::string& path, const std::string& old_prefix,
                           const std::string& new_prefix) {
    std::string old_clean = strip_trailing_slash(old_prefix);
    std::string new_clean = strip_trailing_slash(new_prefix);
    if (path.size() == old_clean.size()) {
        return new_clean;
    }
    std::string suffix = path.substr(old_clean.size());
    if (new_clean == "/") {
        return suffix.empty() ? "/" : suffix;
    }
    if (!suffix.empty() && suffix[0] != '/') {
        return new_clean + "/" + suffix;
    }
    return new_clean + suffix;
}

} // namespace

IORedirector::IORedirector() : enabled_(false) {
    pthread_rwlock_init(&lock_, nullptr);
}

IORedirector::~IORedirector() {
    pthread_rwlock_destroy(&lock_);
}

IORedirector& IORedirector::instance() {
    static IORedirector s_instance;
    return s_instance;
}

void IORedirector::add_redirect(const std::string& orig_path, const std::string& new_path) {
    if (orig_path.empty() || new_path.empty()) {
        return;
    }
    const bool is_dir = (orig_path.back() == '/');
    std::string norm_orig = strip_trailing_slash(orig_path);
    std::string norm_target = strip_trailing_slash(new_path);
    if (norm_orig.empty() || norm_target.empty() || norm_orig == norm_target) {
        return;
    }

    pthread_rwlock_wrlock(&lock_);
    for (auto& rule : redirects_) {
        if (rule.orig == norm_orig && rule.is_directory == is_dir) {
            rule.target = norm_target;
            pthread_rwlock_unlock(&lock_);
            LOGD("IO redirect updated: %s -> %s (dir=%d)",
                 norm_orig.c_str(), norm_target.c_str(), is_dir ? 1 : 0);
            return;
        }
    }
    redirects_.push_back(RedirectRule{norm_orig, norm_target, is_dir});
    // Longest prefix first so more specific paths (e.g. /data/data/pkg/lib) win.
    std::sort(redirects_.begin(), redirects_.end(),
              [](const RedirectRule& a, const RedirectRule& b) {
                  if (a.orig.size() != b.orig.size()) {
                      return a.orig.size() > b.orig.size();
                  }
                  return a.is_directory < b.is_directory;
              });
    pthread_rwlock_unlock(&lock_);
    LOGD("IO redirect added: %s -> %s (dir=%d)",
         norm_orig.c_str(), norm_target.c_str(), is_dir ? 1 : 0);
}

void IORedirector::add_whitelist(const std::string& path) {
    if (path.empty()) {
        return;
    }
    std::string norm = strip_trailing_slash(path);
    pthread_rwlock_wrlock(&lock_);
    if (std::find(whitelists_.begin(), whitelists_.end(), norm) == whitelists_.end()) {
        whitelists_.push_back(std::move(norm));
        std::sort(whitelists_.begin(), whitelists_.end(),
                  [](const std::string& a, const std::string& b) {
                      return a.size() > b.size();
                  });
    }
    pthread_rwlock_unlock(&lock_);
}

void IORedirector::add_forbid(const std::string& path) {
    if (path.empty()) {
        return;
    }
    std::string norm = strip_trailing_slash(path);
    pthread_rwlock_wrlock(&lock_);
    if (std::find(forbids_.begin(), forbids_.end(), norm) == forbids_.end()) {
        forbids_.push_back(std::move(norm));
        std::sort(forbids_.begin(), forbids_.end(),
                  [](const std::string& a, const std::string& b) {
                      return a.size() > b.size();
                  });
    }
    pthread_rwlock_unlock(&lock_);
}

void IORedirector::set_enabled(bool enabled) {
    pthread_rwlock_wrlock(&lock_);
    enabled_ = enabled;
    pthread_rwlock_unlock(&lock_);
}

bool IORedirector::is_enabled() const {
    pthread_rwlock_rdlock(&lock_);
    bool val = enabled_;
    pthread_rwlock_unlock(&lock_);
    return val;
}

size_t IORedirector::rule_count() const {
    pthread_rwlock_rdlock(&lock_);
    size_t n = redirects_.size();
    pthread_rwlock_unlock(&lock_);
    return n;
}

RedirectResult IORedirector::evaluate(const std::string& orig_path, std::string& out_path) const {
    if (orig_path.empty()) {
        return RedirectResult::PASSTHROUGH;
    }
    std::string norm = normalize_path(orig_path);

    pthread_rwlock_rdlock(&lock_);

    // 1. Escape / whitelist check first so host escape prefixes always pass through.
    for (const auto& rule : redirects_) {
        if (rule.target == "/" && match_rule_prefix(norm, rule)) {
            out_path = replace_prefix(norm, rule.orig, rule.target);
            pthread_rwlock_unlock(&lock_);
            return RedirectResult::WHITELISTED;
        }
    }

    for (const auto& wl : whitelists_) {
        if (path_starts_with_boundary(norm, wl)) {
            out_path = norm;
            pthread_rwlock_unlock(&lock_);
            return RedirectResult::WHITELISTED;
        }
    }

    // 2. Forbidden paths return EACCES to enforce sandbox isolation.
    for (const auto& fb : forbids_) {
        if (path_starts_with_boundary(norm, fb)) {
            pthread_rwlock_unlock(&lock_);
            return RedirectResult::FORBIDDEN;
        }
    }

    // 3. Do not double-redirect paths already pointing into a redirect target.
    for (const auto& rule : redirects_) {
        if (rule.target != "/" && match_rule_target(norm, rule)) {
            out_path = norm;
            pthread_rwlock_unlock(&lock_);
            return RedirectResult::PASSTHROUGH;
        }
    }

    // 4. Apply the longest matching redirect rule.
    for (const auto& rule : redirects_) {
        if (rule.target != "/" && match_rule_prefix(norm, rule)) {
            out_path = replace_prefix(norm, rule.orig, rule.target);
            pthread_rwlock_unlock(&lock_);
            return RedirectResult::REDIRECTED;
        }
    }

    pthread_rwlock_unlock(&lock_);
    return RedirectResult::PASSTHROUGH;
}

std::string IORedirector::redirect_path(const std::string& orig_path) const {
    if (orig_path.empty()) {
        return orig_path;
    }
    std::string out;
    RedirectResult res = evaluate(orig_path, out);
    if (res == RedirectResult::REDIRECTED || res == RedirectResult::WHITELISTED) {
        return out;
    }
    return orig_path;
}

std::string IORedirector::reverse_redirect_path(const std::string& redirected_path) const {
    if (redirected_path.empty()) {
        return redirected_path;
    }
    std::string norm = normalize_path(redirected_path);

    pthread_rwlock_rdlock(&lock_);
    // Longest target prefix first.
    const RedirectRule* best = nullptr;
    for (const auto& rule : redirects_) {
        if (rule.target == "/") {
            continue;
        }
        if (match_rule_target(norm, rule)) {
            if (best == nullptr || rule.target.size() > best->target.size()) {
                best = &rule;
            }
        }
    }
    std::string result = (best != nullptr)
            ? replace_prefix(norm, best->target, best->orig)
            : redirected_path;
    pthread_rwlock_unlock(&lock_);
    return result;
}

HookGuard::HookGuard() : entered_(!t_in_hook) {
    if (entered_) {
        t_in_hook = true;
    }
}

HookGuard::~HookGuard() {
    if (entered_) {
        t_in_hook = false;
    }
}

bool HookGuard::is_active() {
    return t_in_hook;
}

} // namespace va

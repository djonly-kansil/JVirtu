#include "io_redirector.h"

#include <algorithm>
#include <mutex>

namespace jvirtu {

IoRedirector& IoRedirector::instance() {
    static IoRedirector inst;
    return inst;
}

std::string IoRedirector::normalizePrefix(const std::string& raw) {
    if (raw.empty()) return raw;
    std::string normalized = raw;
    while (normalized.size() > 1 && normalized.back() == '/') {
        normalized.pop_back();
    }
    return normalized;
}

bool IoRedirector::hasPathPrefix(const std::string& path, const std::string& prefix) {
    if (prefix.empty() || path.size() < prefix.size()) return false;
    if (path.compare(0, prefix.size(), prefix) != 0) return false;
    if (path.size() == prefix.size()) return true;
    return prefix.back() == '/' || path[prefix.size()] == '/';
}

void IoRedirector::configure(
    std::vector<std::string> protectedPrefixes,
    std::vector<RedirectRule> rules
) {
    std::vector<std::string> cleanProtected;
    cleanProtected.reserve(protectedPrefixes.size());
    for (const auto& p : protectedPrefixes) {
        auto norm = normalizePrefix(p);
        if (!norm.empty()) cleanProtected.push_back(std::move(norm));
    }

    std::vector<RedirectRule> cleanRules;
    cleanRules.reserve(rules.size());
    for (const auto& r : rules) {
        auto src = normalizePrefix(r.sourcePrefix);
        auto dst = normalizePrefix(r.targetPrefix);
        if (!src.empty() && !dst.empty() && src != dst) {
            cleanRules.push_back(RedirectRule{std::move(src), std::move(dst)});
        }
    }

    // Longest-prefix first ensures more specific package/slot paths take precedence.
    std::sort(
        cleanRules.begin(),
        cleanRules.end(),
        [](const RedirectRule& a, const RedirectRule& b) {
            return a.sourcePrefix.size() > b.sourcePrefix.size();
        }
    );

    std::unique_lock<std::shared_mutex> lock(mutex_);
    protectedPrefixes_ = std::move(cleanProtected);
    rules_ = std::move(cleanRules);
}

bool IoRedirector::translate(const char* inputPath, std::string& outPath) const {
    if (inputPath == nullptr || inputPath[0] == '\0') {
        return false;
    }

    std::string path(inputPath);
    std::shared_lock<std::shared_mutex> lock(mutex_);

    // Anti-recursion guard: paths already inside JVirtu virtual storage are never re-mapped.
    for (const auto& guard : protectedPrefixes_) {
        if (hasPathPrefix(path, guard)) {
            return false;
        }
    }

    for (const auto& rule : rules_) {
        if (hasPathPrefix(path, rule.sourcePrefix)) {
            outPath.reserve(rule.targetPrefix.size() + (path.size() - rule.sourcePrefix.size()));
            outPath.assign(rule.targetPrefix);
            outPath.append(path, rule.sourcePrefix.size(), std::string::npos);
            return true;
        }
    }

    return false;
}

size_t IoRedirector::ruleCount() const {
    std::shared_lock<std::shared_mutex> lock(mutex_);
    return rules_.size();
}

} // namespace jvirtu

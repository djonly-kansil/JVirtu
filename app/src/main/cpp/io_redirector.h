#ifndef JVIRTU_IO_REDIRECTOR_H
#define JVIRTU_IO_REDIRECTOR_H

#include <shared_mutex>
#include <string>
#include <vector>

namespace jvirtu {

struct RedirectRule {
    std::string sourcePrefix;
    std::string targetPrefix;
};

class IoRedirector {
public:
    static IoRedirector& instance();

    void configure(
        std::vector<std::string> protectedPrefixes,
        std::vector<RedirectRule> rules
    );

    bool translate(const char* inputPath, std::string& outPath) const;

    size_t ruleCount() const;

private:
    IoRedirector() = default;

    static std::string normalizePrefix(const std::string& raw);
    static bool hasPathPrefix(const std::string& path, const std::string& prefix);

    mutable std::shared_mutex mutex_;
    std::vector<std::string> protectedPrefixes_;
    std::vector<RedirectRule> rules_;
};

} // namespace jvirtu

#endif // JVIRTU_IO_REDIRECTOR_H

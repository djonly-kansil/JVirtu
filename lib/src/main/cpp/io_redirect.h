#ifndef VA_IO_REDIRECT_H
#define VA_IO_REDIRECT_H

#include <pthread.h>
#include <string>
#include <vector>

namespace va {

struct RedirectRule {
    std::string orig;
    std::string target;
    bool is_directory;
};

enum class RedirectResult {
    PASSTHROUGH,
    REDIRECTED,
    FORBIDDEN,
    WHITELISTED
};

class IORedirector {
public:
    static IORedirector& instance();

    void add_redirect(const std::string& orig_path, const std::string& new_path);
    void add_whitelist(const std::string& path);
    void add_forbid(const std::string& path);

    void set_enabled(bool enabled);
    bool is_enabled() const;

    /**
     * Evaluates a normalized path against forbid, whitelist, and redirect rules.
     * Writes the final path to {@code out_path} when returning REDIRECTED or WHITELISTED.
     */
    RedirectResult evaluate(const std::string& orig_path, std::string& out_path) const;

    /**
     * Convenience wrapper for JNI nativeGetRedirectedPath.
     */
    std::string redirect_path(const std::string& orig_path) const;

    /**
     * Maps a sandboxed physical path back to its apparent guest path.
     */
    std::string reverse_redirect_path(const std::string& redirected_path) const;

    /**
     * Rewrites a path target returned by readlink/readlinkat back to virtual path.
     */
    size_t rule_count() const;

private:
    IORedirector();
    ~IORedirector();

    IORedirector(const IORedirector&) = delete;
    IORedirector& operator=(const IORedirector&) = delete;

    mutable pthread_rwlock_t lock_;
    bool enabled_;
    std::vector<RedirectRule> redirects_;
    std::vector<std::string> whitelists_;
    std::vector<std::string> forbids_;
};

/**
 * Per-thread reentrancy guard so internal libc calls made from inside a hook
 * bypass interception and never deadlock or recurse infinitely.
 */
class HookGuard {
public:
    HookGuard();
    ~HookGuard();

    bool entered() const { return entered_; }
    static bool is_active();

private:
    bool entered_;
};

} // namespace va

#endif // VA_IO_REDIRECT_H

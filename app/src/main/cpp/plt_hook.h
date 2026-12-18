#ifndef JVIRTU_PLT_HOOK_H
#define JVIRTU_PLT_HOOK_H

#include <cstddef>

namespace jvirtu {

struct HookInstallResult {
    bool installed = false;
    int hookedSlots = 0;
};

class PltHookEngine {
public:
    static PltHookEngine& instance();

    HookInstallResult installIoHooks();
    HookInstallResult status() const;

private:
    PltHookEngine() = default;

    bool installed_ = false;
    int hookedSlots_ = 0;
};

} // namespace jvirtu

#endif // JVIRTU_PLT_HOOK_H

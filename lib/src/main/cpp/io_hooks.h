#ifndef VA_IO_HOOKS_H
#define VA_IO_HOOKS_H

#include <string>

namespace va::hooks {

/**
 * Resolves original Bionic libc / libdl symbols before patching GOT slots,
 * then installs PLT/GOT I/O redirection, filesystem isolation, dlopen
 * propagation, and kill callback hooks across loaded non-system shared objects.
 *
 * Returns the number of GOT slots patched on the initial pass.
 */
int install_io_hooks(const std::string& self_so_path);

} // namespace va::hooks

#endif // VA_IO_HOOKS_H

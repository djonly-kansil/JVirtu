# JVirtu Security & Platform Limitations

## 1. Shared Linux UID & Process Identity
- JVirtu runs as a standard unprivileged Android 13 app (`com.jvirtu.virtual`).
- Guest APKs loaded into the main Host process or `:guest0` / `:guest1` stub processes share JVirtu's Linux UID, SELinux label (`untrusted_app_33`), and `Binder.getCallingUid()`.
- **Consequence:** Per-instance directories (`files/virtual/instances/<instanceId>/...`) provide **logical storage separation**, not an OS-level multi-user sandbox. Malicious Guest code executing in the same UID could inspect Host files on disk. JVirtu therefore displays an explicit trust warning before importing and before launching Guest instances.

## 2. Permissions & AppOps
- Clones do **not** receive independent Android OS permissions.
- All OS authorizations are checked against `com.jvirtu.virtual`.
- `PermissionBroker` provides per-instance logical policy toggles inside `VirtualPackageManager` / `GuestContextWrapper`, clearly distinguishing `Granted by Host`, `Denied by Host`, and `Requires System Privilege`.
- Signature/system permissions (`INSTALL_PACKAGES`, `INJECT_EVENTS`, `INTERACT_ACROSS_USERS`, `FORCE_STOP_PACKAGES`, `WRITE_SECURE_SETTINGS`, `READ_PRIVILEGED_PHONE_STATE`) are never requested and remain `UNSUPPORTED`.

## 3. Native Code & Direct Syscalls
- `GuestContextWrapper` redirects standard Java/Kotlin `Context` APIs (`filesDir`, `shared_prefs`, `databases`).
- Native `.so` libraries calling libc `fopen("/data/data/<guestPkg>/...")` directly bypass Java `Context` and are **not** intercepted without binary/PLT hooks (`UNSUPPORTED`).

## 4. Google Play Services, Integrity & DRM
- JVirtu never spoofs package signatures, UIDs, certificates, Play Integrity, DRM, or anti-cheat checks.
- Apps enforcing GMS signature/UID matching legitimately fail or reject execution.

## 5. Privacy & Diagnostics
- JVirtu contains no telemetry, analytics, or external network reporting.
- Diagnostics ZIP exports exclude Guest databases, internal files, and APKs by default.

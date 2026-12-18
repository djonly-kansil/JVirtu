# Security Model & Architecture Limitations

JVirtu is an **in-process non-root Android application virtualization container**. Users must understand these strict technical boundaries:

1. **Shared Linux UID & Process Identity**
   - All running Guest instances share JVirtu's single Android UID (`Process.myUid()`) and Linux process.
   - `Binder.getCallingUid()`, SELinux context, kernel file ownership, and system services see JVirtu (`com.jvirtu.virtual`), never an independent Guest UID.

2. **Logical Storage Separation Only (Not an OS Sandbox)**
   - Instance data (`files/`, `shared_prefs/`, `databases/`) is separated logically via `VirtualGuestContext` and `VirtualStorageManager`.
   - Because Guest bytecode executes inside the same Dalvik/ART VM, malicious or untrusted Guest code could bypass `ContextWrapper` using direct `java.io.File` paths inside JVirtu's app sandbox.
   - **Rule:** Never import APKs you do not trust. Never store Host secrets or credentials inside JVirtu where loaded DEX code runs.

3. **Permissions & Privileged APIs**
   - Per-instance permission switches in `PermissionBroker` enforce logical Host-mediated checks only.
   - Privileged/signature permissions (`INSTALL_PACKAGES`, `INJECT_EVENTS`, `INTERACT_ACROSS_USERS`, `FORCE_STOP_PACKAGES`, `WRITE_SECURE_SETTINGS`, `READ_PRIVILEGED_PHONE_STATE`) cannot be granted to sideloaded user apps.

4. **Anti-Cheat, DRM, Play Integrity, & Keystore**
   - JVirtu explicitly performs **no** hidden API exemption (`VMRuntime.setHiddenApiExemptions`), **no** signature spoofing, and **no** Play Integrity / DRM bypass.
   - Banking, payment, Widevine DRM, and anti-cheat apps will detect Host identity or missing installation and are expected to fail.

5. **Third-Party Private App Data & WebView**
   - JVirtu cannot access `/data/data/<package>` of other OS-installed apps.
   - Android allows `WebView.setDataDirectorySuffix()` only once per process before initialization; WebView instances inside Host share process WebView state.

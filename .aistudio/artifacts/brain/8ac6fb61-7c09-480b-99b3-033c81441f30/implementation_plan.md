# JVirtu Split-APK Verifier, Virtual PackageManager & Separate-Window Launch Plan

This plan resolves JVirtu's `INVALID_SPLIT_SET` split-APK blocking issue by replacing unreliable OS archive signature reads with independent `apksig` (`ApkVerifier`) validation and a tiered signer policy (`VERIFIED`, `MIXED_SIGNERS`, `REJECTED`), while adding DualSpace-style virtual `PackageManager` certificate hooks, multi-bundle container support (`APK`/`APKS`/`APKM`/`XAPK`), atomic staging, per-file security diagnostics, and separate-window launching for cloned app instances.

## User Review & Critical Decisions

> [!IMPORTANT]
> The choices below were confirmed during clarification and govern the full implementation across Phases 1–4 and separate-window launching.

- **Implementation Scope**: Full implementation across Phases 1–4 plus separate-window cloned app launching.
- **Mixed-Signer Security Policy**: When all APKs pass cryptographic integrity (`ApkVerifier.isVerified()`) but split signers differ from the base outside a valid rotation lineage, JVirtu requires explicit per-install confirmation (never a global setting), marks the package with `mixedSigners = true` (visible badge and audit log), and keeps broken signatures strictly non-overridable.
- **Separate Window Behavior**: Each cloned instance opens in its own independent Android Recents window/task with the instance display name and badge color, separate from JVirtu's main host window.
- **32-Bit-Only APKs on 64-Bit Host**: Imported 32-bit-only packages without a 32-bit companion helper are warned clearly at inspection/import time with concrete ABI/bitness details rather than silently failing or being hard-blocked.

---

## 1. Overview & Core Concept

### Root Cause Confirmed in Phase 0 Diagnosis
Inspection of the current importer and runtime confirmed why valid split sets (such as `base` + `config.arm64_v8a`, `config.en`, `config.in`, `config.xxhdpi`) fail with `INVALID_SPLIT_SET`:

1. **Broken Split Signature Extraction**: The importer currently calls `PackageManager.getPackageArchiveInfo(..., GET_SIGNING_CERTIFICATES)` individually on each split APK. On Android 13+ and OEM builds, `getPackageArchiveInfo` frequently returns `null` or empty `signingInfo` for standalone config splits or v3.1-signed APKs, producing `"UNREADABLE_SPLIT_SIGNER"` / `"UNSIGNED_OR_UNREADABLE"` and triggering false `"signing certificate does not match base APK"` blocks against the base signer.
2. **Missing Virtual PackageManager & Incomplete Split Handling**: The guest context does not override `getPackageManager()`, so guest signature queries leak to the OS `PackageManager`. Additionally, the fallback `AssetManager` resource loader omits split APK paths, the binary manifest parser does not read `configForSplit` / `isFeatureSplit`, bundle containers (`APKS`/`APKM`/`XAPK`) are not unpacked, and stub activities launch into JVirtu's own task window.

### Key Value Delivered
- **Accurate Cryptographic Verification**: Every APK is verified independently with Google's `apksig` (`ApkVerifier`) across v1, v2, v3, and v3.1 schemes, including key-rotation lineage matching.
- **Transparent Security UX**: Users see a per-file inspection table with concrete reason codes, solutions, and one-tap export/copy to Backup & Logs.
- **Authentic Runtime Identity**: Cloned apps receive their real verified X.509 certificates and `SigningInfo` through JVirtu's virtual `PackageManager`—with zero certificate spoofing or re-signing—and run in dedicated OS task windows.

---

## 2. User Experience & Visual Design

### Key User Flows
1. **Import & Container Unpacking**: User picks `.apk` files or a bundle (`.apks`, `.apkm`, `.xapk`) via SAF or installed-app scan. JVirtu unpacks safely in private staging, selects device-optimal splits (ABI, density, normalized `in`/`id` language), verifies each file independently with `apksig`, and logs per-file diagnostic records.
2. **Inspection & Tiered Confirmation**:
   - **`VERIFIED`**: All files pass `isVerified()` and share a signer or valid rotation lineage; user taps **Register Package** normally.
   - **`MIXED_SIGNERS`**: Integrity passes for every file, but one or more splits carry a different signer. The dialog highlights per-file signer SHA-256 vs base SHA-256, warns that splits may originate from different sources or repacks, and keeps registration locked until the user checks an explicit per-install confirmation acknowledgment. Registered packages show a visible `MIXED SIGNERS` warning badge in the Apps list.
   - **`REJECTED`**: Broken signature, package/version mismatch, missing required split, unsatisfied `uses-split`, undeclared split, `minSdk > deviceSdk`, incompatible ABI, or unsafe ZIP triggers hard rejection with no override button. `targetSdk > deviceSdk` remains an informational warning only.
   - **Copy / Export Diagnostics**: Users can copy the per-file report to clipboard or save it directly into JVirtu's Backup & Logs store.
3. **Separate-Window Clone Launch**: Tapping **Launch** opens the cloned app in a new OS task window labeled with the instance's name and badge accent color. Internal navigation within that clone stays inside its own window, while switching to Recents shows JVirtu and each running clone as separate windows. Tapping **Stop** in JVirtu finishes and closes that instance's task window.

### Visual Identity & Theme
- **Aesthetic Direction**: Technical, high-contrast virtual-engine console built on JVirtu's existing Material 3 theme (`DarkSurface` `#0D141B` / `DarkSurfaceContainer` `#151E28` with `DarkCyanPrimary` `#5AD4F8`, `DarkTealSecondary` `#91D1D4`, `DarkAmberTertiary` `#F6BE48`, and dynamic color support on Android 12+).
- **Typography & Hierarchy**: Preserves the bundled font triad—`Space Grotesk` for section/dialog headers, `Plus Jakarta Sans` for explanations and warnings, and `JetBrains Mono` for SHA-256 fingerprints, split roles, signature schemes, and status/reason codes.
- **Component Styling & Ergonomics**:
  - Per-file security inspection table inside `APK Inspection & Security Check` using horizontally scrollable or compact stacked cards with `tonalElevation`, color-coded status pills (`VERIFIED`, `MIXED_SIGNERS`, `REJECTED`), and expandable details.
  - Minimum `48.dp x 48.dp` touch targets on all action buttons, checkboxes, copy/export controls, and instance badges, respecting `WindowInsets.safeDrawing` under `enableEdgeToEdge()`.

---

## 3. Key Product Decisions & Trade-Offs

- **Independent `apksig` Verification vs OS `getPackageArchiveInfo`**:
  - *Chosen Approach*: Bundle `com.android.tools.build:apksig` (`9.0.1`) to verify each staged APK and extract exact v1/v2/v3/v3.1 scheme status, X.509 certificates, and `SigningCertificateLineage`.
  - *Why*: Eliminates OEM and split-APK blind spots in `getPackageArchiveInfo` while enforcing real cryptographic integrity (`isVerified()`).
  - *Alternatives Considered*: Falling back to raw ZIP `META-INF` certificate parsing—rejected because it cannot verify v2/v3/v3.1 APK Signing Block integrity or rotation lineages.

- **Authentic Certificate Persistence & Virtual `PackageManager` Hook**:
  - *Chosen Approach*: Store the verified base signer X.509 DER certificate bytes and rotation lineage history in the package registry, and override `getPackageManager()` inside the guest context wrapper to serve `getPackageInfo` (`GET_SIGNATURES`, `GET_SIGNING_CERTIFICATES` + `SigningInfo`), `checkSignatures`, and `hasSigningCertificate`.
  - *Why*: Lets cloned apps verify their own authentic certificate without modifying APKs or spoofing keys, with explicit `Build.VERSION.SDK_INT` branches for Android 13+ (`PackageInfoFlags`, `SigningInfo`) and guarded fallbacks when hidden constructors vary.
  - *Alternatives Considered*: Bytecode patching or hooking native `Binder` globally—rejected as fragile, invasive, and unnecessary when Java/SDK `PackageManager` mediation handles context queries cleanly.

- **Container Unpacking & Manifest-First Truth**:
  - *Chosen Approach*: Support `.apk`, `.apks`, `.apkm`, and `.xapk` by unpacking in a size-bounded, zip-slip-safe private staging directory, treating container metadata (`info.json`, `manifest.json`, `toc.pb`) strictly as hints and deriving truth from each APK's binary `AndroidManifest.xml` (`package`, `versionCode`, `split`, `configForSplit`, `isFeatureSplit`, `uses-split`, `isSplitRequired`, `minSdk`/`targetSdk`) and `lib/` ABIs.
  - *Why*: Container metadata files across third-party tools frequently disagree or omit fields; binary AXML is authoritative.

- **Separate Window via Document Task Flags + Affinity Stubs**:
  - *Chosen Approach*: Configure stub slots with distinct `taskAffinity` and `documentLaunchMode`, launch root guest activities with `FLAG_ACTIVITY_NEW_DOCUMENT`, `FLAG_ACTIVITY_MULTIPLE_TASK`, and `FLAG_ACTIVITY_NEW_TASK`, apply `ActivityManager.TaskDescription` with instance name/color, keep intra-instance activity rewrites inside the active clone task, and close matching `AppTask` windows on instance stop.
  - *Why*: Works reliably across Android 13+ without requiring special system windowing permissions, cleanly separating JVirtu from each running clone in Recents.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

### System & Pipeline Diagram

```
┌───────────────────────────────────────────────────────────────────────────┐
│                         IMPORT & STAGING PIPELINE                         │
│                                                                           │
│  SAF / Installed Scan (.apk, .apks, .apkm, .xapk)                         │
│         │                                                                 │
│         ▼                                                                 │
│  ┌──────────────────────┐   Zip-slip + byte-cap guard; startup cleanup    │
│  │ Private Staging &    │────────────────────────────────────────────┐    │
│  │ Container Unpacker   │  Hints: info.json / manifest.json / toc.pb │    │
│  └──────────┬───────────┘                                            │    │
│             ▼                                                        ▼    │
│  ┌──────────────────────┐   Binary AXML + lib/ ABI + Device Split Filter  │
│  │ Independent Verifier │   (ABI, closest density, in<->id locale)        │
│  │ (apksig ApkVerifier) │                                                 │
│  └──────────┬───────────┘                                                 │
│             │  Per-file DiagnosticReport + Tiered Signer Policy           │
│     ┌───────┴────────┬────────────────────────┐                           │
│     ▼                ▼                        ▼                           │
│  VERIFIED      MIXED_SIGNERS              REJECTED                        │
│  (normal)   (per-install confirm       (hard block,                       │
│              + mixedSigners=true)       no override)                      │
│     └───────┬────────┘                                                    │
│             ▼                                                             │
│  ┌──────────────────────┐   Atomic rename + registry commit;              │
│  │ Atomic Commit & DB   │   any failure -> full rollback                  │
│  └──────────┬───────────┘                                                 │
└─────────────┼─────────────────────────────────────────────────────────────┘
              │
              ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                     DUALSPACE-STYLE VIRTUAL RUNTIME                       │
│                                                                           │
│  ┌──────────────────────────┐    ┌─────────────────────────────────────┐  │
│  │ Package Record & Certs   │───▶│ VirtualGuestPackageManager          │  │
│  │ • DER certs + lineage    │    │ • getPackageInfo(SIGNATURES/INFO)   │  │
│  │ • mixedSigners flag      │    │ • checkSignatures / hasSigningCert  │  │
│  └──────────────────────────┘    └──────────────▲──────────────────────┘  │
│                                                 │                         │
│  ┌──────────────────────────┐    ┌──────────────┴──────────────────────┐  │
│  │ Split-Aware Loaders      │───▶│ VirtualGuestContext + Separate Task │  │
│  │ • Dependency ClassLoader │    │ • NEW_DOCUMENT + MULTIPLE_TASK      │  │
│  │ • Base + Split Resources │    │ • Per-instance TaskDescription      │  │
│  │ • ABI .so extraction     │    │ • AppTask cleanup on stopInstance   │  │
│  └──────────────────────────┘    └─────────────────────────────────────┘  │
└───────────────────────────────────────────────────────────────────────────┘
```

### Data Model & State
- **Certificate & Lineage Persistence**: Package records store verified base X.509 DER certificate bytes (Base64), signing history/lineage certificates + capability flags, SHA-256 digests, and `mixedSigners: Boolean` alongside `splitNames`, `splitApkPaths`, and `splitDependencies`.
- **Per-File Diagnostic Model**: `DiagnosticReport` captures overall status (`VERIFIED`, `MIXED_SIGNERS`, `REJECTED`), global warnings/solutions, and per-file `ApkDiagnosticEntry` items (`fileName`, `role` BASE/SPLIT, `splitName`, `fileSha256`, `signatureSchemes`, `signerSha256s`, `lineageSummary`, `status`, `reasonCode`, `detail`, `solution`, `verifierErrors`, `verifierWarnings`).
- **Import UI State**: Preview state tracks the `DiagnosticReport`, device-selected vs skipped splits, and an explicit `mixedSignersConfirmed` boolean reset for every new inspection session.

### Interactive Component & State Mapping
- **Inspection Dialog (`APK Inspection & Security Check`)**: Renders summary header, per-file diagnostic rows (file SHA-256, scheme badges, signer SHA-256 comparison against base), `MIXED_SIGNERS` explicit acknowledgment checkbox/gate, copy-to-clipboard button, save-to-Logs button, and `Register Package` / `Cancel` handlers.
- **Apps & Instances List**: Displays a `MIXED SIGNERS` badge on flagged packages, ABI/32-bit compatibility advisories, and launches instances via the separate-window task launcher.
- **Backup & Logs Screen**: Receives saved inspection diagnostic reports and exports them cleanly in the diagnostics ZIP.
- **Automated Verification Suite**: Local JVM and Robolectric tests (`@Config(sdk = [36])`) generate real signed APK/bundle fixtures via `apksig` (`ApkSigner`) covering valid split sets, missing splits, incompatible ABIs, package/version mismatches, undeclared splits, mixed signers (blocked without confirm, installed + badged with confirm), tampered signatures (always rejected), valid key rotation lineage, v1-only vs v2/v3, `.apk`/`.apks`/`.apkm`/`.xapk` containers, zip-slip defense, atomic rollback on simulated mid-commit interruption, and virtual `getPackageInfo` returning authentic certificates.

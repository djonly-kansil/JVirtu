# Physical Device Test Guide — Realme RMX315 (Android 13)

## 1. Install JVirtu Debug APK
1. Build or download `app/build/outputs/apk/debug/app-debug.apk`.
2. Install on the Realme RMX315 Android 13 device (enable "Install unknown apps" for your file manager/installer).
3. Open **JVirtu** and navigate to **Logs** to inspect **Device Runtime Profile**:
   - Confirm actual `Build.MODEL`, `Build.MANUFACTURER`, `Build.VERSION.SDK_INT` (expected `33`), `Build.SUPPORTED_ABIS`, RAM, and storage.

## 2. Export & Import the Standalone Guest Fixture APK
1. On **Apps** (or **Import**), tap **Export Fixture** and save `jvirtu_fixture_basic.apk` to `Downloads/`.
2. Confirm `JVirtu Fixture Guest` is **not** installed in Android Settings -> Apps.
3. Tap **Import APK**, pick `jvirtu_fixture_basic.apk` from `Downloads/` via SAF.
4. Verify package `com.jvirtu.fixture.basic`, version `1.0.0-fixture`, signer SHA-256, and component counts, then tap **Register Guest**.

## 3. Execute 10-Point Runtime Proof & Multi-Instance Isolation Test
1. Open **Instances** -> launch **Instance #1** (confirm trust dialog).
2. Inside `FixtureMainActivity`:
   - Tap **1. Increment SharedPreferences Counter** twice (`counter = 2`).
   - Tap **2. Write & Read Internal File**.
   - Tap **3. Insert & Query SQLite Row**.
   - Tap **4. Open Second Activity**, verify `FixtureSecondActivity` opens, press system **Back** (or **Return Result & Finish**), and verify `onActivityResult` updates `FixtureMainActivity`.
   - Tap **5. Probe Context & PackageManager**, **6. Probe Service**, **7. Probe Dynamic & Static Broadcast**, **8. Probe ContentProvider**, **9. Post Host-Mediated Notification** (after granting `POST_NOTIFICATIONS` in Permission Center), **10. Open WebView Probe**, and **11. Probe Network & GMS**.
3. Return to JVirtu **Instances**, tap **Stop** on Instance #1, then tap **New Empty** to create Instance #2 (assign `:guest1` slot if testing concurrent WebView).
4. Launch **Instance #2**, increment counter to `5`, write file/SQLite, stop, and re-open **Instance #1** -> verify Instance #1 still shows `counter = 2` and its own file/DB rows.
5. Test **Clone Data** (`Duplicate With Data`), **Backup ZIP** -> **Clear Data** -> **Restore Backup ZIP**, and **Delete Instance**.

## 4. Export Test Report
1. Open **Logs** -> tap **Export ZIP** and save `jvirtu_diagnostics_*.zip`.
2. Inspect `device_diagnostics.json`, `compatibility_matrix.json`, and `runtime_logs.txt` (including `Activity.onCreate` attach telemetry) and attach them when reporting real-device `RMX315` results.

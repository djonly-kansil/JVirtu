# JVirtu Physical Device Test Guide (Realme RMX315 / Android 13)

## Pre-requisites
1. Download the signed Release APK artifact (`jvirtu-release-apk`) built by `.github/workflows/build-apk.yml`.
2. Enable sideloading from your file manager and install `app-release.apk` on the target Realme Android 13 device.
3. Open **JVirtu** -> switch to **Runtime** tab and verify actual runtime values reported under *Device & Host Telemetry* (`Build.MODEL`, `Build.VERSION.SDK_INT`, `SUPPORTED_ABIS`, `Process ABI`).

## Step-by-Step Verification Checklist
1. **Export & Import Guest Fixture (SAF)**
   - In **Apps** tab, tap **Save Fixture APK (SAF)** -> save `guest_fixture_poc.apk`.
   - Tap **Import APK / Splits (SAF)** -> select `guest_fixture_poc.apk`.
   - Inspect metadata, signer SHA-256, component counts, and trust notice -> tap **Register Package**.
   - Verify badge shows `NOT IN OS PM` (confirms Guest APK was never installed via Android Package Manager).
2. **Multi-Instance Isolation Test**
   - Create two empty instances: **Instance 1** and **Instance 2**.
   - Launch **Instance 1**: increment SharedPreferences counter to `3`, save a note `"alpha"`, insert SQLite record, open Second Activity, test Back navigation, tap **Test Service**, **Test Receivers**, **Test Provider**, and **WebView Probe**.
   - Return to Host (`JVirtu`), stop or keep Instance 1, then launch **Instance 2**: verify counter starts at `0`, set counter to `9`, save note `"beta"`.
   - Stop & restart both instances; confirm Instance 1 keeps `3 / alpha` and Instance 2 keeps `9 / beta`.
3. **Duplicate With Data & Clear Cache/Data**
   - Tap **Duplicate Data** on Instance 1 -> launch duplicate -> confirm copied counter (`3`) & `"alpha"` file/DB while subsequent edits remain independent.
   - Test **Storage**, **Clear Cache**, and **Clear Data** confirmations.
4. **Permissions & Host-Mediated Notifications**
   - Open **Permissions** tab -> grant `POST_NOTIFICATIONS` if prompted -> tap **Test Alert** on two different instances and verify two separate notifications/channels appear and route back to JVirtu.
5. **Backup & Validated Restore**
   - Open **Backup & Logs** tab -> backup Instance 1 to a `.zip` file -> **Clear Data** on Instance 1 -> **Restore** the `.zip` -> relaunch Instance 1 and confirm counter/file/DB are restored.
6. **Diagnostics Export**
   - Tap **Export Diagnostics** in **Backup & Logs** tab and share the resulting `.zip` (`device_profile.txt` + `runtime_logs.txt`) for real-device analysis.

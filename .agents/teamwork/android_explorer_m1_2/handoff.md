# M1 Part 2 Blueprint: Manifest, Permissions, Resources & `MainActivity.kt` Stub

**Core Summary:** This blueprint defines the exact, `assembleDebug`-ready contents for `AndroidManifest.xml`, `res/xml/file_paths.xml`, `res/values/strings.xml`, `res/values/themes.xml`, and `MainActivity.kt` under `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/`, aligned with `ANDROID_BLE_APP_SPEC.md`, `ORIGINAL_REQUEST.md`, and `PROJECT.md` (`minSdk = 26`, `targetSdk = 35`, `compileSdk = 36`, namespace/applicationId `com.smartfrisbee.telemetry`, Compose BOM `2026.11.01`, zero AppCompat/MDC XML dependency).

---

## 1. Observation

All facts below were directly observed in workspace files (read-only exploration; no app source files created):

1. **Project root & target path** (`ORIGINAL_REQUEST.md:5,7,24`, `PROJECT.md:18-19`):
   - Project directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (currently does not exist; `Android App/` contains only `ANDROID_BLE_APP_SPEC.md`).
   - Package / namespace / applicationId: `com.smartfrisbee.telemetry`.
   - `esp32_pico_imu_telemetry.ino` must remain untouched (`ORIGINAL_REQUEST.md:5,24,34`).
2. **SDK & dependency stack** (`PROJECT.md:10-11,14`, `teamwork_explorer_android_survey_3/handoff.md:124-129`, `android_explorer_m1_1/DISPATCH.md:17-21`):
   - AGP `8.13.2`, Gradle `8.14.3`, Kotlin `2.3.21` (`org.jetbrains.kotlin.android` + `org.jetbrains.kotlin.plugin.compose`), `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`.
   - App dependencies: `androidx.core:core-ktx:1.19.1`, `androidx.activity:activity-compose:1.13.0`, `androidx.compose:compose-bom:2026.11.01` (`material3`, `ui`, `material-icons-extended`), `androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1`, `androidx.navigation:navigation-compose:2.10.2`, `kotlinx-coroutines-android:1.11.0`.
   - `androidx.appcompat:appcompat` and `com.google.android.material:material` (XML View Material Components) are **not** in the dependency list.
   - `android.nonTransitiveRClass=true` is enabled in `gradle.properties`.
3. **BLE permissions & hardware feature requirements** (`ANDROID_BLE_APP_SPEC.md:173-176`, `ORIGINAL_REQUEST.md:43`, `teamwork_spec_miner_android_survey_1/handoff.md:202-209`):
   - API 31+ (Android 12+): `android.permission.BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` (`tools:targetApi="s"`), plus `android.permission.BLUETOOTH_CONNECT`.
   - API ≤ 30 (Android 11 & below): `android.permission.BLUETOOTH` (`maxSdkVersion="30"`), `android.permission.BLUETOOTH_ADMIN` (`maxSdkVersion="30"`), `android.permission.ACCESS_FINE_LOCATION` (`maxSdkVersion="30"`), and `android.permission.ACCESS_COARSE_LOCATION` (`maxSdkVersion="30"`).
   - Hardware feature: `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />`.
4. **CSV export & `FileProvider` requirements** (`ANDROID_BLE_APP_SPEC.md:83`, `PROJECT.md:14,33-36`):
   - CSV export uses `MediaStore.Downloads` / app-external `Downloads` fallback + Android Share Sheet (`Intent.ACTION_SEND` via `FileProvider`).
   - `PROJECT.md:32-36` specifies M1 resource files: `res/values/strings.xml`, `res/values/themes.xml`, and `res/xml/file_paths.xml` (no `res/mipmap-*` icon files are planned in M1).
5. **UI entry point** (`ANDROID_BLE_APP_SPEC.md:21`, `PROJECT.md:67,169`):
   - Top bar title: `Smart Frisbee Telemetry`.
   - `MainActivity.kt` in M1 is a minimal compilable `ComponentActivity` + `setContent { ... }` stub (`M1 stub -> M4 full Compose entry point`).

---

## 2. Logic Chain

1. **AGP 8+ Manifest Namespace Rule (Observation 1, 2):** Because `namespace = "com.smartfrisbee.telemetry"` is set in `app/build.gradle.kts` under AGP `8.13.2`, `AndroidManifest.xml` must **omit** the legacy `package="..."` attribute on `<manifest>` to avoid AGP manifest-merger errors/warnings, while `MainActivity` is declared as `android:name=".MainActivity"` and `FileProvider` uses `android:authorities="${applicationId}.fileprovider"`.
2. **BLE Permission Scoping Across API 26–35 (Observation 2, 3):** With `minSdk = 26` and `targetSdk = 35`, declaring `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, and `ACCESS_COARSE_LOCATION` with `android:maxSdkVersion="30"` keeps them strictly scoped to Android 8.0–11 (API 26–30) so Android 12+ devices never prompt for location. Declaring `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` and `tools:targetApi="s"` (requires `xmlns:tools="http://schemas.android.com/tools"`) satisfies API 31+ BLE scan without location while passing Android Lint `UnusedAttribute` checks for `minSdk = 26`. No `WRITE_EXTERNAL_STORAGE` permission is needed because `MediaStore.Downloads` (API 29+), app-external `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)` (API 19+), and `FileProvider` `cacheDir`/`filesDir` require no storage permission.
3. **Theme Parent & Missing Launcher Icon Prevention (Observation 2, 4):** Because neither `appcompat` nor `com.google.android.material:material` is included, `themes.xml` cannot use `Theme.Material3.DayNight.NoActionBar` or `Theme.AppCompat.*` (which would fail `aapt2` resource linking). Using the built-in framework parent `android:Theme.Material.Light.NoActionBar` (available since API 21, covered by `minSdk = 26`) guarantees `aapt2` links cleanly with `ComponentActivity` + Compose `MaterialTheme`. Likewise, because no `@mipmap/ic_launcher` PNG/adaptive-icon assets exist in M1, `<application>` must **omit** `android:icon` and `android:roundIcon` (or only add them once drawable/mipmap resources exist) so `assembleDebug` does not fail with `resource mipmap/ic_launcher not found`.
4. **`FileProvider` XML Parsing Rules (Observation 2, 4):** `androidx.core.content.FileProvider` (provided by `androidx.core:core-ktx:1.19.1`) reads `<meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_paths" />` and parses `<paths>` children using **un-namespaced** `name="..."` and `path="..."` attributes. Exposing `<cache-path name="exports_cache" path="exports/" />`, `<files-path name="exports_files" path="exports/" />`, and `<external-files-path name="exports_external_downloads" path="Download/" />` covers all three plausible CSV export locations without `FileProvider.getUriForFile` root-lookup failures. Notice that `BuildConfig` is disabled by default in AGP 8+, so M2/M4 callers should pass `"${context.packageName}.fileprovider"` as the authority.
5. **Minimal `MainActivity.kt` Stub (Observation 2, 5):** Using `ComponentActivity` with `enableEdgeToEdge()` and `setContent { MaterialTheme { Scaffold(...) { ... Text(stringResource(R.string.app_name)) } } }` relies solely on `androidx.activity:activity-compose:1.13.0` and Compose Material 3 (`compose-bom:2026.11.01`), compiling cleanly with `nonTransitiveRClass=true` and providing a clean handoff point for M4.

---

## 3. Exact Implementation Blueprint

### 3.1 `app/src/main/AndroidManifest.xml`

Target path: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/AndroidManifest.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <!-- Legacy Bluetooth permissions for Android 11 (API 30) and below -->
    <uses-permission
        android:name="android.permission.BLUETOOTH"
        android:maxSdkVersion="30" />
    <uses-permission
        android:name="android.permission.BLUETOOTH_ADMIN"
        android:maxSdkVersion="30" />

    <!-- Location permissions required for BLE scanning on Android 6–11 (API 23–30) -->
    <uses-permission
        android:name="android.permission.ACCESS_FINE_LOCATION"
        android:maxSdkVersion="30" />
    <uses-permission
        android:name="android.permission.ACCESS_COARSE_LOCATION"
        android:maxSdkVersion="30" />

    <!-- Android 12+ (API 31+) BLE permissions; neverForLocation avoids location prompt -->
    <uses-permission
        android:name="android.permission.BLUETOOTH_SCAN"
        android:usesPermissionFlags="neverForLocation"
        tools:targetApi="s" />
    <uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />

    <!-- Hardware requirement: BLE capable device -->
    <uses-feature
        android:name="android.hardware.bluetooth_le"
        android:required="true" />

    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.SmartFrisbeeTelemetry">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:theme="@style/Theme.SmartFrisbeeTelemetry">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>
    </application>

</manifest>
```

---

### 3.2 `app/src/main/res/xml/file_paths.xml`

Target path: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/res/xml/file_paths.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<paths>
    <!-- Temporary exported CSV files for Intent.ACTION_SEND sharing (context.cacheDir/exports/) -->
    <cache-path
        name="exports_cache"
        path="exports/" />

    <!-- App-internal exported CSV files (context.filesDir/exports/) -->
    <files-path
        name="exports_files"
        path="exports/" />

    <!-- App-external Downloads fallback (context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)) -->
    <external-files-path
        name="exports_external_downloads"
        path="Download/" />
</paths>
```

---

### 3.3 `app/src/main/res/values/strings.xml`

Target path: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/res/values/strings.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">Smart Frisbee Telemetry</string>
    <string name="ble_permission_rationale">Bluetooth permissions are required to scan for and connect to the Smart Frisbee telemetry sensor.</string>
    <string name="location_permission_rationale">Location permission is required on Android 11 and below to scan for nearby Bluetooth Low Energy devices.</string>
    <string name="csv_share_chooser_title">Export Flight Telemetry CSV</string>
</resources>
```

---

### 3.4 `app/src/main/res/values/themes.xml`

Target path: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/res/values/themes.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.SmartFrisbeeTelemetry" parent="android:Theme.Material.Light.NoActionBar" />
</resources>
```

---

### 3.5 `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`

Target path: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`

```kotlin
package com.smartfrisbee.telemetry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = stringResource(id = R.string.app_name))
                    }
                }
            }
        }
    }
}
```

---

## 4. Caveats

1. **No Launcher Icon in M1:** `<application>` intentionally omits `android:icon` and `android:roundIcon` because no `res/mipmap-*` or `res/drawable/ic_launcher*` assets are part of M1. If a future milestone adds an icon, add the resource files first before adding `android:icon` to `AndroidManifest.xml`, or `aapt2` will fail.
2. **Emulator / Non-BLE Device Installation:** `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` matches the spec and dispatch requirement. Note that Google Play filters out non-BLE devices, and an emulator without BLE hardware support might reject APK installation if Play/feature checks enforce `required="true"` (local `adb install` usually succeeds, and `assembleDebug`/`testDebugUnitTest` are unaffected).
3. **`FileProvider` Authority in M2/M4:** Because AGP 8+ disables `BuildConfig` generation by default, `AndroidCsvExporter` should call `FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)` unless `buildFeatures { buildConfig = true }` is explicitly enabled in `app/build.gradle.kts`.
4. **Runtime BLE Permission Handling Deferred to M3/M4:** Manifest declarations alone do not grant dangerous runtime permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` on API 31+, `ACCESS_FINE_LOCATION` on API 26–30). M3 (`BlePermissionHelper.kt`) and M4 (`MainActivity`/`HomeScreen`) must perform runtime checks/requests before calling `BluetoothLeScanner.startScan()` or `connectGatt()`.
5. **Untested Against Live Compiler Until M1 Worker Runs:** Because this is a read-only exploration turn and `test_app_ver1` / JDK / Android SDK are not yet bootstrapped, compilation is reasoned from AGP 8.13.2 / Compose BOM 2026.11.01 APIs rather than executed yet.

---

## 5. Conclusion

The M1 Part 2 implementation blueprint for `AndroidManifest.xml`, `res/xml/file_paths.xml`, `res/values/strings.xml`, `res/values/themes.xml`, and `MainActivity.kt` is complete and ready for the M1 implementation worker. Every BLE permission (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `maxSdkVersion="30"` fallback, and `hardware.bluetooth_le` feature), `FileProvider` declaration and XML paths, framework-backed Compose theme, and `ComponentActivity` stub has been specified to compile cleanly under `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, and AGP `8.13.2` without extra XML theme dependencies.

---

## 6. Verification Method

Once the M1 worker writes the Gradle project (Part 1), these Part 2 files, and the `model/` files (Part 3) into `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:

1. **Build & Resource Linking Verification:**
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew assembleDebug testDebugUnitTest
   ```
   Confirm exit code `0` (proves `aapt2` links `@string/app_name`, `@style/Theme.SmartFrisbeeTelemetry`, `@xml/file_paths`, `AndroidManifest.xml` merges cleanly, and `MainActivity.kt` compiles with Compose/Material3).
2. **Merged Manifest Inspection:**
   Inspect `app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml` to verify:
   - `BLUETOOTH_SCAN` has `android:usesPermissionFlags="neverForLocation"`
   - `BLUETOOTH_CONNECT` is present
   - `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` each have `android:maxSdkVersion="30"`
   - `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` is present
   - `androidx.core.content.FileProvider` resolves `android:authorities="com.smartfrisbee.telemetry.fileprovider"`, `android:exported="false"`, `android:grantUriPermissions="true"`
   - `.MainActivity` has `android:exported="true"` and `MAIN`/`LAUNCHER` intent filter.
3. **Invalidation Conditions:**
   - If `app/build.gradle.kts` changes `namespace` or `applicationId`, update `MainActivity.kt` package and verify `${applicationId}.fileprovider`.
   - If M4 later switches `MainActivity` to `AppCompatActivity` or adds XML Material components, update `themes.xml` parent and add the corresponding dependency.

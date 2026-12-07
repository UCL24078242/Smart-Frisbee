# M1 Iteration 1 Handoff Report — Toolchain Bootstrap & Android Project Skeleton

**Handoff Type:** Hard (Task Complete)

---

## 1. Observation

### 1.1 User-Space Toolchain Installed (`sudo`-free)
- **Temurin JDK 21 (`21.0.13.1+2`)** installed at `/home/ayman/Android/jdks/jdk-21`:
  - Archive verified with SHA-256 `bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e` (`temurin-jdk21.tar.gz: OK`).
  - `java -version`: `openjdk version "21.0.13.1" 2026-11-17 LTS`, `OpenJDK Runtime Environment Temurin-21.0.13.1+2 (build 21.0.13.1+2-LTS)`.
  - `javac -version`: `javac 21.0.13.1`.
- **Android SDK** installed at `/home/ayman/Android/Sdk`:
  - `commandlinetools-linux-16111833_latest.zip` verified with SHA-1 `e025545c62a8e64c7559119566a569fb1dec5f60` (`OK`).
  - Packages installed via `sdkmanager`: `cmdline-tools;latest`, `platform-tools`, `platforms;android-36`, `build-tools;36.0.0` (plus `build-tools;35.0.0` auto-installed by AGP `8.13.2` after licenses were accepted).
- **Gradle `8.14.3` Wrapper** generated inside `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
  - `gradle-8.14.3-bin.zip` verified with SHA-256 `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531` (`OK`).
  - `./gradlew --version --no-daemon` (with `JAVA_HOME="$HOME/Android/jdks/jdk-21"`) output:
    - `Gradle 8.14.3`
    - `Launcher JVM: 21.0.13.1 (Eclipse Adoptium 21.0.13.1+2-LTS)`
    - `Daemon JVM: /home/ayman/Android/jdks/jdk-21 (from org.gradle.java.home)`

### 1.2 Files Created in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`
- Gradle & project config:
  - `settings.gradle.kts` (`rootProject.name = "SmartFrisbeeTelemetry"`, `include(":app")`)
  - `gradle.properties` (`org.gradle.java.home=/home/ayman/Android/jdks/jdk-21`, `android.useAndroidX=true`, `android.nonTransitiveRClass=true`)
  - `local.properties` (`sdk.dir=/home/ayman/Android/Sdk`)
  - `build.gradle.kts` (AGP `8.13.2`, Kotlin `2.3.21`, Compose plugin `2.3.21`, Serialization plugin `2.3.21`)
  - `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties`
  - `app/build.gradle.kts` (`namespace = "com.smartfrisbee.telemetry"`, `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35`, `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`, `compose-bom:2026.06.01`, `core-ktx:1.18.0`, `activity-compose:1.13.0`, `lifecycle-runtime-compose:2.10.0`, `lifecycle-viewmodel-compose:2.10.0`, `navigation-compose:2.9.8`, `kotlinx-coroutines-android:1.11.0`, `kotlinx-serialization-json:1.11.0`, `junit:junit:4.13.2`, `kotlinx-coroutines-test:1.11.0`)
  - `app/proguard-rules.pro`
- Manifest, Resources & Activity stub:
  - `app/src/main/AndroidManifest.xml`
  - `app/src/main/res/xml/file_paths.xml`
  - `app/src/main/res/values/strings.xml`
  - `app/src/main/res/values/themes.xml`
  - `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`
- Pure-Kotlin Domain Models & Contracts (verified zero `android.*` imports):
  - `app/src/main/java/com/smartfrisbee/telemetry/model/BleUuids.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/model/DiscState.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/model/TelemetryModels.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/model/ControlCommand.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/model/Contracts.kt`
- Unit Tests:
  - `app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt` (10 test methods)

### 1.3 Build, Test, Lint & Integrity Results
1. **Gradle Version Check:**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew --version --no-daemon`
   - Exit code: `0` (Gradle `8.14.3` on Temurin `21.0.13.1+2-LTS`).
2. **Build & Unit Tests:**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew assembleDebug testDebugUnitTest --no-daemon`
   - Exit code: `0` (`BUILD SUCCESSFUL in 3m 7s`, `43 actionable tasks: 42 executed, 1 from cache`).
   - Test XML (`app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml`): `tests="10" skipped="0" failures="0" errors="0"`:
     - `bleUuidsAndOpcodesMatchSpec`
     - `contractsCanBeFakedOnPureJvm`
     - `discStatusUnsignedBoundsAndZeroRateGuard`
     - `controlCommandOpcodesAndUnsignedPayloads`
     - `sampleFlagsBitmaskAndUnsignedWordHandling`
     - `transferProgressAndConnectionState`
     - `telemetryChunkAndPartialTransferHelpers`
     - `discStateMappingAndStaticControlGating`
     - `statusFlagsBitmaskAndUnsignedByteHandling`
     - `telemetrySampleDerivedSpinAndUnsignedBounds`
3. **APK Artifact:**
   - `ls -lh ".../app/build/outputs/apk/debug/app-debug.apk"` → `19M` (`19M Nov 23 08:32`).
4. **Merged Manifest Verification (`app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml`):**
   - `minSdkVersion="26"`, `targetSdkVersion="35"`, `package="com.smartfrisbee.telemetry"`.
   - `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` each carry `android:maxSdkVersion="30"`.
   - `BLUETOOTH_SCAN` carries `android:usesPermissionFlags="neverForLocation"`; `BLUETOOTH_CONNECT` is present.
   - `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` is present.
   - `androidx.core.content.FileProvider` resolves `android:authorities="com.smartfrisbee.telemetry.fileprovider"`, `android:exported="false"`, `android:grantUriPermissions="true"`.
5. **Android Lint:**
   - Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew lintDebug --no-daemon`
   - Exit code: `0` (`BUILD SUCCESSFUL in 47s`, 0 errors; report at `app/build/reports/lint-results-debug.html`).
6. **Pure-Kotlin Model Isolation:**
   - `grep -R "import android\." ".../app/src/main/java/com/smartfrisbee/telemetry/model/"` → no matches (`NO_ANDROID_IMPORTS_IN_MODEL`).
7. **ESP32 Firmware Untouched Check:**
   - Workspace is not a git repo (`git status` exited `128: not a git repository`).
   - Verified via `stat` and `sha256sum` before and after work:
     - `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino | size=55423 | mtime=2026-11-05 11:40:01.000000000 +0000`
     - `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada  Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`

---

## 2. Logic Chain

1. Writing `settings.gradle.kts` and `gradle.properties` prior to `build.gradle.kts` enabled `gradle wrapper --gradle-version 8.14.3` to generate the wrapper cleanly without premature AGP/Kotlin plugin resolution (Observation 1.1, 1.2).
2. Pinning AGP `8.13.2`, `compileSdk = 36`, Kotlin `2.3.21` (`compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }`), `compose-bom:2026.06.01`, `core-ktx:1.18.0`, `lifecycle-*-compose:2.10.0`, `navigation-compose:2.9.8`, and `kotlinx-serialization-json:1.11.0` satisfied all AAR `minCompileSdk`/`minAndroidGradlePluginVersion` checks (`checkDebugAarMetadata` passed with zero errors) (Observation 1.2, 1.3).
3. Scoped BLE permissions (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `maxSdkVersion="30"` permissions, `hardware.bluetooth_le`), `FileProvider` XML paths, and `Theme.Material.Light.NoActionBar` compiled and linked cleanly without AppCompat/MDC XML dependencies (Observation 1.3.4, 1.3.5).
4. Keeping `model/*.kt` strictly pure Kotlin with explicit `init` bounds on `uint8`/`uint16`/`uint32` fields prevents JVM signed wraparound and lets M2/M3/M4/E2E tests run directly on the JVM (`ModelContractsTest` 10/10 pass) (Observation 1.3.2, 1.3.6).

---

## 3. Caveats

- **`JAVA_HOME` in non-login shells:** Because system `PATH` has no `java` binary, `./gradlew` shell script requires `export JAVA_HOME="$HOME/Android/jdks/jdk-21"` (even though `gradle.properties` sets `org.gradle.java.home` for the Gradle daemon). Downstream M2/M3/M4/E2E commands should export `JAVA_HOME="$HOME/Android/jdks/jdk-21"` and `ANDROID_HOME="$HOME/Android/Sdk"`.
- **Workspace is not a git repository:** `esp32_pico_imu_telemetry.ino` immutability was verified via `stat` and `sha256sum` rather than `git diff`.
- **Lint warnings:** `lintDebug` passes with 0 errors; non-blocking warnings are `OldTargetApi` (`targetSdk=35` vs `36`), `AndroidGradlePluginVersion`/`GradleDependency`/`NewerVersionAvailable` (intentionally pinned versions), `MissingApplicationIcon` (no `mipmap` launcher icon in M1), and `UnusedResources` (strings reserved for M3/M4 permission rationale and CSV share chooser).

---

## 4. Conclusion

Milestone M1 Iteration 1 is complete and verified. The user-space Temurin JDK 21, Android SDK API 36, and Gradle `8.14.3` Android project skeleton in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` builds `app-debug.apk` cleanly, passes all 10 `ModelContractsTest` JVM unit tests, passes `lintDebug`, adheres to all `ANDROID_BLE_APP_SPEC.md` and `PROJECT.md` M1 contracts, and leaves `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` untouched.

---

## 5. Verification Method

1. Run toolchain & build/test verification:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21"
   export ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   ./gradlew --version --no-daemon
   ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon
   ```
   Expected: exit code `0`, `app/build/outputs/apk/debug/app-debug.apk` present, `app/build/test-results/testDebugUnitTest/TEST-com.smartfrisbee.telemetry.model.ModelContractsTest.xml` reports `tests="10" skipped="0" failures="0" errors="0"`.
2. Inspect pure-Kotlin model isolation & firmware integrity:
   ```bash
   grep -R "import android\." "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model/"
   sha256sum "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"
   ```
   Expected: `grep` returns no matches; `sha256sum` matches `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.
3. **Invalidation conditions:** Any change to `gradle.properties`, `app/build.gradle.kts`, `AndroidManifest.xml`, or `model/*.kt` requires re-running `./gradlew assembleDebug testDebugUnitTest --no-daemon`.

## 2026-11-23T08:27:24Z

You are `android_worker_m1_1` (`teamwork_worker`) for **Milestone M1 Iteration 1: Toolchain Bootstrap & Android Project Skeleton**.
Working directory: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_worker_m1_1`

### Write Ownership
- User-space toolchain directories: `~/Android/jdks/jdk-21` and `~/Android/Sdk`
- Deliverable root `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`:
  - `settings.gradle.kts`, `gradle.properties`, `local.properties`, `build.gradle.kts`, `gradlew`, `gradlew.bat`, `gradle/wrapper/*`
  - `app/build.gradle.kts`, `app/proguard-rules.pro`
  - `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/file_paths.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values/themes.xml`
  - `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/model/{BleUuids,DiscState,TelemetryModels,ControlCommand,Contracts}.kt`
  - `app/src/test/java/com/smartfrisbee/telemetry/model/ModelContractsTest.kt`
- NEVER modify `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` or anything outside your ownership!

### Implementation Tasks
1. Execute `sudo`-free bootstrap from `android_explorer_m1_1/handoff.md` §4.1 (Temurin JDK 21 `21.0.13.1+2` in `~/Android/jdks/jdk-21`, Android SDK `cmdline-tools;latest`, `platform-tools`, `platforms;android-36`, `build-tools;36.0.0` in `~/Android/Sdk`, Gradle `8.14.3` wrapper in `test_app_ver1` after `settings.gradle.kts` & `gradle.properties`).
2. Write `local.properties`, `build.gradle.kts`, `app/build.gradle.kts` (using verified AGP `8.13.2` + `compileSdk = 36` + Kotlin `2.3.21` + `compose-bom:2026.06.01` + `core-ktx:1.18.0` + `lifecycle-*-compose:2.10.0` + `navigation-compose:2.9.8` + `kotlinx-serialization-json:1.11.0`).
3. Write `AndroidManifest.xml`, `res/xml/file_paths.xml`, `res/values/strings.xml`, `res/values/themes.xml`, `MainActivity.kt`.
4. Write all 5 pure-Kotlin `model/*.kt` files and `ModelContractsTest.kt` (all 10 unit test methods).
5. Run `./gradlew --version --no-daemon`, `./gradlew assembleDebug testDebugUnitTest --no-daemon`, confirm `esp32_pico_imu_telemetry.ino` untouched, verify `app/build/outputs/apk/debug/app-debug.apk` exists.

# Handoff Report — `android_challenger_m1_2` (Milestone M1 Iteration 1)

**Verdict: `APPROVE` / `CONFIRMED`**

---

## 1. Observation

### A. Gradle Build & Lint (`assembleDebug lintDebug --rerun-tasks --no-daemon`)
- **Initial concurrent-build anomaly (diagnosed):**
  - Run 1 (`08:35:35Z`): `./gradlew assembleDebug lintDebug --rerun-tasks --no-daemon` exited with code `1` at `:app:dexBuilderDebug`:
    `java.io.FileNotFoundException: .../app/build/intermediates/compile_and_runtime_not_namespaced_r_class_jar/debug/processDebugResources/R.jar (No such file or directory)` (yet `ls -la` immediately afterward showed `R.jar` present, `111580` bytes, `08:36`).
  - Run 2 (`08:36:49Z`, with `--stacktrace`): `:app:compileDebugKotlin` logged `Daemon compilation failed ... Could not close incremental caches ... class-attributes.tab ... IllegalStateException: Storage for [.../class-attributes.tab] is already registered`, fell back to `Compile without Kotlin daemon`, and finished with `Command exited with code 0` (`BUILD SUCCESSFUL in 1m 14s`, `48 actionable tasks: 48 executed`).
- **Clean isolated verification (`08:38:27Z`–`08:39:22Z`):**
  - Command:
    `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && ./gradlew assembleDebug lintDebug --rerun-tasks --no-daemon`
  - Result: **Command exited with code 0**, `BUILD SUCCESSFUL in 53s`, `48 actionable tasks: 48 executed` (no Kotlin daemon fallback, no missing-file error).
  - Artifacts verified on disk:
    - `app/build/outputs/apk/debug/app-debug.apk` (`18879502` bytes)
    - `app/build/reports/lint-results-debug.html` (`142192` bytes)
    - `app/build/reports/lint-results-debug.xml` (`12786` bytes)
    - `app/build/reports/lint-results-debug.txt` (`8216` bytes)
- **Lint Report (`app/build/reports/lint-results-debug.xml` & `.txt`):**
  - Summary: **`0 errors, 11 warnings`**:
    1. `OldTargetApi` (`app/build.gradle.kts:17`): `targetSdk = 35` (vs `compileSdk = 36`, intentional per `PROJECT.md:10`).
    2. `AndroidGradlePluginVersion` (`gradle/wrapper/gradle-wrapper.properties:3`): Gradle `8.14.3` vs `8.14.8`.
    3. `GradleDependency` (`app/build.gradle.kts:59,61,62,63`): newer versions available for `androidx.core:core-ktx` (`1.18.0` -> `1.19.1`), `lifecycle-runtime-compose` (`2.10.0` -> `2.11.1`), `lifecycle-viewmodel-compose` (`2.10.0` -> `2.11.1`), `navigation-compose` (`2.9.8` -> `2.10.2`).
    4. `NewerVersionAvailable` (`app/build.gradle.kts:72`): `kotlinx-serialization-json` (`1.11.0` -> `1.13.0`).
    5. `UnusedResources` (`app/src/main/res/values/strings.xml:4,5,6`): `ble_permission_rationale`, `location_permission_rationale`, `csv_share_chooser_title` (pre-declared in M1 for M3/M4).
    6. `MissingApplicationIcon` (`app/src/main/AndroidManifest.xml:33`): `<application>` has no `android:icon` set yet.
  - Zero manifest, permission, or API-level lint errors.
- **APK Manifest & Badging (`aapt2 dump badging app-debug.apk`):**
  - `package: name='com.smartfrisbee.telemetry' versionCode='1' versionName='1.0' compileSdkVersion='36'`, `minSdkVersion:'26'`, `targetSdkVersion:'35'`.
  - Permissions declared: `BLUETOOTH` (`maxSdkVersion='30'`), `BLUETOOTH_ADMIN` (`maxSdkVersion='30'`), `ACCESS_FINE_LOCATION` (`maxSdkVersion='30'`), `ACCESS_COARSE_LOCATION` (`maxSdkVersion='30'`), `BLUETOOTH_SCAN` (`usesPermissionFlags='neverForLocation'`), `BLUETOOTH_CONNECT`.
  - Features: `android.hardware.bluetooth_le` (`required="true"`), plus `aapt2`-implied `android.hardware.bluetooth` and `android.hardware.location` (from `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`).

### B. Pure-JVM Isolation of `model/*.kt`
- `grep -rn "android" "Android App/test_app_ver1/app/src/main/java/com/smartfrisbee/telemetry/model"` -> **`ZERO_ANDROID_REFERENCES_IN_MODEL`**.
- Inspected all 5 files in `model/` (`BleUuids.kt`, `Contracts.kt`, `ControlCommand.kt`, `DiscState.kt`, `TelemetryModels.kt`): only standard `java.util.UUID` and `kotlinx.coroutines.flow.{Flow, StateFlow}` are imported.
- Direct pure-JVM compilation using `K2JVMCompiler` (`kotlin-compiler-embeddable-2.3.21.jar`) with `-cp "$STDLIB_JAR:$COROUTINES_JAR:$ANNOTATIONS_JAR"` (no `android.jar` or `androidx.*` dependencies):
  - **Result:** `K2JVMCompiler exit code: 0`, emitting all 32 `.class` files in `com/smartfrisbee/telemetry/model/`.

### C. Protected Files & Scope Isolation
- `git status --short` -> `NOT_A_GIT_REPO` (checked via `stat` and `sha256sum` at both `08:35:31Z` and `08:39:28Z`, plus directory listings).
- `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`:
  - `size=55423`, `mtime=2026-11-05 11:40:01.000000000 +0000`, `ctime=2026-11-05 11:40:01.863168002 +0000`
  - `sha256=c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`
- `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`:
  - `size=4969`, `mtime=2026-11-05 11:40:01.000000000 +0000`, `ctime=2026-11-05 11:40:01.849167101 +0000`
  - `sha256=fccdc9552fd2b09b512110cc7bd74e4be364e611951ea4da636644bcb5def57d`
- `Android App/ANDROID_BLE_APP_SPEC.md`:
  - `size=10533`, `mtime=2026-11-23 08:04:41.356283763 +0000`, `ctime=2026-11-23 08:06:25.443962291 +0000`
  - `sha256=0f35a3c31a7bfd06e2b12befa5d68e16983fa467b787e623a511f589af1dd3f6`
- Directory scope: `Android App/` contains only `ANDROID_BLE_APP_SPEC.md` and `test_app_ver1/`. `Code/esp32_pico_imu_telemetry/` contains only original files.

---

## 2. Logic Chain
1. Because the isolated `./gradlew assembleDebug lintDebug --rerun-tasks --no-daemon` run (`task-75`) completed with exit code `0` and produced `app-debug.apk` and lint reports cleanly, while the first run (`task-12`) collided on `R.jar` and `task-54` hit a shared Kotlin daemon `class-attributes.tab` lock at the exact moment peer verification was dispatched, the earlier transient errors reflect concurrent `--rerun-tasks` execution in the shared `test_app_ver1/app/build` workspace rather than a defect in M1's Gradle setup.
2. Because `lint-results-debug.xml` reports `0 errors` and all `11` warnings are benign/expected for an M1 skeleton (`OldTargetApi`, dependency version hints, 3 pre-declared M3/M4 strings, and `MissingApplicationIcon`), and `aapt2 dump badging` confirms all required Android 12+ and legacy BLE permissions (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION` / `BLUETOOTH` / `BLUETOOTH_ADMIN` capped at `maxSdkVersion=30`), the manifest and lint posture satisfies M1 requirements.
3. Because `model/*.kt` contains zero `android`/`androidx` references and compiles cleanly via `K2JVMCompiler` with only `kotlin-stdlib`, `kotlinx-coroutines-core-jvm`, and `annotations` on the classpath, M2/M3/E2E pure-JVM domain-model reuse is empirically verified.
4. Because `esp32_pico_imu_telemetry.ino` and `python_telemetry_logger.py` retain `2026-11-05` `mtime`/`ctime` timestamps and `ANDROID_BLE_APP_SPEC.md` retains its pre-request `08:04:41Z` `mtime` with identical SHA-256 checksums across checks, all protected files remain unmodified.

---

## 3. Caveats & Non-Blocking Advisories
- **Concurrent Gradle builds:** Running two `./gradlew --rerun-tasks` commands concurrently against the same `test_app_ver1/app/build` directory (especially with `org.gradle.parallel=true` and shared Kotlin compiler daemon) can trigger `R.jar` / `class-attributes.tab` races. Serialize Gradle invocations per working tree or isolate `--project-cache-dir`.
- **Implied `android.hardware.location` feature (non-blocking, M3/M4 cleanup):** `aapt2 dump badging` shows `uses-implied-feature: name='android.hardware.location'` because `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` are declared without `<uses-feature android:name="android.hardware.location" android:required="false" />`. Adding `required="false"` in M3/M4 avoids excluding rare Android 8–11 devices without GPS hardware.
- **M1 vs `PROJECT.md` dependency versions (non-blocking):** `app/build.gradle.kts` uses `compose-bom:2026.06.01`, `navigation-compose:2.9.8`, `lifecycle-*:2.10.0`, `kotlinx-serialization-json:1.11.0`, whereas `PROJECT.md` line 11/13 mentions newer coordinates (`2026.11.01`, `2.10.2`, `2.11.1`, `1.13.0`); builds and compiles cleanly as configured.
- **Lint `MissingApplicationIcon` & `UnusedResources`:** Expected in M1 skeleton; should be resolved in M4 when UI/launcher icon and permission/share flows are wired.
- **Unit test execution:** `testDebugUnitTest` was not executed by this challenger instance (assigned to `android_challenger_m1_1`), though `ModelContractsTest.kt` was inspected.

---

## 4. Conclusion
**Verdict: `APPROVE` / `CONFIRMED`** for Milestone M1 Iteration 1 on toolchain, build, lint compliance, pure-JVM `model/` isolation, and protected-file scope isolation.

### Challenge Summary
**Overall risk assessment**: LOW

| Check | Expected | Actual | Result |
|---|---|---|---|
| Isolated `assembleDebug lintDebug --rerun-tasks --no-daemon` | Exit 0, APK + lint reports | Exit 0 (`53s`, 48 tasks), APK & reports generated | PASS |
| `lint-results-debug.xml` / `.txt` | 0 errors, no hidden BLE/API issues | 0 errors, 11 benign/M1-expected warnings | PASS |
| `aapt2 dump badging app-debug.apk` | Spec BLE permissions & flags | `BLUETOOTH_SCAN(neverForLocation)`, `BLUETOOTH_CONNECT`, legacy `maxSdkVersion=30` | PASS |
| `model/*.kt` pure-JVM compilation (`K2JVMCompiler`, no `android.jar`) | Zero `android.*` imports, exit 0 | 0 `android` matches, 32 `.class` files emitted, exit 0 | PASS |
| Protected files (`*.ino`, `*.py`, `ANDROID_BLE_APP_SPEC.md`) | Unmodified (`stat` + `sha256sum`) | `2026-11-05` / `08:04:41Z` timestamps, hashes intact | PASS |

---

## 5. Verification Method
1. Build & lint (run cleanly without concurrent Gradle builds in `test_app_ver1`):
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   ./gradlew assembleDebug lintDebug --rerun-tasks --no-daemon
   ```
   Inspect `app/build/reports/lint-results-debug.xml` and `app/build/reports/lint-results-debug.txt`.
2. Pure-JVM compilation of `model/*.kt`:
   ```bash
   grep -rn "android" app/src/main/java/com/smartfrisbee/telemetry/model
   # Compile model/*.kt with K2JVMCompiler using only kotlin-stdlib-2.3.21.jar,
   # kotlinx-coroutines-core-jvm-1.11.0.jar, and annotations-23.0.0.jar
   ```
3. Protected-file integrity:
   ```bash
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace"
   stat -c "%n | size=%s | mtime=%y | ctime=%z" \
     "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino" \
     "Code/esp32_pico_imu_telemetry/python_telemetry_logger.py" \
     "Android App/ANDROID_BLE_APP_SPEC.md"
   sha256sum \
     "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino" \
     "Code/esp32_pico_imu_telemetry/python_telemetry_logger.py" \
     "Android App/ANDROID_BLE_APP_SPEC.md"
   ```
   Invalidation condition: any lint `Error`, non-zero `K2JVMCompiler` exit code on pure JVM, any `android.*` import in `model/*.kt`, or any SHA-256/timestamp change on the three protected files.

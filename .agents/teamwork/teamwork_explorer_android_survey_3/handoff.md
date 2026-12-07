# Android Environment & Workspace Survey — Handoff Report

**Core Finding:** `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` does not exist yet, and **no JDK, Android SDK, Gradle installation, or `.gradle`/`.m2` caches are currently installed** on this Arch Linux host (`sudo` also requires a password). However, **all upstream repositories are reachable online (HTTP 200)**, so the toolchain can be bootstrapped either cleanly in user space (`~/Android/jdks/jdk-21` + `~/Android/Sdk` via `commandlinetools` + Gradle Wrapper, no `sudo` needed) or by the user completing `pacman`/`yay` installation (an un-installed `android-studio-2026.2.2.9-1` package built at 08:12 is sitting in `~/.cache/yay/android-studio/`).

---

## 1. Observation

### 1.1 Workspace & Target App Directory
- Directory listing of `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App`:
  - Contains **0 subdirectories** and **1 file**: `ANDROID_BLE_APP_SPEC.md` (`10533` bytes).
  - `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` **does not exist**.
- Workspace root `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace` contains: `.agents`, `3D Prints`, `Android App`, `Code`, `Code of Practice`, `Decision Matrix`, `Footprints`, `Literature_Review`, `PCB`, `Risk Assessment`, `datasheets`.
- Disk space on `/home` (`/dev/nvme0n1p4`): `170G` total, `118G` used, `44G` available (`74%`).
- OS: `Linux ayman-arch-thinkpad 7.3.4-arch1-2 #1 SMP PREEMPT_DYNAMIC Thu, 12 Nov 2026 20:11:37 +0000 x86_64 GNU/Linux`.

### 1.2 Java / JDK Installations
- `which java javac` → neither `java` nor `javac` is in `PATH`.
- `JAVA_HOME=` (unset).
- `/usr/lib/jvm` → `ls: cannot access '/usr/lib/jvm': No such file or directory`.
- `pacman -Qs 'jdk|jre|java|android|gradle|kotlin'` → no JDK, JRE, Gradle, or Kotlin Arch packages installed.
- The only Java binary found anywhere in `/home/ayman` is MATLAB's bundled legacy JRE at `/home/ayman/matlab/sys/java/jre/glnxa64/jre/bin/java`:
  - `java version "1.8.0_202"` (Java 8 JRE only — no `javac`, incompatible with AGP 8+/9+).
- **Uninstalled AUR build artifact discovered:** `~/.cache/yay/android-studio/` (timestamps `Nov 23 08:09–08:12`) contains:
  - `android-studio-2026.2.2.9-1-x86_64.pkg.tar.zst` (`1,495,992,076` bytes / `1.4G`)
  - `android-studio-rabbit2-patch1-linux.tar.gz` (`1,589,479,657` bytes)
  - `pacman -Q android-studio` → `error: package 'android-studio' was not found` (built by `yay`/`makepkg`, not yet installed).
  - Inspecting `opt/android-studio/jbr/release` and `opt/android-studio/product-info.json` inside that `.pkg.tar.zst` via `bsdtar` shows:
    - Android Studio `AI-262.10968.63.2622.16840690` (`2026.2.2` Rabbit 2 Patch 1), `minRequiredJavaVersion: 25`
    - Bundled JetBrains Runtime (`jbr`): `JAVA_VERSION="25.0.4"`, `JAVA_RUNTIME_VERSION="25.0.4+-16339643-b508.27"`.

### 1.3 Android SDK & CLI Tools
- `ANDROID_HOME=` (unset), `ANDROID_SDK_ROOT=` (unset).
- Checked `~/Android/Sdk`, `/opt/android-sdk`, `/opt/android`, `/usr/lib/android-sdk`, `~/.android`, `~/.config/Google`, `~/.cache/Google`: none exist.
- `which sdkmanager adb avdmanager` → none found in `PATH`.
- `sudo -n true` → `sudo: a password is required` (non-interactive privilege escalation is unavailable).
- Arch `extra` repo packages available (if user runs `sudo pacman -S`):
  - `jdk17-openjdk` (`17.0.21.1.u2-1`)
  - `jdk21-openjdk` (`21.0.13.1.u2-1`)
  - `gradle` (`9.9.0-1`, depends on `java-environment>=21`)
  - `android-tools` (`37.0.0.p1-1`)

### 1.4 Gradle, Caches & Network Reachability
- `which gradle` → not found.
- `~/.gradle`, `~/.gradle/wrapper/dists`, `~/.m2/repository` → none exist (`No such file or directory`).
- `/var/cache/pacman/pkg` → no cached `jdk`/`jre`/`java`/`android`/`gradle`/`kotlin` packages.
- Available standard download/archive tools: `/usr/bin/curl`, `/usr/bin/wget`, `/usr/bin/unzip`, `/usr/bin/tar` (and `bsdtar`).
- **Network reachability (verified HTTP 200):**
  - Google Maven (`https://dl.google.com/dl/android/maven2/master-index.xml`) → `HTTP/2 200`
  - Maven Central (`https://repo.maven.apache.org/maven2/`) → `HTTP/2 200`
  - Gradle Distributions (`https://services.gradle.org/distributions/` & `gradle-8.13-bin.zip`, `gradle-8.14.3-bin.zip`, `gradle-9.5.0-bin.zip`, `https://services.gradle.org/versions/current` → `9.9.2`) → `HTTP/1.1 200 OK` / `307` redirect to CDN
  - Android SDK Repository (`https://dl.google.com/android/repository/repository2-3.xml` & `commandlinetools-linux-16111833_latest.zip`) → `HTTP/2 200`
  - Adoptium Temurin JDK 21 API (`https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse?project=jdk`) → `HTTP/2 307` to `OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz`
  - JitPack (`https://jitpack.io`) → `HTTP/2 200`

### 1.5 Verified Upstream Artifact Versions (Queried Live 2026-11-23)
| Component | Verified Stable Versions on Maven/Repo | Notes from `.pom` / `.module` |
|---|---|---|
| **AGP (`com.android.tools.build:gradle`)** | `8.13.2`, `9.0.1` … `9.5.2` (latest `9.5.2`) | `8.13.2` `.module` built with Gradle `8.13`, `jvm.version=11`; `9.5.2` `.module` built with Gradle `9.6.0`, `jvm.version=17`, runtime dep `kotlin-gradle-plugin:2.2.10` |
| **Gradle** | `8.13`, `8.14.3`, `9.5.0`, `9.9.2` (latest `9.9.2`) | Gradle 8.x supports JDK 17–24 (not JDK 25); Gradle 9.x supports JDK 17–25 |
| **Kotlin (`kotlin-gradle-plugin` & `plugin.compose`)** | `2.2.21`, `2.3.21`, `2.4.21` (latest stable `2.4.21`) | `org.jetbrains.kotlin.plugin.compose` available through `2.4.21` |
| **KSP (`com.google.devtools.ksp`)** | `2.3.0` … `2.3.14` (latest `2.3.14`) | Independent KSP2 versions align cleanly with Kotlin 2.3.x+ |
| **Compose BOM (`androidx.compose:compose-bom`)** | `2026.11.01` (animation/foundation/ui `1.13.0`) | On `dl.google.com` |
| **AndroidX Core KTX** | `1.19.1` | Latest non-alpha on `dl.google.com` |
| **AndroidX Activity Compose** | `1.13.0` | Latest non-alpha on `dl.google.com` |
| **AndroidX Lifecycle ViewModel Compose** | `2.11.1` | Latest non-alpha on `dl.google.com` |
| **AndroidX Navigation Compose** | `2.10.2` | On `dl.google.com` |
| **AndroidX Room (`room-runtime`, `room-ktx`, `room-compiler`)** | `2.8.5` | On `dl.google.com` |
| **Kotlinx Coroutines (`-android`, `-test`)** | `1.11.0` | On Maven Central |
| **Kotlinx Serialization JSON** | `1.13.0` | On Maven Central |
| **Nordic BLE (`no.nordicsemi.android:ble`)** | `2.11.0` | On Maven Central |
| **Vico (`com.patrykandpatrick.vico:compose-m3`)** | `3.3.1` | Latest stable on Maven Central (no JitPack needed) |
| **JUnit 4 (`junit:junit`)** | `4.13.2` | On Maven Central |
| **Android SDK Platforms** | `platforms;android-35`, `platforms;android-36`, `platforms;android-37.0`..`37.2` | On `dl.google.com/android/repository/repository2-3.xml` |
| **Android SDK Build-Tools** | `build-tools;35.0.1`, `build-tools;36.0.0`, `build-tools;36.1.0`, `build-tools;37.0.0` | Non-obsolete on `repository2-3.xml` |
| **Android Command-Line Tools** | `commandlinetools-linux-16111833_latest.zip` | Contains `sdkmanager` |

---

## 2. Logic Chain

1. **Build environment is currently blank (Observation 1.2, 1.3, 1.4):** No `java`, `javac`, `ANDROID_HOME`, `sdkmanager`, `gradle`, or `.gradle`/`.m2` caches exist today. Therefore `test_app_ver1` **cannot** rely on pre-cached offline dependencies or system-wide SDK/JDK paths until a toolchain is installed.
2. **Root/system package install cannot run unattended, but user-space bootstrap can (Observation 1.3, 1.4):** Because `sudo` prompts for a password, automated build agents cannot run `pacman -S jdk21-openjdk` or install `~/.cache/yay/android-studio/android-studio-2026.2.2.9-1-x86_64.pkg.tar.zst`. However, `curl`, `tar`, `unzip`, `44G` free disk space, and full HTTPS access to Adoptium, Google Android Repo, Google Maven, Maven Central, and Gradle Distributions are available. Thus, installing a portable **JDK 21** (e.g., `~/.local/jdks/jdk-21` or `~/Android/jdks/jdk-21`) and **Android SDK** (`~/Android/Sdk` via `commandlinetools-linux-16111833_latest.zip` + `yes | sdkmanager --licenses`) requires **zero root privileges** and enables full `./gradlew assembleDebug testDebugUnitTest` execution. (Alternatively, the user can run `sudo pacman -U ~/.cache/yay/android-studio/android-studio-2026.2.2.9-1-x86_64.pkg.tar.zst` and `sudo pacman -S jdk21-openjdk`.)
3. **Avoid the JDK 25 / Gradle 8.x trap (Observation 1.2, 1.5):** The cached Android Studio `2026.2.2.9` bundles JBR `25.0.4`. If an implementer extracts or points `JAVA_HOME` at JBR 25 while using AGP `8.13.2` + Gradle `8.13`/`8.14.3`, Gradle 8.x will fail on Java 25. Using **Temurin JDK 21** (or `jdk21-openjdk`) avoids this completely because JDK 21 is supported by both AGP 8.x/Gradle 8.x and AGP 9.x/Gradle 9.x.
4. **AGP 8.13.2 vs AGP 9.x selection (Observation 1.5):**
   - **Recommended safe baseline: AGP `8.13.2` + Gradle `8.14.3` (or `8.13`) + Kotlin `2.3.21`** with `compileSdk = 36`, `targetSdk = 35` (or `36`), `minSdk = 26`. Why: AGP 8.13.x uses standard `com.android.application` + `org.jetbrains.kotlin.android` + `org.jetbrains.kotlin.plugin.compose` + `com.google.devtools.ksp` with stable behavior and zero AGP 9.0 migration surprises (AGP 9.x switched to built-in Kotlin and breaks projects applying `org.jetbrains.kotlin.android` unless migrated to `android.builtInKotlin=false` or AGP 9 DSL).
   - If using `AGP 9.5.2` + `Gradle 9.5.0`/`9.9.2`, omit `org.jetbrains.kotlin.android` (use AGP 9 built-in Kotlin) and pair with Kotlin `2.2.10+` / `org.jetbrains.kotlin.plugin.compose`.
5. **Library stack fit for `ANDROID_BLE_APP_SPEC.md` and unit-testability (Observation 1.5 & `ANDROID_BLE_APP_SPEC.md`):**
   - **UI:** Jetpack Compose (`compose-bom:2026.11.01`, Material 3, `activity-compose:1.13.0`, `lifecycle-viewmodel-compose:2.11.1`, `navigation-compose:2.10.2`) directly matches `ANDROID_BLE_APP_SPEC.md` §5.
   - **Charts (4 tabbed plots):** Either **Compose `Canvas`** (zero extra charting transitive dependencies, full control over dual-axis/mag-vs-gyro handover highlight, zero JitPack risk, deterministic layout) OR **Vico `3.3.1`** (`com.patrykandpatrick.vico:compose-m3:3.3.1`, on Maven Central). Avoid `MPAndroidChart` (`JitPack`) unless specifically desired, as Compose `Canvas` or `Vico` avoids AndroidView interop and JitPack availability dependency.
   - **BLE:** Custom serialized GATT command queue wrapping Android `BluetoothGatt` (`StateFlow`/`Channel`/mutex actor) OR `no.nordicsemi.android:ble:2.11.0`. Note: keeping the binary packet codec (`ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)`), transfer/resume state machine (`next_missing_idx`, `ACK_FLIGHT` gating), and CSV serializer in **pure Kotlin JVM classes** allows `testDebugUnitTest` (JUnit `4.13.2` + `kotlinx-coroutines-test:1.11.0`) to verify all Acceptance Criteria fast on the JVM without requiring an Android emulator or Robolectric.
   - **Persistence:** **Room `2.8.5` + KSP `2.3.14`** (or lightweight **binary sample files + JSON flight index** via `kotlinx-serialization-json:1.13.0` / `org.json`). Note: `ANDROID_BLE_APP_SPEC.md` §4.5 explicitly permits `(Room DB / binary file)`. Binary sample files (`flight_<id>.bin` of raw 32-byte records + JSON metadata index) avoid KSP annotation-processing overhead and schema migrations while storing 1,240+ samples at 39.7 KB/flight with O(1) append/resume; Room `2.8.5` is also straightforward if relational querying is preferred.

---

## 3. Caveats

- **No Android device / emulator checked for runtime instrumentation:** Because `adb` and `avdmanager` are not installed, physical device attachment or emulator acceleration (`/dev/kvm`) was not verified; Acceptance Criteria target `assembleDebug` and `testDebugUnitTest` (JVM unit tests), which do not require a device or emulator.
- **KSP / Kotlin exact patch pairing:** If Room + KSP is chosen, verify the exact KSP version supports the chosen Kotlin `2.3.21` (e.g., KSP2 `2.3.6`–`2.3.14` is decoupled from Kotlin patch releases since KSP2, but confirm during Gradle sync).
- **OneDrive path spaces:** The project path `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` contains spaces (`OneDrive`, `Year 3`, `Third Year Project`, `Android App`). All Gradle scripts, `local.properties`, and shell invocations must properly quote paths, and OneDrive sync locks should be watched if building inside a synced folder.

---

## 4. Conclusion & Concrete Recommendations

### 4.1 Toolchain Bootstrap Prerequisite (Must Happen Before `assembleDebug`)
Because no JDK or Android SDK exists yet, the orchestrator should choose one of:
- **Option A (No `sudo` required — Agent-executable user-space setup):**
  1. Download Adoptium Temurin JDK 21 (`OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz` via `https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse?project=jdk`) into `~/Android/jdks/jdk-21` (set `JAVA_HOME` / `org.gradle.java.home`).
  2. Download `https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip` into `~/Android/Sdk/cmdline-tools/latest`.
  3. Run `yes | sdkmanager --licenses` and install:
     `sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"` (plus `"platforms;android-35"` if targeting 35).
  4. Write `sdk.dir=/home/ayman/Android/Sdk` in `test_app_ver1/local.properties` and include a standard Gradle Wrapper (`gradle/wrapper/gradle-wrapper.jar` + `gradlew`) in `test_app_ver1`.
- **Option B (User-assisted system install):**
  Ask the user to run `sudo pacman -S jdk21-openjdk android-tools` (and optionally `sudo pacman -U ~/.cache/yay/android-studio/android-studio-2026.2.2.9-1-x86_64.pkg.tar.zst`), then run `sdkmanager` in user space for `platforms;android-36` and `build-tools;36.0.0`.

### 4.2 Recommended Compatible Versions for `test_app_ver1`
| Item | Recommended Value | Rationale |
|---|---|---|
| **JDK** | **JDK 21** (Temurin `21.0.13` or `jdk21-openjdk`) | Compatible with both Gradle 8.x and 9.x; avoids Java 25 vs Gradle 8 mismatch |
| **Gradle Wrapper** | **`8.14.3`** (or `8.13`) | Verified on `services.gradle.org`; matches AGP `8.13.2` |
| **Android Gradle Plugin (AGP)** | **`8.13.2`** | Latest stable 8.x on Google Maven; avoids AGP 9.x built-in Kotlin breaking changes |
| **Kotlin + Compose Compiler Plugin** | **`2.3.21`** (`org.jetbrains.kotlin.android` + `org.jetbrains.kotlin.plugin.compose`) | Latest stable 2.3.x on Maven Central |
| **`compileSdk`** | **`36`** | Matches `platforms;android-36` & `build-tools;36.0.0` |
| **`targetSdk`** | **`35`** (or `36`) | Android 15/16; stable BLE permission behavior (`BLUETOOTH_SCAN` `neverForLocation`, `BLUETOOTH_CONNECT`) |
| **`minSdk`** | **`26`** (Android 8.0) | Clean `java.time` / `ByteBuffer` / modern BLE APIs without legacy API <26 shims, while covering Android 11 legacy location fallback (`<= 30`) |
| **Compose BOM** | **`2026.11.01`** | Latest BOM on Google Maven (Compose `1.13.0` + Material 3) |
| **Core / Activity / Lifecycle / Nav** | `core-ktx:1.19.1`, `activity-compose:1.13.0`, `lifecycle-viewmodel-compose:2.11.1`, `navigation-compose:2.10.2` | All verified non-alpha releases on `dl.google.com` |
| **Coroutines** | `kotlinx-coroutines-android:1.11.0`, `kotlinx-coroutines-test:1.11.0` | Verified on Maven Central |
| **Charting (4 plots)** | **Custom Jetpack Compose `Canvas`** (primary) or **`Vico 3.3.1`** (`compose-m3`) | Custom Compose `Canvas` adds 0 dependencies, renders Orientation/Speed/Spin/Accel cleanly with mag-handover shading, and avoids JitPack |
| **Persistence** | **Binary flight files (`.bin`) + `kotlinx-serialization-json:1.13.0` index** (or **Room `2.8.5` + KSP `2.3.14`**) | Binary `.bin` + JSON is fast, zero-KSP, trivial to resume from `next_missing_idx`, and directly testable on JVM |
| **BLE Stack** | **Custom serialized `BluetoothGatt` queue/actor** (or `no.nordicsemi.android:ble:2.11.0`) | Custom serialized queue with a pure-Kotlin transport/state-machine interface makes Acceptance Criteria unit tests 100% deterministic on JVM |
| **Unit Testing** | `junit:4.13.2`, `kotlinx-coroutines-test:1.11.0` | Runs offline-free after initial download via `./gradlew testDebugUnitTest` |

---

## 5. Verification Method

To independently re-verify every environment claim in this report:
1. **Workspace & `test_app_ver1` absence:**
   - Run `ls -la "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App"` → confirm only `ANDROID_BLE_APP_SPEC.md` exists.
2. **JDK / SDK / Gradle absence:**
   - Run `which java javac gradle adb sdkmanager` and `ls -la /usr/lib/jvm ~/.gradle ~/.m2 ~/Android/Sdk` → confirm none exist.
   - Check cached Studio JBR version: `bsdtar -xOf ~/.cache/yay/android-studio/android-studio-2026.2.2.9-1-x86_64.pkg.tar.zst opt/android-studio/jbr/release`.
3. **Upstream reachability & metadata:**
   - `curl -sI https://dl.google.com/dl/android/maven2/master-index.xml` → `200`
   - `curl -s https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/8.13.2/gradle-8.13.2.module` → confirms Gradle `8.13` / `jvm.version: 11`.
   - `curl -sI https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip` → `200`.
4. **Invalidation conditions:**
   - Any recommendations in §4.2 assume network access remains available for initial Gradle/SDK bootstrap, or that the user installs `android-studio` / `jdk21-openjdk` / `Android/Sdk` beforehand (in which case re-check `ANDROID_HOME` and `JAVA_HOME` before generating `local.properties`).

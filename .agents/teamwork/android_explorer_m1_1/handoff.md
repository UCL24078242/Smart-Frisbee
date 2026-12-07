# M1 Part 1 Blueprint: Toolchain Bootstrap & Gradle Build Design — Handoff Report

**Core Finding:** All upstream toolchain archives (Temurin JDK `21.0.13.1+2`, Android `commandlinetools-linux-16111833_latest.zip`, Gradle `8.14.3`) are verified and ready for `sudo`-free user-space installation, **however** inspecting the actual `.aar` `aar-metadata.properties` files on `dl.google.com` revealed that `compose-bom:2026.11.01`, `core-ktx:1.19.1`, `lifecycle-viewmodel-compose:2.11.1`, and `navigation-compose:2.10.2` all require `minCompileSdk=37` (or `37.1`) and `minAndroidGradlePluginVersion=9.1.0` — so building with AGP `8.13.2` + `compileSdk = 36` requires pinning the AGP-8.x/SDK-36 compatible versions (`compose-bom:2026.06.01`, `core-ktx:1.18.0`, `activity-compose:1.13.0`, `lifecycle-viewmodel-compose:2.10.0`, `navigation-compose:2.9.8`) and replacing deprecated Kotlin 2.3 `kotlinOptions` with `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`.

---

## 1. Observation

### 1.1 Host Environment & Target Paths
- Verified via `uname -a`, `id`, `which`, `ls`:
  - Kernel/Arch: `Linux ayman-arch-thinkpad 7.3.4-arch1-2 ... x86_64 GNU/Linux`
  - User: `uid=1000(ayman)`, `HOME=/home/ayman`
  - Available CLI utilities: `/usr/bin/curl`, `/usr/bin/wget`, `/usr/bin/unzip`, `/usr/bin/tar`, `/usr/bin/sha256sum`, `/usr/bin/python3`.
  - `/home/ayman/Android` does **not** exist (`No such file or directory`).
  - `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App` contains only `ANDROID_BLE_APP_SPEC.md` (`10533` bytes); `test_app_ver1` does **not** exist.
  - `pgrep -a -i onedrive` → `no onedrive daemon running`, and `mount | grep -i onedrive` returned empty (path is on local NVMe ext4 filesystem, though containing spaces).

### 1.2 Verified Toolchain Archives & Layouts
- **Temurin JDK 21 (Adoptium API query 2026-11-23):**
  - Release: `jdk-21.0.13.1+2_adopt`
  - Archive: `OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz`
  - URL: `https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz`
  - SHA-256: `bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e`
- **Android SDK Command-Line Tools (`repository2-3.xml` + HTTP Range ZIP CD inspection):**
  - URL: `https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip`
  - Size: `181052239` bytes, SHA-1: `e025545c62a8e64c7559119566a569fb1dec5f60`
  - Zip entries start with `cmdline-tools/bin/avdmanager`, `cmdline-tools/bin/d8`, etc. (top-level folder inside zip is `cmdline-tools/`, so it must be relocated to `$HOME/Android/Sdk/cmdline-tools/latest` for `sdkmanager` to recognize `--sdk_root`).
  - Exact `repository2-3.xml` package paths verified: `"cmdline-tools;latest"`, `"platform-tools"`, `"platforms;android-36"`, `"build-tools;36.0.0"` (also `"platforms;android-37.1"` and `"build-tools;37.0.0"` exist if AGP 9.x/SDK 37 were chosen).
- **Gradle `8.14.3` (`services.gradle.org` + HTTP Range ZIP CD inspection):**
  - URL: `https://services.gradle.org/distributions/gradle-8.14.3-bin.zip` (redirects `307` to GitHub release asset)
  - SHA-256 (`gradle-8.14.3-bin.zip.sha256`): `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531`
  - Zip entries start with `gradle-8.14.3/`, `gradle-8.14.3/bin/gradle`.

### 1.3 Verified Plugin & Dependency Coordinates (Critical AAR & Kotlin Compatibility Findings)
- **Plugins (HTTP 200 verified):**
  - `com.android.application:8.13.2` (`gradle-8.13.2.module` built with Gradle `8.13`, `org.gradle.jvm.version: 11`)
  - `org.jetbrains.kotlin.android:2.3.21` (`kotlin-gradle-plugin-2.3.21.module` built with Gradle `8.14`)
  - `org.jetbrains.kotlin.plugin.compose:2.3.21` (HTTP 200)
  - `org.jetbrains.kotlin.plugin.serialization:2.3.21` (HTTP 200)
- **Kotlin `2.3.21` DSL change:**
  - In Kotlin `2.3.x`, `android { kotlinOptions { jvmTarget = "17" } }` is deprecated/removed in favor of top-level `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }` (`import org.jetbrains.kotlin.gradle.dsl.JvmTarget`).
- **AAR `META-INF/com/android/build/gradle/aar-metadata.properties` inspection (from `dl.google.com`):**

| Artifact & Version | `minCompileSdk` | `minAndroidGradlePluginVersion` | Compatible w/ AGP `8.13.2` + `compileSdk = 36`? |
|---|---:|---:|---|
| `androidx.compose:compose-bom:2026.11.01` (`ui-android:1.13.0`, `foundation-android:1.13.0`, `material3-android:1.5.0`) | `37.1` / `37.0` | `9.1.0` | **NO** — fails `checkDebugAarMetadata` |
| `androidx.core:core-ktx:1.19.1` (`core-1.19.1.aar`) | `37` | `9.1.0` | **NO** — fails `checkDebugAarMetadata` |
| `androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1` | `37` | `9.1.0` | **NO** — fails `checkDebugAarMetadata` |
| `androidx.navigation:navigation-compose:2.10.2` | `37` | `9.1.0` | **NO** — fails `checkDebugAarMetadata` |
| `androidx.activity:activity-compose:1.13.0` | `36` | `8.9.1` | **YES** |
| **`androidx.compose:compose-bom:2026.06.01`** (`ui:1.11.4`, `foundation:1.11.4`, `material3:1.4.0`, `material-icons-extended:1.7.8`) | `35` (`34` for icons) | `8.6.0` | **YES** |
| **`androidx.core:core-ktx:1.18.0`** (`core-1.18.0.aar`) | `36` | `8.9.1` | **YES** |
| **`androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0`** | `35` | `8.6.0` | **YES** |
| **`androidx.lifecycle:lifecycle-runtime-compose:2.10.0`** | `35` | `8.6.0` | **YES** |
| **`androidx.navigation:navigation-compose:2.9.8`** | `35` | `8.6.0` | **YES** |

- **Kotlinx Serialization & Coroutines & JUnit (`.module`/`.pom` verified):**
  - `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0` & `kotlinx-coroutines-test:1.11.0` (built with Gradle `8.14.4`, HTTP 200).
  - `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0` requires `kotlin-stdlib:2.4.10`, whereas **`1.11.0` requires `kotlin-stdlib:2.3.20`** (exact match for Kotlin `2.3.21`).
  - `junit:junit:4.13.2` (HTTP 200).

---

## 2. Logic Chain

1. **Why the survey's original dependency versions fail under AGP `8.13.2` + `compileSdk = 36` (Observation 1.3):**
   `survey_3` checked HTTP 200 on `.pom` files but did not inspect `aar-metadata.properties` inside each `.aar`. Google's `2026.11.01` Compose BOM, `core-ktx:1.19.1`, `lifecycle-viewmodel-compose:2.11.1`, and `navigation-compose:2.10.2` explicitly declare `minCompileSdk=37` (or `37.1`) and `minAndroidGradlePluginVersion=9.1.0`. AGP `8.13.2`'s `checkDebugAarMetadata` task rejects all four unless we either:
   - **Option A (Recommended — adheres to AGP `8.13.2` + Gradle `8.14.3` + `compileSdk = 36`):** Pin the latest AGP-8.13.2 / SDK-36 compatible releases (`compose-bom:2026.06.01`, `core-ktx:1.18.0`, `activity-compose:1.13.0`, `lifecycle-viewmodel-compose:2.10.0`, `lifecycle-runtime-compose:2.10.0`, `navigation-compose:2.9.8`, `kotlinx-serialization-json:1.11.0`). Every single AAR and transitive dependency was verified `minCompileSdk <= 36` and `minAGP <= 8.9.1`.
   - **Option B (If `2026.11.01` / `1.19.1` / `2.11.1` / `2.10.2` are strictly forced):** Upgrade to Gradle `9.5.0`, AGP `9.5.2` (remove `org.jetbrains.kotlin.android` because AGP 9.x has built-in Kotlin), and install `platforms;android-37.1` + `build-tools;37.0.0`. Option A is cleaner and directly satisfies `PROJECT.md`'s locked AGP `8.13.2` + Gradle `8.14.3` + `android-36` decision.
2. **Why Gradle Wrapper generation must happen before writing `build.gradle.kts` (Observation 1.2):**
   Running `gradle wrapper --gradle-version 8.14.3` in a directory that already has `build.gradle.kts` triggers full plugin resolution before the `wrapper` task executes. Creating `settings.gradle.kts` and `gradle.properties` first, running `gradle wrapper --gradle-version 8.14.3 --distribution-type bin`, and then writing `build.gradle.kts` and `app/build.gradle.kts` generates the exact Gradle `8.14.3` wrapper cleanly without premature plugin failures.
3. **Why `kotlin { compilerOptions }` replaces `kotlinOptions` (Observation 1.3):**
   Kotlin `2.3.21` deprecated/removed `android { kotlinOptions { jvmTarget = "17" } }`. Using top-level `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }` alongside `android { compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 } }` matches Kotlin 2.3.x without build errors or deprecation warnings.
4. **Why `org.gradle.java.home` and `local.properties` require literal paths and why OneDrive spaces are safe if quoted (Observation 1.1):**
   Java `.properties` files do not expand `~` or `$HOME`, so `org.gradle.java.home=/home/ayman/Android/jdks/jdk-21` and `sdk.dir=/home/ayman/Android/Sdk` must be literal absolute paths (neither contains spaces). Meanwhile, `test_app_ver1` sits under `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` (spaces in directory names). Because this project uses zero NDK/CMake native code and `~/.gradle` lives outside OneDrive, builds work normally as long as shell commands quote paths (`"$PROJECT_DIR/gradlew"`).

---

## 3. Caveats

- **Read-only blueprint only:** Per dispatch instructions, no files were modified in `~/Android` or `test_app_ver1`; exact end-to-end execution of `./gradlew assembleDebug testDebugUnitTest` will be verified by the M1 implementer immediately after bootstrapping.
- **`sdkmanager --licenses` under `set -o pipefail`:** Piping `yes | sdkmanager --licenses` under `set -euo pipefail` can exit with `141` (`SIGPIPE`) when `sdkmanager` closes stdin after reading enough `y\n` responses. The bootstrap script below disables `pipefail` for that single pipeline (`set +o pipefail; yes | ...; set -o pipefail`).
- **JSON persistence library choice (`PROJECT.md` §Persistence):** `PROJECT.md` mentions `org.json / kotlinx-serialization-json:1.13.0`. Note that Android's `android.jar` `org.json` throws `"Method ... not mocked"` in JVM unit tests unless `testOptions.unitTests.isReturnDefaultValues = true` (or `org.json:json` test dependency) is present, whereas `kotlinx-serialization-json:1.11.0` works identically on JVM and Android. Both are supported by the `app/build.gradle.kts` blueprint below (`1.11.0` included + `isReturnDefaultValues = true`).

---

## 4. Conclusion — Exact Implementation Blueprint for M1 Part 1

### 4.1 Exact `sudo`-Free Bootstrap Commands

```bash
#!/usr/bin/env bash
set -euo pipefail

JDK_DIR="$HOME/Android/jdks/jdk-21"
SDK_DIR="$HOME/Android/Sdk"
PROJECT_DIR="/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
TMP_DIR="$(mktemp -d /tmp/android-bootstrap.XXXXXX)"
trap 'rm -rf "$TMP_DIR"' EXIT

# ------------------------------------------------------------------
# 1. Bootstrap Temurin JDK 21 into ~/Android/jdks/jdk-21
# ------------------------------------------------------------------
mkdir -p "$JDK_DIR"
curl -fL \
  "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz" \
  -o "$TMP_DIR/temurin-jdk21.tar.gz"
echo "bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e  $TMP_DIR/temurin-jdk21.tar.gz" | sha256sum -c -
tar -xzf "$TMP_DIR/temurin-jdk21.tar.gz" -C "$JDK_DIR" --strip-components=1
"$JDK_DIR/bin/java" -version
"$JDK_DIR/bin/javac" -version

# ------------------------------------------------------------------
# 2. Bootstrap Android SDK Command-Line Tools + API 36 into ~/Android/Sdk
# ------------------------------------------------------------------
mkdir -p "$SDK_DIR/cmdline-tools"
curl -fL \
  "https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip" \
  -o "$TMP_DIR/cmdline-tools.zip"
echo "e025545c62a8e64c7559119566a569fb1dec5f60  $TMP_DIR/cmdline-tools.zip" | sha1sum -c -
unzip -q "$TMP_DIR/cmdline-tools.zip" -d "$TMP_DIR/cmdline-extract"
rm -rf "$SDK_DIR/cmdline-tools/latest"
mv "$TMP_DIR/cmdline-extract/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"

export JAVA_HOME="$JDK_DIR"
export ANDROID_HOME="$SDK_DIR"
SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"

set +o pipefail
yes | "$SDKMANAGER" --sdk_root="$SDK_DIR" --licenses
set -o pipefail

"$SDKMANAGER" --sdk_root="$SDK_DIR" \
  "cmdline-tools;latest" \
  "platform-tools" \
  "platforms;android-36" \
  "build-tools;36.0.0"

# ------------------------------------------------------------------
# 3. Bootstrap Gradle 8.14.3 & Generate Wrapper in test_app_ver1
#    (Run BEFORE creating build.gradle.kts / app/build.gradle.kts)
# ------------------------------------------------------------------
curl -fL \
  "https://services.gradle.org/distributions/gradle-8.14.3-bin.zip" \
  -o "$TMP_DIR/gradle-8.14.3-bin.zip"
echo "bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531  $TMP_DIR/gradle-8.14.3-bin.zip" | sha256sum -c -
unzip -q "$TMP_DIR/gradle-8.14.3-bin.zip" -d "$TMP_DIR/gradle-dist"

mkdir -p "$PROJECT_DIR"
# Ensure settings.gradle.kts and gradle.properties exist here first (see §4.2),
# and NO build.gradle.kts exists yet:
cd "$PROJECT_DIR"
"$TMP_DIR/gradle-dist/gradle-8.14.3/bin/gradle" wrapper \
  --gradle-version 8.14.3 \
  --distribution-type bin \
  --no-daemon
chmod +x "$PROJECT_DIR/gradlew"
"$PROJECT_DIR/gradlew" --version --no-daemon
```

> **Note:** After `gradlew` is generated and verified, write `build.gradle.kts`, `local.properties`, `app/build.gradle.kts`, `AndroidManifest.xml`, `res/`, and M1 `model/` + `MainActivity.kt`.

---

### 4.2 Exact Gradle & Configuration File Contents

#### File 1: `test_app_ver1/settings.gradle.kts`
```kotlin
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SmartFrisbeeTelemetry"
include(":app")
```

#### File 2: `test_app_ver1/gradle.properties`
```properties
# Project-wide Gradle settings (Temurin JDK 21 pinned explicitly)
org.gradle.java.home=/home/ayman/Android/jdks/jdk-21
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
org.gradle.parallel=true
org.gradle.caching=true

# AndroidX & Kotlin settings
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
```

**OneDrive / Path-Space Safety Notes:**
1. **`org.gradle.java.home` and `local.properties` `sdk.dir` use literal `/home/ayman/...` paths** (Java `.properties` does NOT expand `~` or `$HOME`), and both paths are outside OneDrive with zero spaces.
2. **Project path spaces (`/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`):**
   - Always quote `"$PROJECT_DIR/gradlew"` and `cd "$PROJECT_DIR"` in shell invocations.
   - `GRADLE_USER_HOME` defaults to `~/.gradle` (outside OneDrive), so downloaded dependencies do not sync to OneDrive.
   - Because there is no NDK/CMake native build, spaces in the project path do not break AGP/AAPT2/Kotlin compilation. If OneDrive is later turned on and locks `.gradle/` or `build/` files during sync, invoke `./gradlew ... --no-daemon --project-cache-dir=/tmp/smartfrisbee_gradle_cache`.

#### File 3: `test_app_ver1/local.properties`
```properties
sdk.dir=/home/ayman/Android/Sdk
```

#### File 4: `test_app_ver1/build.gradle.kts`
```kotlin
// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.21" apply false
}
```

#### File 5: `test_app_ver1/app/build.gradle.kts`
```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.smartfrisbee.telemetry"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.smartfrisbee.telemetry"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.navigation:navigation-compose:2.9.8")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
```

> **Note if `compose-bom:2026.11.01` + `core-ktx:1.19.1` + `lifecycle-viewmodel-compose:2.11.1` + `navigation-compose:2.10.2` are ever upgraded to later:** You must simultaneously move to Gradle `9.5.0`, AGP `9.5.2` (removing `org.jetbrains.kotlin.android`), `platforms;android-37.1`, `build-tools;37.0.0`, and `compileSdk { version = release(37) { minorApiLevel = 1 } }`. Staying on **Option A above** keeps AGP `8.13.2`, Gradle `8.14.3`, Kotlin `2.3.21`, and `platforms;android-36` 100% consistent.

---

## 5. Verification Method

1. **Re-verify upstream archive metadata & checksums:**
   ```bash
   curl -fsSL "https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse" | grep -o '"checksum":"[^"]*"' | head -n 1
   curl -fsSL "https://services.gradle.org/distributions/gradle-8.14.3-bin.zip.sha256"
   ```
2. **Re-verify AAR metadata compatibility for any dependency change:**
   - Download target `.aar` from `https://dl.google.com/dl/android/maven2/...` and inspect `META-INF/com/android/build/gradle/aar-metadata.properties` for `minCompileSdk` and `minAndroidGradlePluginVersion`.
3. **Post-implementation build verification (once M1 implementer runs the blueprint):**
   - `cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"`
   - `./gradlew --version` → confirms Gradle `8.14.3` on Temurin JDK `21.0.13.1`.
   - `./gradlew assembleDebug testDebugUnitTest` → must exit `0` with no `checkDebugAarMetadata` or Kotlin `compilerOptions` errors.
4. **Invalidation conditions:**
   - Any change to AGP (`8.13.2`), `compileSdk` (`36`), or Kotlin (`2.3.21`) invalidates the pinned dependency table in §4.2 and requires re-checking `aar-metadata.properties` and `kotlin-stdlib` requirements.

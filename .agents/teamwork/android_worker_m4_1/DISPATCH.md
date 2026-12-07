## 2026-11-23T09:22:09Z

You are `android_worker_m4_1` (`teamwork_worker`), implementing **Milestone M4 (Companion App UI, Charts & Navigation)** for the Smart Frisbee Telemetry Android BLE companion app.

- Mandatory Pre-Read: ORIGINAL_REQUEST.md, PROJECT.md, ANDROID_BLE_APP_SPEC.md, android_explorer_m4_1/handoff.md, android_explorer_m4_2/handoff.md, android_explorer_m4_3/handoff.md.
- Write Ownership:
  - `app/src/main/AndroidManifest.xml` (optional non-breaking polish: `<uses-feature android:name="android.hardware.location" android:required="false" />`)
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/theme/Theme.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/MainViewModel.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/HomeFormatters.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/charts/TelemetryCharts.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/HomeScreen.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightsScreen.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/FlightDetailScreen.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/screens/ExportScreen.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/ui/navigation/AppNavigation.kt`
  - `app/src/main/java/com/smartfrisbee/telemetry/MainActivity.kt`
  - `app/src/test/java/com/smartfrisbee/telemetry/ui/MainViewModelTest.kt`
  - `app/src/test/java/com/smartfrisbee/telemetry/ui/HomeFormattersTest.kt`
  - `app/src/test/java/com/smartfrisbee/telemetry/ui/charts/TelemetryChartsMathTest.kt`
- Verify with `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain` and verify `.ino` SHA-256 unchanged (`c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`).

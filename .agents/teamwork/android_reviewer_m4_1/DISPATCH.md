## 2026-11-23T09:33:08Z

You are `android_reviewer_m4_1` (`teamwork_reviewer`), conducting an independent code and specification review for **Milestone M4** (Part 1: `MainViewModel.kt`, `Theme.kt`, `AppNavigation.kt`, `MainActivity.kt`, `AndroidManifest.xml`, `HomeScreen.kt`, `HomeFormatters.kt`, and `HomeFormattersTest.kt`/`MainViewModelTest.kt`).

## Mandatory Pre-Read
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/orchestrator_1/PROJECT.md`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/android_worker_m4_1/handoff.md`

## Review Scope
Inspect all files in `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `ui/theme/Theme.kt`, `ui/MainViewModel.kt`, `ui/HomeFormatters.kt`, `ui/screens/HomeScreen.kt`, `ui/navigation/AppNavigation.kt`, and tests `MainViewModelTest.kt`, `HomeFormattersTest.kt`.
Verify:
1. Screen 1 spec compliance: BLE status pill (Disconnected/Scanning/Connecting/Connected + RSSI), Device/RSSI/MTU/Mag/Cal banner + `PSRAM Full` chip, Disc State badge colors (`IDLE` Grey, `IN_FLIGHT` Amber/Pulse, `STATIC_WAIT` Blue + countdown bar, `TRANSFER_READY` Green + `100% Static`, `TRANSFERRING` Teal + progress/KB/s), buffered metadata (`#04`, `1,240 (12.4 s @ 100 Hz)`, decimal KB), `[ Sync Flight Now ]` gated strictly on `isManualSyncAllowed`, `Auto-Sync` & `Auto-Reconnect` toggles, `[ Calibrate IMU ]` & `[ Zero Yaw / Vel ]` gated strictly on `isStaticControlAllowed`, runtime BLE permissions (`rememberBlePermissionRequester`), and device selector dialog.
2. `MainViewModel` correctness: `androidFactory` wires real `AndroidBleGattClient`, `FileFlightRepository`, `AndroidCsvExporter`; `onCleared()` releases BLE resources; `pauseTransfer()` disables `autoSync` before pausing transfer; auto-navigation on newly saved flight consumes event safely.
3. `AndroidManifest.xml` preserves all required BLE permissions (`BLUETOOTH_SCAN` `neverForLocation`, `BLUETOOTH_CONNECT`, legacy `maxSdkVersion="30"`).
4. Run serialized Gradle build/test/lint:
   ```bash
   export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk"
   cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1"
   flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon --console=plain
   ```
5. Verify `esp32_pico_imu_telemetry.ino` SHA-256 equals `c08bb703e4760ca39a8cdd044187ef6b3bac75f9a2c1e7251faefd20e299aada`.

Write `.agents/teamwork/android_reviewer_m4_1/handoff.md` with verdict **APPROVE** or **REQUEST_CHANGES**, Observation, Logic Chain, Caveats, Conclusion, and Verification Method, then notify me via `send_message`.

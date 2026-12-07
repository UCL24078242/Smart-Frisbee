# Original User Request

## Initial Request — 2026-11-23T08:16:30Z

Create a proof-of-concept Android BLE companion app in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` strictly matching `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` to receive, store, visualize, and export buffered frisbee flight telemetry from the ESP32 firmware once connected and static. Leave `esp32_pico_imu_telemetry.ino` untouched.

Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1
Integrity mode: development

Reference material:
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` (read-only context; do not modify)
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` (reference for exact CSV column format)

## Requirements

### R1. BLE GATT Client & Static-Gated Telemetry Transfer
Implement the Android BLE client strictly matching the GATT service (`7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`), characteristics (`STATUS`, `DATA`, `CONTROL`), little-endian binary packet formats (`STATUS`, `DATA` chunk header and 32-byte `TelemetrySample`, and `CONTROL` commands `0x01`–`0x05`), MTU 247 request, serialized GATT operations, and Android BLE permissions defined in `ANDROID_BLE_APP_SPEC.md`. Support auto-reconnect, live disc state tracking (`IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`), static-gated auto-sync, resume from `next_missing_idx` after BLE disconnect or throw interruption, and sending `ACK_FLIGHT` only after all expected samples (`0 .. sample_count - 1`) are received and persisted locally.

### R2. Companion App Screens, Telemetry Plots & CSV Export
Implement the companion app UI and navigation defined in `ANDROID_BLE_APP_SPEC.md`, including Screen 1 (Home / Connection & Disc Status with BLE status pill, RSSI, MTU/sensor flags, disc state badge, static countdown, transfer progress, auto-sync/auto-reconnect toggles, and static-only `Calibrate IMU` / `Zero Yaw / Vel` controls), Screen 2 (Flight Summary cards and 4 tabbed time-series plots for Orientation, Speed & Velocity, Spin Rate, and Linear Acceleration), saved flight history (`Flights`), and CSV export (`Export` / `[CSV]`) matching the exact 15-column header and engineering-unit scaling of `python_telemetry_logger.py`. Let the team decide open implementation choices (such as minimum Android API level, BLE/charting/persistence libraries, CSV destination, and the exact layout of the `Flights` and `Export` tabs).

### R3. Scope Boundary
Deliver the Android app project inside `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`. Leave `esp32_pico_imu_telemetry.ino` untouched.

## Verification Resources
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` (GATT UUIDs, little-endian packet layouts, unit conversions, state transitions, and UI behaviors)
- `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` (authoritative 15-column CSV header and field names)

## Acceptance Criteria

### Build & Project Scope
- [ ] Gradle builds a debug APK cleanly (`assembleDebug` succeeds with exit code 0) in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`.
- [ ] `esp32_pico_imu_telemetry.ino` remains unmodified.

### Binary Protocol & State Machine Verification
- [ ] Automated unit tests pass (`testDebugUnitTest` exits 0) verifying little-endian decoding of 12-byte `STATUS` payloads and `DATA` notification chunks (6-byte header + N x 32-byte `TelemetrySample` records, including `cdeg`, `cms2`, `cms`, `dps`, `rpm = dps / 6.0`, `hz = dps / 360.0`, and bitflags).
- [ ] Automated unit tests verify encoding of all five `CONTROL` commands (`START_TRANSFER` `0x01`, `ACK_FLIGHT` `0x02`, `PAUSE_TRANSFER` `0x03`, `CALIBRATE` `0x04`, `ZERO_YAW_VEL` `0x05`) and GATT operation serialization.
- [ ] Automated unit tests verify the transfer/resume state machine: auto-sync only triggers on `TRANSFER_READY` with `sample_count > 0`, static-only controls are disabled outside `IDLE`/`TRANSFER_READY`, disconnects/throw interruptions preserve partial buffers and resume via `START_TRANSFER(next_missing_idx)`, and `ACK_FLIGHT` is never sent until all `0 .. sample_count - 1` samples are received and saved.

### CSV Export & Spec Compliance
- [ ] Automated tests verify that exported CSV files contain the exact 15-column header (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`) and accurate engineering-unit values derived from known `TelemetrySample` fixtures.
- [ ] Code/manifest inspection confirms the GATT service/characteristic UUIDs match `7c8a0000`–`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`, required Android BLE permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, legacy location fallback) are declared, and all Screen 1, Screen 2, `Flights`, and `Export` flows are wired.

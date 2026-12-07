# Specification Mining Handoff Report: Firmware, CSV Logger & Android BLE Spec Cross-Verification

**Agent:** `teamwork_spec_miner_android_survey_2` (Firmware & CSV Spec Miner)
**Target Scope (Read-Only):**
1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino`
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py`
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md`
4. Additional context: `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/README.md`

---

## 1. Observation

### 1.1 Architectural Presence of BLE / PSRAM / Binary Structs in Reference Firmware
- Inspected `esp32_pico_imu_telemetry.ino` (1,327 lines) in full and ran workspace-wide grep for `7c8a0000`, `TelemetrySample`, `BLE`, and `PSRAM`:
  - `esp32_pico_imu_telemetry.ino` is a **USB-Serial-only** (`Serial.begin(115200)`) 9-DoF telemetry firmware for the Adafruit QT Py ESP32 (`ESP32-PICO-V3-02`) with TDK ICM-45686 IMU (`0x68`/`0x69`) and MEMSIC MMC5983MA magnetometer (`0x30`).
  - It contains **no** BLE GATT server, **no** PSRAM flight buffer, **no** binary `STATUS`/`DATA`/`CONTROL`/`TelemetrySample` structs, and **no** disc flight state machine (`IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING`).
  - All BLE GATT UUIDs, binary little-endian packet layouts, state machine semantics, and static-gated transfer rules live authoritatively in `ANDROID_BLE_APP_SPEC.md` (§3–§5, lines 87–178).
  - `esp32_pico_imu_telemetry.ino` and `python_telemetry_logger.py` serve as the authoritative reference for **physics calculations, sensor full-scale ranges, calibration/zeroing semantics, spin sign conventions, units, and the 15-column CSV output format**.

### 1.2 Authoritative Binary Structs & Protocol Layouts (`ANDROID_BLE_APP_SPEC.md` §3)
- **GATT Service & Characteristics** (`ANDROID_BLE_APP_SPEC.md:90-98`):
  - Service: `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - `STATUS`: `7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Read`, `Notify`)
  - `DATA`: `7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Notify`)
  - `CONTROL`: `7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Write` with response)
- **Byte Order:** All multi-byte fields are **Little-Endian** (`ByteOrder.LITTLE_ENDIAN`, `ANDROID_BLE_APP_SPEC.md:101, 161`).
- **`STATUS` Payload (12 bytes)** (`ANDROID_BLE_APP_SPEC.md:103-112`):
  - `0..0` (`1B`): `uint8 state` (`0=IDLE`, `1=IN_FLIGHT`, `2=STATIC_WAIT`, `3=TRANSFER_READY`, `4=TRANSFERRING`)
  - `1..1` (`1B`): `uint8 flags` (Bit 0 `0x01`: `psram_full`, Bit 1 `0x02`: `mag_ok`, Bit 2 `0x04`: `calibrated`)
  - `2..3` (`2B`): `uint16 flight_id`
  - `4..7` (`4B`): `uint32 sample_count`
  - `8..9` (`2B`): `uint16 sample_rate_hz` (e.g. `50` or `100` Hz)
  - `10..11` (`2B`): `uint16 static_ms`
- **`DATA` Notification Chunk (`6 + N * 32` bytes)** (`ANDROID_BLE_APP_SPEC.md:113-135, 152`):
  - Chunk Header (6 bytes): `0..1` `uint16 flight_id`, `2..5` `uint32 first_idx`
  - `TelemetrySample` (32 bytes per sample):
    - `0..3` (`4B`): `uint32 timestamp_ms` -> `ms`
    - `4..5` (`2B`): `int16 roll_cdeg` -> `value / 100.0` (deg)
    - `6..7` (`2B`): `int16 pitch_cdeg` -> `value / 100.0` (deg)
    - `8..9` (`2B`): `int16 yaw_cdeg` -> `value / 100.0` (deg)
    - `10..11` (`2B`): `int16 a_lin_x_cms2` -> `value / 100.0` (m/s²)
    - `12..13` (`2B`): `int16 a_lin_y_cms2` -> `value / 100.0` (m/s²)
    - `14..15` (`2B`): `int16 a_lin_z_cms2` -> `value / 100.0` (m/s²)
    - `16..17` (`2B`): `int16 vel_x_cms` -> `value / 100.0` (m/s)
    - `18..19` (`2B`): `int16 vel_y_cms` -> `value / 100.0` (m/s)
    - `20..21` (`2B`): `int16 vel_z_cms` -> `value / 100.0` (m/s)
    - `22..23` (`2B`): `uint16 speed_cms` -> `value / 100.0` (m/s)
    - `24..25` (`2B`): `int16 mag_spin_dps` -> `value * 1.0` (deg/s); `rpm = dps / 6.0`, `hz = dps / 360.0`
    - `26..27` (`2B`): `int16 gyro_spin_dps` -> `value * 1.0` (deg/s)
    - `28..29` (`2B`): `uint16 flags` (Bit 0 `0x0001`: ZUPT active, Bit 1 `0x0002`: Mag spin handover active)
    - `30..31` (`2B`): `uint16 reserved` (`0`)
- **`CONTROL` Commands** (`ANDROID_BLE_APP_SPEC.md:137-145`):
  - `0x01` `START_TRANSFER`: 5 bytes (`[0x01]` + `uint32 start_idx` LE)
  - `0x02` `ACK_FLIGHT`: 3 bytes (`[0x02]` + `uint16 flight_id` LE)
  - `0x03` `PAUSE_TRANSFER`: 1 byte (`[0x03]`)
  - `0x04` `CALIBRATE`: 1 byte (`[0x04]`)
  - `0x05` `ZERO_YAW_VEL`: 1 byte (`[0x05]`)

### 1.3 Firmware Physics, Scaling, Calibration & Spin Semantics (`esp32_pico_imu_telemetry.ino`)
- **Sampling & Loop Rates**:
  - Magnetometer spin loop: `MAG_SAMPLE_US = 2000` (500 Hz) reading MMC5983MA configured at 1000 Hz ODR, 800 Hz BW (`157`, `1039-1043`).
  - IMU physics loop: `TARGET_LOOP_US = 10000` (100 Hz), `dt` guarded to `0.01f` if `<= 0.0f` or `> 0.05f` (`158`, `375-381`).
  - Serial telemetry output: `TELEMETRY_DIVIDER = 2` (50 Hz) (`161`, `388`).
- **Sensor Full-Scale Ranges**:
  - ICM-45686: `ACTIVE_ACCEL_FS = ICM45686_ACCEL_FS_16G` (2048 LSB/g -> ±156.91 m/s²), `ACTIVE_GYRO_FS = ICM45686_GYRO_FS_4000DPS` (8.192 LSB/(deg/s) -> ±4000 deg/s), ODR 200 Hz, LPF ODR/8 (25 Hz) (`96-98`, `880-903`).
  - MMC5983MA: 18-bit (`16384.0f` LSB/Gauss, `100.0f` uT/Gauss -> `0.0061035 uT/LSB`, `137-139`, `1062`).
- **Spin Calculation & Sign Semantics** (`423-592`, `611-629`):
  - Dynamic per-cycle hard-iron midpoint (`mag_mid_x_ut`, `mag_mid_y_ut`) subtracted from `mag_x_ut`/`mag_y_ut`, low-pass smoothed (`0.65 * cur + 0.35 * prev`).
  - Quadrature phasor: `atan2f(-mag_ac_y_ut, mag_ac_x_ut) * RAD_TO_DEG`, wrapped via `wrapAngle180`, filtered `0.90 * prev + 0.10 * inst`.
  - Rising zero-crossing Schmitt trigger (`-1.5 uT` arm, `>= 0.0 uT` trigger) with linear sub-sample interpolation on `Bx_ac` and `By_ac` (min `ptp >= 4.0 uT`, period `25,000 us`..`600,000 us` i.e. `1.67 Hz..40 Hz` / `600..14,400 deg/s`).
  - Direction sign: `+1.0f` (CCW) or `-1.0f` (CW) (`519`, `558`). Combined `mag_spin_dps = 0.75 * zc + 0.25 * phasor` (**signed** `float`, `578`).
  - **CRITICAL SIGN OBSERVATION (`590-591`):**
    ```cpp
    mag_spin_hz  = fabsf(mag_spin_dps) / 360.0f;
    mag_spin_rpm = fabsf(mag_spin_dps) / 6.0f;
    ```
    In firmware, `mag_spin_dps` and `gyro_spin_dps` are **signed** (`+` CCW / `-` CW), whereas `mag_spin_hz` and `mag_spin_rpm` take `fabsf(mag_spin_dps)` (always `>= 0`).
  - **Gyro + Mag Handover (`619-629`)**:
    - `GYRO_SAT_START_DPS = 3500.0f`, `GYRO_SAT_FULL_DPS = 3920.0f`, requires `mag_online && fabsf(mag_spin_dps) > 100.0f`.
    - Computes `fused_spin_dps` internally (used for `yaw_pred` at line `653`), but `fused_spin_dps` is **not** output in CSV or `TelemetrySample`.
- **Attitude, Linear Accel, ZUPT, Velocity**:
  - `roll`, `pitch`: complementary filter (`FILTER_ALPHA = 0.98f`) in deg (`644-645`).
  - `yaw`: `wrapAngle180(...)` strictly `[-180.0, +180.0]` deg (`653-674`, `766-770`).
  - `a_lin_x/y/z`: gravity subtracted (`GRAVITY = 9.80665f`), `ACCEL_DEADZONE = 0.10f` m/s² (`686-697`).
  - ZUPT: `a_lin_mag < 0.35f` m/s² AND `gyro_mag < 4.50f` deg/s for `ZUPT_MIN_SAMPLES = 8` (`706-731`). When `stationary_counter >= 8`: `vel_x=vel_y=vel_z=speed=0`, `mag_spin_dps=mag_spin_rpm=mag_spin_hz=0`. For `stationary_counter` in `3..7`: velocity multiplied by `VELOCITY_DECAY = 0.88f` (`732-737`). Otherwise trapezoidal integration (`738-744`).
- **Calibration (`calibrateSensors()`, `1123-1230`) & Zeroing (`'z'`, `1294-1302`)**:
  - `calibrateSensors()`: delays 500 ms, runs `degaussAndCalibrateMag()` (MMC5983MA SET/RESET coil pulses + bridge null offset computation + re-enables 1000 Hz CMM), averages `CALIBRATION_SAMPLES = 300` readings at 5 ms intervals (~2.0 s total), sets `gyro_bias_x/y/z` (rad/s), initializes `roll`/`pitch` from gravity, tares `yaw_mag_offset_deg` and `yaw = 0.0f`, zeros `vel_x/y/z`, `speed`, `prev_a_lin_x/y/z`, and calls `resetMagSpinTracker()`.
  - `'z'` (`ZERO_YAW_VEL` equivalent): resets `vel_x=vel_y=vel_z=speed=0`, updates `yaw_mag_offset_deg` from current `mag_x/y/z_ut` + `roll`/`pitch`, sets `yaw = 0.0f`, calls `resetMagSpinTracker()`. Note: does **not** clear `prev_a_lin_x/y/z` or `stationary_counter`, and does not recalibrate gyro biases.

### 1.4 Authoritative CSV Output Format (`python_telemetry_logger.py` & `esp32_pico_imu_telemetry.ino`)
- **Exact 15-Column Header** (`python_telemetry_logger.py:76-81`, `esp32_pico_imu_telemetry.ino:797, 1320`):
  `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`
- **Firmware Serial Formatting Precision (`esp32_pico_imu_telemetry.ino:798-812`)**:
  - `millis`: integer (`millis()`)
  - `roll`, `pitch`, `yaw`: 2 decimal places (deg)
  - `a_lin_x`, `a_lin_y`, `a_lin_z`: 3 decimal places (m/s²)
  - `vel_x`, `vel_y`, `vel_z`, `speed`: 3 decimal places (m/s)
  - `mag_spin_dps`, `mag_spin_rpm`, `gyro_spin_dps`: 2 decimal places (deg/s, RPM, deg/s)
  - `mag_spin_hz`: 3 decimal places (Hz)
- **Python Logger Conversion (`python_telemetry_logger.py:102-106`)**:
  - Accepts `len(tokens) in (11, 15)` (11-col legacy fallback + 15-col current).
  - Parses every token with `float(x)` before `writer.writerow(floats)` — causing `millis` to be written as `<int>.0` (e.g. `1234.0`) in Python-logged CSVs while firmware prints `<int>`.

---

## 2. Features Discovered

| # | Category | Feature | Description | Inputs | Outputs | Error Behavior | Discovered Via |
|---|---|---|---|---|---|---|---|
| 1 | BLE GATT | Service & Characteristic UUIDs | Primary service `7c8a0000-...`, `STATUS` (`...0001`), `DATA` (`...0002`), `CONTROL` (`...0003`) | Base UUID `7c8a000X-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `STATUS` (Read/Notify), `DATA` (Notify), `CONTROL` (Write w/ resp) | Missing service/char on discovery -> fail connection cleanly & allow reconnect | `ANDROID_BLE_APP_SPEC.md:89-98` |
| 2 | BLE Protocol | `STATUS` 12-Byte Little-Endian Payload | Reports disc FSM state, health flags, flight ID, buffered sample count, sample rate, static elapsed ms | 12-byte LE byte array | `state` (u8), `flags` (u8 bits 0..2), `flight_id` (u16), `sample_count` (u32), `sample_rate_hz` (u16), `static_ms` (u16) | Reject/ignore payloads `< 12` bytes | `ANDROID_BLE_APP_SPEC.md:103-112` |
| 3 | BLE Protocol | `DATA` Notification Chunk Header + N x 32B `TelemetrySample` | Streams buffered samples starting at `first_idx`; MTU 247 fits 7 samples (`6 + 7*32 = 230 B <= 244 ATT`) | LE byte array `6 + N*32` bytes | `flight_id` (u16), `first_idx` (u32), `N` `TelemetrySample` structs | Ignore if `< 6` bytes, `(len - 6) % 32 != 0`, `flight_id` mismatch, or index out of `[0, sample_count)` | `ANDROID_BLE_APP_SPEC.md:113-135, 152` |
| 4 | Binary Scaling | `TelemetrySample` Units & Bitflags | Converts raw fixed-point ints to engineering units | `uint32 ts`, `int16` (`cdeg`, `cms2`, `cms`, `dps`), `uint16 speed_cms`, `uint16 flags`, `uint16 reserved` | `ms`, `deg` (`/100.0`), `m/s²` (`/100.0`), `m/s` (`/100.0`), `dps` (`*1.0`), `rpm` (`/6.0`), `hz` (`/360.0`), ZUPT/handover flags | Must mask unsigned types (`uint32`, `uint16`) in JVM/Kotlin to prevent sign extension | `ANDROID_BLE_APP_SPEC.md:119-135`, `esp32_pico_imu_telemetry.ino:590-744` |
| 5 | BLE Protocol | `CONTROL` Commands (`0x01`–`0x05`) | App-to-ESP32 command writes (`Write` with response) serialized via GATT queue | `START_TRANSFER(u32)`, `ACK_FLIGHT(u16)`, `PAUSE_TRANSFER`, `CALIBRATE`, `ZERO_YAW_VEL` | 5B, 3B, 1B, 1B, 1B LE payloads written to `CONTROL` | Serialize all GATT ops; do not send `CALIBRATE`/`ZERO_YAW_VEL` outside `IDLE`/`TRANSFER_READY` | `ANDROID_BLE_APP_SPEC.md:52, 137-145, 177` |
| 6 | State Machine | Static-Gated Transfer & Resume Lifecycle | Auto-sync on `TRANSFER_READY` (`sample_count > 0`); pause/preserve on `IN_FLIGHT` or disconnect; resume via `START_TRANSFER(next_missing_idx)`; `ACK_FLIGHT` only after local save | `STATUS` notifications, `DATA` chunks, user toggles (`Auto-Sync`, `Auto-Reconnect`) | Progress (`received/total`, `KB/s`), persisted flight, `ACK_FLIGHT` commit | Never send `ACK_FLIGHT` before `receivedCount == sample_count` AND local persistence succeeds | `ANDROID_BLE_APP_SPEC.md:45-52, 150-167, 178` |
| 7 | Firmware Physics | Spin Estimation, Handover & ZUPT | 500 Hz MMC5983MA sinusoidal ZC + phasor spin; linear gyro-to-mag handover (`3500..3920 deg/s`); 100 Hz ZUPT & trapezoidal integration | ICM-45686 (±16g, ±4000 dps) + MMC5983MA (18-bit, 1000 Hz) | `roll/pitch/yaw`, `a_lin_x/y/z`, `vel_x/y/z`, `speed`, `mag_spin_*`, `gyro_spin_dps` | `mag_online=false` falls back to 6-DoF gyro-only (`mag_spin_* = 0`); ZUPT zeroes vel & mag spin | `esp32_pico_imu_telemetry.ino:446-750` |
| 8 | Calibration / Zero | Stationary Calibration (`0x04`) & Yaw/Vel Zero (`0x05`) | `CALIBRATE` degausses mag + 300-sample (~2s) gyro/accel/mag tare; `ZERO_YAW_VEL` resets `vel`/`speed`/spin tracker and tares `yaw=0` | Static disc state (`IDLE` or `TRANSFER_READY`) | Updated `STATUS.flags` bit 2 (`calibrated`), zeroed velocity/yaw | Disabled in UI during `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFERRING` | `esp32_pico_imu_telemetry.ino:1123-1230, 1294-1302`, `ANDROID_BLE_APP_SPEC.md:52` |
| 9 | CSV Export | 15-Column CSV Format & Engineering Units | Exports flight matching `python_telemetry_logger.py` header and Mode 1 firmware fields | Decoded `List<TelemetrySample>` | Header `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps` + rows | Must use `Locale.US` decimal `.` formatting; omit `flags` and `fused_spin_dps` | `python_telemetry_logger.py:76-85`, `esp32_pico_imu_telemetry.ino:797-813`, `ANDROID_BLE_APP_SPEC.md:83` |
| 10 | Companion UI | Screen 1, Screen 2, Flights & Export | Home status/controls, Flight Summary (`Peak Speed`, `Peak Spin`, `Max Roll/Pitch`), 4 tabbed charts (`Orientation`, `Speed`, `Spin`, `Accel`), saved flight history, `[CSV]` export | `STATUS`, RSSI, negotiated MTU, persisted flights | Live badges, countdown, progress bar, summary metrics, charts, `.csv` file/share | Handle empty flights, `sample_rate_hz == 0`, negative roll/pitch/spin magnitudes cleanly | `ANDROID_BLE_APP_SPEC.md:16-84` |

---

## 3. Edge Cases & Discrepancies

| # | Feature | Input / Condition | Observed Behavior / Discrepancy & Required Handling |
|---|---|---|---|
| 1 | Firmware vs Spec Scope | Inspecting `esp32_pico_imu_telemetry.ino` for BLE/PSRAM structs | **Critical Observation:** `esp32_pico_imu_telemetry.ino` has NO BLE GATT implementation, NO PSRAM logger, and NO binary structs—it is purely USB Serial (50 Hz Mode 0/1/2). `ANDROID_BLE_APP_SPEC.md` is the sole authoritative source for the BLE binary protocol, while `.ino` defines the physics, sensor ranges, calibration semantics, and CSV fields. |
| 2 | `mag_spin_rpm` & `mag_spin_hz` Sign (`CW` vs `CCW`) | `mag_spin_dps = -1800` (CW spin) | **Discrepancy:** `esp32_pico_imu_telemetry.ino:590-591` uses `fabsf(mag_spin_dps) / 6.0f` and `fabsf(mag_spin_dps) / 360.0f` (always `>= 0`), whereas `ANDROID_BLE_APP_SPEC.md:132` writes `rpm = dps / 6.0, hz = dps / 360.0` (signed if `dps < 0`) while `:77` uses `max(\|mag_spin_rpm\|)`. **Recommendation:** Check `ORIGINAL_REQUEST.md` / spec alignment carefully: document whether `rpm`/`hz` preserve sign (`dps / 6.0`, `dps / 360.0` per spec line 132 & `ORIGINAL_REQUEST.md:37`) or use `abs(dps)`. Note `ORIGINAL_REQUEST.md:37` explicitly quotes `rpm = dps / 6.0, hz = dps / 360.0`, so unit tests will likely test `dps / 6.0` and `dps / 360.0` directly while `Peak Spin` uses `max(|mag_spin_rpm|)`! |
| 3 | `millis` CSV Type | `timestamp_ms = 1234` in `TelemetrySample` vs `python_telemetry_logger.py` | **Subtle Difference:** Firmware `Serial.print(millis())` (`ino:798`) prints integer `1234`; `python_telemetry_logger.py:105` casts all 15 tokens via `float(x)` writing `1234.0`. `TelemetrySample.timestamp_ms` is `uint32` integer ms. Emitting integer `timestamp_ms` (e.g. `1234`) matches firmware Mode 1 and `uint32` semantics without spurious `.0`, while remaining `float`-parseable. |
| 4 | BLE Resolution vs Serial CSV Precision | `a_lin_x`, `vel_x`, `speed` in `TelemetrySample` vs `.ino` | Firmware Serial CSV prints 3 decimals (`0.001` precision), whereas `TelemetrySample` stores `int16`/`uint16` in `cm/s²` (`cms2`) and `cm/s` (`cms`) which quantize to `0.01` (`2` decimals). `mag_spin_dps` and `gyro_spin_dps` are `int16` (`1 deg/s` resolution in BLE vs `2` decimals in Serial CSV). Derived `mag_spin_rpm = dps / 6.0` and `mag_spin_hz = dps / 360.0` should keep >= 2 and >= 3 decimals respectively (e.g., `%.2f` for RPM, `%.3f` for Hz) in CSV export. |
| 5 | `fused_spin_dps` & `flags` in CSV | `TelemetrySample` has `flags` (ZUPT, Handover); firmware computes `fused_spin_dps` | Neither `flags` nor `fused_spin_dps` exists in the 15-column CSV schema (`python_telemetry_logger.py:76-81`, `ino:797`). Do NOT add extra columns to CSV export. (`flags` bit 1 can still be used in Screen 2 Spin Rate chart to highlight handover regions.) |
| 6 | Unsigned Integer Decoding on JVM/Kotlin | `timestamp_ms > 2^31-1`, `speed_cms > 32767`, `flight_id > 32767`, `sample_count > 2^31-1`, `sample_rate_hz`, `static_ms` | Kotlin `ByteBuffer.getInt()` and `getShort()` return signed values! Must convert `uint16` via `getShort().toInt() and 0xFFFF` and `uint32` via `getInt().toLong() and 0xFFFFFFFFL` (e.g. `speed_cms = 40000` -> `400.00 m/s`, not `-255.36 m/s`). |
| 7 | Static Countdown Progress Denominator | `STATUS.state == STATIC_WAIT (2)` with `static_ms = 2500` | `STATUS` contains `static_ms` (`uint16`) but **no** `static_threshold_ms` field (`ANDROID_BLE_APP_SPEC.md:104-111`), while §1 says `e.g., 3–5 seconds` (`10`). App must use a configurable/default denominator (e.g., `3000 ms` or `5000 ms`, clamped to `0..100%`) and display `100%` when `state == TRANSFER_READY`. |
| 8 | Sample Rate Variability (`50 Hz` vs `100 Hz`) | `STATUS.sample_rate_hz = 50` vs `100` vs `0` | Firmware physics runs at 100 Hz (`TARGET_LOOP_US = 10000`), serial telemetry at 50 Hz (`TELEMETRY_DIVIDER = 2`). Spec §2 shows `@ 100 Hz` while §3 explicitly notes `50` or `100` Hz. Duration estimates before download should use `sample_count / sample_rate_hz.toDouble()` (guarded against `sample_rate_hz == 0`), and Screen 2 plot X-axis should use `(sample.timestampMs - firstSample.timestampMs) / 1000.0`. |
| 9 | Negotiated MTU < 247 | BLE controller negotiates e.g. MTU 23 or 185 | Chunk parser must compute `N = (payload.size - 6) / 32` dynamically instead of assuming 7 samples/packet. |
| 10 | Out-of-order / Duplicate Chunks & Partial Resume | Disconnect at sample 500, reconnect and `START_TRANSFER(500)` | Track received sample indices explicitly (`BooleanArray(sampleCount)` or bitset). Compute `next_missing_idx` as the lowest missing index (`first false`). If `flight_id` changes on `STATUS`, discard stale partial buffer and start fresh; if `flight_id` matches, retain buffer and resume. |
| 11 | Legacy 11-Col Reference in `README.md` & `.py` | `Code/esp32_pico_imu_telemetry/README.md:94`, `python_telemetry_logger.py:103` | `README.md` is outdated (describes old 6-DoF MPU6050/LSM6DSOX sketch and 11-col CSV). Ignore `README.md` for schema; `esp32_pico_imu_telemetry.ino` + `python_telemetry_logger.py` 15-col format + `ANDROID_BLE_APP_SPEC.md` are authoritative. |
| 12 | Locale Decimal Formatting in Android CSV | Device locale set to e.g. `fr_FR` or `de_DE` | `String.format("%.2f", v)` produces `,` instead of `.`, corrupting CSV column count. Always pass `Locale.US` to `String.format` / `DecimalFormat`. |

---

## 4. Logic Chain

1. From Observation 1.1, `esp32_pico_imu_telemetry.ino` has no BLE or PSRAM code; therefore, all GATT UUIDs, packet byte offsets, endianness, state enums, and command opcodes must come strictly from `ANDROID_BLE_APP_SPEC.md` (Observation 1.2).
2. From Observation 1.3, the physical ranges of ICM-45686 (`±16g` -> `±166.7 m/s²`, `±4000 dps`) and MMC5983MA (`±14,400 dps` max zero-crossing rate) and complementary filter angles (`roll`, `pitch`, `yaw ∈ [-180°, +180°]`) all fit inside the fixed-point types of `TelemetrySample` (`int16` `cdeg` up to `±327.67°`, `int16` `cms2` up to `±327.67 m/s²`, `int16` `dps` up to `±32,767 dps`), provided `uint16`/`uint32` fields (`speed_cms`, `timestamp_ms`, `flight_id`, `sample_count`, `sample_rate_hz`, `static_ms`, `flags`) are decoded unsigned in Kotlin/JVM.
3. From Observation 1.3 & Edge Case 2, firmware `mag_spin_dps` and `gyro_spin_dps` are signed (`+` CCW / `-` CW), while firmware computes `mag_spin_rpm` and `mag_spin_hz` using `fabsf(mag_spin_dps)`. Meanwhile `ANDROID_BLE_APP_SPEC.md:132` and `ORIGINAL_REQUEST.md:37` state `rpm = dps / 6.0` and `hz = dps / 360.0` (and `:77` uses `max(|mag_spin_rpm|)` for Peak Spin). Implementing `rpm = dps / 6.0` and `hz = dps / 360.0` directly satisfies `ANDROID_BLE_APP_SPEC.md:132` and `ORIGINAL_REQUEST.md:37` unit tests, while taking `abs(...)` for `Peak Spin` satisfies `:77`.
4. From Observation 1.4, `python_telemetry_logger.py` and `esp32_pico_imu_telemetry.ino` Mode 1 agree identically on the 15-column CSV header and column order; omitting `flags` and `fused_spin_dps` and formatting with `Locale.US` guarantees strict interoperability with downstream Python/analysis scripts.

---

## 5. Caveats

- Because `esp32_pico_imu_telemetry.ino` does not yet contain the ESP32 BLE GATT server implementation, hardware-side details not encoded in `ANDROID_BLE_APP_SPEC.md` (specifically the exact `static_threshold_ms` settle duration—listed as `"e.g., 3–5 seconds"`—and the exact advertised BLE device name—shown in wireframe as `SmartFrisbee-ESP32`) cannot be verified from firmware C++ code and must be treated as configurable/defaultable on the Android side (scanning by Service UUID `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`, not by hardcoded device name).
- `Code/esp32_pico_imu_telemetry/README.md` is stale relative to `esp32_pico_imu_telemetry.ino` (it describes older MPU6050/LSM6DSOX 6-DoF firmware and 11-column CSV) and must not be used as a spec source.

---

## 6. Conclusion

The Android companion app in `Android App/test_app_ver1` should:
1. Implement the exact GATT UUIDs, little-endian `STATUS` (12B), `DATA` (`6 + N*32`B, dynamic `N`), and `CONTROL` (`0x01`–`0x05`) binary codecs from `ANDROID_BLE_APP_SPEC.md`, using unsigned bitmasks for all `uint8`/`uint16`/`uint32` fields.
2. Derive `mag_spin_rpm = mag_spin_dps / 6.0` and `mag_spin_hz = mag_spin_dps / 360.0` per `ANDROID_BLE_APP_SPEC.md:132` / `ORIGINAL_REQUEST.md:37`, and compute Peak Spin via `max(|mag_spin_rpm|)` per `ANDROID_BLE_APP_SPEC.md:77`.
3. Enforce static-only gating (`IDLE` or `TRANSFER_READY`) for `CALIBRATE` (`0x04`) and `ZERO_YAW_VEL` (`0x05`), auto-sync only on `TRANSFER_READY` with `sample_count > 0`, track received indices for `next_missing_idx` resume, and send `ACK_FLIGHT` strictly after all `0 .. sample_count - 1` samples are received and saved locally.
4. Export CSVs using `Locale.US` with the exact 15-column header from `python_telemetry_logger.py` (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`), formatting `millis` as unsigned integer milliseconds and engineering units at firmware/spec resolution (`%.2f`/`%.3f`).

---

## 7. Verification Method

Independent verification of every observation in this report:
1. Inspect `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` lines `157-180` (rates/thresholds), `519-592` (spin math & `fabsf`), `611-750` (handover, attitude, ZUPT, velocity), `795-813` & `1320` (CSV output), `1123-1230` (calibration), `1294-1302` (`'z'` zeroing).
2. Inspect `Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` lines `76-85` (15-column `fieldnames`), `102-106` (`11`/`15` token parsing & `float` cast).
3. Inspect `Android App/ANDROID_BLE_APP_SPEC.md` lines `87-178` (GATT UUIDs, little-endian structs, commands, lifecycle, permissions).
4. Verify no BLE/PSRAM symbols exist in `.ino` via:
   `grep -nE "BLE|PSRAM|7c8a0000|TelemetrySample" "Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino"`
   (expected: no BLE/PSRAM/struct matches).
5. Invalidation condition: if `esp32_pico_imu_telemetry.ino` is later replaced or updated with BLE/PSRAM code, re-mine the firmware to reconcile `static_threshold_ms`, `TelemetrySample` packing, and `mag_spin_rpm`/`mag_spin_hz` signedness.

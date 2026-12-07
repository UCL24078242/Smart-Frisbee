# Specification Mining Handoff Report: Smart Frisbee Android BLE Companion App

## 1. Observation

All findings in this report were directly observed in the following workspace files (read-only inspection; no project files were modified):

1. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md` (lines 1–44)
2. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` (lines 1–179)
3. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` (lines 1–132)
4. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` (lines 1–1327, read-only context)
5. `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/README.md` (lines 1–137, read-only context)

### Key Direct Observations (with exact paths & line numbers)
- **Target project directory & constraints** (`ORIGINAL_REQUEST.md:5,7,24,33-34`): App must be created in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1`. `esp32_pico_imu_telemetry.ino` must remain untouched. Gradle `assembleDebug` and `testDebugUnitTest` must pass with exit code 0.
- **Core operating principle** (`ANDROID_BLE_APP_SPEC.md:7-10`): ESP32 (`ESP32-PICO-V3-02`, Adafruit QT Py ESP32) logs telemetry to 2 MB PSRAM during a throw (avoiding RF interference during the 500 Hz magnetometer spin loop and mid-flight packet loss) and only transfers over BLE once (1) active BLE connection is confirmed and (2) disc has remained static for a configured settle duration (`3–5 seconds`).
- **GATT Service & Characteristics** (`ANDROID_BLE_APP_SPEC.md:89-98`):
  - Base UUID pattern: `7c8a000X-9f2b-4c1a-8e3d-1a2b3c4d5e6f`
  - Service: `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (Smart Frisbee Telemetry Service)
  - `STATUS`: `7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Read`, `Notify`)
  - `DATA`: `7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Notify`)
  - `CONTROL`: `7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (`Write` with response)
- **Binary Packet Formats** (`ANDROID_BLE_APP_SPEC.md:101-145`): Little-endian (`ByteOrder.LITTLE_ENDIAN`). 12-byte `STATUS`, 6-byte `DATA` header + N × 32-byte `TelemetrySample`, and 5 `CONTROL` opcodes (`0x01`–`0x05`).
- **Connection & Transfer Lifecycle** (`ANDROID_BLE_APP_SPEC.md:148-167,177-178`): Scan with Service UUID filter `7c8a0000-...`, `connectGatt(..., autoConnect = true)` or explicit connect, `requestMtu(247)`, `discoverServices()`, sequential CCCD enable on `STATUS` and `DATA`, initial read of `STATUS`, serialized GATT queue, static-gated auto-sync, partial buffer preservation & `next_missing_idx` resume on disconnect/throw, and `ACK_FLIGHT` only after all `0 .. sample_count - 1` samples are received and saved locally.
- **CSV Format** (`ANDROID_BLE_APP_SPEC.md:83`, `ORIGINAL_REQUEST.md:21,42`, `python_telemetry_logger.py:76-81`, `esp32_pico_imu_telemetry.ino:797-813,1320`): Exact 15-column header:
  `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`
- **Firmware reference observation** (`esp32_pico_imu_telemetry.ino:1-1327`): Currently implements USB-Serial telemetry (`115200` baud, 500 Hz mag sampler, 100 Hz physics loop, 50 Hz serial output, ZUPT, high-spin gyro-to-mag handover between `3500` and `3920` deg/s). BLE PSRAM buffering firmware is not yet in `esp32_pico_imu_telemetry.ino` (which is explicitly read-only/untouched).

---

## 2. Detailed Specification Extraction (Sections 1–6)

### 2.1 Complete BLE GATT Profile & Connection Behavior

| Attribute | Value / Requirement | Spec Source |
| :--- | :--- | :--- |
| **Base UUID Pattern** | `7c8a000X-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `ANDROID_BLE_APP_SPEC.md:90` |
| **Service UUID** | `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f` (Smart Frisbee Telemetry Service) | `ANDROID_BLE_APP_SPEC.md:94` |
| **`STATUS` Char UUID** | `7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `ANDROID_BLE_APP_SPEC.md:95` |
| **`STATUS` Properties** | `Read`, `Notify` (`PROPERTY_READ \| PROPERTY_NOTIFY`) | `ANDROID_BLE_APP_SPEC.md:95` |
| **`DATA` Char UUID** | `7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `ANDROID_BLE_APP_SPEC.md:96` |
| **`DATA` Properties** | `Notify` (`PROPERTY_NOTIFY`) | `ANDROID_BLE_APP_SPEC.md:96` |
| **`CONTROL` Char UUID** | `7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `ANDROID_BLE_APP_SPEC.md:97` |
| **`CONTROL` Properties** | `Write` (with response — `WRITE_TYPE_DEFAULT`) | `ANDROID_BLE_APP_SPEC.md:97` |
| **CCCD Descriptor UUID** | Standard Bluetooth SIG CCCD `00002902-0000-1000-8000-00805f9b34fb` on `STATUS` and `DATA`; write `ENABLE_NOTIFICATION_VALUE` (`{0x01, 0x00}`) sequentially | `ANDROID_BLE_APP_SPEC.md:153,177` |
| **MTU** | Request `gatt.requestMtu(247)` so each `DATA` notification carries up to **7 samples** (`6 + 7×32 = 230 bytes` ≤ 244 ATT payload bytes) | `ANDROID_BLE_APP_SPEC.md:152` |
| **Serialized GATT Rules** | Android `BluetoothGatt` permits only **one** async GATT operation (`requestMtu`, `discoverServices`, `writeDescriptor`, `readCharacteristic`, `writeCharacteristic`) in flight at a time. Serialize all operations via a command queue or `no.nordicsemi.android:ble` | `ANDROID_BLE_APP_SPEC.md:177` |
| **Scan Behavior** | Scan using `ScanFilter` for Service UUID `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f`; UI shows device name (e.g., `SmartFrisbee-ESP32`) and `RSSI` | `ANDROID_BLE_APP_SPEC.md:23,45,150` |
| **Connect & Auto-Reconnect** | Connect via `connectGatt(..., autoConnect = true)` or explicit connect; **Auto-Reconnect** toggle in BLE Status Pill automatically re-establishes link whenever disc returns within range | `ANDROID_BLE_APP_SPEC.md:45,150` |
| **Post-Connect Init Order** | 1. `requestMtu(247)` → 2. `discoverServices()` → 3. Sequentially enable CCCD notifications on `STATUS` and `DATA` → 4. Read `STATUS` once immediately for initial state | `ANDROID_BLE_APP_SPEC.md:151-154` |

---

### 2.2 Exact Binary Packet Layouts (All Multi-Byte Fields Little-Endian)

#### A. `STATUS` Payload (`7c8a0001-...`, 12 bytes)
Decoded with `ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)`:

| Offset | Size | Binary Type | Field | Kotlin/JVM Safe Type | Values / Bitflags / Description |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0` | 1 | `uint8` | `state` | `Int` (`byte.toInt() and 0xFF`) | `0=IDLE`, `1=IN_FLIGHT`, `2=STATIC_WAIT`, `3=TRANSFER_READY`, `4=TRANSFERRING` |
| `1` | 1 | `uint8` | `flags` | `Int` (`byte.toInt() and 0xFF`) | Bit 0 (`0x01`): `psram_full`<br>Bit 1 (`0x02`): `mag_ok`<br>Bit 2 (`0x04`): `calibrated`<br>Bits 3–7: reserved |
| `2` | 2 | `uint16` | `flight_id` | `Int` (`short.toInt() and 0xFFFF`) | Incrementing throw ID (`0..65535`) |
| `4` | 4 | `uint32` | `sample_count` | `Long` (`int.toLong() and 0xFFFFFFFFL`) | Number of samples buffered in PSRAM |
| `8` | 2 | `uint16` | `sample_rate_hz` | `Int` (`short.toInt() and 0xFFFF`) | Logging rate in Hz (e.g., `50` or `100`) |
| `10` | 2 | `uint16` | `static_ms` | `Int` (`short.toInt() and 0xFFFF`) | Elapsed stationary time in milliseconds (`0..65535`) |

#### B. `DATA` Notification Chunk (`7c8a0002-...`, `6 + N × 32` bytes)

**Chunk Header (6 bytes):**

| Offset | Size | Binary Type | Field | Kotlin/JVM Safe Type | Description |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0` | 2 | `uint16` | `flight_id` | `Int` (`short.toInt() and 0xFFFF`) | Flight ID matching `STATUS.flight_id` |
| `2` | 4 | `uint32` | `first_idx` | `Long` (`int.toLong() and 0xFFFFFFFFL`) | Index of first sample in this chunk (`0 .. sample_count - 1`) |

**Each `TelemetrySample` Record (32 bytes, at chunk offset `6 + i * 32` for `i in 0 until N`):**

| Offset | Size | Binary Type | Field | Scaling / Engineering Conversion | Output Unit | CSV Column |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `0` | 4 | `uint32` | `timestamp_ms` | `uint32` (`int.toLong() and 0xFFFFFFFFL`) | `ms` | `millis` |
| `4` | 2 | `int16` | `roll_cdeg` | `value / 100.0` | `deg` (`°`) | `roll` |
| `6` | 2 | `int16` | `pitch_cdeg` | `value / 100.0` | `deg` (`°`) | `pitch` |
| `8` | 2 | `int16` | `yaw_cdeg` | `value / 100.0` | `deg` (`°`) | `yaw` |
| `10` | 2 | `int16` | `a_lin_x_cms2` | `value / 100.0` | `m/s²` | `a_lin_x` |
| `12` | 2 | `int16` | `a_lin_y_cms2` | `value / 100.0` | `m/s²` | `a_lin_y` |
| `14` | 2 | `int16` | `a_lin_z_cms2` | `value / 100.0` | `m/s²` | `a_lin_z` |
| `16` | 2 | `int16` | `vel_x_cms` | `value / 100.0` | `m/s` | `vel_x` |
| `18` | 2 | `int16` | `vel_y_cms` | `value / 100.0` | `m/s` | `vel_y` |
| `20` | 2 | `int16` | `vel_z_cms` | `value / 100.0` | `m/s` | `vel_z` |
| `22` | 2 | `uint16` | `speed_cms` | `(value and 0xFFFF) / 100.0` | `m/s` | `speed` |
| `24` | 2 | `int16` | `mag_spin_dps` | `value * 1.0` | `deg/s` | `mag_spin_dps` |
| — | — | *(derived)* | `mag_spin_rpm` | `mag_spin_dps / 6.0` | `RPM` | `mag_spin_rpm` |
| — | — | *(derived)* | `mag_spin_hz` | `mag_spin_dps / 360.0` | `Hz` | `mag_spin_hz` |
| `26` | 2 | `int16` | `gyro_spin_dps` | `value * 1.0` | `deg/s` | `gyro_spin_dps` |
| `28` | 2 | `uint16` | `flags` | Bit 0 (`0x0001`): ZUPT active<br>Bit 1 (`0x0002`): Mag spin handover active | bitmask | *(metadata/plot highlight)* |
| `30` | 2 | `uint16` | `reserved` | `0` (alignment padding) | — | — |

#### C. `CONTROL` Commands (`7c8a0003-...`, App → ESP32, Write With Response, Little-Endian)

| Opcode | Name | Extra Payload | Total Bytes | Byte Layout | Preconditions & Effect |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0x01` | `START_TRANSFER` | `uint32 start_idx` | **5 bytes** | `[0x01, idx_b0, idx_b1, idx_b2, idx_b3]` | Requires connected + `TRANSFER_READY` (with `sample_count > 0`, `start_idx < sample_count`). Starts/resumes `DATA` notifications from `start_idx`. |
| `0x02` | `ACK_FLIGHT` | `uint16 flight_id` | **3 bytes** | `[0x02, id_b0, id_b1]` | **Strict precondition:** ONLY send after ALL indices `0 .. sample_count - 1` for `flight_id` are received AND saved to local persistence. ESP32 clears PSRAM buffer and transitions to `IDLE`. |
| `0x03` | `PAUSE_TRANSFER` | None | **1 byte** | `[0x03]` | Stops `DATA` notifications. |
| `0x04` | `CALIBRATE` | None | **1 byte** | `[0x04]` | **Static-only:** Enabled ONLY when connected and `state == IDLE \|\| state == TRANSFER_READY`. Runs stationary gyro/mag calibration. |
| `0x05` | `ZERO_YAW_VEL` | None | **1 byte** | `[0x05]` | **Static-only:** Enabled ONLY when connected and `state == IDLE \|\| state == TRANSFER_READY`. Resets velocity vector and relative yaw. |

---

### 2.3 Disc States & Transfer / Resume State Machine Rules

#### Disc States (`STATUS.state`)
1. `0 = IDLE` (Grey badge): Connected, no unsent flight data. Static-only controls enabled.
2. `1 = IN_FLIGHT` (Amber / Pulse badge): Throw detected; ESP32 actively logging to PSRAM. Transfer buttons AND static-only controls disabled.
3. `2 = STATIC_WAIT` (Blue badge): Disc has landed; displays live countdown bar (`static_ms / threshold`) until transfer unlocks. Transfer buttons AND static-only controls disabled.
4. `3 = TRANSFER_READY` (Green badge): Static threshold met and `sample_count > 0` (bar shows `100% Static`). Static-only controls enabled. Triggers automatic download if Auto-Sync is ON.
5. `4 = TRANSFERRING` (Teal badge): Shows transfer progress bar (`received_samples / sample_count`), elapsed time, and throughput (`KB/s`). Static-only controls disabled.

#### State Machine & Recovery Rules
- **Static-Gated Auto-Sync:**
  - App waits while `IN_FLIGHT` or `STATIC_WAIT`.
  - When `STATUS` notifies `state == TRANSFER_READY` and `sample_count > 0` and `autoSyncEnabled == true`:
    - If no matching partial buffer exists for `flight_id`: allocate buffer of size `sample_count` for `flight_id` and write `START_TRANSFER(start_idx = 0)`.
    - If a matching partial buffer exists for `flight_id` (same `flight_id` and `sample_count`): compute `next_missing_idx` and write `START_TRANSFER(start_idx = next_missing_idx)`.
  - Manual `[ Sync Flight Now ]` triggers the same start/resume logic when `state == TRANSFER_READY` and `sample_count > 0`.
- **Chunk Ingestion:**
  - Validate chunk length `>= 6` and `(length - 6) % 32 == 0` (or process `floor((length - 6) / 32)` full samples; discard/ignore malformed trailing bytes).
  - Verify `chunk.flight_id == activeFlightId`.
  - For each sample `i` (`0 <= i < N`), target index `idx = first_idx + i`. If `0 <= idx < sample_count`, store at `buffer[idx]` and mark `idx` received (idempotent on duplicates/retransmits).
- **Throw Interruption (`STATUS.state` switches to `IN_FLIGHT` mid-transfer):**
  - ESP32 halts `DATA` stream.
  - App retains partial buffer keyed by `flight_id` until either the same `flight_id` becomes `TRANSFER_READY` again OR a new `flight_id` starts (at which point stale partial buffer for the old `flight_id` is discarded).
- **BLE Disconnect Mid-Transfer:**
  - Never send `ACK_FLIGHT` and never discard partial local buffer on disconnect/timeout.
  - On reconnect (manual or Auto-Reconnect), initial `STATUS` read/notification checks `STATUS.flight_id`:
    - If `STATUS.flight_id == partial.flight_id` and `state == TRANSFER_READY` (and `sample_count > 0`): resume via `START_TRANSFER(start_idx = next_missing_idx)` without re-downloading prior samples.
    - If `STATUS.flight_id != partial.flight_id`: discard stale partial buffer and handle new flight.
- **Completion & Commit (`ACK_FLIGHT`):**
  - Only when `receivedCount == sample_count` (all indices `0 .. sample_count - 1` present):
    1. Persist complete flight locally (Room DB / binary file).
    2. **After** local save succeeds, write `ACK_FLIGHT(flight_id)` (`0x02`) to `CONTROL`.
    3. ESP32 clears PSRAM and transitions back to `IDLE`.
- **Static-Only Control Gating:**
  - `Calibrate IMU` (`0x04`) and `Zero Yaw / Vel` (`0x05`) MUST be disabled unless BLE is connected AND `STATUS.state` is `IDLE` (`0`) or `TRANSFER_READY` (`3`).

---

### 2.4 Complete UI & Navigation Specification

#### Global Navigation (`ANDROID_BLE_APP_SPEC.md:40,57,83`)
- Bottom navigation tabs on Screen 1: `[ Home ]`, `[ Flights ]`, `[ Export ]`.
- Screen 2 (`Flight Summary & Telemetry Plots`) opens when a flight completes/commits or is selected from `Flights`, with `< Flights` back navigation.

#### Screen 1: Home / Connection & Disc Status (`ANDROID_BLE_APP_SPEC.md:16-52`)
Exact UI elements, labels, badges, toggles, and buttons:
1. **Top App Bar:**
   - Title: `Smart Frisbee Telemetry`
   - **BLE Status Pill (`[BLE: ●]`):** Displays `Disconnected`, `Scanning`, `Connecting`, or `Connected` with RSSI. Includes **Auto-Reconnect** toggle.
2. **Device Info Banner:**
   - Device name & RSSI: `Device: SmartFrisbee-ESP32  (RSSI -58)`
   - Link & sensor status line: `MTU: 247 bytes | Mag: OK | Cal: OK` (live MTU + `STATUS.flags` bits `mag_ok`, `calibrated`; also surface `psram_full` warning if bit 0 is set).
3. **Disc Status & Sync Card:**
   - **Disc State Badge:** `DISC STATE: <STATE>` (`IDLE` Grey, `IN_FLIGHT` Amber/Pulse, `STATIC_WAIT` Blue, `TRANSFER_READY` Green, `TRANSFERRING` Teal).
   - **Progress / Countdown Bar:**
     - `STATIC_WAIT`: `[ ████░░░░ ]` live countdown bar (`static_ms / threshold`) until transfer unlocks.
     - `TRANSFER_READY`: `[ ████████████████████ ]  100% Static`
     - `TRANSFERRING`: Progress bar (`received_samples / sample_count`), elapsed time, and throughput (`KB/s`).
   - **Buffered Flight Metadata:**
     - `Buffered Flight: #04` (zero-padded `flight_id`)
     - `Samples: 1,240  (12.4 s @ 100 Hz)` (`sample_count`, computed duration `sample_count / sample_rate_hz`, `sample_rate_hz`)
     - `Payload: 39.7 KB` (`sample_count * 32` bytes in KB)
   - **Sync Action & Toggle:**
     - Button: `[  Sync Flight Now  ]` (disabled in `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFERRING`, or if `sample_count == 0` / disconnected)
     - Toggle: `(Auto-Sync: ON)` / OFF
4. **Static-Only Controls Card:**
   - Header label: `Controls (Static Only):`
   - Buttons: `[ Calibrate IMU ]` (sends `0x04`) and `[ Zero Yaw / Vel ]` (sends `0x05`) — enabled ONLY when `state == IDLE` or `TRANSFER_READY`.

#### Screen 2: Flight Summary & Telemetry Plots (`ANDROID_BLE_APP_SPEC.md:56-84`)
1. **Top Bar:**
   - Back button: `< Flights`
   - Title: `Flight #04 (12.4 s)`
   - Export button: `[CSV]`
2. **Summary Cards (computed from downloaded binary samples):**
   - `Peak Speed:   21.4 m/s  (77.0 km/h)` (`max(speed)` in m/s and `* 3.6` km/h)
   - `Peak Spin:    1,320 RPM (7,920 deg/s)` (`max(|mag_spin_rpm|)` and matching `deg/s`)
   - `Max Roll/Pitch: ±18.4° / ±9.2°` (`max(|roll|)` / `max(|pitch|)`)
3. **4 Tabbed Interactive Time-Series Plots (elapsed time axis e.g. `0s .. 12.4s`):**
   - Tab 1: `Orientation` — `roll`, `pitch`, `yaw` (°)
   - Tab 2: `Speed` (Speed & Velocity) — `speed`, `vel_x`, `vel_y`, `vel_z` (m/s)
   - Tab 3: `Spin` (Spin Rate) — `mag_spin_rpm` / `mag_spin_dps` vs `gyro_spin_dps`, highlighting high-spin magnetometer handover (`flags` bit 1)
   - Tab 4: `Accel` (Linear Acceleration) — `a_lin_x`, `a_lin_y`, `a_lin_z` (m/s²)

#### `Flights` Tab & `Export` / CSV Flow (`ANDROID_BLE_APP_SPEC.md:40,57,83`, `ORIGINAL_REQUEST.md:21,42-43`)
- **`Flights` Tab:** Displays locally saved/committed flights; selecting a flight navigates to Screen 2.
- **`Export` Tab & `[CSV]` Action:** Exports `.csv` with the exact 15-column header from `python_telemetry_logger.py:76-81` & `esp32_pico_imu_telemetry.ino:797,1320`:
  `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`
  Exported via Android Share Sheet or local `Downloads` folder.

---

### 2.5 Android BLE Permissions (`ANDROID_BLE_APP_SPEC.md:173-176`, `ORIGINAL_REQUEST.md:43`)

| OS Level | Manifest Permissions | Notes / Flags |
| :--- | :--- | :--- |
| **Android 12+ (API 31+)** | `android.permission.BLUETOOTH_SCAN`<br>`android.permission.BLUETOOTH_CONNECT` | `BLUETOOTH_SCAN` uses `android:usesPermissionFlags="neverForLocation"` when scanning only for the frisbee (no location inference). Both require runtime permission grants on API 31+. |
| **Android 11 & below (API ≤ 30)** | `android.permission.ACCESS_FINE_LOCATION`<br>`android.permission.BLUETOOTH`<br>`android.permission.BLUETOOTH_ADMIN` | Legacy permissions typically declared with `android:maxSdkVersion="30"` when paired with `neverForLocation` on API 31+. `ACCESS_FINE_LOCATION` requires runtime grant on API 23–30 (and location services enabled on device for BLE scans). |
| **Hardware Feature** | `<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />` | Standard BLE manifest declaration (or `required="false"` if targeting broader devices/emulators). |

---

### 2.6 Open Implementation Choices Left to the Team (`ORIGINAL_REQUEST.md:21`, `ANDROID_BLE_APP_SPEC.md:78,83,165,172,177`)

1. **Minimum & Target Android API Level:** Spec mandates API 31+ permission handling + API ≤ 30 legacy fallback; exact `minSdk` (e.g., 26 or 24) and `targetSdk`/`compileSdk` (e.g., 34 or 35) are open to the team.
2. **BLE Stack Implementation:** Custom `BluetoothGatt` wrapper with Kotlin Coroutines/Channel serialized command queue vs Nordic Semiconductor `no.nordicsemi.android:ble`.
3. **Charting Library:** *MPAndroidChart*, *Vico*, or custom Jetpack Compose `Canvas` interactive time-series charts.
4. **Local Persistence:** Room database (`androidx.room`), raw binary files + metadata index, or hybrid Room metadata + binary sample blobs.
5. **CSV Export Destination:** Android Share Sheet (`Intent.ACTION_SEND` + `FileProvider`), local `Downloads` folder (`MediaStore.Downloads` / `Environment.DIRECTORY_DOWNLOADS`), or offering both.
6. **Exact Layout of `Flights` & `Export` Tabs:** List/card presentation, batch vs single-flight export, sort/delete controls.
7. **UI Timing & Unspecified Constants:**
   - `STATIC_WAIT` settle threshold (`3–5 seconds`, e.g., `4000 ms` or `5000 ms` configurable/assumed on app side since `STATUS` only transmits elapsed `static_ms`).
   - RSSI polling interval while connected (`readRemoteRssi()`).
   - Scan/connect timeouts and device selection UX if multiple devices advertise `7c8a0000-...`.

---

## 3. Comprehensive Feature & Edge Case Tables

### Features Discovered

| # | Category | Feature | Description | Inputs | Outputs | Error Behavior | Discovered Via |
|---|---|---|---|---|---|---|---|
| 1 | BLE GATT | Service & Characteristic Discovery | Discover Smart Frisbee service `7c8a0000-...` and characteristics `STATUS` (`7c8a0001-...`), `DATA` (`7c8a0002-...`), `CONTROL` (`7c8a0003-...`) | `BluetoothGatt.discoverServices()` | Validated GATT service & 3 characteristic handles | Disconnect/retry or report incompatible device if service/chars missing | `ANDROID_BLE_APP_SPEC.md:89-98,153` |
| 2 | BLE GATT | MTU Negotiation | Request MTU `247` bytes so `DATA` notifications fit 7 samples (`6 + 7×32 = 230 B`) | `requestMtu(247)` | `onMtuChanged(mtu, status)`; UI displays negotiated `MTU: <mtu> bytes` | If MTU < 230 or `status != GATT_SUCCESS`, proceed using dynamic chunk size `(len - 6) / 32` | `ANDROID_BLE_APP_SPEC.md:24,152` |
| 3 | BLE GATT | Sequential CCCD Notifications & Initial Read | Enable CCCD (`0x2902`) on `STATUS`, then `DATA`, then perform immediate `readCharacteristic(STATUS)` | `BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE` | Live `STATUS` & `DATA` notifications + initial `STATUS` snapshot | Retry or disconnect if descriptor write / read fails | `ANDROID_BLE_APP_SPEC.md:153-154,177` |
| 4 | BLE GATT | Serialized GATT Operation Queue | Guarantee at most 1 async `BluetoothGatt` op in flight at a time | Queued GATT commands (`requestMtu`, `discoverServices`, `writeDescriptor`, `readCharacteristic`, `writeCharacteristic`) | Deterministic sequential completion on callback/timeout | Timeout/cancel pending op on disconnect; reject/fail queued op cleanly | `ANDROID_BLE_APP_SPEC.md:177` |
| 5 | BLE Scan/Connect | Filtered Scan, Connect & Auto-Reconnect | Scan with Service UUID filter `7c8a0000-...`; connect via `autoConnect = true` or explicit connect; Auto-Reconnect toggle | `ScanFilter(7c8a0000-...)`, `autoConnect` flag | Device name, RSSI, connection state (`Disconnected`, `Scanning`, `Connecting`, `Connected`) | Handle scan failures, missing permissions, adapter off, and unexpected disconnects | `ANDROID_BLE_APP_SPEC.md:23,45,150` |
| 6 | Binary Protocol | `STATUS` 12-byte Little-Endian Decoder | Parse `state` (`u8@0`), `flags` (`u8@1`: bit0 `psram_full`, bit1 `mag_ok`, bit2 `calibrated`), `flight_id` (`u16@2`), `sample_count` (`u32@4`), `sample_rate_hz` (`u16@8`), `static_ms` (`u16@10`) | 12-byte `ByteArray` | `DiscStatus` domain model | Reject/ignore packets `< 12` bytes; log warning | `ANDROID_BLE_APP_SPEC.md:103-111` |
| 7 | Binary Protocol | `DATA` Notification Chunk Decoder | Parse 6-byte header (`flight_id` `u16@0`, `first_idx` `u32@2`) + N × 32-byte `TelemetrySample` records | `(6 + N*32)`-byte `ByteArray` | `TelemetryChunk(flightId, firstIdx, samples)` with engineering-unit fields & bitflags | Reject if `< 6` bytes or invalid sample count; ignore out-of-range indices | `ANDROID_BLE_APP_SPEC.md:113-135,161` |
| 8 | Binary Protocol | `TelemetrySample` Unit Conversion | Scale `cdeg/100.0`, `cms2/100.0`, `cms/100.0`, unsigned `speed_cms/100.0`, `mag_spin_dps*1.0`, `rpm=dps/6.0`, `hz=dps/360.0`, `gyro_spin_dps*1.0`, `flags` (`ZUPT`, `Mag handover`) | 32-byte little-endian record | Scaled `TelemetrySample` | Handle `uint32` `timestamp_ms` and `uint16` `speed_cms` without sign overflow | `ANDROID_BLE_APP_SPEC.md:119-135` |
| 9 | Binary Protocol | `CONTROL` Command Encoder (`0x01`–`0x05`) | Encode `START_TRANSFER(u32)` (5 B), `ACK_FLIGHT(u16)` (3 B), `PAUSE_TRANSFER` (1 B), `CALIBRATE` (1 B), `ZERO_YAW_VEL` (1 B) and write with response | Command enum + args | LE `ByteArray` written to `7c8a0003-...` | Enforce preconditions before sending; surface write errors | `ANDROID_BLE_APP_SPEC.md:97,137-145` |
| 10 | State Machine | Disc State Tracking (`0`–`4`) | Track `IDLE`, `IN_FLIGHT`, `STATIC_WAIT`, `TRANSFER_READY`, `TRANSFERRING` | `STATUS.state` updates | UI badge colors, countdown/progress bars, control gating | Fallback/unknown state handling if `state > 4` | `ANDROID_BLE_APP_SPEC.md:46-51,106` |
| 11 | State Machine | Static-Gated Auto-Sync & Manual Sync | Auto-send `START_TRANSFER(0)` (or `next_missing_idx`) only when `state == TRANSFER_READY && sample_count > 0` and Auto-Sync ON (or manual `[ Sync Flight Now ]`) | `STATUS`, `autoSyncEnabled`, button tap | `START_TRANSFER` command | Never start transfer during `IN_FLIGHT`, `STATIC_WAIT`, `IDLE`, or `sample_count == 0` | `ANDROID_BLE_APP_SPEC.md:34,50,155-159` |
| 12 | State Machine | Interruption & `next_missing_idx` Resume | Preserve partial buffer on BLE disconnect or `IN_FLIGHT` throw interruption; resume at lowest unreceived index when same `flight_id` returns to `TRANSFER_READY`; discard if new `flight_id` | Partial sample map/array, reconnect `STATUS` | `START_TRANSFER(next_missing_idx)` | Never clear ESP32 PSRAM on disconnect/timeout | `ANDROID_BLE_APP_SPEC.md:160-163,178` |
| 13 | State Machine | Verified Local Save & `ACK_FLIGHT` Commit | Verify all `0 .. sample_count - 1` received → persist flight locally → write `ACK_FLIGHT(flight_id)` | Complete sample buffer | Saved flight record + `0x02` sent to ESP32 | Do NOT send `ACK_FLIGHT` if any sample missing or local persistence fails | `ANDROID_BLE_APP_SPEC.md:164-166,178` |
| 14 | State Machine | Static-Only Control Gating | Enable `Calibrate IMU` (`0x04`) and `Zero Yaw / Vel` (`0x05`) ONLY when connected & `state in {IDLE, TRANSFER_READY}` | Connection state + `STATUS.state` | Button enabled/disabled states + `CONTROL` writes | Ignore/block clicks outside `IDLE`/`TRANSFER_READY` | `ANDROID_BLE_APP_SPEC.md:37-38,52` |
| 15 | UI Screen 1 | Home / Connection & Disc Status | Header (`Smart Frisbee Telemetry`, `[BLE: ●]` pill w/ Auto-Reconnect & RSSI), device/MTU/Mag/Cal banner, Disc State badge, static countdown / transfer progress (`KB/s`, elapsed), flight metadata (`#ID`, samples, duration `@ Hz`, KB), `[ Sync Flight Now ]` + `(Auto-Sync: ON)`, static-only controls, bottom nav `[ Home ] [ Flights ] [ Export ]` | Live BLE & `STATUS` & transfer metrics | Rendered Compose/Android UI | Graceful disconnected/empty states (`--`) | `ANDROID_BLE_APP_SPEC.md:16-52` |
| 16 | UI Screen 2 | Flight Summary Cards | Compute & display `Peak Speed` (`m/s` & `km/h`), `Peak Spin` (`RPM` & `deg/s` via `max(\|mag_spin_rpm\|)`), `Max Roll/Pitch` (`°`), `< Flights` back, `Flight #XX (duration)`, `[CSV]` button | Saved `TelemetrySample` list | Summary cards | Handle empty/zero-sample flights safely (`0.0`) | `ANDROID_BLE_APP_SPEC.md:56-77` |
| 17 | UI Screen 2 | 4 Tabbed Interactive Telemetry Plots | Time-series charts: `Orientation` (`roll, pitch, yaw`), `Speed` (`speed, vel_x, vel_y, vel_z`), `Spin` (`mag_spin_rpm`/`mag_spin_dps` vs `gyro_spin_dps`, highlighting handover bit 1), `Accel` (`a_lin_x, a_lin_y, a_lin_z`) | Saved `TelemetrySample` list | Interactive zoom/pan/scrub charts over `0s .. duration` | Handle single-sample or empty series without chart crash | `ANDROID_BLE_APP_SPEC.md:67-82,134` |
| 18 | Persistence & Nav | `Flights` History Tab | Store committed flights locally (Room DB / binary files) and list them for browsing into Screen 2 | Committed flights | Scrollable flight list (`Flight #ID`, duration, date/samples) | Empty state message when no flights stored | `ANDROID_BLE_APP_SPEC.md:40,57,165` |
| 19 | Export | `Export` Tab & 15-Column CSV Export | Export `.csv` matching `python_telemetry_logger.py` exact 15-column header & engineering units via Share Sheet or `Downloads` | Selected flight samples | `.csv` file with header `millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps` | Surface storage/share permission or I/O errors clearly | `ANDROID_BLE_APP_SPEC.md:83`, `python_telemetry_logger.py:76-81`, `ORIGINAL_REQUEST.md:42` |
| 20 | Permissions | Android BLE & Legacy Location Permissions | Declare & request `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT` on API 31+; `ACCESS_FINE_LOCATION` + `BLUETOOTH` + `BLUETOOTH_ADMIN` on API ≤ 30 | Android OS version & user grant results | Permission flow unlocking BLE scan/connect | Show rationale/settings prompt if denied; never crash with `SecurityException` | `ANDROID_BLE_APP_SPEC.md:173-176`, `ORIGINAL_REQUEST.md:43` |

---

### Edge Cases

| # | Feature | Input / Scenario | Observed / Required Behavior |
|---|---|---|---|
| 1 | `STATUS` & `DATA` Unsigned Fields | `speed_cms = 40000` (`> 32767`), `timestamp_ms >= 2^31`, `flight_id >= 32768`, `sample_count >= 32768` | Must decode `uint16` with `and 0xFFFF` and `uint32` with `and 0xFFFFFFFFL` so high values do NOT wrap negative in JVM signed `Short`/`Int` (`ANDROID_BLE_APP_SPEC.md:108-111,115-116,121,131`). |
| 2 | Negative Spin (`mag_spin_dps < 0`) | CW spin e.g. `mag_spin_dps = -7920` | Spec defines `rpm = dps / 6.0` (`-1320.0`), `hz = dps / 360.0` (`-22.0`), while Flight Summary `Peak Spin` uses `max(\|mag_spin_rpm\|)` (`1,320 RPM`). Keep signed values in CSV/time-series and use absolute magnitude for Peak Spin summary (`ANDROID_BLE_APP_SPEC.md:77,132`, `ORIGINAL_REQUEST.md:37`). |
| 3 | Negotiated MTU < 247 | Peer negotiates MTU e.g. 23 or 185, sending `< 7` samples per `DATA` notification (or partial final chunk with `< 7` samples) | Chunk decoder must compute `N = (payload.size - 6) / 32` dynamically rather than assuming `N == 7` (`ANDROID_BLE_APP_SPEC.md:113,152`). |
| 4 | Duplicate / Out-of-Order `DATA` Chunks | Retransmitted `first_idx` or overlapping chunk on resume | Placing samples into an indexed buffer `0 .. sample_count - 1` with a received-bitmap/boolean array makes writes idempotent; `receivedCount` counts unique valid indices, and `next_missing_idx` finds the first `false` slot (`ANDROID_BLE_APP_SPEC.md:161,163`). |
| 5 | `DATA` Chunk for Wrong `flight_id` or Out-of-Bounds Index | Stale notification from previous flight or `first_idx + i >= sample_count` | Ignore chunks whose `flight_id != activeFlightId` and drop/guard any sample index `>= sample_count` without crashing or inflating `receivedCount`. |
| 6 | Throw Interruption Mid-Transfer | `STATUS.state` transitions `TRANSFERRING -> IN_FLIGHT` before all samples arrive | ESP32 stops sending. App keeps partial buffer if `flight_id` matches when `TRANSFER_READY` returns, or discards partial buffer if ESP32 increments `flight_id` for a new throw (`ANDROID_BLE_APP_SPEC.md:162`). |
| 7 | BLE Disconnect Mid-Transfer | Link drops at sample 500 of 1,240 | Preserve partial buffer locally; do NOT send `ACK_FLIGHT`. On reconnect (auto or manual), read `STATUS`; if `flight_id` matches & `state == TRANSFER_READY`, resume with `START_TRANSFER(start_idx = 500)` (`ANDROID_BLE_APP_SPEC.md:163,178`). |
| 8 | `TRANSFER_READY` with `sample_count == 0` | `STATUS.state == 3` and `sample_count == 0` | Do NOT trigger auto-sync or allocate a 0-length buffer / send `START_TRANSFER` (`ANDROID_BLE_APP_SPEC.md:50,157`). |
| 9 | Local Persistence Failure Before `ACK_FLIGHT` | Disk full / Room write exception after receiving all samples | Abort commit and do NOT send `ACK_FLIGHT`, preserving flight in ESP32 PSRAM so data is not lost (`ANDROID_BLE_APP_SPEC.md:165,178`). |
| 10 | `PSRAM Full` Flag (`STATUS.flags` bit 0) | `flags & 0x01 != 0` | Surface PSRAM-full indicator/warning in UI; flight may be truncated at buffer capacity, still transfer `0 .. sample_count - 1` normally (`ANDROID_BLE_APP_SPEC.md:107`). |
| 11 | `Mag` Offline (`flags` bit 1 = 0) or Uncalibrated (`flags` bit 2 = 0) | `mag_ok == false` or `calibrated == false` | UI banner updates `Mag: FAIL/WARN` or `Cal: Needed` instead of `OK`; static-only `Calibrate IMU` remains available in `IDLE`/`TRANSFER_READY` (`ANDROID_BLE_APP_SPEC.md:24,107`). |
| 12 | `STATIC_WAIT` Countdown Threshold Unknown | `STATUS` provides `static_ms` (`uint16`) but not the firmware's settle threshold (`3–5 seconds`) | App must pick a documented default/configurable threshold (e.g., `3000`–`5000 ms`) for the `STATIC_WAIT` progress bar and clamp ratio to `[0f, 1f]` if `static_ms` exceeds it (`ANDROID_BLE_APP_SPEC.md:10,49,111`). |
| 13 | `TelemetrySample.flags` Bit 1 (`Mag spin handover`) | `flags & 0x02 != 0` during >3500 deg/s throw | `Spin` plot tab highlights intervals where magnetometer high-spin handover is active (`ANDROID_BLE_APP_SPEC.md:81,134`; `esp32_pico_imu_telemetry.ino:169-170,619-629`). |
| 14 | `sample_rate_hz == 0` in `STATUS` | Corrupted or uninitialized `STATUS` (`sample_rate_hz = 0`) | Guard division `sample_count / sample_rate_hz` against divide-by-zero when computing flight duration on Screen 1 (`ANDROID_BLE_APP_SPEC.md:31,110`). |
| 15 | Firmware Baseline Gap (`esp32_pico_imu_telemetry.ino`) | Existing `.ino` only implements USB Serial CSV/Plotter/Dashboard (`115200` baud), not BLE GATT | Android app cannot rely on live hardware BLE from current `.ino`; testing/verification relies on unit tests + optional mock/GATT simulator, while `.ino` MUST stay untouched (`ORIGINAL_REQUEST.md:5,24,34`). |

---

## 4. Logic Chain

1. **GATT & Packet Contract:** `ANDROID_BLE_APP_SPEC.md:89-145` establishes the exact UUIDs (`7c8a0000`–`7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f`), properties, MTU `247`, serialized GATT rule (`ANDROID_BLE_APP_SPEC.md:177`), and little-endian layouts (`12 B` `STATUS`, `6 + 32*N B` `DATA`, `1/3/5 B` `CONTROL`). Because JVM primitives are signed, decoding `uint16`/`uint32` fields (`flight_id`, `sample_count`, `sample_rate_hz`, `static_ms`, `first_idx`, `timestamp_ms`, `speed_cms`, `flags`) requires explicit unsigned widening.
2. **State Machine Safety:** `ANDROID_BLE_APP_SPEC.md:7-10,46-52,148-167,178` requires zero data loss and zero RF/calibration disruption mid-flight. Therefore: (a) auto-sync and manual sync gate strictly on `TRANSFER_READY && sample_count > 0`, (b) `Calibrate IMU` and `Zero Yaw / Vel` gate strictly on `IDLE || TRANSFER_READY`, (c) partial sample buffers are retained across disconnects and `IN_FLIGHT` interruptions and resumed via `START_TRANSFER(next_missing_idx)`, and (d) `ACK_FLIGHT` is issued exclusively after 100% sample verification AND successful local persistence.
3. **CSV & Visualization Alignment:** `ANDROID_BLE_APP_SPEC.md:56-84` and `ORIGINAL_REQUEST.md:21,42` bind Screen 2's summary/plots and CSV export directly to the 15-column schema in `python_telemetry_logger.py:76-81` (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`), with `ANDROID_BLE_APP_SPEC.md:132` and `ORIGINAL_REQUEST.md:37` defining `mag_spin_rpm = mag_spin_dps / 6.0` and `mag_spin_hz = mag_spin_dps / 360.0`.
4. **Permissions & Open Decisions:** `ANDROID_BLE_APP_SPEC.md:170-176` specifies API 31+ (`BLUETOOTH_SCAN` w/ `neverForLocation`, `BLUETOOTH_CONNECT`) and API ≤ 30 (`ACCESS_FINE_LOCATION`, `BLUETOOTH`, `BLUETOOTH_ADMIN`), while `ORIGINAL_REQUEST.md:21` explicitly leaves `minSdk`/library choices (Nordic BLE vs custom queue, MPAndroidChart/Vico, Room/file storage, CSV destination, and `Flights`/`Export` layouts) to the team.

---

## 5. Caveats

1. **Signed vs. Unsigned `mag_spin_rpm` / `mag_spin_hz`:** `esp32_pico_imu_telemetry.ino:590-591` takes `fabsf(mag_spin_dps)` when computing RPM and Hz for serial CSV, whereas `ANDROID_BLE_APP_SPEC.md:132` and `ORIGINAL_REQUEST.md:37` explicitly specify `rpm = dps / 6.0` and `hz = dps / 360.0` (which preserves sign) and `ANDROID_BLE_APP_SPEC.md:77` specifies `max(|mag_spin_rpm|)` for Peak Spin. **Follow `ANDROID_BLE_APP_SPEC.md` and `ORIGINAL_REQUEST.md`** (`dps / 6.0`, `dps / 360.0`, and `abs()` for Peak Spin summary) so `testDebugUnitTest` matches the acceptance criteria (`ORIGINAL_REQUEST.md:37`).
2. **`STATIC_WAIT` Settle Threshold:** `ANDROID_BLE_APP_SPEC.md:10` states `3–5 seconds`, and `STATUS` transmits elapsed `static_ms` without a threshold field. The app must choose a concrete UI denominator (e.g., `4000 ms` or `5000 ms`, optionally configurable).
3. **Firmware Reference Status:** `esp32_pico_imu_telemetry.ino` does not yet contain the BLE GATT server described in `ANDROID_BLE_APP_SPEC.md`, and `ORIGINAL_REQUEST.md:5,24,34` forbids modifying `.ino`. All protocol verification must rely on unit tests (and optional local mocks).
4. **Non-contiguous Chunk Edge Case:** Although ESP32 normally streams sequentially from `start_idx`, using an explicit bitset/boolean tracker over `0 .. sample_count - 1` safely handles out-of-order or interrupted chunks.

---

## 6. Conclusion

All BLE GATT UUIDs, little-endian packet schemas, scaling factors, control opcodes, disc/transfer/resume state machine invariants, UI screens/labels/controls, 15-column CSV export rules, Android permissions, edge cases, and open implementation choices have been extracted and verified against the authoritative specification files. The engineering team can proceed directly to architecture & implementation in `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1` without modifying `esp32_pico_imu_telemetry.ino`.

---

## 7. Verification Method

Independently verify every claim in this report by inspecting the cited authoritative files (no code was built or modified in this read-only mining step):
1. `view_file` on `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/ANDROID_BLE_APP_SPEC.md` (lines 1–179) — confirm GATT UUIDs, binary offsets/types, scaling, opcodes, states, UI text, permissions, and lifecycle rules.
2. `view_file` on `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/.agents/teamwork/ORIGINAL_REQUEST.md` (lines 1–44) — confirm project path, `.ino` read-only constraint, acceptance criteria, and open team choices.
3. `view_file` on `/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Code/esp32_pico_imu_telemetry/python_telemetry_logger.py` (lines 76–81) — confirm exact 15-column CSV header.
4. Once implementation in `Android App/test_app_ver1` exists, verify spec compliance by running `./gradlew assembleDebug testDebugUnitTest` in `Android App/test_app_ver1` and `git status` / `git diff` confirming `Code/esp32_pico_imu_telemetry/esp32_pico_imu_telemetry.ino` is untouched.

# Smart Frisbee Android BLE Companion App Specification

## 1. Overview

This document defines the UI layout, functional behavior, and BLE communication protocol for the dedicated Android companion app that receives flight telemetry from the **Adafruit QT Py ESP32 (`ESP32-PICO-V3-02`)** smart frisbee firmware (`esp32_pico_imu_telemetry.ino`).

### Core Operating Principle
To preserve battery life (`100–300 mAh` 1S LiPo), prevent RF interference during the **500 Hz** magnetometer spin loop, and avoid mid-flight packet loss, the ESP32 **logs telemetry to its 2 MB PSRAM during a throw** and **only transfers data over BLE once**:
1. An active BLE connection to the phone app is confirmed, **and**
2. The disc has remained **static (not thrown)** for a configured settle duration (e.g., `3–5 seconds`).

---

## 2. App Screens & UI Layout

### Screen 1: Home / Connection & Disc Status
The primary screen handles pairing, shows the live state of the frisbee, and manages automatic data sync.

```text
+------------------------------------------+
|  Smart Frisbee Telemetry        [BLE: ●] |
+------------------------------------------+
|  Device: SmartFrisbee-ESP32  (RSSI -58)  |
|  MTU: 247 bytes | Mag: OK | Cal: OK      |
+------------------------------------------+
|                                          |
|   DISC STATE:  TRANSFER READY            |
|   [ ████████████████████ ]  100% Static  |
|                                          |
|   Buffered Flight: #04                   |
|   Samples: 1,240  (12.4 s @ 100 Hz)      |
|   Payload: 39.7 KB                       |
|                                          |
|   [  Sync Flight Now  ]  (Auto-Sync: ON) |
|                                          |
+------------------------------------------+
|  Controls (Static Only):                 |
|  [ Calibrate IMU ]   [ Zero Yaw / Vel ]  |
+------------------------------------------+
|  [ Home ]     [ Flights ]     [ Export ] |
+------------------------------------------+
```

#### UI Elements & Behavior
* **BLE Status Pill (`BLE: ●`):** Shows `Disconnected`, `Scanning`, `Connecting`, or `Connected` with signal strength (RSSI). Includes an **Auto-Reconnect** toggle so the app automatically re-establishes the link whenever the disc lands back within range.
* **Disc State Badge:** Mirrors the `STATUS.state` byte from the ESP32:
  * `IDLE` (Grey): Connected, no unsent flight data.
  * `IN_FLIGHT` (Amber/Pulse): Throw detected; ESP32 is actively logging to PSRAM. Transfer buttons are disabled.
  * `STATIC_WAIT` (Blue): Disc has landed; shows a live countdown bar (`static_ms` / threshold) until transfer unlocks.
  * `TRANSFER_READY` (Green): Static threshold met and `sample_count > 0`. Triggers automatic download if **Auto-Sync** is enabled.
  * `TRANSFERRING` (Teal): Shows progress bar (`received_samples / sample_count`), elapsed time, and throughput (`KB/s`).
* **Static-Only Controls:** `Calibrate IMU` (`0x04`) and `Zero Yaw / Vel` (`0x05`) are only enabled when `state == IDLE` or `TRANSFER_READY` so commands cannot disrupt an active throw.

---

### Screen 2: Flight Summary & Telemetry Plots
Once a flight is transferred and committed, it opens in (or is saved to) the **Flights** tab.

```text
+------------------------------------------+
|  < Flights    Flight #04 (12.4 s)   [CSV]|
+------------------------------------------+
|  Peak Speed:   21.4 m/s  (77.0 km/h)     |
|  Peak Spin:    1,320 RPM (7,920 deg/s)   |
|  Max Roll/Pitch: ±18.4° / ±9.2°          |
+------------------------------------------+
|  [Orientation]  [Speed]  [Spin]  [Accel] |
|  +------------------------------------+  |
|  |       /\                           |  |
|  |  ____/  \      /\_____             |  |
|  | /        \____/                    |  |
|  +------------------------------------+  |
|   0s        4s        8s         12.4s   |
+------------------------------------------+
```

* **Summary Cards:** Automatically computed from the downloaded binary samples (`max(speed)`, `max(|mag_spin_rpm|)`, flight duration).
* **Interactive Plots:** Tabbed time-series charts (e.g., using *MPAndroidChart* or *Vico*):
  * **Orientation:** `roll`, `pitch`, `yaw` (°)
  * **Speed & Velocity:** `speed`, `vel_x`, `vel_y`, `vel_z` (m/s)
  * **Spin Rate:** `mag_spin_rpm` / `mag_spin_dps` vs `gyro_spin_dps` (highlights high-spin magnetometer handover)
  * **Linear Acceleration:** `a_lin_x`, `a_lin_y`, `a_lin_z` (m/s²)
* **CSV Export (`[CSV]`):** Exports a `.csv` file matching the exact column format of `python_telemetry_logger.py` (`millis,roll,pitch,yaw,a_lin_x,a_lin_y,a_lin_z,vel_x,vel_y,vel_z,speed,mag_spin_dps,mag_spin_rpm,mag_spin_hz,gyro_spin_dps`) via the Android Share Sheet or local Downloads folder.

---

## 3. BLE GATT Specification

### Service & Characteristics
Base UUID pattern: `7c8a000X-9f2b-4c1a-8e3d-1a2b3c4d5e6f`

| Role | UUID | Properties | Purpose |
| :--- | :--- | :--- | :--- |
| **Service** | `7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | — | Smart Frisbee Telemetry Service |
| **`STATUS`** | `7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `Read`, `Notify` | Disc state, buffered sample count, flight ID, sensor flags |
| **`DATA`** | `7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `Notify` | Chunked binary telemetry stream |
| **`CONTROL`** | `7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f` | `Write` (with response) | App commands (`START`, `ACK`, `PAUSE`, `CALIBRATE`, `ZERO`) |

---

### Binary Packet Formats (Little-Endian)

#### 1. `STATUS` Payload (12 bytes)
| Offset | Type | Field | Description |
| :--- | :--- | :--- | :--- |
| `0` | `uint8` | `state` | `0=IDLE`, `1=IN_FLIGHT`, `2=STATIC_WAIT`, `3=TRANSFER_READY`, `4=TRANSFERRING` |
| `1` | `uint8` | `flags` | Bit 0: `psram_full`, Bit 1: `mag_ok`, Bit 2: `calibrated` |
| `2` | `uint16` | `flight_id` | Incrementing throw ID |
| `4` | `uint32` | `sample_count` | Number of samples buffered in PSRAM |
| `8` | `uint16` | `sample_rate_hz` | Logging rate (e.g. `50` or `100` Hz) |
| `10` | `uint16` | `static_ms` | Elapsed stationary time (ms) |

#### 2. `DATA` Notification Chunk (6-byte Header + $N \times 32$-byte Samples)
* **Header (6 bytes):**
  * `flight_id` (`uint16`, offset `0`)
  * `first_idx` (`uint32`, offset `2`) — index of the first sample in this notification (`0 .. sample_count - 1`)
* **Each `TelemetrySample` (32 bytes):**

| Offset | Type | Field | Conversion to Engineering Units |
| :--- | :--- | :--- | :--- |
| `0` | `uint32` | `timestamp_ms` | `ms` |
| `4` | `int16` | `roll_cdeg` | `value / 100.0` (deg) |
| `6` | `int16` | `pitch_cdeg` | `value / 100.0` (deg) |
| `8` | `int16` | `yaw_cdeg` | `value / 100.0` (deg) |
| `10` | `int16` | `a_lin_x_cms2` | `value / 100.0` (m/s²) |
| `12` | `int16` | `a_lin_y_cms2` | `value / 100.0` (m/s²) |
| `14` | `int16` | `a_lin_z_cms2` | `value / 100.0` (m/s²) |
| `16` | `int16` | `vel_x_cms` | `value / 100.0` (m/s) |
| `18` | `int16` | `vel_y_cms` | `value / 100.0` (m/s) |
| `20` | `int16` | `vel_z_cms` | `value / 100.0` (m/s) |
| `22` | `uint16` | `speed_cms` | `value / 100.0` (m/s) |
| `24` | `int16` | `mag_spin_dps` | `value * 1.0` (deg/s) → `rpm = dps / 6.0`, `hz = dps / 360.0` |
| `26` | `int16` | `gyro_spin_dps` | `value * 1.0` (deg/s) |
| `28` | `uint16` | `flags` | Bit 0: ZUPT active, Bit 1: Mag spin handover active |
| `30` | `uint16` | `reserved` | `0` (alignment padding) |

#### 3. `CONTROL` Commands (App → ESP32)
| Opcode | Name | Extra Payload | Effect |
| :--- | :--- | :--- | :--- |
| `0x01` | `START_TRANSFER` | `uint32 start_idx` | Start/resume `DATA` notifications from `start_idx` |
| `0x02` | `ACK_FLIGHT` | `uint16 flight_id` | Confirms full receipt; ESP32 clears PSRAM buffer |
| `0x03` | `PAUSE_TRANSFER` | — | Stop `DATA` notifications |
| `0x04` | `CALIBRATE` | — | Run stationary gyro/mag calibration |
| `0x05` | `ZERO_YAW_VEL` | — | Reset velocity vector and relative yaw |

---

## 4. Connection & Transfer Lifecycle

1. **Scan & Connect:** App scans with a Service UUID filter (`7c8a0000-...`) and connects via `connectGatt(..., autoConnect = true)` (or explicit connect).
2. **MTU & Subscriptions:**
   * Request `gatt.requestMtu(247)` so each `DATA` notification carries **7 samples** (`6 + 7×32 = 230 bytes`).
   * Discover services, then sequentially enable CCCD notifications on `STATUS` and `DATA`.
   * Read `STATUS` once immediately to get initial state.
3. **Wait for Static Gate:**
   * If `state` is `IN_FLIGHT` or `STATIC_WAIT`, the app displays the live status and waits.
   * When `STATUS` notifies `state == TRANSFER_READY` and `sample_count > 0`:
     * App allocates a local buffer for `flight_id` of size `sample_count`.
     * App writes `START_TRANSFER (start_idx = 0)` to `CONTROL`.
4. **Receive & Resume:**
   * Each `DATA` notification is decoded using `ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)` and placed at `first_idx`.
   * **If interrupted by a throw** (`STATUS.state` switches to `IN_FLIGHT`): ESP32 stops sending; app keeps partial state or discards if a new `flight_id` starts.
   * **If BLE disconnects mid-transfer:** On reconnect, if `STATUS.flight_id` matches the partial local buffer and `state == TRANSFER_READY`, the app sends `START_TRANSFER (start_idx = next_missing_idx)` to resume without re-downloading.
5. **Commit (`ACK_FLIGHT`):**
   * Once all indices `0 .. sample_count - 1` are received, the app saves the flight to local storage (Room DB / binary file) and writes `ACK_FLIGHT (flight_id)` to `CONTROL`.
   * Only after receiving `ACK_FLIGHT` does the ESP32 reset its PSRAM log and transition back to `IDLE`.

---

## 5. Android Implementation Notes

* **Tech Stack:** Kotlin + Jetpack Compose + Coroutines/Flow (or Nordic Semiconductor's **Android BLE Library** to avoid raw `BluetoothGatt` callback race conditions).
* **Permissions (Android 12+ / API 31+):**
  * `BLUETOOTH_SCAN` (with `neverForLocation` flag if only scanning for the frisbee)
  * `BLUETOOTH_CONNECT`
  * On Android 11 and below: `ACCESS_FINE_LOCATION` + `BLUETOOTH` / `BLUETOOTH_ADMIN`.
* **GATT Operation Queue:** Android's `BluetoothGatt` only allows **one** async GATT operation (`writeDescriptor`, `readCharacteristic`, `writeCharacteristic`) in flight at a time. Serialize all GATT calls through a command queue or use `no.nordicsemi.android:ble`.
* **Data Loss Protection:** Never clear the ESP32 PSRAM buffer on disconnect or timeout—only on explicit `ACK_FLIGHT` after the Android app verifies `receivedCount == expectedCount`.

/*
  =============================================================================
  Project: ICM-42686-P IMU + BLE Telemetry Logger (prototype_thomas_code_quat)
  Target:  Adafruit QT Py ESP32 Pico (ESP32-PICO-V3-02)
           - STEMMA QT / Qwiic port (Wire1): SDA = GPIO 22, SCL = GPIO 19
           - Edge header pads       (Wire):  SDA = GPIO 4,  SCL = GPIO 33
           (Auto-detects which I2C port the ICM-42686-P is connected to)
  Sensor:  TDK InvenSense ICM-42686-P 6-DoF High-Range IMU (I2C 0x68 / 0x69)
  Outputs:
    - Serial Monitor @ 115200 Baud
    - BLE GATT Telemetry Server ("SmartFrisbee-ESP32") matching
      ANDROID_BLE_APP_SPEC.md (Service UUID 7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f)

  Measurements:
    1. Acceleration:
       - Raw/Total 3-axis acceleration (Ax, Ay, Az in m/s^2)
       - Gravity-compensated linear acceleration (LinAx, LinAy, LinAz, |LinA| in m/s^2)
    2. Velocity & Speed:
       - Trapezoidal linear velocity (Vx, Vy, Vz, Speed in m/s) with ZUPT drift control
    3. Angle (Orientation):
       - Roll, Pitch & Yaw (deg) via 6-DoF Mahony Quaternion AHRS filter
    4. Spin:
       - Z-axis angular velocity in deg/s (signed: +CCW / -CW)
       - Spin rate in RPM and Hz

  BLE Static-Gated Transfer Behavior:
    - Logs 32-byte TelemetrySample records into PSRAM (falls back to internal heap
      if PSRAM is disabled in Arduino IDE) at 100 Hz while the disc is in motion.
    - When stationary continuously for 4.0 seconds, transitions to TRANSFER_READY.
    - Only transmits DATA notifications when BLE is connected AND the Android app
      sends START_TRANSFER. Never clears the flight buffer until ACK_FLIGHT arrives.

  Arduino IDE Board Settings (Adafruit QT Py ESP32 Pico):
    - Board: Adafruit QT Py ESP32 (or ESP32 Dev Module)
    - PSRAM: Enabled (recommended for 1 MB / ~5.4 min flight buffer; falls back to
             64 KB / 20 s on internal heap if disabled)

  Interactive Serial Monitor Commands (115200 baud):
    'm' -> Cycle output mode:
             Mode 0: Human-Readable Serial Monitor (Default, 10 Hz)
             Mode 1: Arduino Serial Plotter (25 Hz)
             Mode 2: CSV Logging Format (25 Hz)
    'c' -> Recalibrate gyroscope zero-rate biases & reset angles (keep flat/still)
    'z' -> Zero relative Yaw angle and linear velocity
    'b' -> Print current BLE connection, state machine, and flight buffer status
  =============================================================================
*/

#include <Wire.h>
#include <math.h>
#include <string.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>

// =============================================================================
// 1. HARDWARE & I2C CONFIGURATION (Adafruit QT Py ESP32 Pico)
// =============================================================================

// Onboard STEMMA QT / Qwiic 4-pin JST-SH connector (Wire1)
#define QTPY_STEMMA_SDA_PIN 22
#define QTPY_STEMMA_SCL_PIN 19

// Castellated edge pads labeled SDA / SCL (Wire)
#define QTPY_HEADER_SDA_PIN 4
#define QTPY_HEADER_SCL_PIN 33

#define I2C_CLOCK_HZ        400000  // 400 kHz Fast-Mode I2C

#define SERIAL_BAUD         115200

// =============================================================================
// 2. BLE GATT SPECIFICATION (Matches ANDROID_BLE_APP_SPEC.md / BleUuids.kt)
// =============================================================================

#define BLE_DEVICE_NAME           "SmartFrisbee-ESP32"
#define BLE_SERVICE_UUID          "7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_STATUS_CHAR_UUID      "7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_DATA_CHAR_UUID        "7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_CONTROL_CHAR_UUID     "7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f"

#define BLE_TARGET_MTU            247
#define BLE_STATUS_PAYLOAD_BYTES  12
#define BLE_DATA_HEADER_BYTES     6
#define BLE_SAMPLE_BYTES          32
#define BLE_MAX_SAMPLES_PER_CHUNK 7     // (247 - 3 - 6) / 32 = 7 samples (230 B)

// CONTROL Characteristic Opcodes (App -> ESP32)
#define CTRL_OPCODE_START_TRANSFER 0x01
#define CTRL_OPCODE_ACK_FLIGHT     0x02
#define CTRL_OPCODE_PAUSE_TRANSFER 0x03
#define CTRL_OPCODE_CALIBRATE      0x04
#define CTRL_OPCODE_ZERO_YAW_VEL   0x05

// STATUS.state Codes (Matches DiscState.kt)
enum DiscState : uint8_t {
  DISC_STATE_IDLE           = 0,
  DISC_STATE_IN_FLIGHT      = 1,
  DISC_STATE_STATIC_WAIT    = 2,
  DISC_STATE_TRANSFER_READY = 3,
  DISC_STATE_TRANSFERRING   = 4
};

// STATUS.flags Bitmasks (Matches StatusFlags in TelemetryModels.kt)
#define STATUS_FLAG_PSRAM_FULL    0x01
#define STATUS_FLAG_MAG_OK        0x02  // 0 on ICM-42686-P 6-DoF prototype (no magnetometer)
#define STATUS_FLAG_CALIBRATED    0x04

// TelemetrySample.flags Bitmasks (Matches SampleFlags in TelemetryModels.kt)
#define SAMPLE_FLAG_ZUPT_ACTIVE   0x0001
#define SAMPLE_FLAG_MAG_HANDOVER  0x0002

// Flight Buffer Capacity
#define PSRAM_MAX_SAMPLES         32768UL  // 32,768 * 32 B = 1 MB (~5.4 min @ 100 Hz)
#define HEAP_FALLBACK_SAMPLES     2000UL   //  2,000 * 32 B = 64 KB (20 s @ 100 Hz)

// Packed 32-byte little-endian TelemetrySample (Matches BinaryCodec.kt)
struct __attribute__((packed)) TelemetrySample {
  uint32_t timestamp_ms;   // Offset 0:  millis()
  int16_t  roll_cdeg;      // Offset 4:  0.01 deg
  int16_t  pitch_cdeg;     // Offset 6:  0.01 deg
  int16_t  yaw_cdeg;       // Offset 8:  0.01 deg
  int16_t  a_lin_x_cms2;   // Offset 10: 0.01 m/s^2
  int16_t  a_lin_y_cms2;   // Offset 12: 0.01 m/s^2
  int16_t  a_lin_z_cms2;   // Offset 14: 0.01 m/s^2
  int16_t  vel_x_cms;      // Offset 16: 0.01 m/s
  int16_t  vel_y_cms;      // Offset 18: 0.01 m/s
  int16_t  vel_z_cms;      // Offset 20: 0.01 m/s
  uint16_t speed_cms;      // Offset 22: 0.01 m/s
  int16_t  mag_spin_dps;   // Offset 24: 1 deg/s (uses gyro Z on 6-DoF prototype)
  int16_t  gyro_spin_dps;  // Offset 26: 1 deg/s
  uint16_t flags;          // Offset 28: SampleFlags bitfield
  uint16_t reserved;       // Offset 30: 0 (alignment padding)
};
static_assert(sizeof(TelemetrySample) == BLE_SAMPLE_BYTES, "TelemetrySample must be 32 bytes");

// =============================================================================
// 3. TDK INVENSENSE ICM-42686-P REGISTER MAP (User Bank 0, DS-000516)
// =============================================================================

// 7-bit I2C addresses (AP_AD0 = GND -> 0x68, AP_AD0 = VDDIO -> 0x69)
#define ICM42686_ADDR_PRIMARY       0x68
#define ICM42686_ADDR_ALT           0x69
#define ICM42686_WHO_AM_I_VAL       0x44

// User Bank 0 Register Addresses
#define ICM42686_REG_DEVICE_CONFIG      0x11  // Bit 0: SOFT_RESET_CONFIG
#define ICM42686_REG_TEMP_DATA1         0x1D  // Burst read 0x1D..0x2A (14 bytes, Big-Endian)
#define ICM42686_REG_ACCEL_DATA_X1      0x1F
#define ICM42686_REG_GYRO_DATA_X1       0x25
#define ICM42686_REG_INTF_CONFIG0       0x4C  // Default 0x30 (Big-Endian sensor data)
#define ICM42686_REG_PWR_MGMT0          0x4E  // GYRO_MODE[3:2], ACCEL_MODE[1:0]
#define ICM42686_REG_GYRO_CONFIG0       0x4F  // GYRO_FS_SEL[7:5], GYRO_ODR[3:0]
#define ICM42686_REG_ACCEL_CONFIG0      0x50  // ACCEL_FS_SEL[7:5], ACCEL_ODR[3:0]
#define ICM42686_REG_GYRO_ACCEL_CONFIG0 0x52  // ACCEL_UI_FILT_BW[7:4], GYRO_UI_FILT_BW[3:0]
#define ICM42686_REG_WHO_AM_I           0x75  // Expected: 0x44
#define ICM42686_REG_REG_BANK_SEL       0x76  // Bank select (0 = User Bank 0)

// ICM-42686-P Extended Accelerometer Full-Scale Selection (ACCEL_FS_SEL[7:5])
#define ICM42686_ACCEL_FS_32G       0x00  // 1024 LSB/g
#define ICM42686_ACCEL_FS_16G       0x01  // 2048 LSB/g
#define ICM42686_ACCEL_FS_8G        0x02  // 4096 LSB/g
#define ICM42686_ACCEL_FS_4G        0x03  // 8192 LSB/g
#define ICM42686_ACCEL_FS_2G        0x04  // 16384 LSB/g

// ICM-42686-P Extended Gyroscope Full-Scale Selection (GYRO_FS_SEL[7:5])
#define ICM42686_GYRO_FS_4000DPS    0x00  // 8.192 LSB/(deg/s)
#define ICM42686_GYRO_FS_2000DPS    0x01  // 16.384 LSB/(deg/s)
#define ICM42686_GYRO_FS_1000DPS    0x02  // 32.768 LSB/(deg/s)
#define ICM42686_GYRO_FS_500DPS     0x03  // 65.536 LSB/(deg/s)
#define ICM42686_GYRO_FS_250DPS     0x04  // 131.072 LSB/(deg/s)

// Output Data Rate Selection (GYRO_ODR[3:0] and ACCEL_ODR[3:0])
#define ICM42686_ODR_1KHZ           0x06
#define ICM42686_ODR_200HZ          0x07
#define ICM42686_ODR_100HZ          0x08
#define ICM42686_ODR_50HZ           0x09

// Active Sensor Settings (change here to adjust range or ODR)
#define ACTIVE_ACCEL_FS             ICM42686_ACCEL_FS_16G     // +/-16g (use _32G for high-g impacts)
#define ACTIVE_GYRO_FS              ICM42686_GYRO_FS_4000DPS  // +/-4000 dps for high spin rates
#define ACTIVE_IMU_ODR              ICM42686_ODR_200HZ        // 200 Hz internal ODR

// =============================================================================
// 4. FILTER, ZUPT, STATIC-GATE & LOOP TIMING CONSTANTS
// =============================================================================

const float GRAVITY              = 9.80665f;  // Standard gravity (m/s^2)
const float QUAT_MAHONY_KP       = 2.0f;      // Proportional accel gravity feedback (rad/s)
const float QUAT_MAHONY_KI       = 0.02f;     // Integral gyro bias feedback (rad/s^2)
const float ACCEL_TRUST_MIN_G    = 0.75f;     // Lower |a| bound to trust accel tilt (g)
const float ACCEL_TRUST_MAX_G    = 1.25f;     // Upper |a| bound to trust accel tilt (g)
const int   CALIBRATION_SAMPLES  = 300;       // Samples for startup zero-bias calibration

// ZUPT & Velocity Integration Constants
const float ACCEL_DEADBAND_MS2   = 0.15f;     // Ignore micro-noise during velocity integration
const float ZUPT_ACCEL_THRESH    = 0.45f;     // Max |a_lin| to consider stationary (m/s^2)
const float ZUPT_GYRO_THRESH     = 6.00f;     // Max |omega| to consider stationary (deg/s)
const uint8_t ZUPT_MIN_SAMPLES   = 8;         // Consecutive stationary samples to trigger ZUPT
const float VELOCITY_DECAY       = 0.88f;     // Leaky decay while stationary

// Flight Detection & Static-Wait Gate (Matches TelemetryTransferManager DEFAULT_STATIC_THRESHOLD_MS)
const float MOTION_ACCEL_THRESH  = 1.80f;     // |a_lin| threshold to detect throw/motion (m/s^2)
const float MOTION_GYRO_THRESH   = 45.0f;     // |omega| threshold to detect throw/motion (deg/s)
const uint16_t STATIC_ENTER_MS          = 250;   // Stationary duration to enter STATIC_WAIT (ms)
const uint16_t STATIC_WAIT_THRESHOLD_MS = 4000;  // Stationary duration to unlock TRANSFER_READY (ms)
const unsigned long STATUS_NOTIFY_INTERVAL_MS = 250;  // Periodic STATUS update during STATIC_WAIT
const unsigned long DATA_CHUNK_INTERVAL_MS    = 15;   // Pacing between BLE DATA notifications

const unsigned long PHYSICS_LOOP_US = 10000UL;  // 100 Hz (10 ms) sensor & logging loop
const uint16_t LOG_SAMPLE_RATE_HZ   = 100;      // Matches 100 Hz loop
const uint8_t PRINT_DIV_READABLE    = 10;       // 10 Hz (100 ms) for human-readable monitor
const uint8_t PRINT_DIV_FAST        = 4;        // 25 Hz (40 ms) for Serial Plotter & CSV

// =============================================================================
// 5. GLOBAL STATE VARIABLES
// =============================================================================

TwoWire *imu_bus          = &Wire1;  // Active I2C bus (auto-selected at startup)
uint8_t  icm_addr         = ICM42686_ADDR_PRIMARY;
float    accel_lsb_per_g  = 2048.0f;
float    gyro_lsb_per_dps = 8.192f;
bool     is_calibrated    = false;

// Calibration zero-rate gyro biases (deg/s)
float gyro_bias_x_dps = 0.0f;
float gyro_bias_y_dps = 0.0f;
float gyro_bias_z_dps = 0.0f;

// 6-DoF Orientation Quaternion (body -> world, Z-up) & Mahony integral terms
float qw = 1.0f, qx = 0.0f, qy = 0.0f, qz = 0.0f;
float quat_ix = 0.0f, quat_iy = 0.0f, quat_iz = 0.0f;

// Measured Acceleration (m/s^2)
float ax_ms2 = 0.0f, ay_ms2 = 0.0f, az_ms2 = 0.0f;            // Total (includes gravity)
float lin_ax_ms2 = 0.0f, lin_ay_ms2 = 0.0f, lin_az_ms2 = 0.0f; // Gravity-removed
float prev_lin_ax_ms2 = 0.0f, prev_lin_ay_ms2 = 0.0f, prev_lin_az_ms2 = 0.0f;
float lin_accel_mag_ms2 = 0.0f;

// Integrated Linear Velocity & Speed (m/s)
float vel_x_ms = 0.0f, vel_y_ms = 0.0f, vel_z_ms = 0.0f;
float speed_ms = 0.0f;

// Measured Angles (deg)
float roll_deg  = 0.0f;
float pitch_deg = 0.0f;
float yaw_deg   = 0.0f;

// Measured Spin (about Z-axis) & 3-axis Angular Rates
float wx_dps    = 0.0f;
float wy_dps    = 0.0f;
float wz_dps    = 0.0f;  // Signed spin rate in deg/s (+CCW / -CW)
float spin_rpm  = 0.0f;  // Spin magnitude in RPM
float spin_hz   = 0.0f;  // Spin magnitude in Hz

// Die Temperature (deg C)
float temp_c    = 25.0f;

// Stationary / ZUPT Tracking
uint8_t stationary_counter = 0;
bool    zupt_active        = false;

// Flight Buffer & BLE Transfer State Machine
TelemetrySample *flight_buffer     = nullptr;
uint32_t         flight_buffer_cap = 0;
bool             using_psram       = false;
bool             buffer_full       = false;

DiscState disc_state        = DISC_STATE_IDLE;
uint16_t  current_flight_id = 0;
uint32_t  sample_count      = 0;
uint16_t  static_ms         = 0;
uint32_t  transfer_next_idx = 0;

unsigned long last_status_notify_ms = 0;
unsigned long last_data_chunk_ms    = 0;

// BLE Server Objects & Connection State
BLEServer         *pBleServer   = nullptr;
BLECharacteristic *pStatusChar  = nullptr;
BLECharacteristic *pDataChar    = nullptr;
BLECharacteristic *pControlChar = nullptr;

volatile bool     ble_connected       = false;
volatile bool     ble_restart_adv     = false;
volatile bool     ble_just_connected  = false;
volatile uint16_t ble_negotiated_mtu  = 23;

// Thread-safe Control Command Handoff (Core 0 BLE Callback -> Core 1 Loop)
portMUX_TYPE ble_cmd_mux = portMUX_INITIALIZER_UNLOCKED;
volatile bool     pending_cmd_valid  = false;
volatile uint8_t  pending_cmd_opcode = 0;
volatile uint32_t pending_cmd_arg    = 0;

// Timing & Output Mode
unsigned long prev_loop_us = 0;
uint32_t      loop_count   = 0;

// 0 = Human-Readable Serial Monitor | 1 = Arduino Serial Plotter | 2 = CSV
uint8_t output_mode = 0;

// =============================================================================
// 6. FUNCTION PROTOTYPES
// =============================================================================

void initFlightBuffer();
void initBLE();
void updateBleStatusCharacteristic(bool notify_client);
void processPendingBleCommands();
void updateFlightStateMachine(uint16_t dt_ms, bool is_stationary, bool is_motion_trigger);
void appendCurrentSample();
void serviceBleDataTransfer();
void printBleStatusSummary();

void scanI2CBus(TwoWire &bus, const char *bus_label, int sda_pin, int scl_pin);
bool initICM42686();
bool detectAndInitICM42686();
bool readICM42686(float &ax, float &ay, float &az,
                  float &gx_dps, float &gy_dps, float &gz_dps,
                  float &temperature_c);
void calibrateIMU();
void zeroYawAndVelocity();
void initQuaternionFromEuler(float roll_d, float pitch_d, float yaw_d);
void updateQuaternionAHRS(float gx_dps, float gy_dps, float gz_dps,
                          float ax, float ay, float az, float dt);
void updateMeasurements(float dt);
void printSerialOutput();
void handleSerialCommands();

static int16_t  clampScaleInt16(float value, float scale);
static uint16_t clampScaleUInt16(float value, float scale);

bool i2cWriteReg(uint8_t dev_addr, uint8_t reg_addr, uint8_t val);
bool i2cReadBytes(uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len);
uint8_t i2cReadReg(uint8_t dev_addr, uint8_t reg_addr, bool *ok = nullptr);

// =============================================================================
// 7. BLE SERVER & CHARACTERISTIC CALLBACKS
// =============================================================================

class FrisbeeServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *pServer) override {
    ble_connected = true;
    ble_just_connected = true;
    ble_negotiated_mtu = 23;
    Serial.println(F("[BLE] Client connected."));
  }

  void onDisconnect(BLEServer *pServer) override {
    ble_connected = false;
    ble_negotiated_mtu = 23;
    ble_restart_adv = true;
    Serial.println(F("[BLE] Client disconnected. Will restart advertising."));
  }
};

class FrisbeeControlCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *pCharacteristic) override {
    const uint8_t *data = pCharacteristic->getData();
    size_t len = pCharacteristic->getLength();
    if (data == nullptr || len < 1) {
      return;
    }

    uint8_t opcode = data[0];
    uint32_t arg = 0;

    if (opcode == CTRL_OPCODE_START_TRANSFER) {
      if (len < 5) {
        return;
      }
      // Little-endian uint32 start_idx at bytes [1..4]
      arg = ((uint32_t)data[1]) |
            ((uint32_t)data[2] << 8) |
            ((uint32_t)data[3] << 16) |
            ((uint32_t)data[4] << 24);
    } else if (opcode == CTRL_OPCODE_ACK_FLIGHT) {
      if (len < 3) {
        return;
      }
      // Little-endian uint16 flight_id at bytes [1..2]
      arg = ((uint32_t)data[1]) | ((uint32_t)data[2] << 8);
    }

    portENTER_CRITICAL(&ble_cmd_mux);
    pending_cmd_opcode = opcode;
    pending_cmd_arg    = arg;
    pending_cmd_valid  = true;
    portEXIT_CRITICAL(&ble_cmd_mux);
  }
};

// =============================================================================
// 8. SETUP
// =============================================================================

void setup() {
  Serial.begin(SERIAL_BAUD);

  // Wait briefly for USB Serial Monitor to open
  unsigned long t_start = millis();
  while (!Serial && (millis() - t_start < 2000)) {
    delay(10);
  }

  Serial.println(F("\n=================================================================="));
  Serial.println(F("  prototype_thomas_code_quat - ICM-42686-P + 6-DoF Quaternion BLE"));
  Serial.println(F("  Board:    Adafruit QT Py ESP32 Pico (ESP32-PICO-V3-02)"));
  Serial.println(F("  Measures: Acceleration, Velocity, Angle (R/P/Y), and Spin"));
  Serial.println(F("=================================================================="));

  // Allocate PSRAM (or internal heap fallback) flight telemetry buffer
  initFlightBuffer();

  // Auto-detect ICM-42686-P on STEMMA QT (Wire1: SDA=22, SCL=19)
  // or Edge Header Pads (Wire: SDA=4, SCL=33)
  if (!detectAndInitICM42686()) {
    Serial.println(F("[ERROR] ICM-42686-P initialization failed on both QT Py I2C buses! Halting."));
    Serial.println(F("[TIP] Check 3.3V, GND, and I2C wiring:"));
    Serial.println(F("      - STEMMA QT port: SDA=GPIO22, SCL=GPIO19"));
    Serial.println(F("      - Edge pads:      SDA=GPIO4,  SCL=GPIO33"));
    while (1) {
      delay(500);
    }
  }

  // Calibrate gyro offsets & initialize static tilt angles
  calibrateIMU();

  // Start BLE GATT Server & advertise Smart Frisbee Service UUID
  initBLE();

  Serial.println(F("\n[READY] Streaming to Serial Monitor & advertising BLE service."));
  Serial.println(F("[CMDS]  'm' = Mode | 'c' = Recalibrate | 'z' = Zero Yaw/Vel | 'b' = BLE Status\n"));

  prev_loop_us = micros();
}

// =============================================================================
// 9. MAIN LOOP (100 Hz Sensor Fusion, Flight Logging & BLE Transfer)
// =============================================================================

void loop() {
  handleSerialCommands();

  // Restart BLE advertising after a disconnect (outside BLE callback context)
  if (ble_restart_adv) {
    ble_restart_adv = false;
    if (disc_state == DISC_STATE_TRANSFERRING) {
      // Preserve buffer and return to TRANSFER_READY so app can resume on reconnect
      disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
      updateBleStatusCharacteristic(false);
    }
    delay(50);
    BLEDevice::startAdvertising();
    Serial.println(F("[BLE] Advertising restarted."));
  }

  // Sync STATUS characteristic value right after a client connects
  if (ble_just_connected) {
    ble_just_connected = false;
    updateBleStatusCharacteristic(false);
  }

  // Handle any incoming BLE CONTROL commands from the Android app
  processPendingBleCommands();

  // Stream next chunk of DATA notifications if actively transferring
  serviceBleDataTransfer();

  // 100 Hz deterministic physics & flight logging loop
  unsigned long now_us = micros();
  unsigned long elapsed_us = now_us - prev_loop_us;

  if (elapsed_us < PHYSICS_LOOP_US) {
    return;
  }

  float dt = (float)elapsed_us * 1e-6f;
  prev_loop_us = now_us;

  // Guard against abnormal dt spikes (e.g., after calibration pause)
  if (dt <= 0.0f || dt > 0.05f) {
    dt = 0.01f;
  }

  updateMeasurements(dt);

  loop_count++;
  uint8_t divider = (output_mode == 0) ? PRINT_DIV_READABLE : PRINT_DIV_FAST;
  if (loop_count % divider == 0) {
    printSerialOutput();
  }
}

// =============================================================================
// 10. FLIGHT BUFFER & BLE GATT SERVER IMPLEMENTATION
// =============================================================================

void initFlightBuffer() {
  if (psramFound()) {
    flight_buffer = (TelemetrySample *)ps_malloc(PSRAM_MAX_SAMPLES * sizeof(TelemetrySample));
    if (flight_buffer != nullptr) {
      flight_buffer_cap = PSRAM_MAX_SAMPLES;
      using_psram = true;
      Serial.printf("[MEM] Allocated PSRAM flight buffer: %lu samples (%lu KB)\n",
                    (unsigned long)flight_buffer_cap,
                    (unsigned long)((flight_buffer_cap * sizeof(TelemetrySample)) / 1024UL));
      return;
    }
  }

  flight_buffer = (TelemetrySample *)malloc(HEAP_FALLBACK_SAMPLES * sizeof(TelemetrySample));
  if (flight_buffer != nullptr) {
    flight_buffer_cap = HEAP_FALLBACK_SAMPLES;
    using_psram = false;
    Serial.printf("[MEM] PSRAM not enabled; allocated internal heap buffer: %lu samples (%lu KB)\n",
                  (unsigned long)flight_buffer_cap,
                  (unsigned long)((flight_buffer_cap * sizeof(TelemetrySample)) / 1024UL));
  } else {
    flight_buffer_cap = 0;
    Serial.println(F("[ERROR] Failed to allocate flight telemetry buffer!"));
  }
}

void initBLE() {
  BLEDevice::init(BLE_DEVICE_NAME);
  BLEDevice::setMTU(BLE_TARGET_MTU);

  pBleServer = BLEDevice::createServer();
  pBleServer->setCallbacks(new FrisbeeServerCallbacks());

  BLEService *pService = pBleServer->createService(BLE_SERVICE_UUID);

  // STATUS Characteristic: Read + Notify (12-byte little-endian payload)
  pStatusChar = pService->createCharacteristic(
    BLE_STATUS_CHAR_UUID,
    BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY
  );
  pStatusChar->addDescriptor(new BLE2902());

  // DATA Characteristic: Notify (6-byte header + N x 32-byte TelemetrySample)
  pDataChar = pService->createCharacteristic(
    BLE_DATA_CHAR_UUID,
    BLECharacteristic::PROPERTY_NOTIFY
  );
  pDataChar->addDescriptor(new BLE2902());

  // CONTROL Characteristic: Write with response (opcodes 0x01..0x05)
  pControlChar = pService->createCharacteristic(
    BLE_CONTROL_CHAR_UUID,
    BLECharacteristic::PROPERTY_WRITE
  );
  pControlChar->setCallbacks(new FrisbeeControlCallbacks());

  // Initialize STATUS payload before starting service
  updateBleStatusCharacteristic(false);

  pService->start();

  // Advertise the Smart Frisbee Service UUID so Android ScanFilter discovers it
  BLEAdvertising *pAdvertising = BLEDevice::getAdvertising();
  pAdvertising->addServiceUUID(BLE_SERVICE_UUID);
  pAdvertising->setScanResponse(true);
  pAdvertising->setMinPreferred(0x06);  // Helps iOS/Android fast connection interval
  pAdvertising->setMaxPreferred(0x12);
  BLEDevice::startAdvertising();

  Serial.print(F("[BLE] Advertising as \""));
  Serial.print(F(BLE_DEVICE_NAME));
  Serial.println(F("\" (Service UUID: 7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f)"));
}

void updateBleStatusCharacteristic(bool notify_client) {
  if (pStatusChar == nullptr) {
    return;
  }

  uint8_t flags = 0;
  if (buffer_full)   flags |= STATUS_FLAG_PSRAM_FULL;
  if (is_calibrated) flags |= STATUS_FLAG_CALIBRATED;
  // STATUS_FLAG_MAG_OK remains 0 on ICM-42686-P 6-DoF prototype

  uint8_t payload[BLE_STATUS_PAYLOAD_BYTES];
  payload[0]  = (uint8_t)disc_state;
  payload[1]  = flags;
  payload[2]  = (uint8_t)(current_flight_id & 0xFF);
  payload[3]  = (uint8_t)((current_flight_id >> 8) & 0xFF);
  payload[4]  = (uint8_t)(sample_count & 0xFF);
  payload[5]  = (uint8_t)((sample_count >> 8) & 0xFF);
  payload[6]  = (uint8_t)((sample_count >> 16) & 0xFF);
  payload[7]  = (uint8_t)((sample_count >> 24) & 0xFF);
  payload[8]  = (uint8_t)(LOG_SAMPLE_RATE_HZ & 0xFF);
  payload[9]  = (uint8_t)((LOG_SAMPLE_RATE_HZ >> 8) & 0xFF);
  payload[10] = (uint8_t)(static_ms & 0xFF);
  payload[11] = (uint8_t)((static_ms >> 8) & 0xFF);

  pStatusChar->setValue(payload, BLE_STATUS_PAYLOAD_BYTES);

  if (notify_client && ble_connected) {
    pStatusChar->notify();
    last_status_notify_ms = millis();
  }
}

void processPendingBleCommands() {
  bool has_cmd = false;
  uint8_t opcode = 0;
  uint32_t arg = 0;

  portENTER_CRITICAL(&ble_cmd_mux);
  if (pending_cmd_valid) {
    has_cmd = true;
    opcode = pending_cmd_opcode;
    arg = pending_cmd_arg;
    pending_cmd_valid = false;
  }
  portEXIT_CRITICAL(&ble_cmd_mux);

  if (!has_cmd) {
    return;
  }

  switch (opcode) {
    case CTRL_OPCODE_START_TRANSFER: {
      // Only honor START_TRANSFER when connected, static gate satisfied, and data exists
      if (ble_connected &&
          (disc_state == DISC_STATE_TRANSFER_READY || disc_state == DISC_STATE_TRANSFERRING) &&
          sample_count > 0 &&
          arg < sample_count) {
        transfer_next_idx = arg;
        disc_state = DISC_STATE_TRANSFERRING;
        last_data_chunk_ms = 0;
        Serial.printf("[BLE] START_TRANSFER flight #%u from idx %lu / %lu\n",
                      current_flight_id,
                      (unsigned long)transfer_next_idx,
                      (unsigned long)sample_count);
        updateBleStatusCharacteristic(true);
      } else {
        Serial.printf("[BLE] Ignored START_TRANSFER (state=%u, samples=%lu, startIdx=%lu)\n",
                      (unsigned)disc_state,
                      (unsigned long)sample_count,
                      (unsigned long)arg);
      }
      break;
    }

    case CTRL_OPCODE_ACK_FLIGHT: {
      uint16_t ack_id = (uint16_t)(arg & 0xFFFF);
      if (ack_id == current_flight_id && sample_count > 0) {
        Serial.printf("[BLE] ACK_FLIGHT received for flight #%u (%lu samples). Clearing buffer.\n",
                      ack_id, (unsigned long)sample_count);
        sample_count = 0;
        transfer_next_idx = 0;
        buffer_full = false;
        static_ms = 0;
        disc_state = DISC_STATE_IDLE;
        updateBleStatusCharacteristic(true);
      } else {
        Serial.printf("[BLE] Ignored ACK_FLIGHT #%u (active flight #%u, samples=%lu)\n",
                      ack_id, current_flight_id, (unsigned long)sample_count);
      }
      break;
    }

    case CTRL_OPCODE_PAUSE_TRANSFER: {
      if (disc_state == DISC_STATE_TRANSFERRING) {
        disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
        Serial.println(F("[BLE] PAUSE_TRANSFER received."));
        updateBleStatusCharacteristic(true);
      }
      break;
    }

    case CTRL_OPCODE_CALIBRATE: {
      if (disc_state == DISC_STATE_IDLE || disc_state == DISC_STATE_TRANSFER_READY) {
        Serial.println(F("[BLE] CALIBRATE command received."));
        calibrateIMU();
        prev_loop_us = micros();
        updateBleStatusCharacteristic(true);
      } else {
        Serial.println(F("[BLE] Ignored CALIBRATE (disc not static)."));
      }
      break;
    }

    case CTRL_OPCODE_ZERO_YAW_VEL: {
      if (disc_state == DISC_STATE_IDLE || disc_state == DISC_STATE_TRANSFER_READY) {
        zeroYawAndVelocity();
        Serial.println(F("[BLE] ZERO_YAW_VEL command applied."));
      } else {
        Serial.println(F("[BLE] Ignored ZERO_YAW_VEL (disc not static)."));
      }
      break;
    }

    default:
      Serial.printf("[BLE] Unknown CONTROL opcode: 0x%02X\n", opcode);
      break;
  }
}

void updateFlightStateMachine(uint16_t dt_ms, bool is_stationary, bool is_motion_trigger) {
  DiscState prev_state = disc_state;

  switch (disc_state) {
    case DISC_STATE_IDLE:
      static_ms = 0;
      if (is_motion_trigger && flight_buffer != nullptr && flight_buffer_cap > 0) {
        current_flight_id++;
        if (current_flight_id == 0) current_flight_id = 1;  // Avoid flight_id 0 wrap
        sample_count = 0;
        transfer_next_idx = 0;
        buffer_full = false;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendCurrentSample();
        Serial.printf("\n[FLIGHT] Motion detected -> started Flight #%u\n", current_flight_id);
      }
      break;

    case DISC_STATE_IN_FLIGHT:
      appendCurrentSample();
      if (is_stationary) {
        uint32_t next_static = (uint32_t)static_ms + dt_ms;
        static_ms = (next_static > 65535UL) ? 65535U : (uint16_t)next_static;
        if (static_ms >= STATIC_ENTER_MS) {
          disc_state = DISC_STATE_STATIC_WAIT;
          Serial.printf("[FLIGHT] Disc landed -> STATIC_WAIT (%lu samples buffered)\n",
                        (unsigned long)sample_count);
        }
      } else {
        static_ms = 0;
      }
      break;

    case DISC_STATE_STATIC_WAIT:
      if (is_motion_trigger || !is_stationary) {
        // Disc picked up or moved before settle duration elapsed -> resume recording
        static_ms = 0;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendCurrentSample();
        Serial.println(F("[FLIGHT] Motion resumed during STATIC_WAIT -> back to IN_FLIGHT"));
      } else {
        uint32_t next_static = (uint32_t)static_ms + dt_ms;
        if (next_static >= STATIC_WAIT_THRESHOLD_MS) {
          static_ms = STATIC_WAIT_THRESHOLD_MS;
          disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
          Serial.printf("[FLIGHT] Static gate met (%u ms) -> TRANSFER_READY (%lu samples)\n",
                        static_ms, (unsigned long)sample_count);
        } else {
          static_ms = (uint16_t)next_static;
        }
      }
      break;

    case DISC_STATE_TRANSFER_READY:
      if (is_motion_trigger) {
        // Thrown again before previous flight was ACKed -> keep logging into current flight
        // (Buffer is never discarded without ACK_FLIGHT)
        static_ms = 0;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendCurrentSample();
        Serial.println(F("[FLIGHT] Motion detected while TRANSFER_READY -> resuming IN_FLIGHT"));
      }
      break;

    case DISC_STATE_TRANSFERRING:
      if (is_motion_trigger) {
        // Immediately pause BLE transfer if thrown mid-transfer
        static_ms = 0;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendCurrentSample();
        Serial.println(F("[FLIGHT] Motion detected mid-transfer -> paused BLE, back to IN_FLIGHT"));
      }
      break;
  }

  // Notify Android app immediately on any state transition, or periodically during STATIC_WAIT
  if (disc_state != prev_state) {
    updateBleStatusCharacteristic(true);
  } else if (disc_state == DISC_STATE_STATIC_WAIT &&
             (millis() - last_status_notify_ms >= STATUS_NOTIFY_INTERVAL_MS)) {
    updateBleStatusCharacteristic(true);
  }
}

void appendCurrentSample() {
  if (flight_buffer == nullptr || flight_buffer_cap == 0) {
    return;
  }
  if (sample_count >= flight_buffer_cap) {
    buffer_full = true;
    return;
  }

  TelemetrySample &s = flight_buffer[sample_count++];
  s.timestamp_ms  = millis();
  s.roll_cdeg     = clampScaleInt16(roll_deg, 100.0f);
  s.pitch_cdeg    = clampScaleInt16(pitch_deg, 100.0f);
  s.yaw_cdeg      = clampScaleInt16(yaw_deg, 100.0f);
  s.a_lin_x_cms2  = clampScaleInt16(lin_ax_ms2, 100.0f);
  s.a_lin_y_cms2  = clampScaleInt16(lin_ay_ms2, 100.0f);
  s.a_lin_z_cms2  = clampScaleInt16(lin_az_ms2, 100.0f);
  s.vel_x_cms     = clampScaleInt16(vel_x_ms, 100.0f);
  s.vel_y_cms     = clampScaleInt16(vel_y_ms, 100.0f);
  s.vel_z_cms     = clampScaleInt16(vel_z_ms, 100.0f);
  s.speed_cms     = clampScaleUInt16(speed_ms, 100.0f);
  // 6-DoF prototype has no magnetometer: mirror Z-gyro spin into mag_spin_dps so
  // FlightSummary peak RPM/Hz and charts display accurate spin while STATUS.mag_ok=0.
  s.mag_spin_dps  = clampScaleInt16(wz_dps, 1.0f);
  s.gyro_spin_dps = clampScaleInt16(wz_dps, 1.0f);
  s.flags         = zupt_active ? SAMPLE_FLAG_ZUPT_ACTIVE : 0;
  s.reserved      = 0;

  if (sample_count >= flight_buffer_cap) {
    buffer_full = true;
  }
}

void serviceBleDataTransfer() {
  if (!ble_connected || disc_state != DISC_STATE_TRANSFERRING) {
    return;
  }
  if (flight_buffer == nullptr || pDataChar == nullptr || pBleServer == nullptr) {
    return;
  }

  unsigned long now_ms = millis();
  if (now_ms - last_data_chunk_ms < DATA_CHUNK_INTERVAL_MS) {
    return;
  }
  last_data_chunk_ms = now_ms;

  if (transfer_next_idx >= sample_count) {
    // Finished streaming all samples; wait in TRANSFER_READY until ACK_FLIGHT arrives
    disc_state = DISC_STATE_TRANSFER_READY;
    Serial.printf("[BLE] Finished streaming flight #%u (%lu samples). Waiting for ACK_FLIGHT...\n",
                  current_flight_id, (unsigned long)sample_count);
    updateBleStatusCharacteristic(true);
    return;
  }

  // Query active peer MTU to pack as many 32-byte samples per notification as allowed
  uint16_t peer_mtu = pBleServer->getPeerMTU(pBleServer->getConnId());
  if (peer_mtu >= 23 && peer_mtu <= 517) {
    ble_negotiated_mtu = peer_mtu;
  }

  uint16_t att_payload_max = (ble_negotiated_mtu > 3) ? (ble_negotiated_mtu - 3) : 20;
  if (att_payload_max < (BLE_DATA_HEADER_BYTES + BLE_SAMPLE_BYTES)) {
    // Wait until Android completes MTU 247 negotiation (minimum 38 B for header + 1 sample)
    return;
  }

  uint32_t max_per_chunk = (att_payload_max - BLE_DATA_HEADER_BYTES) / BLE_SAMPLE_BYTES;
  if (max_per_chunk > BLE_MAX_SAMPLES_PER_CHUNK) {
    max_per_chunk = BLE_MAX_SAMPLES_PER_CHUNK;
  }
  if (max_per_chunk == 0) {
    return;
  }

  uint32_t remaining = sample_count - transfer_next_idx;
  uint32_t count = (remaining < max_per_chunk) ? remaining : max_per_chunk;

  uint8_t chunk_buf[BLE_DATA_HEADER_BYTES + BLE_MAX_SAMPLES_PER_CHUNK * BLE_SAMPLE_BYTES];

  // 6-byte little-endian chunk header: uint16 flight_id + uint32 first_idx
  chunk_buf[0] = (uint8_t)(current_flight_id & 0xFF);
  chunk_buf[1] = (uint8_t)((current_flight_id >> 8) & 0xFF);
  chunk_buf[2] = (uint8_t)(transfer_next_idx & 0xFF);
  chunk_buf[3] = (uint8_t)((transfer_next_idx >> 8) & 0xFF);
  chunk_buf[4] = (uint8_t)((transfer_next_idx >> 16) & 0xFF);
  chunk_buf[5] = (uint8_t)((transfer_next_idx >> 24) & 0xFF);

  memcpy(chunk_buf + BLE_DATA_HEADER_BYTES,
         &flight_buffer[transfer_next_idx],
         count * BLE_SAMPLE_BYTES);

  size_t chunk_len = BLE_DATA_HEADER_BYTES + count * BLE_SAMPLE_BYTES;
  pDataChar->setValue(chunk_buf, chunk_len);
  pDataChar->notify();

  transfer_next_idx += count;

  if (transfer_next_idx >= sample_count) {
    disc_state = DISC_STATE_TRANSFER_READY;
    Serial.printf("[BLE] Finished streaming flight #%u (%lu samples). Waiting for ACK_FLIGHT...\n",
                  current_flight_id, (unsigned long)sample_count);
    updateBleStatusCharacteristic(true);
  }
}

void printBleStatusSummary() {
  const char *state_str = "UNKNOWN";
  switch (disc_state) {
    case DISC_STATE_IDLE:           state_str = "IDLE"; break;
    case DISC_STATE_IN_FLIGHT:      state_str = "IN_FLIGHT"; break;
    case DISC_STATE_STATIC_WAIT:    state_str = "STATIC_WAIT"; break;
    case DISC_STATE_TRANSFER_READY: state_str = "TRANSFER_READY"; break;
    case DISC_STATE_TRANSFERRING:   state_str = "TRANSFERRING"; break;
  }

  Serial.println(F("\n--- BLE & Flight Logger Status ---"));
  Serial.printf("  BLE Connected: %s (MTU=%u)\n", ble_connected ? "YES" : "NO", ble_negotiated_mtu);
  Serial.printf("  Disc State:    %s (%u)\n", state_str, (unsigned)disc_state);
  Serial.printf("  Flight ID:     #%u\n", current_flight_id);
  Serial.printf("  Buffered:      %lu / %lu samples (%s%s)\n",
                (unsigned long)sample_count,
                (unsigned long)flight_buffer_cap,
                using_psram ? "PSRAM" : "Heap",
                buffer_full ? ", FULL" : "");
  Serial.printf("  Static Timer:  %u / %u ms\n", static_ms, STATIC_WAIT_THRESHOLD_MS);
  Serial.println(F("----------------------------------\n"));
}

static int16_t clampScaleInt16(float value, float scale) {
  float scaled = roundf(value * scale);
  if (scaled > 32767.0f)  return 32767;
  if (scaled < -32768.0f) return -32768;
  return (int16_t)scaled;
}

static uint16_t clampScaleUInt16(float value, float scale) {
  if (value <= 0.0f) return 0;
  float scaled = roundf(value * scale);
  if (scaled > 65535.0f) return 65535;
  return (uint16_t)scaled;
}

// =============================================================================
// 11. 6-DOF QUATERNION AHRS & MEASUREMENT PIPELINE
// =============================================================================

void initQuaternionFromEuler(float roll_d, float pitch_d, float yaw_d) {
  float half_r = 0.5f * roll_d  * DEG_TO_RAD;
  float half_p = 0.5f * pitch_d * DEG_TO_RAD;
  float half_y = 0.5f * yaw_d   * DEG_TO_RAD;

  float cr = cosf(half_r), sr = sinf(half_r);
  float cp = cosf(half_p), sp = sinf(half_p);
  float cy = cosf(half_y), sy = sinf(half_y);

  // Z-Y-X (yaw-pitch-roll) intrinsic rotation quaternion
  qw = cr * cp * cy + sr * sp * sy;
  qx = sr * cp * cy - cr * sp * sy;
  qy = cr * sp * cy + sr * cp * sy;
  qz = cr * cp * sy - sr * sp * cy;

  float norm = sqrtf(qw * qw + qx * qx + qy * qy + qz * qz);
  if (norm > 1e-6f) {
    float inv = 1.0f / norm;
    qw *= inv;
    qx *= inv;
    qy *= inv;
    qz *= inv;
  } else {
    qw = 1.0f; qx = 0.0f; qy = 0.0f; qz = 0.0f;
  }

  quat_ix = 0.0f;
  quat_iy = 0.0f;
  quat_iz = 0.0f;
}

void updateQuaternionAHRS(float gx_dps, float gy_dps, float gz_dps,
                          float ax, float ay, float az, float dt) {
  float gx = gx_dps * DEG_TO_RAD;
  float gy = gy_dps * DEG_TO_RAD;
  float gz = gz_dps * DEG_TO_RAD;

  float accel_mag = sqrtf(ax * ax + ay * ay + az * az);
  float accel_mag_g = accel_mag / GRAVITY;

  // Fuse accelerometer gravity vector only when total acceleration is near 1g
  // so high dynamic acceleration or spinning centrifugal force doesn't corrupt tilt
  if (accel_mag > 1e-4f && accel_mag_g >= ACCEL_TRUST_MIN_G && accel_mag_g <= ACCEL_TRUST_MAX_G) {
    float inv_a = 1.0f / accel_mag;
    float ax_n = ax * inv_a;
    float ay_n = ay * inv_a;
    float az_n = az * inv_a;

    // Expected unit gravity direction in body frame from current quaternion
    float vx = 2.0f * (qx * qz - qw * qy);
    float vy = 2.0f * (qw * qx + qy * qz);
    float vz = qw * qw - qx * qx - qy * qy + qz * qz;

    // Cross-product error (measured x estimated) aligns body gravity estimate
    float ex = ay_n * vz - az_n * vy;
    float ey = az_n * vx - ax_n * vz;
    float ez = ax_n * vy - ay_n * vx;

    quat_ix += QUAT_MAHONY_KI * ex * dt;
    quat_iy += QUAT_MAHONY_KI * ey * dt;
    quat_iz += QUAT_MAHONY_KI * ez * dt;

    gx += QUAT_MAHONY_KP * ex + quat_ix;
    gy += QUAT_MAHONY_KP * ey + quat_iy;
    gz += QUAT_MAHONY_KP * ez + quat_iz;
  }

  // Integrate quaternion rate: dq/dt = 0.5 * q * (0, gx, gy, gz)
  float half_dt = 0.5f * dt;
  float nqw = qw + (-qx * gx - qy * gy - qz * gz) * half_dt;
  float nqx = qx + ( qw * gx + qy * gz - qz * gy) * half_dt;
  float nqy = qy + ( qw * gy - qx * gz + qz * gx) * half_dt;
  float nqz = qz + ( qw * gz + qx * gy - qy * gx) * half_dt;

  float norm = sqrtf(nqw * nqw + nqx * nqx + nqy * nqy + nqz * nqz);
  if (norm > 1e-6f) {
    float inv_n = 1.0f / norm;
    qw = nqw * inv_n;
    qx = nqx * inv_n;
    qy = nqy * inv_n;
    qz = nqz * inv_n;
  }

  // Extract Z-Y-X Euler angles (deg) from unit quaternion
  float sinp = 2.0f * (qw * qy - qz * qx);
  if (sinp >  1.0f) sinp =  1.0f;
  if (sinp < -1.0f) sinp = -1.0f;

  roll_deg  = atan2f(2.0f * (qw * qx + qy * qz),
                     1.0f - 2.0f * (qx * qx + qy * qy)) * RAD_TO_DEG;
  pitch_deg = asinf(sinp) * RAD_TO_DEG;
  yaw_deg   = atan2f(2.0f * (qw * qz + qx * qy),
                     1.0f - 2.0f * (qy * qy + qz * qz)) * RAD_TO_DEG;
}

void updateMeasurements(float dt) {
  float raw_gx_dps = 0.0f, raw_gy_dps = 0.0f, raw_gz_dps = 0.0f;

  if (!readICM42686(ax_ms2, ay_ms2, az_ms2, raw_gx_dps, raw_gy_dps, raw_gz_dps, temp_c)) {
    return;
  }

  // 1. Subtract calibrated gyroscope zero-rate biases (deg/s)
  wx_dps = raw_gx_dps - gyro_bias_x_dps;
  wy_dps = raw_gy_dps - gyro_bias_y_dps;
  wz_dps = raw_gz_dps - gyro_bias_z_dps;

  // 2. Spin Metrics (rotation about Z-axis)
  spin_rpm = fabsf(wz_dps) / 6.0f;    // (deg/s) / 360 * 60 = (deg/s) / 6
  spin_hz  = fabsf(wz_dps) / 360.0f;  // revolutions per second

  // 3. 3D Orientation Estimation (6-DoF Mahony Quaternion AHRS)
  updateQuaternionAHRS(wx_dps, wy_dps, wz_dps, ax_ms2, ay_ms2, az_ms2, dt);

  // 4. Gravity Projection from Quaternion & Linear Acceleration (m/s^2)
  float g_body_x = GRAVITY * (2.0f * (qx * qz - qw * qy));
  float g_body_y = GRAVITY * (2.0f * (qw * qx + qy * qz));
  float g_body_z = GRAVITY * (qw * qw - qx * qx - qy * qy + qz * qz);

  lin_ax_ms2 = ax_ms2 - g_body_x;
  lin_ay_ms2 = ay_ms2 - g_body_y;
  lin_az_ms2 = az_ms2 - g_body_z;
  lin_accel_mag_ms2 = sqrtf(lin_ax_ms2 * lin_ax_ms2 +
                            lin_ay_ms2 * lin_ay_ms2 +
                            lin_az_ms2 * lin_az_ms2);

  // 5. ZUPT Stationary Detection & Trapezoidal Velocity Integration
  float gyro_mag_dps = sqrtf(wx_dps * wx_dps + wy_dps * wy_dps + wz_dps * wz_dps);
  bool is_stationary = (lin_accel_mag_ms2 < ZUPT_ACCEL_THRESH) &&
                       (gyro_mag_dps < ZUPT_GYRO_THRESH);
  bool is_motion_trigger = (lin_accel_mag_ms2 > MOTION_ACCEL_THRESH) ||
                           (gyro_mag_dps > MOTION_GYRO_THRESH);

  if (is_stationary) {
    if (stationary_counter < 255) {
      stationary_counter++;
    }
    zupt_active = (stationary_counter >= ZUPT_MIN_SAMPLES);
  } else {
    stationary_counter = 0;
    zupt_active = false;
  }

  if (zupt_active) {
    vel_x_ms *= VELOCITY_DECAY;
    vel_y_ms *= VELOCITY_DECAY;
    vel_z_ms *= VELOCITY_DECAY;
    if (fabsf(vel_x_ms) < 0.02f) vel_x_ms = 0.0f;
    if (fabsf(vel_y_ms) < 0.02f) vel_y_ms = 0.0f;
    if (fabsf(vel_z_ms) < 0.02f) vel_z_ms = 0.0f;
  } else {
    float ax_int = (fabsf(lin_ax_ms2) > ACCEL_DEADBAND_MS2) ? lin_ax_ms2 : 0.0f;
    float ay_int = (fabsf(lin_ay_ms2) > ACCEL_DEADBAND_MS2) ? lin_ay_ms2 : 0.0f;
    float az_int = (fabsf(lin_az_ms2) > ACCEL_DEADBAND_MS2) ? lin_az_ms2 : 0.0f;

    vel_x_ms += 0.5f * (prev_lin_ax_ms2 + ax_int) * dt;
    vel_y_ms += 0.5f * (prev_lin_ay_ms2 + ay_int) * dt;
    vel_z_ms += 0.5f * (prev_lin_az_ms2 + az_int) * dt;
  }

  prev_lin_ax_ms2 = lin_ax_ms2;
  prev_lin_ay_ms2 = lin_ay_ms2;
  prev_lin_az_ms2 = lin_az_ms2;
  speed_ms = sqrtf(vel_x_ms * vel_x_ms + vel_y_ms * vel_y_ms + vel_z_ms * vel_z_ms);

  // 6. Advance Flight Logger & BLE Static-Gate State Machine
  uint16_t dt_ms = (uint16_t)roundf(dt * 1000.0f);
  if (dt_ms == 0) dt_ms = 10;
  updateFlightStateMachine(dt_ms, is_stationary, is_motion_trigger);
}

// =============================================================================
// 12. SERIAL MONITOR OUTPUT
// =============================================================================

void printSerialOutput() {
  switch (output_mode) {
    case 0:
      // Human-Readable Serial Monitor Format (Default)
      Serial.print(F("ACCEL (m/s2) X:"));
      Serial.print(ax_ms2, 2);
      Serial.print(F(" Y:"));
      Serial.print(ay_ms2, 2);
      Serial.print(F(" Z:"));
      Serial.print(az_ms2, 2);
      Serial.print(F(" |LinA|:"));
      Serial.print(lin_accel_mag_ms2, 2);

      Serial.print(F("  ||  ANGLE (deg) R:"));
      Serial.print(roll_deg, 1);
      Serial.print(F(" P:"));
      Serial.print(pitch_deg, 1);
      Serial.print(F(" Y:"));
      Serial.print(yaw_deg, 1);

      Serial.print(F("  ||  SPIN: "));
      Serial.print(wz_dps, 1);
      Serial.print(F(" deg/s ("));
      Serial.print(spin_rpm, 1);
      Serial.print(F(" RPM, "));
      Serial.print(spin_hz, 2);
      Serial.println(F(" Hz)"));
      break;

    case 1:
      // Arduino Serial Plotter Format (Tools -> Serial Plotter)
      Serial.print(F("Ax_ms2:"));     Serial.print(ax_ms2, 2);
      Serial.print(F(",Ay_ms2:"));    Serial.print(ay_ms2, 2);
      Serial.print(F(",Az_ms2:"));    Serial.print(az_ms2, 2);
      Serial.print(F(",LinA_ms2:"));  Serial.print(lin_accel_mag_ms2, 2);
      Serial.print(F(",Roll_deg:"));  Serial.print(roll_deg, 2);
      Serial.print(F(",Pitch_deg:")); Serial.print(pitch_deg, 2);
      Serial.print(F(",Yaw_deg:"));   Serial.print(yaw_deg, 2);
      Serial.print(F(",Spin_dps:"));  Serial.print(wz_dps, 1);
      Serial.print(F(",Spin_RPM:"));  Serial.println(spin_rpm, 1);
      break;

    case 2:
      // CSV Format:
      // time_ms,ax,ay,az,lin_ax,lin_ay,lin_az,lin_mag,roll,pitch,yaw,spin_dps,spin_rpm,spin_hz
      Serial.print(millis());          Serial.print(',');
      Serial.print(ax_ms2, 3);         Serial.print(',');
      Serial.print(ay_ms2, 3);         Serial.print(',');
      Serial.print(az_ms2, 3);         Serial.print(',');
      Serial.print(lin_ax_ms2, 3);     Serial.print(',');
      Serial.print(lin_ay_ms2, 3);     Serial.print(',');
      Serial.print(lin_az_ms2, 3);     Serial.print(',');
      Serial.print(lin_accel_mag_ms2, 3); Serial.print(',');
      Serial.print(roll_deg, 2);       Serial.print(',');
      Serial.print(pitch_deg, 2);      Serial.print(',');
      Serial.print(yaw_deg, 2);        Serial.print(',');
      Serial.print(wz_dps, 2);         Serial.print(',');
      Serial.print(spin_rpm, 2);       Serial.print(',');
      Serial.println(spin_hz, 3);
      break;
  }
}

// =============================================================================
// 13. ICM-42686-P HARDWARE DRIVER (I2C)
// =============================================================================

bool detectAndInitICM42686() {
  // 1. Try STEMMA QT / Qwiic port first (Wire1: SDA=GPIO22, SCL=GPIO19)
  Wire1.begin(QTPY_STEMMA_SDA_PIN, QTPY_STEMMA_SCL_PIN);
  Wire1.setClock(I2C_CLOCK_HZ);
  scanI2CBus(Wire1, "STEMMA QT (Wire1)", QTPY_STEMMA_SDA_PIN, QTPY_STEMMA_SCL_PIN);

  imu_bus = &Wire1;
  if (initICM42686()) {
    Serial.println(F("[INFO] Active I2C Port: STEMMA QT (Wire1: SDA=GPIO22, SCL=GPIO19)"));
    return true;
  }

  // 2. Fallback to castellated Edge Header pads (Wire: SDA=GPIO4, SCL=GPIO33)
  Serial.println(F("[INFO] Trying QT Py Edge Header I2C pads (Wire: SDA=GPIO4, SCL=GPIO33)..."));
  Wire.begin(QTPY_HEADER_SDA_PIN, QTPY_HEADER_SCL_PIN);
  Wire.setClock(I2C_CLOCK_HZ);
  scanI2CBus(Wire, "Edge Header (Wire)", QTPY_HEADER_SDA_PIN, QTPY_HEADER_SCL_PIN);

  imu_bus = &Wire;
  if (initICM42686()) {
    Serial.println(F("[INFO] Active I2C Port: Edge Header (Wire: SDA=GPIO4, SCL=GPIO33)"));
    return true;
  }

  return false;
}

bool initICM42686() {
  const uint8_t candidates[2] = { ICM42686_ADDR_PRIMARY, ICM42686_ADDR_ALT };
  bool found = false;

  for (uint8_t i = 0; i < 2; i++) {
    // Ensure User Bank 0 is selected before reading WHO_AM_I
    if (!i2cWriteReg(candidates[i], ICM42686_REG_REG_BANK_SEL, 0x00)) {
      continue;
    }
    bool ok = false;
    uint8_t who_am_i = i2cReadReg(candidates[i], ICM42686_REG_WHO_AM_I, &ok);
    if (ok && who_am_i == ICM42686_WHO_AM_I_VAL) {
      icm_addr = candidates[i];
      found = true;
      break;
    } else if (ok) {
      Serial.print(F("[WARN] Device at 0x"));
      Serial.print(candidates[i], HEX);
      Serial.print(F(" returned WHO_AM_I = 0x"));
      Serial.print(who_am_i, HEX);
      Serial.println(F(" (expected 0x44 for ICM-42686-P)"));
    }
  }

  if (!found) {
    Serial.println(F("[ERROR] ICM-42686-P (WHO_AM_I = 0x44) not found at 0x68 or 0x69."));
    return false;
  }

  Serial.print(F("[INFO] Found ICM-42686-P at I2C address 0x"));
  Serial.println(icm_addr, HEX);

  // 1. Ensure User Bank 0 is selected and turn sensors OFF cleanly via PWR_MGMT0 = 0x00
  //    (Avoids DEVICE_CONFIG soft-reset, which resets the I2C slave mid-transaction on some boards)
  if (!i2cWriteReg(icm_addr, ICM42686_REG_REG_BANK_SEL, 0x00)) {
    Serial.println(F("[ERROR] Failed to write REG_BANK_SEL."));
    return false;
  }
  if (!i2cWriteReg(icm_addr, ICM42686_REG_PWR_MGMT0, 0x00)) {
    Serial.println(F("[ERROR] Failed to disable sensors via PWR_MGMT0."));
    return false;
  }
  delay(5);

  // 3. Configure Gyroscope Full-Scale & ODR (GYRO_CONFIG0 = 0x4F)
  switch (ACTIVE_GYRO_FS) {
    case ICM42686_GYRO_FS_4000DPS: gyro_lsb_per_dps = 8.192f;   break;
    case ICM42686_GYRO_FS_2000DPS: gyro_lsb_per_dps = 16.384f;  break;
    case ICM42686_GYRO_FS_1000DPS: gyro_lsb_per_dps = 32.768f;  break;
    case ICM42686_GYRO_FS_500DPS:  gyro_lsb_per_dps = 65.536f;  break;
    default:                       gyro_lsb_per_dps = 131.072f; break;
  }
  uint8_t gyro_cfg0 = (uint8_t)(((ACTIVE_GYRO_FS & 0x07) << 5) | (ACTIVE_IMU_ODR & 0x0F));
  if (!i2cWriteReg(icm_addr, ICM42686_REG_GYRO_CONFIG0, gyro_cfg0)) {
    Serial.println(F("[ERROR] Failed to write GYRO_CONFIG0."));
    return false;
  }

  // 4. Configure Accelerometer Full-Scale & ODR (ACCEL_CONFIG0 = 0x50)
  switch (ACTIVE_ACCEL_FS) {
    case ICM42686_ACCEL_FS_32G: accel_lsb_per_g = 1024.0f;  break;
    case ICM42686_ACCEL_FS_16G: accel_lsb_per_g = 2048.0f;  break;
    case ICM42686_ACCEL_FS_8G:  accel_lsb_per_g = 4096.0f;  break;
    case ICM42686_ACCEL_FS_4G:  accel_lsb_per_g = 8192.0f;  break;
    default:                    accel_lsb_per_g = 16384.0f; break;
  }
  uint8_t accel_cfg0 = (uint8_t)(((ACTIVE_ACCEL_FS & 0x07) << 5) | (ACTIVE_IMU_ODR & 0x0F));
  if (!i2cWriteReg(icm_addr, ICM42686_REG_ACCEL_CONFIG0, accel_cfg0)) {
    Serial.println(F("[ERROR] Failed to write ACCEL_CONFIG0."));
    return false;
  }

  // 5. Configure UI Low-Pass Filter BW = ODR/10 (20 Hz @ 200 Hz ODR) for Accel & Gyro
  if (!i2cWriteReg(icm_addr, ICM42686_REG_GYRO_ACCEL_CONFIG0, 0x44)) {
    Serial.println(F("[ERROR] Failed to write GYRO_ACCEL_CONFIG0."));
    return false;
  }

  // 6. Enable Gyroscope & Accelerometer in Low-Noise (LN) Mode (PWR_MGMT0 = 0x0F)
  //    Bits [3:2] = 11 (Gyro LN), Bits [1:0] = 11 (Accel LN), Bit 5 = 0 (Temp ON)
  if (!i2cWriteReg(icm_addr, ICM42686_REG_PWR_MGMT0, 0x0F)) {
    Serial.println(F("[ERROR] Failed to write PWR_MGMT0."));
    return false;
  }

  // Wait >= 45 ms for gyroscope startup and >= 200 us before any subsequent register write
  delay(50);

  Serial.println(F("[SUCCESS] ICM-42686-P configured (LN Mode, 200 Hz ODR, UI LPF ODR/10)."));
  return true;
}

bool readICM42686(float &ax, float &ay, float &az,
                  float &gx_dps, float &gy_dps, float &gz_dps,
                  float &temperature_c) {
  // Burst read 14 contiguous bytes from TEMP_DATA1 (0x1D) through GYRO_DATA_Z0 (0x2A)
  uint8_t buf[14];
  if (!i2cReadBytes(icm_addr, ICM42686_REG_TEMP_DATA1, buf, 14)) {
    return false;
  }

  // ICM-42686-P default data endianness is Big-Endian (MSB at first byte, LSB at second)
  int16_t raw_temp = (int16_t)(((uint16_t)buf[0]  << 8) | buf[1]);
  int16_t raw_ax   = (int16_t)(((uint16_t)buf[2]  << 8) | buf[3]);
  int16_t raw_ay   = (int16_t)(((uint16_t)buf[4]  << 8) | buf[5]);
  int16_t raw_az   = (int16_t)(((uint16_t)buf[6]  << 8) | buf[7]);
  int16_t raw_gx   = (int16_t)(((uint16_t)buf[8]  << 8) | buf[9]);
  int16_t raw_gy   = (int16_t)(((uint16_t)buf[10] << 8) | buf[11]);
  int16_t raw_gz   = (int16_t)(((uint16_t)buf[12] << 8) | buf[13]);

  // Reject uninitialized -32768 (0x8000) sentinel values if sensor is still settling
  if (raw_ax == -32768 && raw_ay == -32768 && raw_az == -32768 &&
      raw_gx == -32768 && raw_gy == -32768 && raw_gz == -32768) {
    return false;
  }

  float accel_scale = GRAVITY / accel_lsb_per_g;
  ax = (float)raw_ax * accel_scale;
  ay = (float)raw_ay * accel_scale;
  az = (float)raw_az * accel_scale;

  float gyro_scale = 1.0f / gyro_lsb_per_dps;
  gx_dps = (float)raw_gx * gyro_scale;
  gy_dps = (float)raw_gy * gyro_scale;
  gz_dps = (float)raw_gz * gyro_scale;

  // Die temperature conversion (DS-000516): T(C) = (TEMP_DATA / 132.48) + 25.0
  temperature_c = ((float)raw_temp / 132.48f) + 25.0f;

  return true;
}

// =============================================================================
// 14. CALIBRATION, I2C SCANNER & SERIAL COMMANDS
// =============================================================================

void calibrateIMU() {
  Serial.println(F("\n[CAL] Calibrating ICM-42686-P... Keep IMU flat and completely still."));
  delay(300);

  float sum_ax = 0.0f, sum_ay = 0.0f, sum_az = 0.0f;
  float sum_gx = 0.0f, sum_gy = 0.0f, sum_gz = 0.0f;
  int valid_samples = 0;

  for (int i = 0; i < CALIBRATION_SAMPLES; i++) {
    float ax, ay, az, gx, gy, gz, tc;
    if (readICM42686(ax, ay, az, gx, gy, gz, tc)) {
      sum_ax += ax;
      sum_ay += ay;
      sum_az += az;
      sum_gx += gx;
      sum_gy += gy;
      sum_gz += gz;
      valid_samples++;
    }
    if (i % 50 == 0) {
      Serial.print('.');
    }
    delay(5);
  }
  Serial.println();

  if (valid_samples > 0) {
    gyro_bias_x_dps = sum_gx / (float)valid_samples;
    gyro_bias_y_dps = sum_gy / (float)valid_samples;
    gyro_bias_z_dps = sum_gz / (float)valid_samples;

    float avg_ax = sum_ax / (float)valid_samples;
    float avg_ay = sum_ay / (float)valid_samples;
    float avg_az = sum_az / (float)valid_samples;

    roll_deg  = atan2f(avg_ay, avg_az) * RAD_TO_DEG;
    pitch_deg = atan2f(-avg_ax, sqrtf(avg_ay * avg_ay + avg_az * avg_az)) * RAD_TO_DEG;
    is_calibrated = true;
  }

  zeroYawAndVelocity();

  Serial.print(F("[CAL] Done! Gyro Biases (deg/s): X="));
  Serial.print(gyro_bias_x_dps, 3);
  Serial.print(F(" Y="));
  Serial.print(gyro_bias_y_dps, 3);
  Serial.print(F(" Z="));
  Serial.println(gyro_bias_z_dps, 3);

  Serial.print(F("[CAL] Initial Angles (deg): Roll="));
  Serial.print(roll_deg, 2);
  Serial.print(F(" Pitch="));
  Serial.print(pitch_deg, 2);
  Serial.println(F(" Yaw=0.00"));
}

void zeroYawAndVelocity() {
  yaw_deg         = 0.0f;
  initQuaternionFromEuler(roll_deg, pitch_deg, 0.0f);
  vel_x_ms        = 0.0f;
  vel_y_ms        = 0.0f;
  vel_z_ms        = 0.0f;
  speed_ms        = 0.0f;
  prev_lin_ax_ms2 = 0.0f;
  prev_lin_ay_ms2 = 0.0f;
  prev_lin_az_ms2 = 0.0f;
}

void scanI2CBus(TwoWire &bus, const char *bus_label, int sda_pin, int scl_pin) {
  Serial.print(F("[SCAN] Scanning "));
  Serial.print(bus_label);
  Serial.print(F(" (SDA=GPIO"));
  Serial.print(sda_pin);
  Serial.print(F(", SCL=GPIO"));
  Serial.print(scl_pin);
  Serial.println(F(")..."));

  int found_count = 0;
  for (uint8_t addr = 1; addr < 127; addr++) {
    bus.beginTransmission(addr);
    if (bus.endTransmission() == 0) {
      Serial.print(F(" -> Found I2C device at 0x"));
      if (addr < 16) Serial.print('0');
      Serial.println(addr, HEX);
      found_count++;
    }
  }

  if (found_count == 0) {
    Serial.println(F(" -> No I2C devices found on this bus."));
  }
}

void handleSerialCommands() {
  while (Serial.available() > 0) {
    char c = (char)Serial.read();
    if (c == 'm' || c == 'M') {
      output_mode = (output_mode + 1) % 3;
      if (output_mode == 0) {
        Serial.println(F("\n[CMD] Mode 0: Human-Readable Serial Monitor (10 Hz)"));
      } else if (output_mode == 1) {
        Serial.println(F("\n[CMD] Mode 1: Arduino Serial Plotter (25 Hz)"));
      } else {
        Serial.println(F("\n[CMD] Mode 2: CSV Format (25 Hz)"));
        Serial.println(F("time_ms,ax,ay,az,lin_ax,lin_ay,lin_az,lin_mag,roll,pitch,yaw,spin_dps,spin_rpm,spin_hz"));
      }
    } else if (c == 'c' || c == 'C') {
      calibrateIMU();
      prev_loop_us = micros();
      updateBleStatusCharacteristic(true);
    } else if (c == 'z' || c == 'Z') {
      zeroYawAndVelocity();
      Serial.println(F("\n[CMD] Yaw and velocity zeroed."));
    } else if (c == 'b' || c == 'B') {
      printBleStatusSummary();
    }
  }
}

// =============================================================================
// 15. LOW-LEVEL I2C REGISTER HELPERS
// =============================================================================

bool i2cWriteReg(uint8_t dev_addr, uint8_t reg_addr, uint8_t val) {
  imu_bus->beginTransmission(dev_addr);
  imu_bus->write(reg_addr);
  imu_bus->write(val);
  return (imu_bus->endTransmission() == 0);
}

bool i2cReadBytes(uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len) {
  imu_bus->beginTransmission(dev_addr);
  imu_bus->write(reg_addr);
  if (imu_bus->endTransmission(false) != 0) {
    return false;
  }
  size_t received = imu_bus->requestFrom((uint8_t)dev_addr, (uint8_t)len);
  if (received != len) {
    return false;
  }
  for (size_t i = 0; i < len; i++) {
    buf[i] = imu_bus->read();
  }
  return true;
}

uint8_t i2cReadReg(uint8_t dev_addr, uint8_t reg_addr, bool *ok) {
  uint8_t val = 0xFF;
  bool success = i2cReadBytes(dev_addr, reg_addr, &val, 1);
  if (ok != nullptr) {
    *ok = success;
  }
  return val;
}

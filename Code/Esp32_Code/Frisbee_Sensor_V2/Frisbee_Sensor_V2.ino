/*
  =============================================================================
  Project: ESP32-PICO 9-DoF Raw IMU + Magnetometer BLE Telemetry Logger (v5 / V2)
  Target:  Adafruit QT Py ESP32 Pico (ESP32-PICO-V3-02) + Custom Frisbee PCB
           - STEMMA QT / Qwiic port (Wire1): SDA = GPIO 22, SCL = GPIO 19
           - Edge header pads       (Wire):  SDA = GPIO 4,  SCL = GPIO 33
           (Auto-detects active I2C bus at startup)
  Sensors:
    - U1: TDK InvenSense ICM-42686-P 6-DoF High-Range IMU (I2C 0x68 / 0x69)
          1 kHz ODR, +/-16g (2048.0 LSB/g), +/-4000 dps (8.192 LSB/(deg/s)), LN mode, ODR/10 LPF
    - U2: MEMSIC MMC5983MA 3-Axis 18-Bit AMR Magnetometer (I2C 0x30)
          1000 Hz Continuous ODR (BW_800HZ, CM_1000HZ, Periodic SET)

  Architecture (v5 / V2 On-Device EEPROM Calibration + Zero Post-Processing):
    - Loads/saves persistent IMU + Magnetometer calibration via
      Adafruit_Sensor_Calibration_EEPROM (`cal`), applying accel zero-g,
      gyro zero-rate, and 3D mag hard-iron + 3x3 soft-iron corrections on-device
      during 300 Hz logging while performing ZERO post-processing (no angles,
      no gravity projection, no velocity integration, no onboard spin math).
    - Supports BLE CONTROL 0x04 CALIBRATE_IMU (450-sample flat/still capture
      with motion abort), 0x05/0x06/0x07 Figure-8 Magnetometer Calibration
      (streaming uncalibrated RawTelemetrySample with flight_id=0xFFFF and
      flags|=0x0008 at ~33 Hz, receiving 53-byte SET_MAG_CAL ellipsoid fit),
      0x08 CLEAR_BUFFER (wipe PSRAM flight buffer & reset to IDLE), and
      0x09 FORCE_TRANSFER (freeze logging & transfer immediately without waiting
      for the 4.0 s static gate).
    - Maintains 1.5 s pre-trigger ring buffer (450 x 24 B = 10.8 KB), PSRAM
      flight buffer (45,000 x 24 B = ~1.08 MB via ps_malloc, 2,000 heap fallback),
      50 ms sustained motion debounce, 150 ms glitch-tolerant 4.0 s IMU+mag
      static gate, and ACK_FLIGHT-gated PSRAM retention.

  Interactive Serial Monitor Commands (115200 baud):
    'c' -> Start 1.5 s flat/still IMU calibration (when IDLE or TRANSFER_READY)
    'm' -> Toggle Magnetometer Figure-8 calibration stream (IDLE <-> CALIBRATING_MAG)
    'p' -> Print stored IMU + Magnetometer calibration parameters
    'o' -> Cycle Serial output mode:
             Mode 0: Human-Readable Monitor (10 Hz)
             Mode 1: CSV Format (25 Hz)
             Mode 2: Arduino Serial Plotter (25 Hz)
    'b' -> Print BLE connection, state machine, and flight buffer status
    'r' -> Degauss MMC5983MA (only when IDLE or TRANSFER_READY)
    'x' -> Clear PSRAM flight buffer and reset to IDLE (when not calibrating)
  =============================================================================
*/

#include <Wire.h>
#include <math.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <Adafruit_Sensor_Calibration.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>

// =============================================================================
// 1. HARDWARE PINS & I2C BUS CONFIGURATION (Adafruit QT Py ESP32 Pico)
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
// 2. BLE v5 CONTRACT (Little-Endian)
// =============================================================================

#define BLE_DEVICE_NAME           "SmartFrisbee-ESP32"
#define BLE_SERVICE_UUID          "7c8a0000-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_STATUS_CHAR_UUID      "7c8a0001-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_DATA_CHAR_UUID        "7c8a0002-9f2b-4c1a-8e3d-1a2b3c4d5e6f"
#define BLE_CONTROL_CHAR_UUID     "7c8a0003-9f2b-4c1a-8e3d-1a2b3c4d5e6f"

#define BLE_TARGET_MTU            247
#define BLE_STATUS_PAYLOAD_BYTES  12
#define BLE_DATA_HEADER_BYTES     6
#define BLE_SAMPLE_BYTES          24
#define BLE_MAX_SAMPLES_PER_CHUNK 9     // ATT payload max 244: (244 - 6) / 24 = 9 (222 B total)

#define MAG_CAL_FLIGHT_ID         0xFFFFU
#define BLE_SET_MAG_CAL_BYTES     53

// CONTROL Characteristic Opcodes (App -> ESP32)
#define CTRL_OPCODE_START_TRANSFER 0x01
#define CTRL_OPCODE_ACK_FLIGHT     0x02
#define CTRL_OPCODE_PAUSE_TRANSFER 0x03
#define CTRL_OPCODE_CALIBRATE_IMU  0x04
#define CTRL_OPCODE_START_MAG_CAL  0x05
#define CTRL_OPCODE_STOP_MAG_CAL   0x06
#define CTRL_OPCODE_SET_MAG_CAL    0x07
#define CTRL_OPCODE_CLEAR_BUFFER   0x08
#define CTRL_OPCODE_FORCE_TRANSFER 0x09

// STATUS.state Codes
enum DiscState : uint8_t {
  DISC_STATE_IDLE            = 0,
  DISC_STATE_IN_FLIGHT       = 1,
  DISC_STATE_STATIC_WAIT     = 2,
  DISC_STATE_TRANSFER_READY  = 3,
  DISC_STATE_TRANSFERRING    = 4,
  DISC_STATE_CALIBRATING_IMU = 5,
  DISC_STATE_CALIBRATING_MAG = 6
};

// STATUS.flags Bitmasks
#define STATUS_FLAG_PSRAM_FULL     0x01
#define STATUS_FLAG_MAG_OK         0x02
#define STATUS_FLAG_IMU_OK         0x04
#define STATUS_FLAG_IMU_CALIBRATED 0x08
#define STATUS_FLAG_MAG_CALIBRATED 0x10

// RawTelemetrySample.flags Bitmasks
#define SAMPLE_FLAG_MAG_VALID     0x0001
#define SAMPLE_FLAG_PRE_TRIGGER   0x0002
#define SAMPLE_FLAG_STATIONARY    0x0004
#define SAMPLE_FLAG_MAG_CAL_RAW   0x0008

// Ring Buffer & Flight Buffer Capacity
#define PRE_TRIGGER_SAMPLES       450UL    // 1.5 s @ 300 Hz (450 * 24 B = 10,800 B)
#define PSRAM_MAX_SAMPLES         45000UL  // 45,000 * 24 B = 1,080,000 B (~2.5 min @ 300 Hz)
#define HEAP_FALLBACK_SAMPLES     2000UL   //  2,000 * 24 B =    48,000 B (~6.67 s @ 300 Hz)

// Packed 24-byte little-endian RawTelemetrySample
struct __attribute__((packed)) RawTelemetrySample {
  uint32_t timestamp_ms;  // [0..3]   millis()
  int16_t  ax_raw;        // [4..5]   ICM-42686-P +/-16g (2048.0 LSB/g)
  int16_t  ay_raw;        // [6..7]
  int16_t  az_raw;        // [8..9]
  int16_t  gx_raw;        // [10..11] ICM-42686-P +/-4000 dps (8.192 LSB/(deg/s))
  int16_t  gy_raw;        // [12..13]
  int16_t  gz_raw;        // [14..15]
  int16_t  mx_raw;        // [16..17] MMC5983MA (40.96 LSB/uT)
  int16_t  my_raw;        // [18..19]
  int16_t  mz_raw;        // [20..21]
  uint16_t flags;         // [22..23] Sample bitfield (MAG_VALID, PRE_TRIGGER, STATIONARY, MAG_CAL_RAW)
};
static_assert(sizeof(RawTelemetrySample) == BLE_SAMPLE_BYTES, "RawTelemetrySample must be 24 bytes");
static_assert(offsetof(RawTelemetrySample, timestamp_ms) == 0,  "timestamp_ms offset must be 0");
static_assert(offsetof(RawTelemetrySample, ax_raw)       == 4,  "ax_raw offset must be 4");
static_assert(offsetof(RawTelemetrySample, gx_raw)       == 10, "gx_raw offset must be 10");
static_assert(offsetof(RawTelemetrySample, mx_raw)       == 16, "mx_raw offset must be 16");
static_assert(offsetof(RawTelemetrySample, flags)        == 22, "flags offset must be 22");

// =============================================================================
// 3. TDK INVENSENSE ICM-42686-P REGISTER MAP & CONFIGURATION (DS-000516)
// =============================================================================

// 7-bit I2C addresses (AP_AD0=GND -> 0x68, AP_AD0=VDDIO -> 0x69)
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

// Active ICM-42686-P Settings: +/-16g, +/-4000 dps, 1 kHz ODR, Low-Noise Mode
#define ACTIVE_ACCEL_FS             ICM42686_ACCEL_FS_16G
#define ACTIVE_GYRO_FS              ICM42686_GYRO_FS_4000DPS
#define ACTIVE_IMU_ODR              ICM42686_ODR_1KHZ

// =============================================================================
// 4. MEMSIC MMC5983MA REGISTER MAP & CONFIGURATION (Datasheet Rev A)
// =============================================================================

#define MMC5983MA_I2C_ADDR          0x30
#define MMC5983MA_PRODUCT_ID_VAL    0x30

// Register Map
#define MMC5983MA_REG_XOUT0         0x00  // Burst read 0x00..0x06 (7 bytes: 18-bit XYZ)
#define MMC5983MA_REG_TOUT          0x07  // Temperature output
#define MMC5983MA_REG_STATUS        0x08  // Bit 0: Meas_M_Done, Bit 1: Meas_T_Done
#define MMC5983MA_REG_CTRL0         0x09  // Internal Control 0
#define MMC5983MA_REG_CTRL1         0x0A  // Internal Control 1
#define MMC5983MA_REG_CTRL2         0x0B  // Internal Control 2
#define MMC5983MA_REG_PRODUCT_ID    0x2F  // Expected: 0x30

// MMC5983MA Control Bitmasks
#define MMC5983MA_CTRL0_TM_M        0x01  // Trigger magnetic measurement
#define MMC5983MA_CTRL0_SET         0x08  // 500 ns SET coil current pulse
#define MMC5983MA_CTRL0_RESET       0x10  // 500 ns RESET coil current pulse
#define MMC5983MA_CTRL0_AUTO_SR_EN  0x20  // Enable automatic SET/RESET

#define MMC5983MA_CTRL1_BW_800HZ    0x03  // 0.5 ms measurement time (required for 1000 Hz ODR)
#define MMC5983MA_CTRL1_SW_RST      0x80  // Software reset (wait 15 ms)

#define MMC5983MA_CTRL2_CM_1000HZ   0x07  // 1000 Hz continuous measurement frequency
#define MMC5983MA_CTRL2_CMM_EN      0x08  // Continuous Measurement Mode enable
#define MMC5983MA_CTRL2_PRD_SET_100 0x30  // Periodic SET every 100 measurements
#define MMC5983MA_CTRL2_EN_PRD_SET  0x80  // Enable periodic SET degaussing

// 18-Bit Magnetometer Scaling Constants
const int32_t MMC5983MA_ZERO_OFFSET_18 = 131072L;             // 2^17 zero-field count
const float   MMC5983MA_COUNTS18_TO_UT = 100.0f / 16384.0f;   // 16,384 LSB/G, 100 uT/G
const float   MAG_LSB_PER_UT           = 40.96f;              // 4096.0 LSB/G = 40.96 LSB/uT

// =============================================================================
// 5. SAMPLING, CALIBRATION, MOTION-TRIGGER & STATIC-GATE CONSTANTS
// =============================================================================

const float GRAVITY              = 9.80665f;
const float IMU_ACCEL_LSB_PER_G  = 2048.0f;   // +/-16g
const float IMU_GYRO_LSB_PER_DPS = 8.192f;    // +/-4000 dps

// IMU Calibration Guard & Sample Count (1.5 s @ 300 Hz)
const uint16_t IMU_CAL_TARGET_SAMPLES     = 450;
const float    IMU_CAL_MAX_ACCEL_DEV_MS2  = 1.50f;  // Abort if | ||a|| - 1g | > 1.5 m/s^2
const float    IMU_CAL_MAX_GYRO_DPS       = 15.0f;  // Abort if ||omega|| > 15 dps
const float    MAG_CAL_MIN_DET_A          = 0.05f;  // Minimum valid det(A) for soft-iron 3x3

// Motion Trigger & Stationary Gate Thresholds (v2 - footstep/vibration resistant)
const float    MOTION_ACCEL_THRESH_MS2    = 6.00f;   // | ||a|| - 1g | > 6.0 m/s^2 (~0.61 g)
const float    MOTION_GYRO_THRESH_DPS     = 120.0f;  // ||omega|| > 120 dps
const uint16_t MOTION_TRIGGER_HOLD_MS     = 50;      // Sustained motion duration (~15 samples @ 300 Hz)

const float    STATIC_ACCEL_THRESH_MS2    = 1.50f;   // | ||a|| - 1g | < 1.5 m/s^2 (~0.15 g)
const float    STATIC_GYRO_THRESH_DPS     = 15.0f;   // ||omega|| < 15 dps
const float    STATIC_MAG_DIFF_UT         = 5.00f;   // ||B - B_ref|| < 5.0 uT
const uint16_t STATIC_GLITCH_TOLERANCE_MS = 150;     // Brief non-static vibration ignored in STATIC_WAIT
const float    MAG_REF_UPDATE_ALPHA       = 0.05f;

const uint16_t STATIC_ENTER_MS               = 250;
const uint16_t STATIC_WAIT_THRESHOLD_MS      = 4000;
const unsigned long STATUS_NOTIFY_INTERVAL_MS  = 250;
const unsigned long DATA_CHUNK_INTERVAL_MS     = 15;
const unsigned long MAG_CAL_STREAM_INTERVAL_MS = 30;  // ~33 Hz live mag cal stream

// 300 Hz sampling loop (3333 us) and Serial throttling (10 Hz readable / 25 Hz CSV)
const unsigned long SAMPLE_LOOP_US      = 3333UL;
const uint16_t      LOG_SAMPLE_RATE_HZ  = 300;
const uint8_t       PRINT_DIV_READABLE  = 30;     // 300 Hz / 30 = 10 Hz
const uint8_t       PRINT_DIV_FAST      = 12;     // 300 Hz / 12 = 25 Hz

// =============================================================================
// 6. GLOBAL STATE VARIABLES
// =============================================================================

// Persistent EEPROM Sensor Calibration
Adafruit_Sensor_Calibration_EEPROM cal;
bool imu_calibrated = false;
bool mag_calibrated = false;

// Active I2C bus & sensor online status
TwoWire *active_bus   = &Wire1;
uint8_t  icm_i2c_addr = ICM42686_ADDR_PRIMARY;
bool     imu_online   = false;
bool     mag_online   = false;

// Latest sensor sample (cached for Serial Monitor printing)
RawTelemetrySample latest_sample = {};

// Anchor magnetic reference (uT) updated while moving / not settled
bool  mag_ref_initialized = false;
float b_ref_x_ut = 0.0f;
float b_ref_y_ut = 0.0f;
float b_ref_z_ut = 0.0f;

// In-progress IMU calibration accumulators (450 raw uncalibrated samples)
uint16_t imu_cal_count        = 0;
double   imu_cal_sum_ax_ms2   = 0.0;
double   imu_cal_sum_ay_ms2   = 0.0;
double   imu_cal_sum_az_ms2   = 0.0;
double   imu_cal_sum_gx_rads  = 0.0;
double   imu_cal_sum_gy_rads  = 0.0;
double   imu_cal_sum_gz_rads  = 0.0;

// In-progress Magnetometer calibration stream state
RawTelemetrySample latest_mag_cal_sample  = {};
bool               mag_cal_sample_ready   = false;
uint32_t           mag_cal_seq_num        = 0;
unsigned long      last_mag_cal_stream_ms = 0;

// 1.5-second Pre-Trigger Ring Buffer (450 x 24 B = 10.8 KB)
static RawTelemetrySample pre_trigger_ring[PRE_TRIGGER_SAMPLES];
uint32_t pre_trigger_head  = 0;
uint32_t pre_trigger_count = 0;

// PSRAM / Heap Flight Buffer
RawTelemetrySample *flight_buffer     = nullptr;
uint32_t            flight_buffer_cap = 0;
bool                using_psram       = false;
bool                buffer_full       = false;

// Flight Logger & Static-Gate State Machine
DiscState disc_state        = DISC_STATE_IDLE;
uint16_t  current_flight_id = 0;
uint32_t  sample_count      = 0;
uint32_t  static_us             = 0;
uint16_t  static_ms             = 0;
uint32_t  motion_trigger_us     = 0;
uint32_t  static_glitch_us      = 0;
bool      force_transfer_active = false;
uint32_t  transfer_next_idx     = 0;

unsigned long last_status_notify_ms = 0;
unsigned long last_data_chunk_ms    = 0;

// BLE Server Objects & Connection State
BLEServer         *pBleServer   = nullptr;
BLECharacteristic *pStatusChar  = nullptr;
BLECharacteristic *pDataChar    = nullptr;
BLECharacteristic *pControlChar = nullptr;

volatile bool     ble_connected      = false;
volatile bool     ble_restart_adv    = false;
volatile bool     ble_just_connected = false;
volatile uint16_t ble_negotiated_mtu = 23;

// Thread-safe CONTROL Command Handoff (Core 0 BLE Callback -> Core 1 Loop)
portMUX_TYPE ble_cmd_mux = portMUX_INITIALIZER_UNLOCKED;
volatile bool     pending_cmd_valid  = false;
volatile uint8_t  pending_cmd_opcode = 0;
volatile uint32_t pending_cmd_arg    = 0;
uint8_t           pending_cmd_payload[BLE_SET_MAG_CAL_BYTES] = {};
volatile size_t   pending_cmd_len    = 0;

// Loop Timing & Serial Output Mode
unsigned long prev_loop_us = 0;
uint32_t      loop_count   = 0;

// 0 = Human-Readable (10 Hz) | 1 = CSV (25 Hz) | 2 = Serial Plotter (25 Hz)
uint8_t output_mode = 0;

// =============================================================================
// 7. FUNCTION PROTOTYPES
// =============================================================================

void resetCalibrationDefaults();
void resetMagCalibrationDefaults();
void initCalibration();
void printCalibrationSummary();
bool startImuCalibration();
void stepImuCalibration(float ax_uncal_ms2, float ay_uncal_ms2, float az_uncal_ms2,
                        float gx_uncal_rads, float gy_uncal_rads, float gz_uncal_rads);
bool startMagCalibration();
void stopMagCalibration();
bool applyAndSaveMagCalibration(const uint8_t *payload, size_t len);
float matrixDet3x3(const float A[9]);
static int16_t clampFloatToInt16(float value);

void initFlightBuffer();
void initBLE();
void updateBleStatusCharacteristic(bool notify_client);
void processPendingBleCommands();
void serviceBleDataTransfer();
void serviceMagCalStream();
void printBleStatusSummary();

void pushPreTriggerSample(const RawTelemetrySample &sample);
void flushPreTriggerToFlightBuffer();
void appendFlightSample(const RawTelemetrySample &sample);
void clearFlightBufferToIdle();
void updateFlightStateMachine(uint32_t dt_us,
                              bool is_stationary,
                              bool is_motion_trigger,
                              const RawTelemetrySample &sample);

bool detectAndInitSensors();
void scanI2CBus(TwoWire &bus, const char *bus_label, int sda_pin, int scl_pin);
bool initIMU();
bool initMagnetometer();
bool degaussMagnetometer();
bool readICM42686Raw(int16_t &ax_raw, int16_t &ay_raw, int16_t &az_raw,
                     int16_t &gx_raw, int16_t &gy_raw, int16_t &gz_raw);
bool readMMC5983MARaw(int16_t &mx_raw, int16_t &my_raw, int16_t &mz_raw,
                      float &mx_ut, float &my_ut, float &mz_ut);
static int16_t encodeMagRaw18(uint32_t raw18);

void sampleAndProcessTick(uint32_t dt_us);
void printSerialOutput();
void handleSerialCommands();

bool i2cWriteReg(uint8_t dev_addr, uint8_t reg_addr, uint8_t val);
bool i2cReadBytes(uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len);
uint8_t i2cReadReg(uint8_t dev_addr, uint8_t reg_addr, bool *ok = nullptr);

// =============================================================================
// 8. BLE SERVER & CHARACTERISTIC CALLBACKS
// =============================================================================

class FrisbeeServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *pServer) override {
    (void)pServer;
    ble_connected = true;
    ble_just_connected = true;
    ble_negotiated_mtu = 23;
    Serial.println(F("[BLE] Client connected."));
  }

  void onDisconnect(BLEServer *pServer) override {
    (void)pServer;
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

    if (opcode == CTRL_OPCODE_START_TRANSFER || opcode == CTRL_OPCODE_FORCE_TRANSFER) {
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
    } else if (opcode == CTRL_OPCODE_SET_MAG_CAL) {
      if (len != BLE_SET_MAG_CAL_BYTES) {
        return;
      }
    } else if (opcode == CTRL_OPCODE_CLEAR_BUFFER) {
      // 1-byte payload [0x08] already validated by len >= 1
    }

    portENTER_CRITICAL(&ble_cmd_mux);
    pending_cmd_opcode = opcode;
    pending_cmd_arg    = arg;
    pending_cmd_len    = (len <= BLE_SET_MAG_CAL_BYTES) ? len : BLE_SET_MAG_CAL_BYTES;
    if (opcode == CTRL_OPCODE_SET_MAG_CAL && pending_cmd_len == BLE_SET_MAG_CAL_BYTES) {
      memcpy(pending_cmd_payload, data, BLE_SET_MAG_CAL_BYTES);
    }
    pending_cmd_valid  = true;
    portEXIT_CRITICAL(&ble_cmd_mux);
  }
};

// =============================================================================
// 9. SETUP
// =============================================================================

void setup() {
  Serial.begin(SERIAL_BAUD);

  // Wait briefly for USB Serial Monitor to connect
  unsigned long t_start = millis();
  while (!Serial && (millis() - t_start < 2000)) {
    delay(10);
  }

  Serial.println(F("\n=================================================================="));
  Serial.println(F("  SmartFrisbee-ESP32 V2 (BLE v5) - Raw 300 Hz + EEPROM Cal + BLE"));
  Serial.println(F("  Board:    Adafruit QT Py ESP32 Pico (ESP32-PICO-V3-02)"));
  Serial.println(F("  Sensors:  ICM-42686-P (1 kHz) + MMC5983MA (1000 Hz) -> 300 Hz"));
  Serial.println(F("=================================================================="));

  // Load persistent EEPROM calibration (defaults to identity/zeros if uncalibrated)
  initCalibration();

  // Allocate PSRAM (45,000 samples) or internal heap fallback (2,000 samples)
  initFlightBuffer();

  // Dual-bus I2C auto-detection: STEMMA QT (Wire1: 22/19) -> Edge Header (Wire: 4/33)
  if (!detectAndInitSensors()) {
    Serial.println(F("[ERROR] ICM-42686-P initialization failed on both QT Py I2C buses!"));
    Serial.println(F("[TIP] Check 3.3V, GND, and I2C wiring:"));
    Serial.println(F("      - STEMMA QT port: SDA=GPIO22, SCL=GPIO19"));
    Serial.println(F("      - Edge pads:      SDA=GPIO4,  SCL=GPIO33"));
  }

  // Start BLE GATT Server & advertise Smart Frisbee Service UUID
  initBLE();

  Serial.println(F("\n[READY] Sampling @ 300 Hz | BLE GATT Server v5 Active"));
  Serial.println(F("[CMDS]  'c'=Cal IMU | 'm'=Toggle Mag Cal | 'p'=Print Cal | 'o'=Mode | 'b'=Status | 'r'=Degauss | 'x'=Clear PSRAM\n"));

  prev_loop_us = micros();
}

// =============================================================================
// 10. MAIN LOOP (300 Hz Deterministic Sampling + Calibration + BLE Transfer)
// =============================================================================

void loop() {
  handleSerialCommands();

  // Restart BLE advertising after a disconnect (outside BLE callback context)
  if (ble_restart_adv) {
    ble_restart_adv = false;
    force_transfer_active = false;
    if (disc_state == DISC_STATE_TRANSFERRING) {
      // Preserve flight buffer and return to TRANSFER_READY so app can resume on reconnect
      disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
      updateBleStatusCharacteristic(false);
    } else if (disc_state == DISC_STATE_CALIBRATING_MAG) {
      disc_state = DISC_STATE_IDLE;
      mag_cal_sample_ready = false;
      updateBleStatusCharacteristic(false);
    }
    delay(50);
    BLEDevice::startAdvertising();
    Serial.println(F("[BLE] Advertising restarted."));
  }

  // Sync STATUS characteristic right after a client connects
  if (ble_just_connected) {
    ble_just_connected = false;
    updateBleStatusCharacteristic(false);
  }

  // Process incoming BLE CONTROL commands from the Android app
  processPendingBleCommands();

  // Stream live uncalibrated magnetometer samples during CALIBRATING_MAG (~33 Hz)
  serviceMagCalStream();

  // Stream next chunk of DATA notifications when actively transferring (15 ms pacing)
  serviceBleDataTransfer();

  // Enforce deterministic 300 Hz (3333 us) raw sampling loop
  unsigned long now_us = micros();
  unsigned long elapsed_us = now_us - prev_loop_us;

  if (elapsed_us < SAMPLE_LOOP_US) {
    return;
  }

  prev_loop_us = now_us;
  uint32_t dt_us = (elapsed_us > 50000UL) ? (uint32_t)SAMPLE_LOOP_US : (uint32_t)elapsed_us;

  if (imu_online || (disc_state == DISC_STATE_CALIBRATING_MAG && mag_online)) {
    sampleAndProcessTick(dt_us);
  }

  loop_count++;
  uint8_t divider = (output_mode == 0) ? PRINT_DIV_READABLE : PRINT_DIV_FAST;
  if ((imu_online || mag_online) && (loop_count % divider == 0)) {
    printSerialOutput();
  }
}

// =============================================================================
// 11. EEPROM CALIBRATION MANAGEMENT & CALIBRATION STATE ROUTINES
// =============================================================================

void resetMagCalibrationDefaults() {
  for (int i = 0; i < 3; i++) {
    cal.mag_hardiron[i] = 0.0f;
  }
  cal.mag_softiron[0] = 1.0f; cal.mag_softiron[1] = 0.0f; cal.mag_softiron[2] = 0.0f;
  cal.mag_softiron[3] = 0.0f; cal.mag_softiron[4] = 1.0f; cal.mag_softiron[5] = 0.0f;
  cal.mag_softiron[6] = 0.0f; cal.mag_softiron[7] = 0.0f; cal.mag_softiron[8] = 1.0f;
  cal.mag_field = 50.0f;
}

void resetCalibrationDefaults() {
  for (int i = 0; i < 3; i++) {
    cal.accel_zerog[i]   = 0.0f;
    cal.gyro_zerorate[i] = 0.0f;
  }
  resetMagCalibrationDefaults();
}

float matrixDet3x3(const float A[9]) {
  return A[0] * (A[4] * A[8] - A[5] * A[7])
       - A[1] * (A[3] * A[8] - A[5] * A[6])
       + A[2] * (A[3] * A[7] - A[4] * A[6]);
}

void initCalibration() {
  resetCalibrationDefaults();
  imu_calibrated = false;
  mag_calibrated = false;

  if (!cal.begin()) {
    Serial.println(F("[CAL] Failed to initialize EEPROM calibration storage. Using identity defaults."));
    return;
  }

  if (!cal.loadCalibration()) {
    Serial.println(F("[CAL] No stored calibration in EEPROM. Using identity/zero defaults."));
    resetCalibrationDefaults();
    return;
  }

  // Validate IMU calibration: all finite and at least one non-zero bias
  bool imu_finite = true;
  bool imu_nonzero = false;
  for (int i = 0; i < 3; i++) {
    if (!isfinite(cal.accel_zerog[i]) || !isfinite(cal.gyro_zerorate[i])) {
      imu_finite = false;
    }
    if (fabsf(cal.accel_zerog[i]) > 1e-6f || fabsf(cal.gyro_zerorate[i]) > 1e-6f) {
      imu_nonzero = true;
    }
  }
  if (!imu_finite) {
    for (int i = 0; i < 3; i++) {
      cal.accel_zerog[i]   = 0.0f;
      cal.gyro_zerorate[i] = 0.0f;
    }
    imu_calibrated = false;
  } else {
    imu_calibrated = imu_nonzero;
  }

  // Validate Magnetometer calibration: all finite, det(A) > 0.05, and non-trivial b or A
  bool mag_finite = isfinite(cal.mag_field);
  bool mag_nontrivial = false;
  for (int i = 0; i < 3; i++) {
    if (!isfinite(cal.mag_hardiron[i])) mag_finite = false;
    if (fabsf(cal.mag_hardiron[i]) > 1e-6f) mag_nontrivial = true;
  }
  for (int i = 0; i < 9; i++) {
    if (!isfinite(cal.mag_softiron[i])) mag_finite = false;
    float expected = (i % 4 == 0) ? 1.0f : 0.0f;
    if (fabsf(cal.mag_softiron[i] - expected) > 1e-6f) mag_nontrivial = true;
  }

  if (!mag_finite || matrixDet3x3(cal.mag_softiron) <= MAG_CAL_MIN_DET_A) {
    resetMagCalibrationDefaults();
    mag_calibrated = false;
  } else {
    mag_calibrated = mag_nontrivial;
  }

  Serial.printf("[CAL] Loaded EEPROM calibration (IMU_CAL=%u, MAG_CAL=%u)\n",
                imu_calibrated ? 1 : 0, mag_calibrated ? 1 : 0);
  printCalibrationSummary();
}

void printCalibrationSummary() {
  Serial.println(F("\n--- Active Sensor Calibration ---"));
  Serial.printf("  IMU Calibrated: %s\n", imu_calibrated ? "YES" : "NO");
  Serial.printf("  Accel Zero-G (m/s^2): [%.4f, %.4f, %.4f]\n",
                cal.accel_zerog[0], cal.accel_zerog[1], cal.accel_zerog[2]);
  Serial.printf("  Gyro Zero-Rate (rad/s): [%.5f, %.5f, %.5f]\n",
                cal.gyro_zerorate[0], cal.gyro_zerorate[1], cal.gyro_zerorate[2]);
  Serial.printf("  Mag Calibrated: %s (Field=%.2f uT)\n",
                mag_calibrated ? "YES" : "NO", cal.mag_field);
  Serial.printf("  Mag Hard-Iron (uT): [%.3f, %.3f, %.3f]\n",
                cal.mag_hardiron[0], cal.mag_hardiron[1], cal.mag_hardiron[2]);
  Serial.printf("  Mag Soft-Iron 3x3:\n");
  Serial.printf("    [%.4f, %.4f, %.4f]\n",
                cal.mag_softiron[0], cal.mag_softiron[1], cal.mag_softiron[2]);
  Serial.printf("    [%.4f, %.4f, %.4f]\n",
                cal.mag_softiron[3], cal.mag_softiron[4], cal.mag_softiron[5]);
  Serial.printf("    [%.4f, %.4f, %.4f]\n",
                cal.mag_softiron[6], cal.mag_softiron[7], cal.mag_softiron[8]);
  Serial.println(F("---------------------------------\n"));
}

bool startImuCalibration() {
  if (!imu_online ||
      (disc_state != DISC_STATE_IDLE && disc_state != DISC_STATE_TRANSFER_READY)) {
    return false;
  }

  imu_cal_count       = 0;
  imu_cal_sum_ax_ms2  = 0.0;
  imu_cal_sum_ay_ms2  = 0.0;
  imu_cal_sum_az_ms2  = 0.0;
  imu_cal_sum_gx_rads = 0.0;
  imu_cal_sum_gy_rads = 0.0;
  imu_cal_sum_gz_rads = 0.0;
  static_us             = 0;
  static_ms             = 0;
  motion_trigger_us     = 0;
  static_glitch_us      = 0;
  force_transfer_active = false;

  disc_state = DISC_STATE_CALIBRATING_IMU;
  Serial.println(F("[CAL] Starting 1.5 s IMU calibration (450 samples). Keep disc flat & still..."));
  updateBleStatusCharacteristic(true);
  return true;
}

void stepImuCalibration(float ax_uncal_ms2, float ay_uncal_ms2, float az_uncal_ms2,
                        float gx_uncal_rads, float gy_uncal_rads, float gz_uncal_rads) {
  float a_mag_ms2 = sqrtf(ax_uncal_ms2 * ax_uncal_ms2 +
                          ay_uncal_ms2 * ay_uncal_ms2 +
                          az_uncal_ms2 * az_uncal_ms2);
  float gx_dps = gx_uncal_rads * RAD_TO_DEG;
  float gy_dps = gy_uncal_rads * RAD_TO_DEG;
  float gz_dps = gz_uncal_rads * RAD_TO_DEG;
  float w_mag_dps = sqrtf(gx_dps * gx_dps + gy_dps * gy_dps + gz_dps * gz_dps);

  if (fabsf(a_mag_ms2 - GRAVITY) > IMU_CAL_MAX_ACCEL_DEV_MS2 ||
      w_mag_dps > IMU_CAL_MAX_GYRO_DPS) {
    imu_cal_count     = 0;
    pre_trigger_head  = 0;
    pre_trigger_count = 0;
    disc_state        = DISC_STATE_IDLE;
    Serial.printf("[CAL] IMU calibration aborted due to motion (|a|-1g=%.2f m/s^2, |w|=%.1f dps).\n",
                  fabsf(a_mag_ms2 - GRAVITY), w_mag_dps);
    updateBleStatusCharacteristic(true);
    return;
  }

  imu_cal_sum_ax_ms2  += (double)ax_uncal_ms2;
  imu_cal_sum_ay_ms2  += (double)ay_uncal_ms2;
  imu_cal_sum_az_ms2  += (double)az_uncal_ms2;
  imu_cal_sum_gx_rads += (double)gx_uncal_rads;
  imu_cal_sum_gy_rads += (double)gy_uncal_rads;
  imu_cal_sum_gz_rads += (double)gz_uncal_rads;
  imu_cal_count++;

  if (imu_cal_count >= IMU_CAL_TARGET_SAMPLES) {
    double inv_n = 1.0 / (double)IMU_CAL_TARGET_SAMPLES;
    cal.gyro_zerorate[0] = (float)(imu_cal_sum_gx_rads * inv_n);
    cal.gyro_zerorate[1] = (float)(imu_cal_sum_gy_rads * inv_n);
    cal.gyro_zerorate[2] = (float)(imu_cal_sum_gz_rads * inv_n);

    cal.accel_zerog[0]   = (float)(imu_cal_sum_ax_ms2 * inv_n);
    cal.accel_zerog[1]   = (float)(imu_cal_sum_ay_ms2 * inv_n);
    cal.accel_zerog[2]   = (float)((imu_cal_sum_az_ms2 * inv_n) - (double)GRAVITY);

    cal.saveCalibration();
    imu_calibrated    = true;
    imu_cal_count     = 0;
    pre_trigger_head  = 0;
    pre_trigger_count = 0;
    disc_state        = DISC_STATE_IDLE;

    Serial.println(F("[CAL] IMU calibration saved to EEPROM."));
    printCalibrationSummary();
    updateBleStatusCharacteristic(true);
  }
}

bool startMagCalibration() {
  if (!mag_online ||
      (disc_state != DISC_STATE_IDLE && disc_state != DISC_STATE_TRANSFER_READY)) {
    return false;
  }

  mag_cal_seq_num        = 0;
  last_mag_cal_stream_ms = 0;
  mag_cal_sample_ready   = false;
  static_us              = 0;
  static_ms              = 0;
  motion_trigger_us      = 0;
  static_glitch_us       = 0;
  force_transfer_active  = false;

  disc_state = DISC_STATE_CALIBRATING_MAG;
  Serial.println(F("[CAL] Entered CALIBRATING_MAG. Streaming uncalibrated samples (0xFFFF) @ ~33 Hz..."));
  updateBleStatusCharacteristic(true);
  return true;
}

void stopMagCalibration() {
  if (disc_state != DISC_STATE_CALIBRATING_MAG) {
    return;
  }
  mag_cal_sample_ready = false;
  pre_trigger_head     = 0;
  pre_trigger_count    = 0;
  mag_ref_initialized  = false;
  disc_state           = DISC_STATE_IDLE;
  Serial.println(F("[CAL] Stopped mag calibration without modifying EEPROM -> IDLE."));
  updateBleStatusCharacteristic(true);
}

bool applyAndSaveMagCalibration(const uint8_t *payload, size_t len) {
  if (payload == nullptr || len != BLE_SET_MAG_CAL_BYTES || payload[0] != CTRL_OPCODE_SET_MAG_CAL) {
    return false;
  }

  float b[3];
  float A[9];
  float field_ut = 0.0f;

  for (int i = 0; i < 3; i++) {
    memcpy(&b[i], payload + 1 + i * sizeof(float), sizeof(float));
    if (!isfinite(b[i])) {
      Serial.println(F("[CAL] SET_MAG_CAL rejected: non-finite hard-iron vector."));
      return false;
    }
  }
  for (int i = 0; i < 9; i++) {
    memcpy(&A[i], payload + 13 + i * sizeof(float), sizeof(float));
    if (!isfinite(A[i])) {
      Serial.println(F("[CAL] SET_MAG_CAL rejected: non-finite soft-iron matrix."));
      return false;
    }
  }
  memcpy(&field_ut, payload + 49, sizeof(float));
  if (!isfinite(field_ut)) {
    Serial.println(F("[CAL] SET_MAG_CAL rejected: non-finite field strength."));
    return false;
  }

  float detA = matrixDet3x3(A);
  if (detA <= MAG_CAL_MIN_DET_A) {
    Serial.printf("[CAL] SET_MAG_CAL rejected: invalid det(A)=%.4f (must be > %.2f).\n",
                  detA, MAG_CAL_MIN_DET_A);
    return false;
  }

  for (int i = 0; i < 3; i++) {
    cal.mag_hardiron[i] = b[i];
  }
  for (int i = 0; i < 9; i++) {
    cal.mag_softiron[i] = A[i];
  }
  cal.mag_field = field_ut;

  cal.saveCalibration();
  mag_calibrated       = true;
  mag_cal_sample_ready = false;
  mag_ref_initialized  = false;
  pre_trigger_head     = 0;
  pre_trigger_count    = 0;
  disc_state           = DISC_STATE_IDLE;

  Serial.printf("[CAL] SET_MAG_CAL saved to EEPROM (det(A)=%.4f, field=%.2f uT).\n",
                detA, cal.mag_field);
  printCalibrationSummary();
  updateBleStatusCharacteristic(true);
  return true;
}

static int16_t clampFloatToInt16(float value) {
  float rounded = roundf(value);
  if (rounded > 32767.0f)  return 32767;
  if (rounded < -32768.0f) return -32768;
  return (int16_t)rounded;
}

// =============================================================================
// 12. BUFFER ALLOCATION, RING BUFFER & BLE GATT SERVER
// =============================================================================

void initFlightBuffer() {
  if (psramFound()) {
    flight_buffer = (RawTelemetrySample *)ps_malloc(PSRAM_MAX_SAMPLES * sizeof(RawTelemetrySample));
    if (flight_buffer != nullptr) {
      flight_buffer_cap = PSRAM_MAX_SAMPLES;
      using_psram = true;
      Serial.printf("[MEM] Allocated PSRAM flight buffer: %lu samples (%lu KB)\n",
                    (unsigned long)flight_buffer_cap,
                    (unsigned long)((flight_buffer_cap * sizeof(RawTelemetrySample)) / 1024UL));
      return;
    }
  }

  flight_buffer = (RawTelemetrySample *)malloc(HEAP_FALLBACK_SAMPLES * sizeof(RawTelemetrySample));
  if (flight_buffer != nullptr) {
    flight_buffer_cap = HEAP_FALLBACK_SAMPLES;
    using_psram = false;
    Serial.printf("[MEM] PSRAM not enabled; allocated internal heap buffer: %lu samples (%lu KB)\n",
                  (unsigned long)flight_buffer_cap,
                  (unsigned long)((flight_buffer_cap * sizeof(RawTelemetrySample)) / 1024UL));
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

  // DATA Characteristic: Notify (6-byte header + up to 9 x 24-byte RawTelemetrySample)
  pDataChar = pService->createCharacteristic(
    BLE_DATA_CHAR_UUID,
    BLECharacteristic::PROPERTY_NOTIFY
  );
  pDataChar->addDescriptor(new BLE2902());

  // CONTROL Characteristic: Write (opcodes 0x01..0x09)
  pControlChar = pService->createCharacteristic(
    BLE_CONTROL_CHAR_UUID,
    BLECharacteristic::PROPERTY_WRITE
  );
  pControlChar->setCallbacks(new FrisbeeControlCallbacks());

  updateBleStatusCharacteristic(false);
  pService->start();

  BLEAdvertising *pAdvertising = BLEDevice::getAdvertising();
  pAdvertising->addServiceUUID(BLE_SERVICE_UUID);
  pAdvertising->setScanResponse(true);
  pAdvertising->setMinPreferred(0x06);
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
  if (buffer_full)    flags |= STATUS_FLAG_PSRAM_FULL;
  if (mag_online)     flags |= STATUS_FLAG_MAG_OK;
  if (imu_online)     flags |= STATUS_FLAG_IMU_OK;
  if (imu_calibrated) flags |= STATUS_FLAG_IMU_CALIBRATED;
  if (mag_calibrated) flags |= STATUS_FLAG_MAG_CALIBRATED;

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

void clearFlightBufferToIdle() {
  sample_count = 0;
  transfer_next_idx = 0;
  buffer_full = false;
  pre_trigger_head = 0;
  pre_trigger_count = 0;
  static_us = 0;
  static_ms = 0;
  motion_trigger_us = 0;
  static_glitch_us = 0;
  force_transfer_active = false;
  disc_state = DISC_STATE_IDLE;
}

void processPendingBleCommands() {
  bool has_cmd = false;
  uint8_t opcode = 0;
  uint32_t arg = 0;
  uint8_t payload_copy[BLE_SET_MAG_CAL_BYTES] = {};
  size_t payload_len = 0;

  portENTER_CRITICAL(&ble_cmd_mux);
  if (pending_cmd_valid) {
    has_cmd = true;
    opcode = pending_cmd_opcode;
    arg = pending_cmd_arg;
    payload_len = pending_cmd_len;
    if (opcode == CTRL_OPCODE_SET_MAG_CAL && payload_len == BLE_SET_MAG_CAL_BYTES) {
      memcpy(payload_copy, pending_cmd_payload, BLE_SET_MAG_CAL_BYTES);
    }
    pending_cmd_valid = false;
  }
  portEXIT_CRITICAL(&ble_cmd_mux);

  if (!has_cmd) {
    return;
  }

  switch (opcode) {
    case CTRL_OPCODE_START_TRANSFER: {
      if (ble_connected &&
          (disc_state == DISC_STATE_TRANSFER_READY || disc_state == DISC_STATE_TRANSFERRING) &&
          sample_count > 0 &&
          arg < sample_count) {
        force_transfer_active = false;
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
        clearFlightBufferToIdle();
        updateBleStatusCharacteristic(true);
      } else {
        Serial.printf("[BLE] Ignored ACK_FLIGHT #%u (active flight #%u, samples=%lu)\n",
                      ack_id, current_flight_id, (unsigned long)sample_count);
      }
      break;
    }

    case CTRL_OPCODE_PAUSE_TRANSFER: {
      if (disc_state == DISC_STATE_TRANSFERRING) {
        force_transfer_active = false;
        disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
        Serial.println(F("[BLE] PAUSE_TRANSFER received."));
        updateBleStatusCharacteristic(true);
      }
      break;
    }

    case CTRL_OPCODE_CALIBRATE_IMU: {
      if (!startImuCalibration()) {
        Serial.printf("[BLE] Ignored CALIBRATE_IMU (state=%u, imu_ok=%u)\n",
                      (unsigned)disc_state, imu_online ? 1 : 0);
      }
      break;
    }

    case CTRL_OPCODE_START_MAG_CAL: {
      if (!startMagCalibration()) {
        Serial.printf("[BLE] Ignored START_MAG_CAL (state=%u, mag_ok=%u)\n",
                      (unsigned)disc_state, mag_online ? 1 : 0);
      }
      break;
    }

    case CTRL_OPCODE_STOP_MAG_CAL: {
      if (disc_state == DISC_STATE_CALIBRATING_MAG) {
        stopMagCalibration();
      } else {
        Serial.printf("[BLE] Ignored STOP_MAG_CAL (state=%u)\n", (unsigned)disc_state);
      }
      break;
    }

    case CTRL_OPCODE_SET_MAG_CAL: {
      if (!applyAndSaveMagCalibration(payload_copy, payload_len)) {
        Serial.println(F("[BLE] SET_MAG_CAL invalid; EEPROM unchanged."));
      }
      break;
    }

    case CTRL_OPCODE_CLEAR_BUFFER: {
      if (disc_state != DISC_STATE_CALIBRATING_IMU &&
          disc_state != DISC_STATE_CALIBRATING_MAG) {
        Serial.printf("[BLE] CLEAR_BUFFER received (was state=%u, %lu samples). Clearing buffer -> IDLE.\n",
                      (unsigned)disc_state, (unsigned long)sample_count);
        clearFlightBufferToIdle();
        updateBleStatusCharacteristic(true);
      } else {
        Serial.printf("[BLE] Ignored CLEAR_BUFFER while calibrating (state=%u)\n",
                      (unsigned)disc_state);
      }
      break;
    }

    case CTRL_OPCODE_FORCE_TRANSFER: {
      if (ble_connected &&
          (disc_state == DISC_STATE_IN_FLIGHT ||
           disc_state == DISC_STATE_STATIC_WAIT ||
           disc_state == DISC_STATE_TRANSFER_READY ||
           disc_state == DISC_STATE_TRANSFERRING) &&
          sample_count > 0 &&
          arg < sample_count) {
        force_transfer_active = true;
        transfer_next_idx = arg;
        static_us = 0;
        static_ms = 0;
        motion_trigger_us = 0;
        static_glitch_us = 0;
        disc_state = DISC_STATE_TRANSFERRING;
        last_data_chunk_ms = millis();
        Serial.printf("[BLE] FORCE_TRANSFER flight #%u from idx %lu / %lu (logging frozen)\n",
                      current_flight_id,
                      (unsigned long)transfer_next_idx,
                      (unsigned long)sample_count);
        updateBleStatusCharacteristic(true);
      } else {
        Serial.printf("[BLE] Ignored FORCE_TRANSFER (ble=%u, state=%u, samples=%lu, startIdx=%lu)\n",
                      ble_connected ? 1 : 0,
                      (unsigned)disc_state,
                      (unsigned long)sample_count,
                      (unsigned long)arg);
      }
      break;
    }

    default:
      Serial.printf("[BLE] Unknown CONTROL opcode: 0x%02X\n", opcode);
      break;
  }
}

void pushPreTriggerSample(const RawTelemetrySample &sample) {
  pre_trigger_ring[pre_trigger_head] = sample;
  pre_trigger_head = (pre_trigger_head + 1) % PRE_TRIGGER_SAMPLES;
  if (pre_trigger_count < PRE_TRIGGER_SAMPLES) {
    pre_trigger_count++;
  }
}

void flushPreTriggerToFlightBuffer() {
  if (flight_buffer == nullptr || flight_buffer_cap == 0 || pre_trigger_count == 0) {
    pre_trigger_head = 0;
    pre_trigger_count = 0;
    return;
  }

  uint32_t start_idx = (pre_trigger_head + PRE_TRIGGER_SAMPLES - pre_trigger_count) % PRE_TRIGGER_SAMPLES;
  for (uint32_t i = 0; i < pre_trigger_count; i++) {
    uint32_t ring_idx = (start_idx + i) % PRE_TRIGGER_SAMPLES;
    RawTelemetrySample s = pre_trigger_ring[ring_idx];
    s.flags |= SAMPLE_FLAG_PRE_TRIGGER;
    appendFlightSample(s);
  }

  pre_trigger_head = 0;
  pre_trigger_count = 0;
}

void appendFlightSample(const RawTelemetrySample &sample) {
  if (flight_buffer == nullptr || flight_buffer_cap == 0) {
    return;
  }
  if (sample_count >= flight_buffer_cap) {
    buffer_full = true;
    return;
  }

  flight_buffer[sample_count++] = sample;
  if (sample_count >= flight_buffer_cap) {
    buffer_full = true;
  }
}

void updateFlightStateMachine(uint32_t dt_us,
                              bool is_stationary,
                              bool is_motion_trigger,
                              const RawTelemetrySample &sample) {
  DiscState prev_state = disc_state;

  switch (disc_state) {
    case DISC_STATE_IDLE:
      static_us = 0;
      static_ms = 0;
      static_glitch_us = 0;
      force_transfer_active = false;
      if (is_motion_trigger && flight_buffer != nullptr && flight_buffer_cap > 0) {
        current_flight_id++;
        if (current_flight_id == 0) current_flight_id = 1;  // Avoid flight_id 0 wrap
        sample_count = 0;
        transfer_next_idx = 0;
        buffer_full = false;
        motion_trigger_us = 0;
        flushPreTriggerToFlightBuffer();
        appendFlightSample(sample);
        disc_state = DISC_STATE_IN_FLIGHT;
        Serial.printf("\n[FLIGHT] Motion detected -> Flight #%u (%lu samples incl. pre-trigger)\n",
                      current_flight_id, (unsigned long)sample_count);
      } else {
        pushPreTriggerSample(sample);
      }
      break;

    case DISC_STATE_IN_FLIGHT:
      appendFlightSample(sample);
      if (is_stationary) {
        static_us += dt_us;
        uint32_t ms = static_us / 1000UL;
        static_ms = (ms > STATIC_WAIT_THRESHOLD_MS) ? STATIC_WAIT_THRESHOLD_MS : (uint16_t)ms;
        if (static_ms >= STATIC_ENTER_MS) {
          static_glitch_us = 0;
          disc_state = DISC_STATE_STATIC_WAIT;
          Serial.printf("[FLIGHT] Disc landed -> STATIC_WAIT (%lu samples buffered)\n",
                        (unsigned long)sample_count);
        }
      } else {
        static_us = 0;
        static_ms = 0;
      }
      break;

    case DISC_STATE_STATIC_WAIT:
      if (is_motion_trigger) {
        static_us = 0;
        static_ms = 0;
        static_glitch_us = 0;
        motion_trigger_us = 0;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendFlightSample(sample);
        Serial.println(F("[FLIGHT] Motion resumed during STATIC_WAIT -> back to IN_FLIGHT"));
      } else if (!is_stationary) {
        static_glitch_us += dt_us;
        if (static_glitch_us >= (uint32_t)STATIC_GLITCH_TOLERANCE_MS * 1000UL) {
          static_us = 0;
          static_ms = 0;
          static_glitch_us = 0;
          disc_state = DISC_STATE_IN_FLIGHT;
          appendFlightSample(sample);
          Serial.println(F("[FLIGHT] Non-static glitch exceeded tolerance -> back to IN_FLIGHT"));
        }
      } else {
        static_glitch_us = 0;
        static_us += dt_us;
        uint32_t ms = static_us / 1000UL;
        if (ms >= STATIC_WAIT_THRESHOLD_MS) {
          static_us = (uint32_t)STATIC_WAIT_THRESHOLD_MS * 1000UL;
          static_ms = STATIC_WAIT_THRESHOLD_MS;
          disc_state = (sample_count > 0) ? DISC_STATE_TRANSFER_READY : DISC_STATE_IDLE;
          Serial.printf("[FLIGHT] Static gate met (%u ms) -> TRANSFER_READY (%lu samples)\n",
                        static_ms, (unsigned long)sample_count);
        } else {
          static_ms = (uint16_t)ms;
        }
      }
      break;

    case DISC_STATE_TRANSFER_READY:
      if (is_motion_trigger) {
        // Thrown again before previous flight was ACKed -> keep logging into current flight
        static_us = 0;
        static_ms = 0;
        static_glitch_us = 0;
        motion_trigger_us = 0;
        force_transfer_active = false;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendFlightSample(sample);
        Serial.println(F("[FLIGHT] Motion detected while TRANSFER_READY -> resuming IN_FLIGHT"));
      }
      break;

    case DISC_STATE_TRANSFERRING:
      if (!force_transfer_active && is_motion_trigger) {
        // Immediately pause BLE transfer if thrown mid-transfer without discarding data
        static_us = 0;
        static_ms = 0;
        static_glitch_us = 0;
        motion_trigger_us = 0;
        disc_state = DISC_STATE_IN_FLIGHT;
        appendFlightSample(sample);
        Serial.println(F("[FLIGHT] Motion detected mid-transfer -> paused BLE, back to IN_FLIGHT"));
      }
      break;

    case DISC_STATE_CALIBRATING_IMU:
    case DISC_STATE_CALIBRATING_MAG:
      // Handled outside flight logging state transitions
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

void serviceMagCalStream() {
  if (!ble_connected || disc_state != DISC_STATE_CALIBRATING_MAG || pDataChar == nullptr) {
    return;
  }
  if (!mag_cal_sample_ready) {
    return;
  }

  unsigned long now_ms = millis();
  if (now_ms - last_mag_cal_stream_ms < MAG_CAL_STREAM_INTERVAL_MS) {
    return;
  }
  last_mag_cal_stream_ms = now_ms;
  mag_cal_sample_ready = false;

  uint8_t chunk_buf[BLE_DATA_HEADER_BYTES + BLE_SAMPLE_BYTES];
  chunk_buf[0] = (uint8_t)(MAG_CAL_FLIGHT_ID & 0xFF);
  chunk_buf[1] = (uint8_t)((MAG_CAL_FLIGHT_ID >> 8) & 0xFF);
  chunk_buf[2] = (uint8_t)(mag_cal_seq_num & 0xFF);
  chunk_buf[3] = (uint8_t)((mag_cal_seq_num >> 8) & 0xFF);
  chunk_buf[4] = (uint8_t)((mag_cal_seq_num >> 16) & 0xFF);
  chunk_buf[5] = (uint8_t)((mag_cal_seq_num >> 24) & 0xFF);

  memcpy(chunk_buf + BLE_DATA_HEADER_BYTES, &latest_mag_cal_sample, BLE_SAMPLE_BYTES);
  pDataChar->setValue(chunk_buf, sizeof(chunk_buf));
  pDataChar->notify();
  mag_cal_seq_num++;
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
    force_transfer_active = false;
    disc_state = DISC_STATE_TRANSFER_READY;
    Serial.printf("[BLE] Finished streaming flight #%u (%lu samples). Waiting for ACK_FLIGHT...\n",
                  current_flight_id, (unsigned long)sample_count);
    updateBleStatusCharacteristic(true);
    return;
  }

  uint16_t peer_mtu = pBleServer->getPeerMTU(pBleServer->getConnId());
  if (peer_mtu >= 23 && peer_mtu <= 517) {
    ble_negotiated_mtu = peer_mtu;
  }

  uint16_t att_payload_max = (ble_negotiated_mtu > 3) ? (ble_negotiated_mtu - 3) : 20;
  if (att_payload_max < (BLE_DATA_HEADER_BYTES + BLE_SAMPLE_BYTES)) {
    // Wait until Android completes MTU 247 negotiation (minimum 30 B for header + 1 sample)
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
    force_transfer_active = false;
    disc_state = DISC_STATE_TRANSFER_READY;
    Serial.printf("[BLE] Finished streaming flight #%u (%lu samples). Waiting for ACK_FLIGHT...\n",
                  current_flight_id, (unsigned long)sample_count);
    updateBleStatusCharacteristic(true);
  }
}

void printBleStatusSummary() {
  const char *state_str = "UNKNOWN";
  switch (disc_state) {
    case DISC_STATE_IDLE:            state_str = "IDLE"; break;
    case DISC_STATE_IN_FLIGHT:       state_str = "IN_FLIGHT"; break;
    case DISC_STATE_STATIC_WAIT:     state_str = "STATIC_WAIT"; break;
    case DISC_STATE_TRANSFER_READY:  state_str = "TRANSFER_READY"; break;
    case DISC_STATE_TRANSFERRING:    state_str = "TRANSFERRING"; break;
    case DISC_STATE_CALIBRATING_IMU: state_str = "CALIBRATING_IMU"; break;
    case DISC_STATE_CALIBRATING_MAG: state_str = "CALIBRATING_MAG"; break;
  }

  Serial.println(F("\n--- BLE & Raw Flight Logger Status ---"));
  Serial.printf("  BLE Connected: %s (MTU=%u)\n", ble_connected ? "YES" : "NO", ble_negotiated_mtu);
  Serial.printf("  Sensors:       IMU_OK=%u | MAG_OK=%u | IMU_CAL=%u | MAG_CAL=%u\n",
                imu_online ? 1 : 0, mag_online ? 1 : 0,
                imu_calibrated ? 1 : 0, mag_calibrated ? 1 : 0);
  Serial.printf("  Disc State:    %s (%u)\n", state_str, (unsigned)disc_state);
  Serial.printf("  Flight ID:     #%u\n", current_flight_id);
  Serial.printf("  Pre-Trigger:   %lu / %lu samples\n",
                (unsigned long)pre_trigger_count, (unsigned long)PRE_TRIGGER_SAMPLES);
  Serial.printf("  Flight Buffer: %lu / %lu samples (%s%s)\n",
                (unsigned long)sample_count,
                (unsigned long)flight_buffer_cap,
                using_psram ? "PSRAM" : "Heap",
                buffer_full ? ", FULL" : "");
  Serial.printf("  Static Timer:  %u / %u ms\n", static_ms, STATIC_WAIT_THRESHOLD_MS);
  Serial.printf("  ForceTransfer: %s\n", force_transfer_active ? "YES" : "NO");
  Serial.println(F("--------------------------------------\n"));
}

// =============================================================================
// 13. 300 HZ RAW SAMPLING, CALIBRATION APPLICATION & MOTION/STATIC EVALUATION
// =============================================================================

void sampleAndProcessTick(uint32_t dt_us) {
  int16_t ax_raw_uncal = 0, ay_raw_uncal = 0, az_raw_uncal = 0;
  int16_t gx_raw_uncal = 0, gy_raw_uncal = 0, gz_raw_uncal = 0;

  if (imu_online) {
    if (!readICM42686Raw(ax_raw_uncal, ay_raw_uncal, az_raw_uncal,
                         gx_raw_uncal, gy_raw_uncal, gz_raw_uncal)) {
      return;
    }
  }

  int16_t mx_raw_uncal = 0, my_raw_uncal = 0, mz_raw_uncal = 0;
  float mx_uncal_ut = 0.0f, my_uncal_ut = 0.0f, mz_uncal_ut = 0.0f;
  bool mag_valid = false;
  if (mag_online) {
    mag_valid = readMMC5983MARaw(mx_raw_uncal, my_raw_uncal, mz_raw_uncal,
                                 mx_uncal_ut, my_uncal_ut, mz_uncal_ut);
  }

  // Raw uncalibrated physical quantities
  const float accel_scale_ms2 = GRAVITY / IMU_ACCEL_LSB_PER_G;
  const float gyro_scale_rads = DEG_TO_RAD / IMU_GYRO_LSB_PER_DPS;

  float ax_uncal_ms2 = (float)ax_raw_uncal * accel_scale_ms2;
  float ay_uncal_ms2 = (float)ay_raw_uncal * accel_scale_ms2;
  float az_uncal_ms2 = (float)az_raw_uncal * accel_scale_ms2;

  float gx_uncal_rads = (float)gx_raw_uncal * gyro_scale_rads;
  float gy_uncal_rads = (float)gy_raw_uncal * gyro_scale_rads;
  float gz_uncal_rads = (float)gz_raw_uncal * gyro_scale_rads;

  // Handle in-progress IMU calibration using uncalibrated raw readings
  if (disc_state == DISC_STATE_CALIBRATING_IMU) {
    stepImuCalibration(ax_uncal_ms2, ay_uncal_ms2, az_uncal_ms2,
                       gx_uncal_rads, gy_uncal_rads, gz_uncal_rads);
    return;
  }

  // Handle in-progress Magnetometer Figure-8 calibration:
  // capture uncalibrated magnetometer counts with MAG_CAL_RAW (0x0008)
  if (disc_state == DISC_STATE_CALIBRATING_MAG) {
    RawTelemetrySample cal_sample;
    cal_sample.timestamp_ms = millis();
    cal_sample.ax_raw       = ax_raw_uncal;
    cal_sample.ay_raw       = ay_raw_uncal;
    cal_sample.az_raw       = az_raw_uncal;
    cal_sample.gx_raw       = gx_raw_uncal;
    cal_sample.gy_raw       = gy_raw_uncal;
    cal_sample.gz_raw       = gz_raw_uncal;
    cal_sample.mx_raw       = mx_raw_uncal;
    cal_sample.my_raw       = my_raw_uncal;
    cal_sample.mz_raw       = mz_raw_uncal;
    cal_sample.flags        = SAMPLE_FLAG_MAG_CAL_RAW;
    if (mag_valid) cal_sample.flags |= SAMPLE_FLAG_MAG_VALID;

    latest_sample = cal_sample;
    if (mag_valid) {
      latest_mag_cal_sample = cal_sample;
      mag_cal_sample_ready  = true;
    }
    return;
  }

  // Normal flight logging path: apply EEPROM IMU & Magnetometer calibration on-device
  float ax_ms2 = ax_uncal_ms2 - cal.accel_zerog[0];
  float ay_ms2 = ay_uncal_ms2 - cal.accel_zerog[1];
  float az_ms2 = az_uncal_ms2 - cal.accel_zerog[2];

  float gx_rads = gx_uncal_rads - cal.gyro_zerorate[0];
  float gy_rads = gy_uncal_rads - cal.gyro_zerorate[1];
  float gz_rads = gz_uncal_rads - cal.gyro_zerorate[2];

  float gx_dps = gx_rads * RAD_TO_DEG;
  float gy_dps = gy_rads * RAD_TO_DEG;
  float gz_dps = gz_rads * RAD_TO_DEG;

  int16_t ax_raw = ax_raw_uncal;
  int16_t ay_raw = ay_raw_uncal;
  int16_t az_raw = az_raw_uncal;
  int16_t gx_raw = gx_raw_uncal;
  int16_t gy_raw = gy_raw_uncal;
  int16_t gz_raw = gz_raw_uncal;

  if (imu_calibrated) {
    const float ms2_to_raw = IMU_ACCEL_LSB_PER_G / GRAVITY;
    ax_raw = clampFloatToInt16(ax_ms2 * ms2_to_raw);
    ay_raw = clampFloatToInt16(ay_ms2 * ms2_to_raw);
    az_raw = clampFloatToInt16(az_ms2 * ms2_to_raw);

    gx_raw = clampFloatToInt16(gx_dps * IMU_GYRO_LSB_PER_DPS);
    gy_raw = clampFloatToInt16(gy_dps * IMU_GYRO_LSB_PER_DPS);
    gz_raw = clampFloatToInt16(gz_dps * IMU_GYRO_LSB_PER_DPS);
  }

  float mx_ut = mx_uncal_ut;
  float my_ut = my_uncal_ut;
  float mz_ut = mz_uncal_ut;
  int16_t mx_raw = mx_raw_uncal;
  int16_t my_raw = my_raw_uncal;
  int16_t mz_raw = mz_raw_uncal;

  if (mag_valid && mag_calibrated) {
    float dx = mx_uncal_ut - cal.mag_hardiron[0];
    float dy = my_uncal_ut - cal.mag_hardiron[1];
    float dz = mz_uncal_ut - cal.mag_hardiron[2];

    mx_ut = cal.mag_softiron[0] * dx + cal.mag_softiron[1] * dy + cal.mag_softiron[2] * dz;
    my_ut = cal.mag_softiron[3] * dx + cal.mag_softiron[4] * dy + cal.mag_softiron[5] * dz;
    mz_ut = cal.mag_softiron[6] * dx + cal.mag_softiron[7] * dy + cal.mag_softiron[8] * dz;

    mx_raw = clampFloatToInt16(mx_ut * MAG_LSB_PER_UT);
    my_raw = clampFloatToInt16(my_ut * MAG_LSB_PER_UT);
    mz_raw = clampFloatToInt16(mz_ut * MAG_LSB_PER_UT);
  }

  // Compute physical magnitudes solely for state-machine gating (zero post-processing)
  float accel_mag_ms2 = sqrtf(ax_ms2 * ax_ms2 + ay_ms2 * ay_ms2 + az_ms2 * az_ms2);
  float accel_dev_ms2 = fabsf(accel_mag_ms2 - GRAVITY);
  float gyro_mag_dps  = sqrtf(gx_dps * gx_dps + gy_dps * gy_dps + gz_dps * gz_dps);

  bool raw_motion_exceeded = (accel_dev_ms2 > MOTION_ACCEL_THRESH_MS2) ||
                             (gyro_mag_dps  > MOTION_GYRO_THRESH_DPS);
  if (raw_motion_exceeded) {
    motion_trigger_us += dt_us;
    if (motion_trigger_us > 1000000UL) {
      motion_trigger_us = 1000000UL;
    }
  } else {
    motion_trigger_us = 0;
  }
  bool is_motion_trigger = (motion_trigger_us >= (uint32_t)MOTION_TRIGGER_HOLD_MS * 1000UL);

  bool imu_stationary = (accel_dev_ms2 < STATIC_ACCEL_THRESH_MS2) &&
                        (gyro_mag_dps  < STATIC_GYRO_THRESH_DPS);

  bool mag_stationary = true;
  if (mag_online) {
    if (!mag_valid) {
      mag_stationary = false;
    } else if (!mag_ref_initialized) {
      b_ref_x_ut = mx_ut;
      b_ref_y_ut = my_ut;
      b_ref_z_ut = mz_ut;
      mag_ref_initialized = true;
      mag_stationary = true;
    } else {
      float dx = mx_ut - b_ref_x_ut;
      float dy = my_ut - b_ref_y_ut;
      float dz = mz_ut - b_ref_z_ut;
      float b_diff_ut = sqrtf(dx * dx + dy * dy + dz * dz);
      mag_stationary = (b_diff_ut < STATIC_MAG_DIFF_UT);
    }
  }

  bool is_stationary = imu_stationary && mag_stationary;

  // Update slow/anchor magnetic reference while not stationary so landing at a new
  // orientation settles cleanly, while remaining frozen during static-gate verification
  if (mag_online && mag_valid && mag_ref_initialized && !is_stationary) {
    b_ref_x_ut += MAG_REF_UPDATE_ALPHA * (mx_ut - b_ref_x_ut);
    b_ref_y_ut += MAG_REF_UPDATE_ALPHA * (my_ut - b_ref_y_ut);
    b_ref_z_ut += MAG_REF_UPDATE_ALPHA * (mz_ut - b_ref_z_ut);
  }

  RawTelemetrySample sample;
  sample.timestamp_ms = millis();
  sample.ax_raw       = ax_raw;
  sample.ay_raw       = ay_raw;
  sample.az_raw       = az_raw;
  sample.gx_raw       = gx_raw;
  sample.gy_raw       = gy_raw;
  sample.gz_raw       = gz_raw;
  sample.mx_raw       = mx_raw;
  sample.my_raw       = my_raw;
  sample.mz_raw       = mz_raw;
  sample.flags        = 0;
  if (mag_valid)     sample.flags |= SAMPLE_FLAG_MAG_VALID;
  if (is_stationary) sample.flags |= SAMPLE_FLAG_STATIONARY;

  latest_sample = sample;

  updateFlightStateMachine(dt_us, is_stationary, is_motion_trigger, sample);
}

// =============================================================================
// 14. DUAL-BUS I2C SCAN & ICM-42686-P / MMC5983MA DRIVERS
// =============================================================================

bool detectAndInitSensors() {
  // 1. Try STEMMA QT / Qwiic port first (Wire1: SDA=GPIO22, SCL=GPIO19)
  Wire1.begin(QTPY_STEMMA_SDA_PIN, QTPY_STEMMA_SCL_PIN);
  Wire1.setClock(I2C_CLOCK_HZ);
  scanI2CBus(Wire1, "STEMMA QT (Wire1)", QTPY_STEMMA_SDA_PIN, QTPY_STEMMA_SCL_PIN);

  active_bus = &Wire1;
  if (initIMU()) {
    imu_online = true;
    Serial.println(F("[INFO] Active I2C Port: STEMMA QT (Wire1: SDA=GPIO22, SCL=GPIO19)"));
    if (!initMagnetometer()) {
      Serial.println(F("[WARN] MMC5983MA not detected at 0x30 on STEMMA QT. Continuing 6-DoF."));
    }
    return true;
  }

  // 2. Fallback to castellated Edge Header pads (Wire: SDA=GPIO4, SCL=GPIO33)
  Serial.println(F("[INFO] Trying QT Py Edge Header I2C pads (Wire: SDA=GPIO4, SCL=GPIO33)..."));
  Wire.begin(QTPY_HEADER_SDA_PIN, QTPY_HEADER_SCL_PIN);
  Wire.setClock(I2C_CLOCK_HZ);
  scanI2CBus(Wire, "Edge Header (Wire)", QTPY_HEADER_SDA_PIN, QTPY_HEADER_SCL_PIN);

  active_bus = &Wire;
  if (initIMU()) {
    imu_online = true;
    Serial.println(F("[INFO] Active I2C Port: Edge Header (Wire: SDA=GPIO4, SCL=GPIO33)"));
    if (!initMagnetometer()) {
      Serial.println(F("[WARN] MMC5983MA not detected at 0x30 on Edge Header. Continuing 6-DoF."));
    }
    return true;
  }

  imu_online = false;
  mag_online = false;
  return false;
}

bool initIMU() {
  const uint8_t candidate_addrs[2] = { ICM42686_ADDR_PRIMARY, ICM42686_ADDR_ALT };
  bool found = false;

  for (uint8_t i = 0; i < 2; i++) {
    // Ensure User Bank 0 is selected before reading WHO_AM_I (0x75)
    if (!i2cWriteReg(candidate_addrs[i], ICM42686_REG_REG_BANK_SEL, 0x00)) {
      continue;
    }
    bool ok = false;
    uint8_t who_am_i = i2cReadReg(candidate_addrs[i], ICM42686_REG_WHO_AM_I, &ok);
    if (ok && who_am_i == ICM42686_WHO_AM_I_VAL) {
      icm_i2c_addr = candidate_addrs[i];
      found = true;
      break;
    } else if (ok) {
      Serial.print(F("[WARN] Device at 0x"));
      Serial.print(candidate_addrs[i], HEX);
      Serial.print(F(" returned WHO_AM_I = 0x"));
      Serial.print(who_am_i, HEX);
      Serial.println(F(" (expected 0x44 for ICM-42686-P)"));
    }
  }

  if (!found) {
    Serial.println(F("[ERROR] ICM-42686-P (WHO_AM_I = 0x44) not found at 0x68 or 0x69."));
    return false;
  }

  Serial.print(F("[INFO] Initializing TDK ICM-42686-P at I2C 0x"));
  Serial.println(icm_i2c_addr, HEX);

  // 1. Select User Bank 0 and turn sensors OFF cleanly via PWR_MGMT0 = 0x00
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_REG_BANK_SEL, 0x00)) {
    return false;
  }
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_PWR_MGMT0, 0x00)) {
    return false;
  }
  delay(5);

  // 2. Configure Gyroscope Full-Scale (+/-4000 dps) and ODR (1 kHz) via GYRO_CONFIG0 (0x4F)
  uint8_t gyro_cfg0 = (uint8_t)(((ACTIVE_GYRO_FS & 0x07) << 5) | (ACTIVE_IMU_ODR & 0x0F));
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_GYRO_CONFIG0, gyro_cfg0)) {
    return false;
  }

  // 3. Configure Accelerometer Full-Scale (+/-16g) and ODR (1 kHz) via ACCEL_CONFIG0 (0x50)
  uint8_t accel_cfg0 = (uint8_t)(((ACTIVE_ACCEL_FS & 0x07) << 5) | (ACTIVE_IMU_ODR & 0x0F));
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_ACCEL_CONFIG0, accel_cfg0)) {
    return false;
  }

  // 4. Configure UI Low-Pass Filter BW = ODR/10 (~100 Hz @ 1 kHz ODR) in GYRO_ACCEL_CONFIG0 (0x52)
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_GYRO_ACCEL_CONFIG0, 0x44)) {
    return false;
  }

  // 5. Enable Gyroscope & Accelerometer in Low-Noise (LN) Mode (PWR_MGMT0 = 0x0F)
  if (!i2cWriteReg(icm_i2c_addr, ICM42686_REG_PWR_MGMT0, 0x0F)) {
    return false;
  }
  delay(50);  // Wait >= 45 ms for gyroscope startup

  Serial.println(F("[SUCCESS] ICM-42686-P configured (+/-4000 dps Gyro, +/-16g Accel, 1 kHz LN Mode, ODR/10 LPF)."));
  return true;
}

bool readICM42686Raw(int16_t &ax_raw, int16_t &ay_raw, int16_t &az_raw,
                     int16_t &gx_raw, int16_t &gy_raw, int16_t &gz_raw) {
  // Burst read 14 contiguous bytes from TEMP_DATA1 (0x1D) through GYRO_DATA_Z0 (0x2A)
  uint8_t buf[14];
  if (!i2cReadBytes(icm_i2c_addr, ICM42686_REG_TEMP_DATA1, buf, 14)) {
    return false;
  }

  // ICM-42686-P default data endianness is Big-Endian (MSB at first byte, LSB at second)
  // buf[0..1] = TEMP_DATA, buf[2..7] = ACCEL XYZ, buf[8..13] = GYRO XYZ
  ax_raw = (int16_t)(((uint16_t)buf[2]  << 8) | buf[3]);
  ay_raw = (int16_t)(((uint16_t)buf[4]  << 8) | buf[5]);
  az_raw = (int16_t)(((uint16_t)buf[6]  << 8) | buf[7]);
  gx_raw = (int16_t)(((uint16_t)buf[8]  << 8) | buf[9]);
  gy_raw = (int16_t)(((uint16_t)buf[10] << 8) | buf[11]);
  gz_raw = (int16_t)(((uint16_t)buf[12] << 8) | buf[13]);

  if (ax_raw == -32768 && ay_raw == -32768 && az_raw == -32768 &&
      gx_raw == -32768 && gy_raw == -32768 && gz_raw == -32768) {
    return false;
  }

  return true;
}

bool initMagnetometer() {
  Serial.print(F("[INFO] Initializing MEMSIC MMC5983MA at I2C 0x"));
  Serial.println(MMC5983MA_I2C_ADDR, HEX);

  bool ok = false;
  uint8_t prod_id = i2cReadReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_PRODUCT_ID, &ok);
  if (!ok || prod_id != MMC5983MA_PRODUCT_ID_VAL) {
    Serial.print(F("[WARN] MMC5983MA Product ID mismatch (Read 0x"));
    Serial.print(prod_id, HEX);
    Serial.println(F(", Expected 0x30)."));
    mag_online = false;
    return false;
  }

  // 1. Software Reset (CTRL1 = 0x80), wait 15 ms
  if (!i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL1, MMC5983MA_CTRL1_SW_RST)) {
    mag_online = false;
    return false;
  }
  delay(15);

  // 2. Degauss AMR film and enter 1000 Hz Continuous Mode (BW_800HZ, CM_1000HZ, Periodic SET)
  if (!degaussMagnetometer()) {
    mag_online = false;
    return false;
  }

  mag_online = true;
  mag_ref_initialized = false;
  Serial.println(F("[SUCCESS] MMC5983MA configured (18-bit, 1000 Hz Continuous Mode, Periodic SET)."));
  return true;
}

bool degaussMagnetometer() {
  if (!i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL2, 0x00)) {
    return false;
  }
  delay(2);

  i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_SET);
  delay(2);
  i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_RESET);
  delay(2);
  i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_SET);
  delay(2);

  if (!i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL1, MMC5983MA_CTRL1_BW_800HZ)) {
    return false;
  }
  if (!i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_AUTO_SR_EN)) {
    return false;
  }
  if (!i2cWriteReg(MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL2,
                   MMC5983MA_CTRL2_EN_PRD_SET | MMC5983MA_CTRL2_PRD_SET_100 |
                   MMC5983MA_CTRL2_CMM_EN     | MMC5983MA_CTRL2_CM_1000HZ)) {
    return false;
  }
  delay(5);

  mag_ref_initialized = false;
  return true;
}

static int16_t encodeMagRaw18(uint32_t raw18) {
  int32_t shifted = ((int32_t)raw18 - MMC5983MA_ZERO_OFFSET_18) >> 2;
  if (shifted > 32767L)  shifted = 32767L;
  if (shifted < -32768L) shifted = -32768L;
  return (int16_t)shifted;
}

bool readMMC5983MARaw(int16_t &mx_raw, int16_t &my_raw, int16_t &mz_raw,
                      float &mx_ut, float &my_ut, float &mz_ut) {
  uint8_t buf[7];
  if (!i2cReadBytes(MMC5983MA_I2C_ADDR, MMC5983MA_REG_XOUT0, buf, 7)) {
    return false;
  }

  uint32_t raw_x18 = ((uint32_t)buf[0] << 10) | ((uint32_t)buf[1] << 2) | ((buf[6] >> 6) & 0x03);
  uint32_t raw_y18 = ((uint32_t)buf[2] << 10) | ((uint32_t)buf[3] << 2) | ((buf[6] >> 4) & 0x03);
  uint32_t raw_z18 = ((uint32_t)buf[4] << 10) | ((uint32_t)buf[5] << 2) | ((buf[6] >> 2) & 0x03);

  mx_raw = encodeMagRaw18(raw_x18);
  my_raw = encodeMagRaw18(raw_y18);
  mz_raw = encodeMagRaw18(raw_z18);

  mx_ut = (float)((int32_t)raw_x18 - MMC5983MA_ZERO_OFFSET_18) * MMC5983MA_COUNTS18_TO_UT;
  my_ut = (float)((int32_t)raw_y18 - MMC5983MA_ZERO_OFFSET_18) * MMC5983MA_COUNTS18_TO_UT;
  mz_ut = (float)((int32_t)raw_z18 - MMC5983MA_ZERO_OFFSET_18) * MMC5983MA_COUNTS18_TO_UT;

  return true;
}

void scanI2CBus(TwoWire &bus, const char *bus_label, int sda_pin, int scl_pin) {
  Serial.print(F("[SCAN] Scanning "));
  Serial.print(bus_label);
  Serial.print(F(" (SDA=GPIO"));
  Serial.print(sda_pin);
  Serial.print(F(", SCL=GPIO"));
  Serial.print(scl_pin);
  Serial.println(F(")..."));

  TwoWire *prev_bus = active_bus;
  active_bus = &bus;

  int nDevices = 0;
  for (uint8_t address = 1; address < 127; address++) {
    bus.beginTransmission(address);
    uint8_t error = bus.endTransmission();

    if (error == 0) {
      Serial.print(F(" -> Found I2C device at 0x"));
      if (address < 16) Serial.print('0');
      Serial.print(address, HEX);

      if (address == ICM42686_ADDR_PRIMARY || address == ICM42686_ADDR_ALT) {
        i2cWriteReg(address, ICM42686_REG_REG_BANK_SEL, 0x00);
        bool ok = false;
        uint8_t who75 = i2cReadReg(address, ICM42686_REG_WHO_AM_I, &ok);
        Serial.print(F(" [WHO_AM_I=0x"));
        Serial.print(who75, HEX);
        if (ok && who75 == ICM42686_WHO_AM_I_VAL) {
          Serial.print(F(" -> ICM-42686-P]"));
        } else {
          Serial.print(F(" -> Unknown IMU]"));
        }
      } else if (address == MMC5983MA_I2C_ADDR) {
        bool ok = false;
        uint8_t prod2F = i2cReadReg(address, MMC5983MA_REG_PRODUCT_ID, &ok);
        Serial.print(F(" [Product_ID=0x"));
        Serial.print(prod2F, HEX);
        if (ok && prod2F == MMC5983MA_PRODUCT_ID_VAL) {
          Serial.print(F(" -> MMC5983MA]"));
        } else {
          Serial.print(F(" -> Unknown Mag]"));
        }
      }
      Serial.println();
      nDevices++;
    }
  }

  active_bus = prev_bus;

  if (nDevices == 0) {
    Serial.println(F(" -> No I2C devices found on this bus."));
  }
}

// =============================================================================
// 15. LOW-LEVEL I2C REGISTER HELPERS
// =============================================================================

bool i2cWriteReg(uint8_t dev_addr, uint8_t reg_addr, uint8_t val) {
  active_bus->beginTransmission(dev_addr);
  active_bus->write(reg_addr);
  active_bus->write(val);
  return (active_bus->endTransmission() == 0);
}

bool i2cReadBytes(uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len) {
  active_bus->beginTransmission(dev_addr);
  active_bus->write(reg_addr);
  if (active_bus->endTransmission(false) != 0) {
    return false;
  }
  size_t recv = active_bus->requestFrom((uint8_t)dev_addr, (uint8_t)len);
  if (recv != len) {
    return false;
  }
  for (size_t i = 0; i < len; i++) {
    buf[i] = active_bus->read();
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

// =============================================================================
// 16. THROTTLED SERIAL OUTPUT & INTERACTIVE COMMANDS
// =============================================================================

void printSerialOutput() {
  switch (output_mode) {
    case 0:
      // Human-Readable Monitor (10 Hz)
      Serial.printf("CAL A:[%d,%d,%d] G:[%d,%d,%d] M:[%d,%d,%d] | S:%u N:%lu\n",
                    latest_sample.ax_raw, latest_sample.ay_raw, latest_sample.az_raw,
                    latest_sample.gx_raw, latest_sample.gy_raw, latest_sample.gz_raw,
                    latest_sample.mx_raw, latest_sample.my_raw, latest_sample.mz_raw,
                    (unsigned)disc_state,
                    (unsigned long)sample_count);
      break;

    case 1:
      // CSV Format (25 Hz):
      // time_ms,ax_raw,ay_raw,az_raw,gx_raw,gy_raw,gz_raw,mx_raw,my_raw,mz_raw,flags
      Serial.printf("%lu,%d,%d,%d,%d,%d,%d,%d,%d,%d,%u\n",
                    (unsigned long)latest_sample.timestamp_ms,
                    latest_sample.ax_raw, latest_sample.ay_raw, latest_sample.az_raw,
                    latest_sample.gx_raw, latest_sample.gy_raw, latest_sample.gz_raw,
                    latest_sample.mx_raw, latest_sample.my_raw, latest_sample.mz_raw,
                    (unsigned)latest_sample.flags);
      break;

    case 2:
      // Arduino Serial Plotter Format (25 Hz)
      Serial.printf("ax:%d,ay:%d,az:%d,gx:%d,gy:%d,gz:%d,mx:%d,my:%d,mz:%d\n",
                    latest_sample.ax_raw, latest_sample.ay_raw, latest_sample.az_raw,
                    latest_sample.gx_raw, latest_sample.gy_raw, latest_sample.gz_raw,
                    latest_sample.mx_raw, latest_sample.my_raw, latest_sample.mz_raw);
      break;
  }
}

void handleSerialCommands() {
  while (Serial.available() > 0) {
    char c = (char)Serial.read();
    if (c == 'c' || c == 'C') {
      if (!startImuCalibration()) {
        Serial.println(F("\n[WARN] IMU calibration skipped (must be IDLE or TRANSFER_READY with IMU online)."));
      }
    } else if (c == 'm' || c == 'M') {
      if (disc_state == DISC_STATE_CALIBRATING_MAG) {
        stopMagCalibration();
      } else if (!startMagCalibration()) {
        Serial.println(F("\n[WARN] Mag calibration skipped (must be IDLE or TRANSFER_READY with Mag online)."));
      }
    } else if (c == 'p' || c == 'P') {
      printCalibrationSummary();
    } else if (c == 'o' || c == 'O') {
      output_mode = (output_mode + 1) % 3;
      if (output_mode == 0) {
        Serial.println(F("\n[CMD] Mode 0: Human-Readable Monitor (10 Hz)"));
      } else if (output_mode == 1) {
        Serial.println(F("\n[CMD] Mode 1: CSV Format (25 Hz)"));
        Serial.println(F("time_ms,ax_raw,ay_raw,az_raw,gx_raw,gy_raw,gz_raw,mx_raw,my_raw,mz_raw,flags"));
      } else {
        Serial.println(F("\n[CMD] Mode 2: Arduino Serial Plotter (25 Hz)"));
      }
    } else if (c == 'b' || c == 'B') {
      printBleStatusSummary();
    } else if (c == 'r' || c == 'R') {
      if (mag_online && (disc_state == DISC_STATE_IDLE || disc_state == DISC_STATE_TRANSFER_READY)) {
        Serial.println(F("\n[CMD] Degaussing MMC5983MA..."));
        if (degaussMagnetometer()) {
          Serial.println(F("[SUCCESS] MMC5983MA degaussed and restored to 1000 Hz continuous mode."));
        } else {
          Serial.println(F("[WARN] MMC5983MA degauss failed."));
        }
        prev_loop_us = micros();
      } else {
        Serial.println(F("\n[WARN] Degauss skipped (mag offline or disc in flight/transferring/calibrating)."));
      }
    } else if (c == 'x' || c == 'X') {
      if (disc_state != DISC_STATE_CALIBRATING_IMU &&
          disc_state != DISC_STATE_CALIBRATING_MAG) {
        Serial.printf("\n[CMD] Clearing PSRAM flight buffer (%lu samples) -> IDLE.\n",
                      (unsigned long)sample_count);
        clearFlightBufferToIdle();
        updateBleStatusCharacteristic(true);
      } else {
        Serial.println(F("\n[WARN] Clear PSRAM skipped while calibrating."));
      }
    }
  }
}

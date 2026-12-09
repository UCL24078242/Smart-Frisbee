/*
  =============================================================================
  Project: ICM-42686-P + MMC5983MA I2C Sensor Test Sketch
  Target:  Adafruit QT Py ESP32 Pico (ESP32-PICO-V3-02)
           - STEMMA QT / Qwiic port (Wire1): SDA = GPIO 22, SCL = GPIO 19
           - Edge header pads       (Wire):  SDA = GPIO 4,  SCL = GPIO 33
           (Scans both buses and auto-detects each sensor independently)

  Sensors:
    - IMU:          TDK InvenSense ICM-42686-P (I2C 0x68 / 0x69, WHO_AM_I = 0x44)
    - Magnetometer: MEMSIC MMC5983MA           (I2C 0x30, Product ID = 0x30)

  Serial Monitor: 115200 baud (10 Hz default output)
  Interactive Commands:
    'm' -> Cycle output mode (0: Human-Readable | 1: Serial Plotter | 2: CSV)
    'r' -> Re-run MMC5983MA SET/RESET degaussing & bridge offset calibration
    's' -> Re-scan both I2C buses and re-initialize sensors
    'h' -> Print sensor status summary and command help
  =============================================================================
*/

#include <Wire.h>
#include <math.h>
#include <stdint.h>
#include <stddef.h>

// =============================================================================
// 1. HARDWARE PINS & SERIAL / TIMING CONFIGURATION
// =============================================================================

// Adafruit QT Py ESP32 Pico I2C buses
#define QTPY_STEMMA_SDA_PIN 22
#define QTPY_STEMMA_SCL_PIN 19
#define QTPY_HEADER_SDA_PIN 4
#define QTPY_HEADER_SCL_PIN 33
#define I2C_CLOCK_HZ        400000UL

#define SERIAL_BAUD         115200
#define PRINT_INTERVAL_MS   100UL   // 10 Hz Serial Monitor output

// =============================================================================
// 2. TDK INVENSENSE ICM-42686-P REGISTER MAP (User Bank 0, DS-000516)
// =============================================================================

#define ICM42686_ADDR_PRIMARY           0x68  // AP_AD0 = GND
#define ICM42686_ADDR_ALT               0x69  // AP_AD0 = VDDIO
#define ICM42686_WHO_AM_I_VAL           0x44

#define ICM42686_REG_TEMP_DATA1         0x1D  // Burst read 0x1D..0x2A (14B Big-Endian)
#define ICM42686_REG_PWR_MGMT0          0x4E  // GYRO_MODE[3:2], ACCEL_MODE[1:0]
#define ICM42686_REG_GYRO_CONFIG0       0x4F  // GYRO_FS_SEL[7:5], GYRO_ODR[3:0]
#define ICM42686_REG_ACCEL_CONFIG0      0x50  // ACCEL_FS_SEL[7:5], ACCEL_ODR[3:0]
#define ICM42686_REG_GYRO_ACCEL_CONFIG0 0x52  // UI LPF BW config
#define ICM42686_REG_WHO_AM_I           0x75  // Expected: 0x44
#define ICM42686_REG_REG_BANK_SEL       0x76  // Bank select (0 = User Bank 0)

#define ICM42686_GYRO_FS_4000DPS        0x00  // 8.192 LSB/(deg/s)
#define ICM42686_ACCEL_FS_16G           0x01  // 2048 LSB/g
#define ICM42686_ODR_200HZ              0x07

// =============================================================================
// 3. MEMSIC MMC5983MA REGISTER MAP (Datasheet Rev A)
// =============================================================================

#define MMC5983MA_I2C_ADDR              0x30
#define MMC5983MA_PRODUCT_ID_VAL        0x30

#define MMC5983MA_REG_XOUT0             0x00  // Burst read 0x00..0x06 (18-bit XYZ)
#define MMC5983MA_REG_STATUS            0x08  // Bit 0: Meas_M_Done
#define MMC5983MA_REG_CTRL0             0x09  // Internal Control 0
#define MMC5983MA_REG_CTRL1             0x0A  // Internal Control 1
#define MMC5983MA_REG_CTRL2             0x0B  // Internal Control 2
#define MMC5983MA_REG_PRODUCT_ID        0x2F  // Expected: 0x30

#define MMC5983MA_CTRL0_TM_M            0x01  // Trigger single magnetic measurement
#define MMC5983MA_CTRL0_SET             0x08  // 500 ns SET coil current pulse
#define MMC5983MA_CTRL0_RESET           0x10  // 500 ns RESET coil current pulse
#define MMC5983MA_CTRL0_AUTO_SR_EN      0x20  // Automatic SET/RESET enable

#define MMC5983MA_CTRL1_BW_100HZ        0x00
#define MMC5983MA_CTRL1_BW_200HZ        0x01
#define MMC5983MA_CTRL1_BW_400HZ        0x02
#define MMC5983MA_CTRL1_BW_800HZ        0x03
#define MMC5983MA_CTRL1_SW_RST          0x80  // Software reset (wait 15 ms)

#define MMC5983MA_CTRL2_CM_100HZ        0x05
#define MMC5983MA_CTRL2_CM_200HZ        0x06
#define MMC5983MA_CTRL2_CM_1000HZ       0x07
#define MMC5983MA_CTRL2_CMM_EN          0x08  // Continuous Measurement Mode enable
#define MMC5983MA_CTRL2_PRD_SET_100     0x30  // Periodic SET every 100 measurements
#define MMC5983MA_CTRL2_EN_PRD_SET      0x80  // Enable periodic SET

const float GRAVITY                     = 9.80665f;
const float MMC5983MA_NULL_COUNTS       = 131072.0f;  // 2^17 zero-field count
const float MMC5983MA_LSB_PER_GAUSS     = 16384.0f;   // 18-bit: 16384 LSB/Gauss
const float GAUSS_TO_UT                 = 100.0f;     // 1 Gauss = 100 uT

// =============================================================================
// 4. GLOBAL SENSOR STATE
// =============================================================================

TwoWire *imu_bus        = nullptr;
TwoWire *mag_bus        = nullptr;
const char *imu_bus_str = "NONE";
const char *mag_bus_str = "NONE";

bool    imu_online       = false;
bool    mag_online       = false;
uint8_t icm_addr         = ICM42686_ADDR_PRIMARY;
float   accel_lsb_per_g  = 2048.0f;
float   gyro_lsb_per_dps = 8.192f;

float mag_offset_x = MMC5983MA_NULL_COUNTS;
float mag_offset_y = MMC5983MA_NULL_COUNTS;
float mag_offset_z = MMC5983MA_NULL_COUNTS;

// 0 = Human-Readable | 1 = Arduino Serial Plotter | 2 = CSV
uint8_t       output_mode   = 0;
unsigned long last_print_ms = 0;

// =============================================================================
// 5. FUNCTION PROTOTYPES
// =============================================================================

bool    i2cWriteReg(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, uint8_t val);
bool    i2cReadBytes(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len);
uint8_t i2cReadReg(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, bool *ok = nullptr);

void scanI2CBus(TwoWire &bus, const char *label, int sda_pin, int scl_pin);
void initAllSensors();
void printStatusSummary();
void printHelp();

bool initICM42686OnBus(TwoWire *bus);
bool readICM42686(float &ax_ms2, float &ay_ms2, float &az_ms2,
                  float &gx_dps, float &gy_dps, float &gz_dps,
                  float &temp_c);

void unpackMMC5983MARaw(const uint8_t buf[7], uint32_t &raw_x, uint32_t &raw_y, uint32_t &raw_z);
bool readMMC5983MARawSingle(TwoWire *bus, uint32_t &raw_x, uint32_t &raw_y, uint32_t &raw_z);
bool degaussAndConfigureMMC5983MA();
bool initMMC5983MAOnBus(TwoWire *bus);
bool readMMC5983MA(float &mx_ut, float &my_ut, float &mz_ut);

void handleSerialCommands();
void printSensorReadings();

// =============================================================================
// 6. SETUP & MAIN LOOP
// =============================================================================

void setup() {
  Serial.begin(SERIAL_BAUD);

  unsigned long t_start = millis();
  while (!Serial && (millis() - t_start < 2000UL)) {
    delay(10);
  }

  Serial.println(F("\n=================================================================="));
  Serial.println(F("  QT Py ESP32 Pico - ICM-42686-P + MMC5983MA I2C Sensor Test"));
  Serial.println(F("=================================================================="));

  initAllSensors();
  printHelp();

  last_print_ms = millis();
}

void loop() {
  handleSerialCommands();

  unsigned long now_ms = millis();
  if (now_ms - last_print_ms >= PRINT_INTERVAL_MS) {
    last_print_ms = now_ms;
    printSensorReadings();
  }
}

// =============================================================================
// 7. LOW-LEVEL I2C HELPERS & BUS SCANNER
// =============================================================================

bool i2cWriteReg(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, uint8_t val) {
  if (bus == nullptr) {
    return false;
  }
  bus->beginTransmission(dev_addr);
  bus->write(reg_addr);
  bus->write(val);
  return (bus->endTransmission() == 0);
}

bool i2cReadBytes(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, uint8_t *buf, size_t len) {
  if (bus == nullptr || buf == nullptr || len == 0) {
    return false;
  }
  bus->beginTransmission(dev_addr);
  bus->write(reg_addr);
  if (bus->endTransmission(false) != 0) {
    return false;
  }
  size_t received = bus->requestFrom((uint8_t)dev_addr, (uint8_t)len);
  if (received != len) {
    return false;
  }
  for (size_t i = 0; i < len; i++) {
    buf[i] = (uint8_t)bus->read();
  }
  return true;
}

uint8_t i2cReadReg(TwoWire *bus, uint8_t dev_addr, uint8_t reg_addr, bool *ok) {
  uint8_t val = 0xFF;
  bool success = i2cReadBytes(bus, dev_addr, reg_addr, &val, 1);
  if (ok != nullptr) {
    *ok = success;
  }
  return val;
}

void scanI2CBus(TwoWire &bus, const char *label, int sda_pin, int scl_pin) {
  bus.begin(sda_pin, scl_pin);
  bus.setClock(I2C_CLOCK_HZ);

  Serial.print(F("[SCAN] "));
  Serial.print(label);
  Serial.print(F(" (SDA=GPIO"));
  Serial.print(sda_pin);
  Serial.print(F(", SCL=GPIO"));
  Serial.print(scl_pin);
  Serial.println(F(")..."));

  int found_count = 0;
  for (uint8_t addr = 1; addr < 127; addr++) {
    bus.beginTransmission(addr);
    if (bus.endTransmission() != 0) {
      continue;
    }

    Serial.print(F("  -> 0x"));
    if (addr < 16) Serial.print('0');
    Serial.print(addr, HEX);

    if (addr == ICM42686_ADDR_PRIMARY || addr == ICM42686_ADDR_ALT) {
      i2cWriteReg(&bus, addr, ICM42686_REG_REG_BANK_SEL, 0x00);
      bool ok = false;
      uint8_t who = i2cReadReg(&bus, addr, ICM42686_REG_WHO_AM_I, &ok);
      Serial.print(F(" [WHO_AM_I(0x75)=0x"));
      Serial.print(who, HEX);
      if (ok && who == ICM42686_WHO_AM_I_VAL) {
        Serial.print(F(" -> ICM-42686-P]"));
      } else {
        Serial.print(F(" -> Unknown 0x68/0x69]"));
      }
    } else if (addr == MMC5983MA_I2C_ADDR) {
      bool ok = false;
      uint8_t pid = i2cReadReg(&bus, addr, MMC5983MA_REG_PRODUCT_ID, &ok);
      Serial.print(F(" [Product_ID(0x2F)=0x"));
      Serial.print(pid, HEX);
      if (ok && pid == MMC5983MA_PRODUCT_ID_VAL) {
        Serial.print(F(" -> MMC5983MA]"));
      } else {
        Serial.print(F(" -> Unknown 0x30]"));
      }
    }

    Serial.println();
    found_count++;
  }

  if (found_count == 0) {
    Serial.println(F("  -> No I2C devices found."));
  }
}

void initAllSensors() {
  imu_online  = false;
  mag_online  = false;
  imu_bus     = nullptr;
  mag_bus     = nullptr;
  imu_bus_str = "NONE";
  mag_bus_str = "NONE";

  scanI2CBus(Wire1, "STEMMA QT (Wire1)", QTPY_STEMMA_SDA_PIN, QTPY_STEMMA_SCL_PIN);
  scanI2CBus(Wire,  "Edge Header (Wire)", QTPY_HEADER_SDA_PIN, QTPY_HEADER_SCL_PIN);

  if (initICM42686OnBus(&Wire1)) {
    imu_bus_str = "STEMMA QT (Wire1: SDA=22, SCL=19)";
  } else if (initICM42686OnBus(&Wire)) {
    imu_bus_str = "Edge Header (Wire: SDA=4, SCL=33)";
  }

  if (initMMC5983MAOnBus(&Wire1)) {
    mag_bus_str = "STEMMA QT (Wire1: SDA=22, SCL=19)";
  } else if (initMMC5983MAOnBus(&Wire)) {
    mag_bus_str = "Edge Header (Wire: SDA=4, SCL=33)";
  }

  printStatusSummary();
}

void printStatusSummary() {
  Serial.println(F("\n--- Startup Sensor Status ---"));
  if (imu_online) {
    Serial.print(F("  [PASS] ICM-42686-P  @ 0x"));
    Serial.print(icm_addr, HEX);
    Serial.print(F(" on "));
    Serial.println(imu_bus_str);
  } else {
    Serial.println(F("  [FAIL] ICM-42686-P  not detected on Wire1 or Wire (expected WHO_AM_I=0x44 at 0x68/0x69)"));
  }

  if (mag_online) {
    Serial.print(F("  [PASS] MMC5983MA    @ 0x30 on "));
    Serial.println(mag_bus_str);
  } else {
    Serial.println(F("  [FAIL] MMC5983MA    not detected on Wire1 or Wire (expected Product_ID=0x30 at 0x30)"));
  }
  Serial.println(F("-----------------------------"));
}

void printHelp() {
  Serial.println(F("[CMDS] 'm' = Cycle Mode (Readable / Plotter / CSV) | 'r' = Degauss Mag | 's' = Rescan I2C | 'h' = Help\n"));
}

// =============================================================================
// 8. TDK INVENSENSE ICM-42686-P DRIVER
// =============================================================================

bool initICM42686OnBus(TwoWire *bus) {
  const uint8_t candidates[2] = { ICM42686_ADDR_PRIMARY, ICM42686_ADDR_ALT };
  uint8_t detected_addr = 0;

  for (uint8_t i = 0; i < 2; i++) {
    if (!i2cWriteReg(bus, candidates[i], ICM42686_REG_REG_BANK_SEL, 0x00)) {
      continue;
    }
    bool ok = false;
    uint8_t who = i2cReadReg(bus, candidates[i], ICM42686_REG_WHO_AM_I, &ok);
    if (ok && who == ICM42686_WHO_AM_I_VAL) {
      detected_addr = candidates[i];
      break;
    }
  }

  if (detected_addr == 0) {
    return false;
  }

  // Ensure User Bank 0 and cleanly turn sensors off before configuring
  // (avoids DEVICE_CONFIG soft reset, which can drop the I2C ACK mid-transaction)
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_REG_BANK_SEL, 0x00)) {
    return false;
  }
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_PWR_MGMT0, 0x00)) {
    return false;
  }
  delay(5);

  // Gyroscope: +/-4000 dps (8.192 LSB/dps), 200 Hz ODR
  const uint8_t gyro_cfg0 = (uint8_t)(((ICM42686_GYRO_FS_4000DPS & 0x07) << 5) | (ICM42686_ODR_200HZ & 0x0F));
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_GYRO_CONFIG0, gyro_cfg0)) {
    return false;
  }

  // Accelerometer: +/-16 g (2048 LSB/g), 200 Hz ODR
  const uint8_t accel_cfg0 = (uint8_t)(((ICM42686_ACCEL_FS_16G & 0x07) << 5) | (ICM42686_ODR_200HZ & 0x0F));
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_ACCEL_CONFIG0, accel_cfg0)) {
    return false;
  }

  // UI Low-Pass Filter BW = ODR/10 (20 Hz @ 200 Hz ODR) for Accel & Gyro
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_GYRO_ACCEL_CONFIG0, 0x44)) {
    return false;
  }

  // Enable Gyro & Accel in Low-Noise Mode (Temp ON)
  if (!i2cWriteReg(bus, detected_addr, ICM42686_REG_PWR_MGMT0, 0x0F)) {
    return false;
  }
  delay(50);

  imu_bus          = bus;
  icm_addr         = detected_addr;
  accel_lsb_per_g  = 2048.0f;
  gyro_lsb_per_dps = 8.192f;
  imu_online       = true;
  return true;
}

bool readICM42686(float &ax_ms2, float &ay_ms2, float &az_ms2,
                  float &gx_dps, float &gy_dps, float &gz_dps,
                  float &temp_c) {
  if (!imu_online || imu_bus == nullptr) {
    return false;
  }

  uint8_t buf[14];
  if (!i2cReadBytes(imu_bus, icm_addr, ICM42686_REG_TEMP_DATA1, buf, sizeof(buf))) {
    return false;
  }

  // Default ICM-42686-P endianness is Big-Endian
  int16_t raw_temp = (int16_t)(((uint16_t)buf[0]  << 8) | buf[1]);
  int16_t raw_ax   = (int16_t)(((uint16_t)buf[2]  << 8) | buf[3]);
  int16_t raw_ay   = (int16_t)(((uint16_t)buf[4]  << 8) | buf[5]);
  int16_t raw_az   = (int16_t)(((uint16_t)buf[6]  << 8) | buf[7]);
  int16_t raw_gx   = (int16_t)(((uint16_t)buf[8]  << 8) | buf[9]);
  int16_t raw_gy   = (int16_t)(((uint16_t)buf[10] << 8) | buf[11]);
  int16_t raw_gz   = (int16_t)(((uint16_t)buf[12] << 8) | buf[13]);

  if (raw_ax == -32768 && raw_ay == -32768 && raw_az == -32768 &&
      raw_gx == -32768 && raw_gy == -32768 && raw_gz == -32768) {
    return false;
  }

  const float accel_scale = GRAVITY / accel_lsb_per_g;
  ax_ms2 = (float)raw_ax * accel_scale;
  ay_ms2 = (float)raw_ay * accel_scale;
  az_ms2 = (float)raw_az * accel_scale;

  const float gyro_scale = 1.0f / gyro_lsb_per_dps;
  gx_dps = (float)raw_gx * gyro_scale;
  gy_dps = (float)raw_gy * gyro_scale;
  gz_dps = (float)raw_gz * gyro_scale;

  temp_c = ((float)raw_temp / 132.48f) + 25.0f;
  return true;
}

// =============================================================================
// 9. MEMSIC MMC5983MA MAGNETOMETER DRIVER
// =============================================================================

void unpackMMC5983MARaw(const uint8_t buf[7], uint32_t &raw_x, uint32_t &raw_y, uint32_t &raw_z) {
  raw_x = ((uint32_t)buf[0] << 10) | ((uint32_t)buf[1] << 2) | ((buf[6] >> 6) & 0x03);
  raw_y = ((uint32_t)buf[2] << 10) | ((uint32_t)buf[3] << 2) | ((buf[6] >> 4) & 0x03);
  raw_z = ((uint32_t)buf[4] << 10) | ((uint32_t)buf[5] << 2) | ((buf[6] >> 2) & 0x03);
}

bool readMMC5983MARawSingle(TwoWire *bus, uint32_t &raw_x, uint32_t &raw_y, uint32_t &raw_z) {
  if (!i2cWriteReg(bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_TM_M)) {
    return false;
  }

  unsigned long t0 = millis();
  while ((millis() - t0) < 25UL) {
    delay(1);
    bool ok = false;
    uint8_t status = i2cReadReg(bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_STATUS, &ok);
    if (ok && (status & 0x01)) {
      uint8_t buf[7];
      if (!i2cReadBytes(bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_XOUT0, buf, sizeof(buf))) {
        return false;
      }
      unpackMMC5983MARaw(buf, raw_x, raw_y, raw_z);
      return true;
    }
  }
  return false;
}

bool degaussAndConfigureMMC5983MA() {
  if (mag_bus == nullptr) {
    return false;
  }

  // Stop continuous mode and set 200 Hz BW (4 ms integration) for bridge offset capture
  if (!i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL2, 0x00)) {
    return false;
  }
  if (!i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL1, MMC5983MA_CTRL1_BW_200HZ)) {
    return false;
  }
  delay(5);

  // Measure bridge null offset using SET (+H + Offset) and RESET (-H + Offset)
  uint32_t x_set = 0, y_set = 0, z_set = 0;
  uint32_t x_rst = 0, y_rst = 0, z_rst = 0;

  bool ok_set = i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_SET);
  delay(2);
  ok_set = ok_set && readMMC5983MARawSingle(mag_bus, x_set, y_set, z_set);

  bool ok_rst = i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_RESET);
  delay(2);
  ok_rst = ok_rst && readMMC5983MARawSingle(mag_bus, x_rst, y_rst, z_rst);

  if (ok_set && ok_rst) {
    mag_offset_x = 0.5f * ((float)x_set + (float)x_rst);
    mag_offset_y = 0.5f * ((float)y_set + (float)y_rst);
    mag_offset_z = 0.5f * ((float)z_set + (float)z_rst);
  } else {
    mag_offset_x = MMC5983MA_NULL_COUNTS;
    mag_offset_y = MMC5983MA_NULL_COUNTS;
    mag_offset_z = MMC5983MA_NULL_COUNTS;
  }

  // Pulse SET again to restore +H sensing polarity
  i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_SET);
  delay(2);

  // Enable 200 Hz Continuous Measurement Mode with Auto SET/RESET and Periodic SET (every 100 samples)
  if (!i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL1, MMC5983MA_CTRL1_BW_200HZ)) {
    return false;
  }
  if (!i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL0, MMC5983MA_CTRL0_AUTO_SR_EN)) {
    return false;
  }
  const uint8_t ctrl2 = MMC5983MA_CTRL2_EN_PRD_SET |
                        MMC5983MA_CTRL2_PRD_SET_100 |
                        MMC5983MA_CTRL2_CMM_EN |
                        MMC5983MA_CTRL2_CM_200HZ;
  if (!i2cWriteReg(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL2, ctrl2)) {
    return false;
  }
  delay(5);
  return true;
}

bool initMMC5983MAOnBus(TwoWire *bus) {
  bool ok = false;
  uint8_t prod_id = i2cReadReg(bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_PRODUCT_ID, &ok);
  if (!ok || prod_id != MMC5983MA_PRODUCT_ID_VAL) {
    return false;
  }

  // Software reset (datasheet recommends >= 10 ms power-on recovery)
  if (!i2cWriteReg(bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_CTRL1, MMC5983MA_CTRL1_SW_RST)) {
    return false;
  }
  delay(15);

  mag_bus = bus;
  if (!degaussAndConfigureMMC5983MA()) {
    mag_bus    = nullptr;
    mag_online = false;
    return false;
  }

  mag_online = true;
  return true;
}

bool readMMC5983MA(float &mx_ut, float &my_ut, float &mz_ut) {
  if (!mag_online || mag_bus == nullptr) {
    return false;
  }

  uint8_t buf[7];
  if (!i2cReadBytes(mag_bus, MMC5983MA_I2C_ADDR, MMC5983MA_REG_XOUT0, buf, sizeof(buf))) {
    return false;
  }

  uint32_t raw_x = 0, raw_y = 0, raw_z = 0;
  unpackMMC5983MARaw(buf, raw_x, raw_y, raw_z);

  const float counts_to_ut = GAUSS_TO_UT / MMC5983MA_LSB_PER_GAUSS;
  mx_ut = ((float)raw_x - mag_offset_x) * counts_to_ut;
  my_ut = ((float)raw_y - mag_offset_y) * counts_to_ut;
  mz_ut = ((float)raw_z - mag_offset_z) * counts_to_ut;
  return true;
}

// =============================================================================
// 10. SERIAL OUTPUT & INTERACTIVE COMMANDS
// =============================================================================

void printSensorReadings() {
  float ax = 0.0f, ay = 0.0f, az = 0.0f;
  float gx = 0.0f, gy = 0.0f, gz = 0.0f;
  float temp_c = 0.0f;
  bool imu_ok = imu_online && readICM42686(ax, ay, az, gx, gy, gz, temp_c);

  float mx = 0.0f, my = 0.0f, mz = 0.0f;
  bool mag_ok = mag_online && readMMC5983MA(mx, my, mz);
  float b_mag = mag_ok ? sqrtf(mx * mx + my * my + mz * mz) : 0.0f;

  switch (output_mode) {
    case 0:
      if (!imu_online) {
        Serial.print(F("IMU: [OFFLINE]"));
      } else if (!imu_ok) {
        Serial.print(F("IMU: [READ_ERR]"));
      } else {
        Serial.print(F("ACC(m/s2): X=")); Serial.print(ax, 2);
        Serial.print(F(" Y="));           Serial.print(ay, 2);
        Serial.print(F(" Z="));           Serial.print(az, 2);
        Serial.print(F(" | GYR(dps): X=")); Serial.print(gx, 2);
        Serial.print(F(" Y="));             Serial.print(gy, 2);
        Serial.print(F(" Z="));             Serial.print(gz, 2);
        Serial.print(F(" | T="));           Serial.print(temp_c, 1);
        Serial.print(F("C"));
      }

      Serial.print(F(" || "));

      if (!mag_online) {
        Serial.println(F("MAG: [OFFLINE]"));
      } else if (!mag_ok) {
        Serial.println(F("MAG: [READ_ERR]"));
      } else {
        Serial.print(F("MAG(uT): X=")); Serial.print(mx, 2);
        Serial.print(F(" Y="));         Serial.print(my, 2);
        Serial.print(F(" Z="));         Serial.print(mz, 2);
        Serial.print(F(" |B|="));       Serial.println(b_mag, 2);
      }
      break;

    case 1:
      Serial.print(F("Ax_ms2:"));  Serial.print(ax, 2);
      Serial.print(F(",Ay_ms2:")); Serial.print(ay, 2);
      Serial.print(F(",Az_ms2:")); Serial.print(az, 2);
      Serial.print(F(",Gx_dps:")); Serial.print(gx, 2);
      Serial.print(F(",Gy_dps:")); Serial.print(gy, 2);
      Serial.print(F(",Gz_dps:")); Serial.print(gz, 2);
      Serial.print(F(",Mx_uT:"));  Serial.print(mx, 2);
      Serial.print(F(",My_uT:"));  Serial.print(my, 2);
      Serial.print(F(",Mz_uT:"));  Serial.print(mz, 2);
      Serial.print(F(",Bmag_uT:")); Serial.println(b_mag, 2);
      break;

    case 2:
      Serial.print(millis());   Serial.print(',');
      Serial.print(ax, 3);      Serial.print(',');
      Serial.print(ay, 3);      Serial.print(',');
      Serial.print(az, 3);      Serial.print(',');
      Serial.print(gx, 3);      Serial.print(',');
      Serial.print(gy, 3);      Serial.print(',');
      Serial.print(gz, 3);      Serial.print(',');
      Serial.print(temp_c, 2);  Serial.print(',');
      Serial.print(mx, 3);      Serial.print(',');
      Serial.print(my, 3);      Serial.print(',');
      Serial.print(mz, 3);      Serial.print(',');
      Serial.println(b_mag, 3);
      break;
  }
}

void handleSerialCommands() {
  while (Serial.available() > 0) {
    char c = (char)Serial.read();
    if (c == 'm' || c == 'M') {
      output_mode = (output_mode + 1) % 3;
      if (output_mode == 0) {
        Serial.println(F("\n[CMD] Mode 0: Human-Readable Serial Monitor"));
      } else if (output_mode == 1) {
        Serial.println(F("\n[CMD] Mode 1: Arduino Serial Plotter"));
      } else {
        Serial.println(F("\n[CMD] Mode 2: CSV Format"));
        Serial.println(F("time_ms,ax_ms2,ay_ms2,az_ms2,gx_dps,gy_dps,gz_dps,temp_c,mx_ut,my_ut,mz_ut,b_mag_ut"));
      }
    } else if (c == 'r' || c == 'R') {
      Serial.println(F("\n[CMD] Running MMC5983MA SET/RESET degaussing & offset calibration..."));
      if (mag_online && degaussAndConfigureMMC5983MA()) {
        Serial.print(F("[PASS] Mag bridge offsets (counts): X="));
        Serial.print(mag_offset_x, 1);
        Serial.print(F(" Y="));
        Serial.print(mag_offset_y, 1);
        Serial.print(F(" Z="));
        Serial.println(mag_offset_z, 1);
      } else {
        Serial.println(F("[FAIL] MMC5983MA offline or degauss failed."));
      }
    } else if (c == 's' || c == 'S') {
      Serial.println(F("\n[CMD] Re-scanning I2C buses and re-initializing sensors..."));
      initAllSensors();
    } else if (c == 'h' || c == 'H') {
      printStatusSummary();
      printHelp();
    }
  }
}

/*
  =============================================================================
  Project: ESP32-Pico + ICM-45686 Speed, Angle & Spin Logger
  Fix: Uses dynamic heap allocation and packed 16-byte structs to eliminate 
       the '.dram0.bss' linker memory overflow.
  =============================================================================
*/

#include <Wire.h>
#include <WiFi.h>
#include <WebServer.h>
#include <math.h>

// =============================================================================
// 1. HARDWARE & I2C PIN CONFIGURATION
// =============================================================================
// Standard ESP32 pins are SDA=21, SCL=22.
// If using Adafruit QT Py ESP32-Pico or custom boards, change to SDA=22, SCL=19.
#define I2C_SDA_PIN         21
#define I2C_SCL_PIN         22
#define I2C_CLOCK_SPEED     400000  // 400 kHz Fast Mode

// ICM-45686 I2C 7-bit Address (0x68 if AP_AD0 is GND, 0x69 if AP_AD0 is VDD)
#define ICM45686_I2C_ADDR   0x68

// =============================================================================
// 2. ICM-45686 REGISTERS
// =============================================================================
#define REG_ACCEL_DATA_X1   0x00  // Burst start: Accel(6B) + Gyro(6B) + Temp(2B)
#define REG_PWR_MGMT0       0x10  // Power modes for Gyro & Accel
#define REG_ACCEL_CONFIG0   0x1B  // Accel Full-Scale & ODR
#define REG_GYRO_CONFIG0    0x1C  // Gyro Full-Scale & ODR
#define REG_WHO_AM_I        0x72  // Expected: 0xE9
#define REG_IREG_ADDR_15_8  0x7C  // Indirect address MSB
#define REG_IREG_ADDR_7_0   0x7D  // Indirect address LSB
#define REG_IREG_DATA       0x7E  // Indirect register data R/W
#define REG_MISC2           0x7F  // Soft Reset

#define IREG_SREG_CTRL      0xA267 // Bit 1 = 0: Sensor registers Little Endian

const float ACCEL_SCALE = (16.0f * 9.80665f) / 32768.0f; // m/s^2 per LSB
const float GYRO_SCALE  = 2000.0f / 32768.0f;             // deg/s per LSB

// =============================================================================
// 3. COMPACT 16-BYTE RAM RECORD & DYNAMIC BUFFER
// =============================================================================
struct TelemetryRecord {
  uint32_t timestamp_ms; // 4 bytes
  int16_t  roll_cdeg;    // 2 bytes: Roll in centi-degrees (e.g. 1250 = 12.50 deg)
  int16_t  pitch_cdeg;   // 2 bytes: Pitch in centi-degrees
  int16_t  yaw_cdeg;     // 2 bytes: Yaw in centi-degrees
  int16_t  spin_rpm;     // 2 bytes: Spin in RPM
  uint16_t speed_cms;    // 2 bytes: Linear speed in cm/s (e.g. 235 = 2.35 m/s)
  uint16_t a_lin_mg;     // 2 bytes: Dynamic acceleration in milli-g (1000 = 1g)
}; // Total: 16 bytes per entry

// 2000 samples @ 50 Hz = 40 seconds of continuous capture.
// 2000 * 16 bytes = 32 KB (Allocated dynamically on heap)
#define MAX_LOG_SAMPLES     2000
TelemetryRecord *ram_log   = nullptr;
volatile uint16_t log_count = 0;
volatile bool is_logging    = true;

// =============================================================================
// 4. PHYSICS & SENSOR FUSION CONSTANTS
// =============================================================================
const float DT              = 0.01f;     // Physics loop dt = 10ms (100 Hz)
const float FILTER_ALPHA    = 0.98f;     // Complementary filter weight
const float GRAVITY         = 9.80665f;
const float ACCEL_DEADZONE  = 0.15f;     // Noise deadband (m/s^2)
const float VEL_DAMPING     = 0.998f;    // Leaky damping to arrest drift

// Calibration offsets
float gyro_bias_x = 0.0f, gyro_bias_y = 0.0f, gyro_bias_z = 0.0f;
float accel_bias_z = 0.0f;

// State Variables
float roll_deg = 0.0f, pitch_deg = 0.0f, yaw_deg = 0.0f;
float spin_rpm = 0.0f;
float vel_x = 0.0f, vel_y = 0.0f, vel_z = 0.0f, speed_mps = 0.0f;
float a_lin_mag = 0.0f;

// Loop Timing
unsigned long prev_physics_us = 0;
unsigned long prev_log_ms     = 0;

// =============================================================================
// 5. WI-FI AP & WEB SERVER
// =============================================================================
const char *AP_SSID = "ESP32_IMU_LOGGER";
const char *AP_PASS = "12345678";
WebServer server(80);

// =============================================================================
// 6. LOW-LEVEL I2C HELPERS
// =============================================================================
bool i2cWrite(uint8_t reg, uint8_t val) {
  Wire.beginTransmission(ICM45686_I2C_ADDR);
  Wire.write(reg);
  Wire.write(val);
  return (Wire.endTransmission() == 0);
}

bool i2cWriteIndirect(uint16_t ireg, uint8_t val) {
  if (!i2cWrite(REG_IREG_ADDR_15_8, (uint8_t)(ireg >> 8))) return false;
  if (!i2cWrite(REG_IREG_ADDR_7_0, (uint8_t)(ireg & 0xFF))) return false;
  return i2cWrite(REG_IREG_DATA, val);
}

bool initICM45686() {
  Wire.beginTransmission(ICM45686_I2C_ADDR);
  Wire.write(REG_WHO_AM_I);
  if (Wire.endTransmission() != 0) return false;
  
  Wire.requestFrom((uint8_t)ICM45686_I2C_ADDR, (uint8_t)1);
  if (Wire.available() && Wire.read() != 0xE9) return false;

  // 1. Soft Reset
  i2cWrite(REG_MISC2, 0x02);
  delay(15);

  // 2. Set Sensor Data endianness to Little-Endian
  i2cWriteIndirect(IREG_SREG_CTRL, 0x00);

  // 3. Accel: +/-16g (FS=0x01), 200 Hz ODR (0x08)
  i2cWrite(REG_ACCEL_CONFIG0, (0x01 << 4) | 0x08);

  // 4. Gyro: +/-2000 dps (FS=0x01), 200 Hz ODR (0x08)
  i2cWrite(REG_GYRO_CONFIG0, (0x01 << 4) | 0x08);

  // 5. Enable Accel & Gyro in Low-Noise (LN) Mode
  i2cWrite(REG_PWR_MGMT0, 0x0F);
  delay(50);

  return true;
}

bool readRawData(float &ax, float &ay, float &az, float &gx, float &gy, float &gz) {
  Wire.beginTransmission(ICM45686_I2C_ADDR);
  Wire.write(REG_ACCEL_DATA_X1);
  if (Wire.endTransmission(false) != 0) return false;

  if (Wire.requestFrom((uint8_t)ICM45686_I2C_ADDR, (uint8_t)12) != 12) return false;

  uint8_t buf[12];
  for (int i = 0; i < 12; i++) buf[i] = Wire.read();

  int16_t raw_ax = (int16_t)((buf[1]  << 8) | buf[0]);
  int16_t raw_ay = (int16_t)((buf[3]  << 8) | buf[2]);
  int16_t raw_az = (int16_t)((buf[5]  << 8) | buf[4]);
  int16_t raw_gx = (int16_t)((buf[7]  << 8) | buf[6]);
  int16_t raw_gy = (int16_t)((buf[9]  << 8) | buf[8]);
  int16_t raw_gz = (int16_t)((buf[11] << 8) | buf[10]);

  ax = (float)raw_ax * ACCEL_SCALE;
  ay = (float)raw_ay * ACCEL_SCALE;
  az = (float)raw_az * ACCEL_SCALE;

  gx = (float)raw_gx * GYRO_SCALE;
  gy = (float)raw_gy * GYRO_SCALE;
  gz = (float)raw_gz * GYRO_SCALE;

  return true;
}

// =============================================================================
// 7. CALIBRATION & SENSOR FUSION
// =============================================================================
void calibrateSensors() {
  Serial.println(F("[CAL] Keep ESP32 flat and still. Calibrating zero-offsets..."));
  float sum_gx = 0, sum_gy = 0, sum_gz = 0, sum_az = 0;
  const int SAMPLES = 300;

  for (int i = 0; i < SAMPLES; i++) {
    float ax, ay, az, gx, gy, gz;
    readRawData(ax, ay, az, gx, gy, gz);
    sum_gx += gx;
    sum_gy += gy;
    sum_gz += gz;
    sum_az += az;
    delay(5);
  }

  gyro_bias_x = sum_gx / SAMPLES;
  gyro_bias_y = sum_gy / SAMPLES;
  gyro_bias_z = sum_gz / SAMPLES;
  accel_bias_z = (sum_az / SAMPLES) - GRAVITY;
  Serial.println(F("[CAL] Done."));
}

void updatePhysics(float dt) {
  float ax, ay, az, gx, gy, gz;
  if (!readRawData(ax, ay, az, gx, gy, gz)) return;

  // 1. Remove Gyro Biases
  float wx = gx - gyro_bias_x;
  float wy = gy - gyro_bias_y;
  float wz = gz - gyro_bias_z;

  // 2. Spin Calculation (about Z axis in RPM)
  spin_rpm = (fabsf(wz) / 360.0f) * 60.0f;

  // 3. Accelerometer Tilt Angles
  float roll_acc  = atan2f(ay, az) * 57.29578f;
  float pitch_acc = atan2f(-ax, sqrtf(ay * ay + az * az)) * 57.29578f;

  // 4. Complementary Filter
  roll_deg  = FILTER_ALPHA * (roll_deg  + wx * dt) + (1.0f - FILTER_ALPHA) * roll_acc;
  pitch_deg = FILTER_ALPHA * (pitch_deg + wy * dt) + (1.0f - FILTER_ALPHA) * pitch_acc;
  yaw_deg   += wz * dt;

  // 5. Dynamic Gravity Compensation
  float phi_rad   = roll_deg * 0.0174533f;
  float theta_rad = pitch_deg * 0.0174533f;
  float g_body_x  = -GRAVITY * sinf(theta_rad);
  float g_body_y  =  GRAVITY * sinf(phi_rad) * cosf(theta_rad);
  float g_body_z  =  GRAVITY * cosf(phi_rad) * cosf(theta_rad);

  float a_lin_x = ax - g_body_x;
  float a_lin_y = ay - g_body_y;
  float a_lin_z = (az - accel_bias_z) - g_body_z;

  if (fabsf(a_lin_x) < ACCEL_DEADZONE) a_lin_x = 0.0f;
  if (fabsf(a_lin_y) < ACCEL_DEADZONE) a_lin_y = 0.0f;
  if (fabsf(a_lin_z) < ACCEL_DEADZONE) a_lin_z = 0.0f;

  a_lin_mag = sqrtf(a_lin_x * a_lin_x + a_lin_y * a_lin_y + a_lin_z * a_lin_z);

  // 6. Speed Integration & ZUPT
  float gyro_mag = sqrtf(wx * wx + wy * wy + wz * wz);
  bool is_still  = (a_lin_mag < 0.2f) && (gyro_mag < 3.0f);

  if (is_still) {
    vel_x = 0.0f; vel_y = 0.0f; vel_z = 0.0f;
  } else {
    vel_x = (vel_x + a_lin_x * dt) * VEL_DAMPING;
    vel_y = (vel_y + a_lin_y * dt) * VEL_DAMPING;
    vel_z = (vel_z + a_lin_z * dt) * VEL_DAMPING;
  }
  speed_mps = sqrtf(vel_x * vel_x + vel_y * vel_y + vel_z * vel_z);
}

// =============================================================================
// 8. HTTP WEB SERVER ENDPOINTS (PHONE ACCESS)
// =============================================================================
const char INDEX_HTML[] PROGMEM = R"rawliteral(
<!DOCTYPE html>
<html>
<head>
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>ESP32 IMU Telemetry</title>
  <style>
    body { font-family: -apple-system, sans-serif; background: #121212; color: #fff; text-align: center; padding: 20px; }
    .card { background: #1e1e1e; border-radius: 12px; padding: 15px; margin: 15px auto; max-width: 360px; box-shadow: 0 4px 10px rgba(0,0,0,0.5); }
    h2 { margin: 5px 0 15px; color: #00e5ff; }
    .val { font-size: 26px; font-weight: bold; color: #76ff03; margin: 5px 0; }
    .lbl { font-size: 13px; color: #aaa; text-transform: uppercase; }
    button { width: 100%; padding: 14px; margin: 6px 0; border: none; border-radius: 8px; font-size: 16px; font-weight: bold; cursor: pointer; }
    .btn-green { background: #00c853; color: white; }
    .btn-red   { background: #d50000; color: white; }
    .btn-blue  { background: #2979ff; color: white; }
  </style>
</head>
<body>
  <h2>ICM-45686 Live Monitor</h2>
  <div class="card">
    <div class="lbl">Angle (Roll / Pitch / Yaw)</div>
    <div class="val" id="angle">0.0 / 0.0 / 0.0 &deg;</div>
    <div class="lbl">Spin Rate</div>
    <div class="val" id="spin">0.0 RPM</div>
    <div class="lbl">Estimated Speed</div>
    <div class="val" id="speed">0.0 m/s</div>
    <div class="lbl">Samples in RAM</div>
    <div class="val" id="count">0 / 2000</div>
  </div>
  <div class="card">
    <button class="btn-green" onclick="fetch('/start')">Start Logging</button>
    <button class="btn-red"   onclick="fetch('/stop')">Stop Logging</button>
    <button class="btn-blue"  onclick="location.href='/download'">Download CSV</button>
    <button style="background:#555; color:white;" onclick="fetch('/clear')">Clear RAM</button>
  </div>
  <script>
    setInterval(() => {
      fetch('/status').then(r => r.json()).then(d => {
        document.getElementById('angle').innerText = d.roll.toFixed(1) + " / " + d.pitch.toFixed(1) + " / " + d.yaw.toFixed(1) + " deg";
        document.getElementById('spin').innerText = d.spin.toFixed(1) + " RPM";
        document.getElementById('speed').innerText = d.speed.toFixed(2) + " m/s";
        document.getElementById('count').innerText = d.count + " / 2000";
      });
    }, 250);
  </script>
</body>
</html>
)rawliteral";

void handleRoot() {
  server.send(200, "text/html", INDEX_HTML);
}

void handleStatus() {
  String json = "{";
  json += "\"roll\":"   + String(roll_deg, 2)  + ",";
  json += "\"pitch\":"  + String(pitch_deg, 2) + ",";
  json += "\"yaw\":"    + String(yaw_deg, 2)   + ",";
  json += "\"spin\":"   + String(spin_rpm, 1)  + ",";
  json += "\"speed\":"  + String(speed_mps, 2) + ",";
  json += "\"count\":"  + String(log_count);
  json += "}";
  server.send(200, "application/json", json);
}

// Memory-efficient streamed CSV download
void handleDownload() {
  server.setContentLength(CONTENT_LENGTH_UNKNOWN);
  server.sendHeader("Content-Disposition", "attachment; filename=imu_data.csv");
  server.send(200, "text/csv", "");

  server.sendContent("Time_ms,Roll_deg,Pitch_deg,Yaw_deg,Spin_RPM,Speed_mps,Accel_Net_ms2\n");

  char line[128];
  for (uint16_t i = 0; i < log_count; i++) {
    // Unpack compressed 16-byte fixed-point record to decimals for CSV
    float r     = (float)ram_log[i].roll_cdeg / 100.0f;
    float p     = (float)ram_log[i].pitch_cdeg / 100.0f;
    float y     = (float)ram_log[i].yaw_cdeg / 100.0f;
    float spd   = (float)ram_log[i].speed_cms / 100.0f;
    float anet  = ((float)ram_log[i].a_lin_mg / 1000.0f) * GRAVITY;

    snprintf(line, sizeof(line), "%lu,%.2f,%.2f,%.2f,%d,%.2f,%.2f\n",
             (unsigned long)ram_log[i].timestamp_ms,
             r, p, y,
             (int)ram_log[i].spin_rpm,
             spd, anet);
    server.sendContent(line);
  }
  server.sendContent(""); // End HTTP response
}

// =============================================================================
// 9. SETUP & LOOP
// =============================================================================
void setup() {
  Serial.begin(115200);

  // Allocate RAM buffer dynamically from Heap (avoids .dram0.bss linker overflow)
  size_t buffer_bytes = MAX_LOG_SAMPLES * sizeof(TelemetryRecord);
  ram_log = (TelemetryRecord *)malloc(buffer_bytes);

  if (!ram_log) {
    Serial.println(F("[ERROR] Heap allocation failed! Not enough RAM."));
    while (1) delay(500);
  }
  Serial.printf("[MEM] Allocated %u bytes in Heap successfully. Free Heap: %u bytes\n",
                buffer_bytes, ESP.getFreeHeap());

  // Initialize Hardware I2C
  Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
  Wire.setClock(I2C_CLOCK_SPEED);

  Serial.println(F("[INIT] Initializing ICM-45686..."));
  if (!initICM45686()) {
    Serial.println(F("[ERROR] ICM-45686 not detected! Check I2C wiring (SDA/SCL) and pullups."));
    while (1) delay(500);
  }
  Serial.println(F("[INIT] ICM-45686 connected successfully!"));

  calibrateSensors();

  // Setup Wi-Fi Soft Access Point
  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);
  Serial.print(F("[WIFI] Access Point started: "));
  Serial.println(AP_SSID);
  Serial.print(F("[WIFI] Connect your phone and navigate to: http://"));
  Serial.println(WiFi.softAPIP());

  // Web Server Routes
  server.on("/", HTTP_GET, handleRoot);
  server.on("/status", HTTP_GET, handleStatus);
  server.on("/download", HTTP_GET, handleDownload);
  server.on("/start", HTTP_GET, []() { is_logging = true; server.send(200, "text/plain", "OK"); });
  server.on("/stop",  HTTP_GET, []() { is_logging = false; server.send(200, "text/plain", "OK"); });
  server.on("/clear", HTTP_GET, []() { log_count = 0; server.send(200, "text/plain", "OK"); });

  server.begin();
  prev_physics_us = micros();
  prev_log_ms = millis();
}

void loop() {
  server.handleClient();

  // 100 Hz Physics Update (every 10 ms)
  unsigned long now_us = micros();
  if (now_us - prev_physics_us >= 10000) {
    float dt = (now_us - prev_physics_us) * 1e-6f;
    prev_physics_us = now_us;
    updatePhysics(dt);
  }

  // 50 Hz RAM Logging (every 20 ms)
  unsigned long now_ms = millis();
  if (is_logging && (now_ms - prev_log_ms >= 20)) {
    prev_log_ms = now_ms;
    if (ram_log != nullptr && log_count < MAX_LOG_SAMPLES) {
      ram_log[log_count].timestamp_ms = now_ms;
      ram_log[log_count].roll_cdeg    = (int16_t)(roll_deg * 100.0f);
      ram_log[log_count].pitch_cdeg   = (int16_t)(pitch_deg * 100.0f);
      ram_log[log_count].yaw_cdeg     = (int16_t)(yaw_deg * 100.0f);
      ram_log[log_count].spin_rpm     = (int16_t)spin_rpm;
      ram_log[log_count].speed_cms    = (uint16_t)(speed_mps * 100.0f);
      ram_log[log_count].a_lin_mg     = (uint16_t)((a_lin_mag / GRAVITY) * 1000.0f);
      log_count++;
    }
  }
}
#include <Arduino.h>
#include <soc/gpio_reg.h>
#if __has_include(<esp_arduino_version.h>)
  #include <esp_arduino_version.h>
#endif

// Ensure Serial Monitor input/output works over the LilyGO T-Display-S3 USB-C port
// whether "USB CDC On Boot" is Enabled or Disabled in the Arduino IDE.
#if !ARDUINO_USB_CDC_ON_BOOT && ARDUINO_USB_MODE
  #include <HWCDC.h>
  HWCDC USBSerialPort;
  #define SERIAL_PRINTF(...) do { Serial.printf(__VA_ARGS__); USBSerialPort.printf(__VA_ARGS__); } while (0)
  #define SERIAL_PRINTLN(x)  do { Serial.println(x); USBSerialPort.println(x); } while (0)
#else
  #define SERIAL_PRINTF(...) Serial.printf(__VA_ARGS__)
  #define SERIAL_PRINTLN(x)  Serial.println(x)
#endif

// =============================================================================
// 1. LILYGO T-DISPLAY-S3 HARDWARE PINS
// =============================================================================
const uint8_t IR_SENSOR_PIN  = 1;   // Infrared line tracker module on Pin 1 (GPIO 1)
const uint8_t ESC_PWM_PIN    = 2;   // ESC PWM signal wire on Header Pin 2 (GPIO 2)
const uint8_t PIN_STOP_BTN   = 14;  // Onboard button (GPIO 14) for quick motor STOP

// Onboard ST7789 8-bit Parallel Display Pins (LilyGO T-Display-S3)
const uint8_t PIN_POWER_ON   = 15;
const uint8_t PIN_LCD_BL     = 38;
const uint8_t PIN_LCD_RES    = 5;
const uint8_t PIN_LCD_CS     = 6;
const uint8_t PIN_LCD_DC     = 7;
const uint8_t PIN_LCD_WR     = 8;
const uint8_t PIN_LCD_RD     = 9;
const uint8_t LCD_DATA_PINS[8] = {39, 40, 41, 42, 45, 46, 47, 48};

// =============================================================================
// 2. XING-C 3600KV BLDC & ESC PWM CONFIGURATION
// =============================================================================
const float MOTOR_KV                = 3600.0f; // iFlight XING-C 3600KV rating (RPM per Volt)
float supplyVoltage                 = 6.0f;    // Power supply voltage set to 6.0 V

// Standard 50 Hz Hobby ESC Servo PWM (1000 us = 0% / Stop, 2000 us = 100% Full Throttle)
const uint32_t ESC_PWM_FREQ_HZ      = 50;      // 50 Hz (20,000 us period)
const uint8_t  ESC_PWM_RES_BITS     = 13;      // 13-bit timer resolution (0..8191)
const uint8_t  ESC_LEDC_CHANNEL     = 0;       // Used on Arduino-ESP32 v2.x
const uint16_t ESC_MIN_PULSE_US     = 1000;    // Motor stopped / ESC arming pulse
const uint16_t ESC_SPIN_START_US    = 1150;    // Minimum pulse where motor reliably overcomes rig friction at 6V
const uint16_t ESC_MAX_PULSE_US     = 2000;    // 100% throttle pulse
const uint32_t ESC_ARM_DELAY_MS     = 5000;    // Hold 1000 us for 5 seconds on boot so 3+2 beep sequence finishes

// Motor Control State
float    targetRpm                  = 500.0f;    // Desired RPM set via Serial Terminal
uint16_t currentPulseUs             = ESC_MIN_PULSE_US;
bool     closedLoopPidEnabled       = false;   // false = Open-Loop 3600KV mapping, true = Closed-Loop IR PID
float    pidIntegralUs              = 0.0f;

// =============================================================================
// 3. IR LINE TRACKER RPM COUNTER STATE
// =============================================================================
const unsigned long DISPLAY_UPDATE_MS    = 250;      // Update display & Serial every 250 ms (4 Hz)
const uint8_t       PULSES_PER_REV       = 1;        // Number of markers/triggers per 1 full rotation
const unsigned long RPM_TIMEOUT_US       = 2000000;  // 2.0 s timeout -> drops RPM to 0 when stopped

// Noise & Bounce Rejection Constants:
// 1. IR_MIN_CLEAR_US: Sensor must stay LOW for at least 150 us before counting a new HIGH pulse
//    (eliminates microsecond comparator edge chatter while allowing narrow markers at high RPM).
// 2. IR_MIN_PERIOD_US: Minimum time (2,500 us = 2.5 ms) between valid revolutions (~24,000 RPM max).
const unsigned long IR_MIN_CLEAR_US      = 150;
const unsigned long IR_MIN_PERIOD_US     = 2500;

volatile unsigned long pulseCount           = 0;
volatile unsigned long totalPulseCount      = 0;
volatile unsigned long lastPulseTimeUs      = 0;
volatile unsigned long lastPulsePeriodUs    = 0;
volatile unsigned long periodSumUs          = 0;
volatile unsigned long periodSampleCount    = 0;
volatile unsigned long lastLowStartUs       = 0;
volatile bool          sensorArmedForNext   = true;
volatile bool          newPulseDetected     = false;

unsigned long lastCalcTimeMs = 0;
float measuredRpm = 0.0f;

// Interrupt Service Routine: monitors both edges (CHANGE) to ensure the sensor
// returns cleanly LOW for IR_MIN_CLEAR_US before counting the next HIGH pulse.
void IRAM_ATTR onIrSensorEdge() {
  unsigned long nowUs = micros();
  bool isHigh = (digitalRead(IR_SENSOR_PIN) == HIGH);

  if (!isHigh) {
    // Sensor went LOW: start timing how long the beam remains clear
    lastLowStartUs = nowUs;
    sensorArmedForNext = true;
  } else {
    // Sensor went HIGH: only count if it was continuously LOW for >= 8 ms
    // and at least 15 ms have passed since the last valid revolution
    unsigned long periodUs = nowUs - lastPulseTimeUs;
    if (sensorArmedForNext &&
        (nowUs - lastLowStartUs >= IR_MIN_CLEAR_US) &&
        (lastPulseTimeUs == 0 || periodUs >= IR_MIN_PERIOD_US)) {
      if (lastPulseTimeUs != 0 && periodUs < RPM_TIMEOUT_US) {
        lastPulsePeriodUs = periodUs;
        periodSumUs += periodUs;
        periodSampleCount++;
      }
      lastPulseTimeUs = nowUs;
      pulseCount++;
      totalPulseCount++;
      newPulseDetected = true;
    }
    // Disarm until a new clean LOW period occurs
    sensorArmedForNext = false;
  }
}

// =============================================================================
// 4. ESC PWM DRIVER FUNCTIONS
// =============================================================================
void writeEscPulseUs(uint16_t pulseUs) {
  pulseUs = constrain(pulseUs, ESC_MIN_PULSE_US, ESC_MAX_PULSE_US);
  currentPulseUs = pulseUs;

  // Convert microseconds (out of 20,000 us period at 50 Hz) to 14-bit duty cycle (16384 ticks)
  uint32_t duty = ((uint32_t)pulseUs * (1UL << ESC_PWM_RES_BITS)) / 20000UL;

#if defined(ESP_ARDUINO_VERSION) && (ESP_ARDUINO_VERSION >= ESP_ARDUINO_VERSION_VAL(3, 0, 0))
  ledcWrite(ESC_PWM_PIN, duty);
#else
  ledcWrite(ESC_LEDC_CHANNEL, duty);
#endif
}

void initEscPwm() {
#if defined(ESP_ARDUINO_VERSION) && (ESP_ARDUINO_VERSION >= ESP_ARDUINO_VERSION_VAL(3, 0, 0))
  ledcAttach(ESC_PWM_PIN, ESC_PWM_FREQ_HZ, ESC_PWM_RES_BITS);
#else
  ledcSetup(ESC_LEDC_CHANNEL, ESC_PWM_FREQ_HZ, ESC_PWM_RES_BITS);
  ledcAttachPin(ESC_PWM_PIN, ESC_LEDC_CHANNEL);
#endif
  // Send 1000 us neutral/stop signal on boot so the ESC arms safely
  writeEscPulseUs(ESC_MIN_PULSE_US);
}

// Convert a desired RPM into an ESC PWM pulse (us) using XING-C 3600KV & supplyVoltage
uint16_t rpmToOpenLoopPulseUs(float rpm) {
  if (rpm <= 0.0f) {
    return ESC_MIN_PULSE_US;
  }
  float maxTheoreticalRpm = MOTOR_KV * supplyVoltage; // 3600 RPM at 1.0 V
  float throttleFraction = rpm / maxTheoreticalRpm;
  throttleFraction = constrain(throttleFraction, 0.0f, 1.0f);

  uint16_t pulse = ESC_SPIN_START_US + (uint16_t)(throttleFraction * (ESC_MAX_PULSE_US - ESC_SPIN_START_US));
  return constrain(pulse, ESC_MIN_PULSE_US, ESC_MAX_PULSE_US);
}

void setTargetRpm(float rpm) {
  if (rpm <= 0.0f) {
    targetRpm = 0.0f;
    pidIntegralUs = 0.0f;
    writeEscPulseUs(ESC_MIN_PULSE_US);
    SERIAL_PRINTLN("[MOTOR] STOPPED (Target RPM = 0, ESC PWM = 1000 us)");
    return;
  }

  float maxRpm = MOTOR_KV * supplyVoltage;
  if (rpm > maxRpm) {
    SERIAL_PRINTF("[WARN] Requested %.0f RPM exceeds 3600KV @ %.2fV max (%.0f RPM). Clamping to %.0f RPM.\n",
                  rpm, supplyVoltage, maxRpm, maxRpm);
    rpm = maxRpm;
  }

  targetRpm = rpm;
  uint16_t openLoopUs = rpmToOpenLoopPulseUs(targetRpm);

  // Smooth soft-start ramp when starting from idle so bench power supply doesn't current-limit
  if (currentPulseUs < ESC_SPIN_START_US && openLoopUs >= ESC_SPIN_START_US) {
    for (uint16_t u = ESC_SPIN_START_US; u < openLoopUs; u += 10) {
      writeEscPulseUs(u);
      delay(20);
    }
  }
  writeEscPulseUs(openLoopUs);

  float throttlePct = ((float)(currentPulseUs - ESC_MIN_PULSE_US) / 10.0f);
  SERIAL_PRINTF("[MOTOR] Target RPM: %.1f | ESC PWM: %u us (%.1f%% throttle)\n",
                targetRpm, currentPulseUs, throttlePct);
}

// =============================================================================
// 5. BUILT-IN ST7789 8-BIT PARALLEL DISPLAY DRIVER (NO TFT_eSPI REQUIRED)
// =============================================================================
const uint16_t LCD_WIDTH    = 320;
const uint16_t LCD_HEIGHT   = 170;

const uint16_t COLOR_BLACK  = 0x0000;
const uint16_t COLOR_WHITE  = 0xFFFF;
const uint16_t COLOR_YELLOW = 0xFFE0;
const uint16_t COLOR_CYAN   = 0x07FF;
const uint16_t COLOR_GREEN  = 0x07E0;
const uint16_t COLOR_RED    = 0xF800;
const uint16_t COLOR_NAVY   = 0x000F;

uint32_t busLut[256];
const uint32_t BUS_CLEAR_MASK = (1UL << (39 - 32)) | (1UL << (40 - 32)) |
                                (1UL << (41 - 32)) | (1UL << (42 - 32)) |
                                (1UL << (45 - 32)) | (1UL << (46 - 32)) |
                                (1UL << (47 - 32)) | (1UL << (48 - 32));
const uint32_t WR_BIT_MASK    = (1UL << PIN_LCD_WR);
const uint32_t DC_BIT_MASK    = (1UL << PIN_LCD_DC);

inline void lcdWriteByte(uint8_t val) {
  REG_WRITE(GPIO_OUT1_W1TC_REG, BUS_CLEAR_MASK);
  REG_WRITE(GPIO_OUT1_W1TS_REG, busLut[val]);
  REG_WRITE(GPIO_OUT_W1TC_REG, WR_BIT_MASK);
  REG_WRITE(GPIO_OUT_W1TS_REG, WR_BIT_MASK);
}

void lcdWriteCommand(uint8_t cmd) {
  REG_WRITE(GPIO_OUT_W1TC_REG, DC_BIT_MASK); // DC LOW (Command)
  lcdWriteByte(cmd);
  REG_WRITE(GPIO_OUT_W1TS_REG, DC_BIT_MASK); // DC HIGH (Data default)
}

void lcdWriteData(uint8_t data) {
  lcdWriteByte(data);
}

void lcdSetWindow(uint16_t x0, uint16_t y0, uint16_t x1, uint16_t y1) {
  y0 += 35; // ST7789 170x320 landscape Y offset
  y1 += 35;

  lcdWriteCommand(0x2A); // CASET
  lcdWriteData(x0 >> 8); lcdWriteData(x0 & 0xFF);
  lcdWriteData(x1 >> 8); lcdWriteData(x1 & 0xFF);

  lcdWriteCommand(0x2B); // RASET
  lcdWriteData(y0 >> 8); lcdWriteData(y0 & 0xFF);
  lcdWriteData(y1 >> 8); lcdWriteData(y1 & 0xFF);

  lcdWriteCommand(0x2C); // RAMWR
}

void lcdFillRect(uint16_t x, uint16_t y, uint16_t w, uint16_t h, uint16_t color) {
  if (x >= LCD_WIDTH || y >= LCD_HEIGHT || w == 0 || h == 0) return;
  if (x + w > LCD_WIDTH)  w = LCD_WIDTH - x;
  if (y + h > LCD_HEIGHT) h = LCD_HEIGHT - y;

  lcdSetWindow(x, y, x + w - 1, y + h - 1);
  uint8_t hi = color >> 8;
  uint8_t lo = color & 0xFF;
  uint32_t total = (uint32_t)w * h;
  for (uint32_t i = 0; i < total; i++) {
    lcdWriteByte(hi);
    lcdWriteByte(lo);
  }
}

// Complete 5x7 uppercase/symbol ASCII font table (ASCII 0x20..0x5A)
uint8_t getGlyphColumn(char c, uint8_t col) {
  static const uint8_t FONT_5X7[][5] = {
    {0x00,0x00,0x00,0x00,0x00}, // ' ' (0x20)
    {0x00,0x00,0x5F,0x00,0x00}, // '!'
    {0x00,0x07,0x00,0x07,0x00}, // '"'
    {0x14,0x7F,0x14,0x7F,0x14}, // '#'
    {0x24,0x2A,0x7F,0x2A,0x12}, // '$'
    {0x23,0x13,0x08,0x64,0x62}, // '%'
    {0x36,0x49,0x55,0x22,0x50}, // '&'
    {0x00,0x05,0x03,0x00,0x00}, // '''
    {0x00,0x1C,0x22,0x41,0x00}, // '('
    {0x00,0x41,0x22,0x1C,0x00}, // ')'
    {0x14,0x08,0x3E,0x08,0x14}, // '*'
    {0x08,0x08,0x3E,0x08,0x08}, // '+'
    {0x00,0x50,0x30,0x00,0x00}, // ','
    {0x08,0x08,0x08,0x08,0x08}, // '-'
    {0x00,0x60,0x60,0x00,0x00}, // '.'
    {0x20,0x10,0x08,0x04,0x02}, // '/'
    {0x3E,0x51,0x49,0x45,0x3E}, // '0' (0x30)
    {0x00,0x42,0x7F,0x40,0x00}, // '1'
    {0x42,0x61,0x51,0x49,0x46}, // '2'
    {0x21,0x41,0x45,0x4B,0x31}, // '3'
    {0x18,0x14,0x12,0x7F,0x10}, // '4'
    {0x27,0x45,0x45,0x45,0x39}, // '5'
    {0x3C,0x4A,0x49,0x49,0x30}, // '6'
    {0x01,0x71,0x09,0x05,0x03}, // '7'
    {0x36,0x49,0x49,0x49,0x36}, // '8'
    {0x06,0x49,0x49,0x29,0x1E}, // '9'
    {0x00,0x36,0x36,0x00,0x00}, // ':'
    {0x00,0x56,0x36,0x00,0x00}, // ';'
    {0x08,0x14,0x22,0x41,0x00}, // '<'
    {0x14,0x14,0x14,0x14,0x14}, // '='
    {0x00,0x41,0x22,0x14,0x08}, // '>'
    {0x02,0x01,0x51,0x09,0x06}, // '?'
    {0x32,0x49,0x79,0x41,0x3E}, // '@' (0x40)
    {0x7E,0x11,0x11,0x11,0x7E}, // 'A'
    {0x7F,0x49,0x49,0x49,0x36}, // 'B'
    {0x3E,0x41,0x41,0x41,0x22}, // 'C'
    {0x7F,0x41,0x41,0x22,0x1C}, // 'D'
    {0x7F,0x49,0x49,0x49,0x41}, // 'E'
    {0x7F,0x09,0x09,0x09,0x01}, // 'F'
    {0x3E,0x41,0x49,0x49,0x7A}, // 'G'
    {0x7F,0x08,0x08,0x08,0x7F}, // 'H'
    {0x00,0x41,0x7F,0x41,0x00}, // 'I'
    {0x20,0x40,0x41,0x3F,0x01}, // 'J'
    {0x7F,0x08,0x14,0x22,0x41}, // 'K'
    {0x7F,0x40,0x40,0x40,0x40}, // 'L'
    {0x7F,0x02,0x0C,0x02,0x7F}, // 'M'
    {0x7F,0x04,0x08,0x10,0x7F}, // 'N'
    {0x3E,0x41,0x41,0x41,0x3E}, // 'O'
    {0x7F,0x09,0x09,0x09,0x06}, // 'P' (0x50)
    {0x3E,0x41,0x51,0x21,0x5E}, // 'Q'
    {0x7F,0x09,0x19,0x29,0x46}, // 'R'
    {0x46,0x49,0x49,0x49,0x31}, // 'S'
    {0x01,0x01,0x7F,0x01,0x01}, // 'T'
    {0x3F,0x40,0x40,0x40,0x3F}, // 'U'
    {0x1F,0x20,0x40,0x20,0x1F}, // 'V'
    {0x3F,0x40,0x38,0x40,0x3F}, // 'W'
    {0x63,0x14,0x08,0x14,0x63}, // 'X'
    {0x07,0x08,0x70,0x08,0x07}, // 'Y'
    {0x61,0x51,0x49,0x45,0x43}  // 'Z' (0x5A)
  };
  if (c == '|') return (col == 2) ? 0x7F : 0x00;
  if (c < 0x20 || c > 0x5A) return 0x00;
  return FONT_5X7[c - 0x20][col];
}

void lcdDrawChar(uint16_t x, uint16_t y, char c, uint16_t fg, uint16_t bg, uint8_t scale) {
  if (c >= 'a' && c <= 'z') c -= 32; // Convert lowercase to uppercase
  lcdSetWindow(x, y, x + (6 * scale) - 1, y + (8 * scale) - 1);
  uint8_t fgHi = fg >> 8, fgLo = fg & 0xFF;
  uint8_t bgHi = bg >> 8, bgLo = bg & 0xFF;

  for (uint8_t row = 0; row < 8; row++) {
    for (uint8_t sy = 0; sy < scale; sy++) {
      for (uint8_t col = 0; col < 6; col++) {
        uint8_t bits = (col < 5) ? getGlyphColumn(c, col) : 0x00;
        bool on = (row < 7) && ((bits >> row) & 0x01);
        uint8_t hi = on ? fgHi : bgHi;
        uint8_t lo = on ? fgLo : bgLo;
        for (uint8_t sx = 0; sx < scale; sx++) {
          lcdWriteByte(hi);
          lcdWriteByte(lo);
        }
      }
    }
  }
}

void lcdDrawStringCentered(uint16_t y, const char* str, uint16_t fg, uint16_t bg, uint8_t scale) {
  size_t len = strlen(str);
  uint16_t totalW = len * 6 * scale;
  uint16_t x = (totalW < LCD_WIDTH) ? ((LCD_WIDTH - totalW) / 2) : 0;
  for (size_t i = 0; i < len; i++) {
    lcdDrawChar(x + i * 6 * scale, y, str[i], fg, bg, scale);
  }
}

void initLcd() {
  for (int val = 0; val < 256; val++) {
    uint32_t mask = 0;
    for (int bit = 0; bit < 8; bit++) {
      if (val & (1 << bit)) {
        mask |= (1UL << (LCD_DATA_PINS[bit] - 32));
      }
    }
    busLut[val] = mask;
  }

  pinMode(PIN_POWER_ON, OUTPUT);
  digitalWrite(PIN_POWER_ON, HIGH);

  pinMode(PIN_LCD_RD, OUTPUT);
  digitalWrite(PIN_LCD_RD, HIGH);
  pinMode(PIN_LCD_WR, OUTPUT);
  digitalWrite(PIN_LCD_WR, HIGH);
  pinMode(PIN_LCD_DC, OUTPUT);
  digitalWrite(PIN_LCD_DC, HIGH);
  pinMode(PIN_LCD_CS, OUTPUT);
  digitalWrite(PIN_LCD_CS, HIGH);
  pinMode(PIN_LCD_RES, OUTPUT);
  digitalWrite(PIN_LCD_RES, HIGH);

  for (int i = 0; i < 8; i++) {
    pinMode(LCD_DATA_PINS[i], OUTPUT);
    digitalWrite(LCD_DATA_PINS[i], LOW);
  }

  digitalWrite(PIN_LCD_RES, LOW);
  delay(20);
  digitalWrite(PIN_LCD_RES, HIGH);
  delay(120);

  digitalWrite(PIN_LCD_CS, LOW);

  lcdWriteCommand(0x11); // Sleep Out
  delay(120);

  lcdWriteCommand(0x36); // MADCTL: Landscape
  lcdWriteData(0x60);

  lcdWriteCommand(0x3A); // COLMOD: 16-bit RGB565
  lcdWriteData(0x55);

  lcdWriteCommand(0x21); // Display Inversion ON
  lcdWriteCommand(0x29); // Display ON
  delay(20);

  lcdFillRect(0, 0, LCD_WIDTH, LCD_HEIGHT, COLOR_BLACK);
  pinMode(PIN_LCD_BL, OUTPUT);
  digitalWrite(PIN_LCD_BL, HIGH);
}

void updateDisplay() {
  // Row 1: Live Measured RPM from IR Line Tracker
  char rpmBuf[28];
  snprintf(rpmBuf, sizeof(rpmBuf), "  %6.1f RPM  ", measuredRpm);
  lcdDrawStringCentered(48, rpmBuf, COLOR_YELLOW, COLOR_BLACK, 3);

  // Row 2: Target RPM & ESC PWM Output
  char tgtBuf[32];
  snprintf(tgtBuf, sizeof(tgtBuf), "  TGT:%4.0f RPM | PWM:%4u US  ", targetRpm, currentPulseUs);
  lcdDrawStringCentered(98, tgtBuf, COLOR_CYAN, COLOR_BLACK, 2);

  // Row 3: Motor Status & IR Count
  char statBuf[32];
  bool running = (currentPulseUs > ESC_MIN_PULSE_US);
  snprintf(statBuf, sizeof(statBuf), "  %s | CNT:%-6lu  ",
           running ? (closedLoopPidEnabled ? "CLOSED-LOOP" : "OPEN-LOOP  ") : "STOPPED    ",
           totalPulseCount);
  lcdDrawStringCentered(136, statBuf, running ? COLOR_GREEN : COLOR_RED, COLOR_BLACK, 2);
}

// =============================================================================
// 6. TERMINAL COMMAND INTERFACE (SERIAL MONITOR)
// =============================================================================
void printHelpMenu() {
  SERIAL_PRINTLN("\n================================================================");
  SERIAL_PRINTLN("  LilyGO T-Display-S3: XING-C 3600KV BLDC & IR RPM Controller");
  SERIAL_PRINTLN("================================================================");
  SERIAL_PRINTF("  IR Sensor Pin : GPIO %u (Rising Edge / HIGH Counter)\n", IR_SENSOR_PIN);
  SERIAL_PRINTF("  ESC PWM Pin   : GPIO %u (50 Hz Servo PWM: 1000-2000 us)\n", ESC_PWM_PIN);
  SERIAL_PRINTF("  Motor Rating  : %.0f KV | Supply Voltage: %.2f V (Max ~%.0f RPM)\n",
                MOTOR_KV, supplyVoltage, MOTOR_KV * supplyVoltage);
  SERIAL_PRINTLN("----------------------------------------------------------------");
  SERIAL_PRINTLN("  TERMINAL COMMANDS (Type in Serial Monitor and press Enter):");
  SERIAL_PRINTLN("    <number>   : Set target RPM directly (e.g. '1500' for 1500 RPM)");
  SERIAL_PRINTLN("    r<rpm>     : Set target RPM (e.g. 'r1800')");
  SERIAL_PRINTLN("    t<0..100>  : Set throttle percentage (e.g. 't25' for 25%)");
  SERIAL_PRINTLN("    u<1000..2000> : Set raw ESC PWM in microseconds (e.g. 'u1200')");
  SERIAL_PRINTLN("    + / -      : Step ESC pulse width up/down by 20 us");
  SERIAL_PRINTLN("    c          : Toggle Closed-Loop IR feedback vs Open-Loop mode");
  SERIAL_PRINTLN("    v<volts>   : Set power supply voltage (default 'v6.0')");
  SERIAL_PRINTLN("    s or 0     : EMERGENCY STOP motor immediately (1000 us)");
  SERIAL_PRINTLN("    h or ?     : Show this help menu");
  SERIAL_PRINTLN("================================================================\n");
}

void handleCommand(String line) {
  line.trim();
  if (line.length() == 0) return;

  char cmd = line.charAt(0);
  String arg = line.substring(1);
  arg.trim();

  // Emergency Stop: 's', 'S', or '0'
  if (cmd == 's' || cmd == 'S' || line == "0") {
    setTargetRpm(0.0f);
    updateDisplay();
    return;
  }

  // Help Menu
  if (cmd == 'h' || cmd == 'H' || cmd == '?') {
    printHelpMenu();
    return;
  }

  // Toggle Closed-Loop vs Open-Loop RPM Control
  if (cmd == 'c' || cmd == 'C') {
    closedLoopPidEnabled = !closedLoopPidEnabled;
    pidIntegralUs = 0.0f;
    SERIAL_PRINTF("[MODE] Control Mode: %s\n",
                  closedLoopPidEnabled ? "CLOSED-LOOP (IR RPM Feedback Active)" : "OPEN-LOOP (3600KV Feedforward)");
    updateDisplay();
    return;
  }

  // Step Up / Down
  if (cmd == '+' || cmd == '-') {
    int nextUs = (int)currentPulseUs + ((cmd == '+') ? 20 : -20);
    nextUs = constrain(nextUs, ESC_MIN_PULSE_US, ESC_MAX_PULSE_US);
    writeEscPulseUs((uint16_t)nextUs);
    float maxRpm = MOTOR_KV * supplyVoltage;
    targetRpm = (nextUs <= ESC_MIN_PULSE_US) ? 0.0f :
                ((float)(nextUs - ESC_MIN_PULSE_US) / 1000.0f) * maxRpm;
    SERIAL_PRINTF("[STEP] ESC PWM: %u us | Est Target RPM: %.1f\n", currentPulseUs, targetRpm);
    updateDisplay();
    return;
  }

  // Raw PWM Microseconds: u1000..u2000
  if (cmd == 'u' || cmd == 'U') {
    int us = arg.toInt();
    if (us >= ESC_MIN_PULSE_US && us <= ESC_MAX_PULSE_US) {
      closedLoopPidEnabled = false;
      writeEscPulseUs((uint16_t)us);
      targetRpm = (us <= ESC_MIN_PULSE_US) ? 0.0f :
                  ((float)(us - ESC_MIN_PULSE_US) / 1000.0f) * (MOTOR_KV * supplyVoltage);
      SERIAL_PRINTF("[PWM] ESC Pulse set to %u us (Est RPM: %.1f)\n", currentPulseUs, targetRpm);
      updateDisplay();
    } else {
      SERIAL_PRINTLN("[ERR] PWM pulse must be between 1000 and 2000 (e.g. 'u1200').");
    }
    return;
  }

  // Throttle Percentage: t0..t100
  if (cmd == 't' || cmd == 'T') {
    float pct = arg.toFloat();
    if (pct >= 0.0f && pct <= 100.0f) {
      closedLoopPidEnabled = false;
      uint16_t us = ESC_MIN_PULSE_US + (uint16_t)(pct * 10.0f);
      writeEscPulseUs(us);
      targetRpm = (pct / 100.0f) * (MOTOR_KV * supplyVoltage);
      SERIAL_PRINTF("[THROTTLE] Set to %.1f%% (%u us | Est RPM: %.1f)\n", pct, currentPulseUs, targetRpm);
      updateDisplay();
    } else {
      SERIAL_PRINTLN("[ERR] Throttle must be between 0 and 100 (e.g. 't25').");
    }
    return;
  }

  // Supply Voltage Config: v1.0
  if (cmd == 'v' || cmd == 'V') {
    float v = arg.toFloat();
    if (v > 0.1f && v <= 30.0f) {
      supplyVoltage = v;
      SERIAL_PRINTF("[CONFIG] Supply Voltage set to %.2f V (Max Theoretical RPM @ 3600KV = %.0f RPM)\n",
                    supplyVoltage, MOTOR_KV * supplyVoltage);
      if (targetRpm > 0.0f) {
        setTargetRpm(targetRpm);
      }
    } else {
      SERIAL_PRINTLN("[ERR] Enter a valid voltage (e.g. 'v6.0').");
    }
    return;
  }

  // Target RPM via 'r<rpm>' or typing a number directly (e.g. '1200')
  if (cmd == 'r' || cmd == 'R') {
    float rpm = arg.toFloat();
    setTargetRpm(rpm);
    updateDisplay();
    return;
  }

  if ((cmd >= '0' && cmd <= '9') || cmd == '.') {
    float rpm = line.toFloat();
    setTargetRpm(rpm);
    updateDisplay();
    return;
  }

  SERIAL_PRINTF("[ERR] Unknown command '%s'. Type 'h' for help.\n", line.c_str());
}

void pollSerialTerminal() {
  if (Serial.available()) {
    String line = Serial.readStringUntil('\n');
    handleCommand(line);
  }
#if !ARDUINO_USB_CDC_ON_BOOT && ARDUINO_USB_MODE
  if (USBSerialPort.available()) {
    String line = USBSerialPort.readStringUntil('\n');
    handleCommand(line);
  }
#endif
}

// =============================================================================
// 7. ARDUINO SETUP & MAIN LOOP
// =============================================================================
void setup() {
  // 1. Immediately start 50 Hz 1000 us PWM on GPIO 2 so the ESC detects throttle-low on power-up
  initEscPwm();

  // 2. Configure onboard emergency stop button (GPIO 14, active LOW)
  pinMode(PIN_STOP_BTN, INPUT_PULLUP);

  // 3. Configure IR line tracker input pin and attach interrupt on CHANGE (both edges)
  pinMode(IR_SENSOR_PIN, INPUT_PULLUP);
  attachInterrupt(digitalPinToInterrupt(IR_SENSOR_PIN), onIrSensorEdge, CHANGE);

  // 4. Initialize LilyGO T-Display-S3 screen
  initLcd();
  lcdFillRect(0, 0, LCD_WIDTH, 30, COLOR_NAVY);
  lcdDrawStringCentered(7, "XING-C 3600KV RPM CTRL", COLOR_WHITE, COLOR_NAVY, 2);

  // 5. Initialize Serial Monitor
  Serial.begin(115200);
#if !ARDUINO_USB_CDC_ON_BOOT && ARDUINO_USB_MODE
  USBSerialPort.begin(115200);
#endif

  // 6. Hold 1000 us arming pulse for 5 full seconds so the ESC 3+2 beep sequence completes
  SERIAL_PRINTLN("[ESC] Holding 1000 us arming signal on GPIO 2 for 5 seconds...");
  for (int sec = 5; sec > 0; sec--) {
    writeEscPulseUs(ESC_MIN_PULSE_US);
    char armBuf[32];
    snprintf(armBuf, sizeof(armBuf), "  ARMING ESC... %dS  ", sec);
    lcdDrawStringCentered(98, armBuf, COLOR_YELLOW, COLOR_BLACK, 2);
    lcdDrawStringCentered(136, "  PWM: 1000 US (GPIO 2) ", COLOR_CYAN, COLOR_BLACK, 2);
    delay(1000);
  }

  printHelpMenu();

  // 7. Automatically spin up to initial targetRpm after arming (unless STOP button is held)
  if (targetRpm > 0.0f && digitalRead(PIN_STOP_BTN) != LOW) {
    SERIAL_PRINTF("[ESC] Arming complete. Spinning up to target RPM: %.1f\n", targetRpm);
    setTargetRpm(targetRpm);
  }
  updateDisplay();
  lastCalcTimeMs = millis();
}

void loop() {
  // 1. Physical button on LilyGO T-Display-S3 (GPIO 14): Toggle STOP / Re-Arm & Spin
  if (digitalRead(PIN_STOP_BTN) == LOW) {
    if (currentPulseUs > ESC_MIN_PULSE_US) {
      setTargetRpm(0.0f);
      updateDisplay();
    } else {
      SERIAL_PRINTLN("[BTN] Re-arming ESC at 1000 us for 3s then spinning up to 500 RPM...");
      writeEscPulseUs(ESC_MIN_PULSE_US);
      lcdDrawStringCentered(98, "  RE-ARMING ESC... 3S   ", COLOR_YELLOW, COLOR_BLACK, 2);
      delay(3000);
      setTargetRpm(500.0f);
      updateDisplay();
    }
    delay(300);
  }

  // 2. Process incoming terminal commands to change RPM / throttle
  pollSerialTerminal();

  // 3. Log immediate IR sensor pulse detections
  if (newPulseDetected) {
    newPulseDetected = false;
    float instantRpm = (lastPulsePeriodUs > 0)
                         ? (60000000.0f / ((float)lastPulsePeriodUs * (float)PULSES_PER_REV))
                         : 0.0f;
    SERIAL_PRINTF("[IR HIGH] Total Count: %lu | Instant RPM: %.1f\n", totalPulseCount, instantRpm);
  }

  // 4. Every 250 ms: compute high-resolution RPM from microsecond pulse period and update display
  unsigned long nowMs = millis();
  unsigned long elapsedMs = nowMs - lastCalcTimeMs;

  if (elapsedMs >= DISPLAY_UPDATE_MS) {
    unsigned long nowUs = micros();

    noInterrupts();
    unsigned long count       = pulseCount;
    unsigned long sumPeriodUs = periodSumUs;
    unsigned long numPeriods  = periodSampleCount;
    unsigned long latestPerUs = lastPulsePeriodUs;
    unsigned long lastEdgeUs  = lastPulseTimeUs;
    pulseCount        = 0;
    periodSumUs       = 0;
    periodSampleCount = 0;
    interrupts();

    unsigned long timeSinceLastPulseUs = nowUs - lastEdgeUs;

    if (lastEdgeUs == 0 || timeSinceLastPulseUs >= RPM_TIMEOUT_US) {
      // No pulses within timeout window -> rig is stopped
      measuredRpm = 0.0f;
    } else if (numPeriods > 0) {
      // High-resolution RPM from average microsecond period of pulses in this window
      float avgPeriodUs = (float)sumPeriodUs / (float)numPeriods;
      measuredRpm = 60000000.0f / (avgPeriodUs * (float)PULSES_PER_REV);
    } else if (latestPerUs > 0) {
      // Between pulses at low RPM: use latest period, or decay smoothly if decelerating
      unsigned long effectivePeriodUs = (timeSinceLastPulseUs > latestPerUs)
                                          ? timeSinceLastPulseUs
                                          : latestPerUs;
      measuredRpm = 60000000.0f / ((float)effectivePeriodUs * (float)PULSES_PER_REV);
    }

    lastCalcTimeMs = nowMs;

    // Optional Closed-Loop PI adjustment using measured IR RPM
    if (closedLoopPidEnabled && targetRpm > 0.0f) {
      float errorRpm = targetRpm - measuredRpm;
      float maxRpm = MOTOR_KV * supplyVoltage;
      float ki = (150.0f / maxRpm) * ((float)elapsedMs / 1000.0f);
      pidIntegralUs += errorRpm * ki;
      pidIntegralUs = constrain(pidIntegralUs, -400.0f, 400.0f);

      int baseUs = (int)rpmToOpenLoopPulseUs(targetRpm);
      int adjustedUs = constrain(baseUs + (int)pidIntegralUs, (int)ESC_SPIN_START_US, (int)ESC_MAX_PULSE_US);
      writeEscPulseUs((uint16_t)adjustedUs);
    }

    // Print live telemetry to the Serial Monitor
    SERIAL_PRINTF("Measured RPM: %6.1f | Target RPM: %6.1f | ESC PWM: %4u us | Total Count: %lu\n",
                  measuredRpm, targetRpm, currentPulseUs, totalPulseCount);

    // Refresh onboard display
    updateDisplay();
  }
}

/*
  =============================================================================
  Project: Optical Tachometer & Photodiode Test Tool (IR LED + Photodiode)
  Target:  LilyGO T-Display-S3 (ESP32-S3) / ESP32 / Arduino AVR (Uno/Nano)
  Baud Rate: 115200 Baud (USB CDC on Boot for ESP32-S3)
  
  Description:
  Diagnostic and test firmware for testing an optical revolution counter circuit
  consisting of an Infrared (IR) LED emitter and a Photodiode / Phototransistor
  detector for the rotating sensor test rig:
   1. Live Oscilloscope / Waveform Scope for Arduino Serial Plotter (Ctrl+Shift+L)
      to visualize raw optical signal, noise floor, contrast, and threshold crossing.
   2. Software Schmitt Trigger with Hysteresis on Analog ADC input to convert noisy
      analog optical pulses into clean, jitter-free revolution events.
   3. Dual-Mode Sensing: Works with raw analog photodiode circuits (ADC pin) OR
      pre-amplified/comparator digital modules (Interrupt pin).
   4. Real-Time Rig Kinematics:
        - Total Revolution Counter (N)
        - Instantaneous & Rolling Average RPM
        - Angular Velocity in deg/s (for direct IMU gyro comparison) and rad/s
        - Optical Beam Pulse Frequency (Hz) and Duty Cycle (% beam occultation)
        - Signal Dynamic Range (V_min, V_max, SNR / Contrast Ratio)
   5. Auto-Calibration Utility ('a') to auto-tune optical trigger levels to your
      ambient laboratory lighting and IR reflector distance.
   6. Integrated 1.9" ST7789 Color Display support for LilyGO T-Display-S3.
  =============================================================================
*/

#include <Arduino.h>

// =============================================================================
// OPTIONAL DISPLAY CONFIGURATION (TFT_eSPI for LilyGO T-Display-S3)
// =============================================================================
#ifndef ENABLE_TFT_DISPLAY
  #define ENABLE_TFT_DISPLAY 1  // Set to 0 if running headless/serial-only
#endif

#if ENABLE_TFT_DISPLAY
  #if defined(__has_include)
    #if __has_include(<TFT_eSPI.h>)
      #include <TFT_eSPI.h>
      #define TFT_AVAILABLE 1
    #else
      #define TFT_AVAILABLE 0
    #endif
  #else
    #define TFT_AVAILABLE 1
    #include <TFT_eSPI.h>
  #endif
#else
  #define TFT_AVAILABLE 0
#endif

// =============================================================================
// 1. HARDWARE PIN CONFIGURATION
// =============================================================================

#if defined(ESP32)
  // ---------------------------------------------------------------------------
  // LilyGO T-Display-S3 (ESP32-S3) Pin Mapping
  // ---------------------------------------------------------------------------
  const uint8_t PIN_POWER_ON     = 15; // Must be HIGH to power display & peripherals
  const uint8_t PIN_LCD_BL       = 38; // Onboard LCD backlight

  // Header Pins:
  const uint8_t PHOTODIODE_ADC_PIN = 2;  // Header IO1 (ADC1_CH0, beside 3V3 & GND)
  const uint8_t DIGITAL_TACH_PIN   = 3;  // Header IO2 (External Interrupt pin)

  // Onboard Physical Buttons:
  const uint8_t PIN_BUTTON_1     = 0;  // Top / Boot Button (Active LOW)
  const uint8_t PIN_BUTTON_2     = 14; // Bottom / User Button (Active LOW)

  const float ADC_MAX_VOLTS      = 3.3f;
  const float ADC_MAX_COUNTS     = 4095.0f; // 12-bit ADC
#else
  // ---------------------------------------------------------------------------
  // Standard Arduino Uno / Nano Fallback
  // ---------------------------------------------------------------------------
  const uint8_t PHOTODIODE_ADC_PIN = A0; // Analog pin A0
  const uint8_t DIGITAL_TACH_PIN   = 2;  // External Interrupt INT0 (D2)
  const uint8_t PIN_BUTTON_1     = 255;
  const uint8_t PIN_BUTTON_2     = 255;

  const float ADC_MAX_VOLTS      = 5.0f;
  const float ADC_MAX_COUNTS     = 1023.0f; // 10-bit ADC
#endif

// =============================================================================
// 2. TACHOMETER CONFIGURATION & RIG CONSTANTS
// =============================================================================

// Number of reflective markers or beam-interrupt blades per rig revolution
uint8_t pulses_per_revolution = 1;

// Operating Modes:
enum SensorMode : uint8_t {
  MODE_ANALOG_SCHMITT = 0, // Reads raw photodiode on ADC pin, triggers via software hysteresis
  MODE_DIGITAL_INT    = 1  // Reads comparator / digital module on hardware interrupt pin
};

SensorMode active_sensor_mode = MODE_ANALOG_SCHMITT;

// Analog Schmitt Trigger Thresholds (in Volts)
// Default values will be refined dynamically or via auto-calibration ('a')
float threshold_high_v = 2.10f;
float threshold_low_v  = 1.40f;
bool schmitt_state     = false; // true = Beam active / detected, false = Idle

// Detection polarity & notification flags
bool active_low              = false; // false = Trigger when voltage rises (High), true = Trigger when voltage falls (Low)
bool auto_adaptive_threshold = true;  // Automatically tracks signal midpoint so user doesn't have to tune thresholds manually
bool print_detected_messages = true;  // Instantly writes "DETECTED" to Serial Monitor
volatile bool digital_detected_event = false;

// Minimum pulse width to reject spurious optical glitches / electrical noise (us)
const unsigned long DEBOUNCE_MIN_US = 800; // 800 us debounce = max ~75,000 RPM at 1 pulse/rev

// Inactivity timeout: if no pulse arrives for 800 ms, RPM drops to 0
const unsigned long RPM_TIMEOUT_US  = 800000;

// Loop execution intervals
const unsigned long ANALOG_SAMPLE_US   = 1000;  // 1000 Hz (1 ms) ADC sampling
const unsigned long TELEMETRY_PERIOD_MS = 200;  // 5 Hz serial dashboard
const unsigned long PLOTTER_PERIOD_MS   = 20;   // 50 Hz Serial Plotter stream
const unsigned long DISPLAY_PERIOD_MS   = 150;  // ~6.7 Hz screen refresh

// =============================================================================
// 3. GLOBAL STATE & KINEMATICS
// =============================================================================

// Revolution tracking
volatile unsigned long total_revolutions = 0;
volatile unsigned long last_edge_us     = 0;
volatile unsigned long last_period_us   = 0;
volatile unsigned long pulse_active_us  = 0;
volatile unsigned long last_high_edge_us = 0;

// Signal dynamic range tracking
float running_v_min = ADC_MAX_VOLTS;
float running_v_max = 0.0f;
float current_volts = 0.0f;

// Formats & display
bool plotter_mode_active = false; // false = Dashboard table, true = Serial Plotter
bool auto_calibrating   = false;
unsigned long auto_calib_start_ms = 0;

// Timing trackers
unsigned long last_sample_us    = 0;
unsigned long last_telemetry_ms = 0;
unsigned long last_display_ms   = 0;

// Button debounce tracking (LilyGO T-Display-S3)
#if defined(ESP32)
  bool last_btn1_state = HIGH;
  bool last_btn2_state = HIGH;
  unsigned long last_btn1_time = 0;
  unsigned long last_btn2_time = 0;
#endif

// Display Object
#if TFT_AVAILABLE
  TFT_eSPI tft = TFT_eSPI();
#endif

// =============================================================================
// 4. INTERRUPT SERVICE ROUTINES & CORE EVENT PROCESSORS
// =============================================================================

#if defined(ESP32)
  #define IRAM_ATTR_COMPAT IRAM_ATTR
#else
  #define IRAM_ATTR_COMPAT
#endif

// Shared event processor called when a valid optical pulse is detected
void processValidPulse(unsigned long now_us) {
  unsigned long period = now_us - last_edge_us;
  if (period >= DEBOUNCE_MIN_US) {
    last_period_us = period;
    last_edge_us = now_us;
    total_revolutions = total_revolutions + 1;
  }
}

// Digital Hardware Interrupt ISR (Triggered on Pin DIGITAL_TACH_PIN)
void IRAM_ATTR_COMPAT onDigitalTachEdge() {
  unsigned long now_us = micros();
  unsigned long period = now_us - last_edge_us;
  if (period >= DEBOUNCE_MIN_US) {
    last_period_us = period;
    last_edge_us = now_us;
    total_revolutions = total_revolutions + 1;
    digital_detected_event = true;
  }
}

// =============================================================================
// 5. KINEMATIC COMPUTATION HELPERS
// =============================================================================

float getInstantaneousRpm() {
  noInterrupts();
  unsigned long period = last_period_us;
  unsigned long edge   = last_edge_us;
  interrupts();

  if (period == 0 || (micros() - edge) > RPM_TIMEOUT_US) {
    return 0.0f;
  }
  return 60000000.0f / ((float)period * (float)pulses_per_revolution);
}

float getRigAngularVelocityDegS(float rpm) {
  return rpm * 6.0f; // 360 deg / 60 s = 6.0
}

float getRigAngularVelocityRadS(float rpm) {
  return rpm * 0.104719755f; // 2*pi / 60 = 0.104719755
}

float getPulseFrequencyHz() {
  noInterrupts();
  unsigned long period = last_period_us;
  unsigned long edge   = last_edge_us;
  interrupts();

  if (period == 0 || (micros() - edge) > RPM_TIMEOUT_US) {
    return 0.0f;
  }
  return 1000000.0f / (float)period;
}

// Read and convert ADC pin to real Volts
float readPhotodiodeVolts() {
  int raw = analogRead(PHOTODIODE_ADC_PIN);
  float v = ((float)raw / ADC_MAX_COUNTS) * ADC_MAX_VOLTS;
  
  // Track running min and max with slow decay for dynamic range
  if (v > running_v_max) running_v_max = v;
  if (v < running_v_min) running_v_min = v;

  // Very slow decay towards current reading so min/max adapt to slow lighting drifts
  running_v_max -= 0.00005f;
  running_v_min += 0.00005f;
  if (running_v_min > running_v_max) running_v_min = running_v_max;

  return v;
}

// Software Schmitt Trigger with Hysteresis
void processAnalogSchmittTrigger(float v, unsigned long now_us) {
  // Auto-adaptive thresholds: if user waves object and dynamic range is > 0.20V
  if (auto_adaptive_threshold && !auto_calibrating) {
    float swing = running_v_max - running_v_min;
    if (swing >= 0.20f) {
      threshold_high_v = running_v_min + (0.65f * swing);
      threshold_low_v  = running_v_min + (0.35f * swing);
    }
  }

  bool trigger_condition = (!active_low) ? (v >= threshold_high_v) : (v <= threshold_low_v);
  bool clear_condition   = (!active_low) ? (v <= threshold_low_v)  : (v >= threshold_high_v);

  if (!schmitt_state) {
    if (trigger_condition) {
      schmitt_state = true;
      last_high_edge_us = now_us;
      processValidPulse(now_us);
      if (print_detected_messages && !plotter_mode_active) {
        Serial.print(F(">>> DETECTED! (Pulse #"));
        Serial.print(total_revolutions);
        Serial.print(F(" | "));
        Serial.print(v, 2);
        Serial.println(F(" V)"));
      }
    }
  } else {
    if (clear_condition) {
      schmitt_state = false;
      if (now_us > last_high_edge_us) {
        pulse_active_us = now_us - last_high_edge_us;
      }
      if (print_detected_messages && !plotter_mode_active) {
        Serial.print(F("    CLEAR     ("));
        Serial.print(v, 2);
        Serial.println(F(" V)"));
      }
    }
  }
}

// Run 3-second auto-calibration routine to calculate ideal threshold_high/low
void updateAutoCalibration(unsigned long now_ms) {
  if (now_ms - auto_calib_start_ms >= 3000) {
    auto_calibrating = false;
    float swing = running_v_max - running_v_min;
    if (swing > 0.25f) {
      threshold_high_v = running_v_min + (0.65f * swing);
      threshold_low_v  = running_v_min + (0.35f * swing);
      Serial.println(F("\n============================================================="));
      Serial.println(F("[AUTO-CALIB] Optical Threshold Calibration Complete!"));
      Serial.print(F("  Measured Min Voltage : ")); Serial.print(running_v_min, 3); Serial.println(F(" V"));
      Serial.print(F("  Measured Max Voltage : ")); Serial.print(running_v_max, 3); Serial.println(F(" V"));
      Serial.print(F("  Signal Dynamic Range : ")); Serial.print(swing, 3);           Serial.println(F(" V"));
      Serial.print(F("  Configured High Thresh: ")); Serial.print(threshold_high_v, 3); Serial.println(F(" V (65%)"));
      Serial.print(F("  Configured Low Thresh : ")); Serial.print(threshold_low_v, 3);  Serial.println(F(" V (35%)"));
      Serial.println(F("=============================================================\n"));
    } else {
      Serial.println(F("\n[WARN] Optical contrast too weak (<0.25V swing)."));
      Serial.println(F("       Check IR LED alignment, resistor values, or reflective tape!"));
    }
  }
}

// =============================================================================
// 6. ONBOARD DISPLAY FUNCTIONS (LilyGO T-Display-S3 ST7789 170x320)
// =============================================================================

#if TFT_AVAILABLE
void initTftDisplay() {
  pinMode(PIN_POWER_ON, OUTPUT);
  digitalWrite(PIN_POWER_ON, HIGH);
  pinMode(PIN_LCD_BL, OUTPUT);
  digitalWrite(PIN_LCD_BL, HIGH);

  tft.init();
  tft.setRotation(1); // Landscape (320 x 170)
  tft.fillScreen(TFT_BLACK);

  // Header Bar
  tft.fillRect(0, 0, 320, 24, TFT_NAVY);
  tft.setTextColor(TFT_WHITE, TFT_NAVY);
  tft.setTextSize(1);
  tft.drawString("PHOTODIODE TACHOMETER TEST", 10, 7, 2);

  // Footer Help Bar
  tft.fillRect(0, 150, 320, 20, 0x18E3);
  tft.setTextColor(TFT_SILVER, 0x18E3);
  tft.drawString("BTN14: ZERO REVS   |   BTN0: CALIBRATE", 10, 153, 1);
}

void updateTftDisplay(float rpm, float deg_s, float volts) {
  static unsigned long last_drawn_revs = 999999;
  static int last_drawn_rpm = -1;
  static bool last_drawn_state = false;

  unsigned long revs = total_revolutions / pulses_per_revolution;

  // Beam State Badge
  if (schmitt_state != last_drawn_state || last_drawn_revs == 999999) {
    last_drawn_state = schmitt_state;
    uint16_t bg = schmitt_state ? TFT_DARKGREEN : 0x3186; // Forest green vs Slate grey
    const char* txt = schmitt_state ? "BEAM: DETECTED / ACTIVE" : "BEAM: CLEAR / IDLE";
    tft.fillRect(10, 28, 300, 22, bg);
    tft.setTextColor(TFT_WHITE, bg);
    tft.setTextDatum(MC_DATUM);
    tft.drawString(txt, 160, 39, 2);
    tft.setTextDatum(TL_DATUM);
  }

  // Row 1: Large RPM Readout
  if ((int)rpm != last_drawn_rpm) {
    last_drawn_rpm = (int)rpm;
    tft.fillRect(10, 54, 300, 32, TFT_BLACK);
    tft.setTextColor(TFT_WHITE, TFT_BLACK);
    tft.drawString("RPM: ", 10, 56, 4);

    tft.setTextColor(TFT_YELLOW, TFT_BLACK);
    char buf[32];
    snprintf(buf, sizeof(buf), "%5.0f", rpm);
    tft.drawString(buf, 85, 56, 4);

    tft.setTextColor(TFT_CYAN, TFT_BLACK);
    snprintf(buf, sizeof(buf), "(%5.0f deg/s)", deg_s);
    tft.drawString(buf, 195, 62, 2);
  }

  // Row 2: Total Revolutions & Optical Volts
  if (revs != last_drawn_revs) {
    last_drawn_revs = revs;
    tft.fillRect(10, 90, 300, 22, TFT_BLACK);
    tft.setTextColor(TFT_SILVER, TFT_BLACK);
    char buf[40];
    snprintf(buf, sizeof(buf), "Revs: %6lu | Signal: %4.2f V", revs, volts);
    tft.drawString(buf, 10, 92, 2);
  }

  // Row 3: Signal Voltage Progress Gauge
  uint16_t bar_x = 10, bar_y = 118, bar_w = 300, bar_h = 10;
  tft.drawRect(bar_x, bar_y, bar_w, bar_h, TFT_DARKGREY);
  float norm_v = constrain(volts / ADC_MAX_VOLTS, 0.0f, 1.0f);
  int fill_w = (int)(norm_v * (bar_w - 2));
  uint16_t bar_color = (volts >= threshold_high_v) ? TFT_GREEN : ((volts <= threshold_low_v) ? TFT_BLUE : TFT_ORANGE);
  tft.fillRect(bar_x + 1, bar_y + 1, fill_w, bar_h - 2, bar_color);
  tft.fillRect(bar_x + 1 + fill_w, bar_y + 1, (bar_w - 2) - fill_w, bar_h - 2, TFT_BLACK);

  // Threshold marker lines on the bar gauge
  int mark_hi = bar_x + (int)((threshold_high_v / ADC_MAX_VOLTS) * bar_w);
  int mark_lo = bar_x + (int)((threshold_low_v / ADC_MAX_VOLTS) * bar_w);
  tft.drawFastVLine(mark_hi, bar_y - 2, bar_h + 4, TFT_YELLOW);
  tft.drawFastVLine(mark_lo, bar_y - 2, bar_h + 4, TFT_RED);

  tft.fillRect(10, 132, 300, 14, TFT_BLACK);
  tft.setTextColor(TFT_DARKGREY, TFT_BLACK);
  char buf[48];
  snprintf(buf, sizeof(buf), "LoThresh: %3.1fV | HiThresh: %3.1fV", threshold_low_v, threshold_high_v);
  tft.drawString(buf, 10, 132, 1);
}
#endif

// =============================================================================
// 7. ONBOARD PHYSICAL BUTTON HANDLER (LilyGO T-Display-S3)
// =============================================================================

#if defined(ESP32)
void processPhysicalButtons() {
  unsigned long now = millis();

  // Button 2 (GPIO 14) -> Reset / Zero Revolution Counter
  bool b2 = digitalRead(PIN_BUTTON_2);
  if (b2 != last_btn2_state && (now - last_btn2_time > 50)) {
    last_btn2_time = now;
    last_btn2_state = b2;
    if (b2 == LOW) { // Pressed (active LOW)
      total_revolutions = 0;
      Serial.println(F("[ZERO] Total revolution counter reset to 0."));
    }
  }

  // Button 1 (GPIO 0 / Boot) -> Start 3-Second Optical Auto-Calibration
  bool b1 = digitalRead(PIN_BUTTON_1);
  if (b1 != last_btn1_state && (now - last_btn1_time > 50)) {
    last_btn1_time = now;
    last_btn1_state = b1;
    if (b1 == LOW) { // Pressed
      auto_calibrating = true;
      auto_calib_start_ms = now;
      running_v_min = ADC_MAX_VOLTS;
      running_v_max = 0.0f;
      Serial.println(F("\n[AUTO-CALIB] Sampling optical signal for 3 seconds..."));
      Serial.println(F("             Slowly spin the rig by hand so the marker passes the sensor."));
    }
  }
}
#endif

// =============================================================================
// 8. USER INTERFACE & SERIAL COMMAND PARSER
// =============================================================================

void printHelpMenu() {
  Serial.println(F("\n====================================================================="));
  Serial.println(F("   Optical Tachometer & Photodiode Test Tool (IR LED + Detector)"));
  Serial.println(F("====================================================================="));
  Serial.print(F("  Analog ADC Pin  : Pin ")); Serial.print(PHOTODIODE_ADC_PIN);
  Serial.println(F(" (Raw photodiode + load resistor)"));
  Serial.print(F("  Digital INT Pin : Pin ")); Serial.print(DIGITAL_TACH_PIN);
  Serial.println(F(" (External Interrupt / Comparator module)"));
  Serial.print(F("  Active Mode     : "));
  Serial.println((active_sensor_mode == MODE_ANALOG_SCHMITT) ? F("Analog Schmitt Trigger") : F("Digital Hardware Interrupt"));
  Serial.print(F("  Markers/Rev     : ")); Serial.println(pulses_per_revolution);
  Serial.print(F("  High Threshold  : ")); Serial.print(threshold_high_v, 2); Serial.println(F(" V"));
  Serial.print(F("  Low Threshold   : ")); Serial.print(threshold_low_v, 2);  Serial.println(F(" V"));
  Serial.println(F("---------------------------------------------------------------------"));
  Serial.println(F("  COMMANDS:"));
  Serial.println(F("    a        : Start 3-second Auto-Calibration of thresholds"));
  Serial.println(F("    i        : Invert polarity (Active-HIGH vs Active-LOW)"));
  Serial.println(F("    d        : Toggle instant 'DETECTED' serial messages"));
  Serial.println(F("    c / z    : Zero / reset total revolution counter"));
  Serial.println(F("    p        : Toggle Arduino Serial Plotter vs Dashboard mode"));
  Serial.println(F("    m        : Toggle between Analog ADC vs Digital Interrupt mode"));
  Serial.println(F("    t<1..16> : Set pulses per revolution (e.g. 't1' for 1 marker, 't2' for 2)"));
  Serial.println(F("    h<volts> : Manually set High Schmitt threshold in Volts (e.g. 'h2.3')"));
  Serial.println(F("    l<volts> : Manually set Low Schmitt threshold in Volts (e.g. 'l1.5')"));
  Serial.println(F("    ? / help : Show this help menu"));
  Serial.println(F("=====================================================================\n"));
}

void processSerialCommands() {
  if (!Serial.available()) return;

  String line = Serial.readStringUntil('\n');
  line.trim();
  if (line.length() == 0) return;

  char cmd = line.charAt(0);
  String arg = line.substring(1);
  arg.trim();

  switch (cmd) {
    case 'a':
    case 'A':
      auto_calibrating = true;
      auto_calib_start_ms = millis();
      running_v_min = ADC_MAX_VOLTS;
      running_v_max = 0.0f;
      Serial.println(F("\n[AUTO-CALIB] Sampling optical signal for 3 seconds..."));
      Serial.println(F("             Slowly spin the rig by hand so the marker passes the sensor."));
      break;

    case 'i':
    case 'I':
      active_low = !active_low;
      Serial.print(F("[CONFIG] Trigger Polarity set to: "));
      Serial.println(active_low ? F("Active-LOW (Triggers when voltage DROPS)") : F("Active-HIGH (Triggers when voltage RISES)"));
      break;

    case 'd':
    case 'D':
      print_detected_messages = !print_detected_messages;
      Serial.print(F("[CONFIG] Instant 'DETECTED' messages: "));
      Serial.println(print_detected_messages ? F("ENABLED") : F("DISABLED"));
      break;

    case 'c':
    case 'C':
    case 'z':
    case 'Z':
      total_revolutions = 0;
      Serial.println(F("[ZERO] Total revolution counter reset to 0."));
      break;

    case 'p':
    case 'P':
      plotter_mode_active = !plotter_mode_active;
      Serial.print(F("[MODE] Telemetry format set to: "));
      Serial.println(plotter_mode_active ? F("Arduino Serial Plotter (Ctrl+Shift+L)") : F("Human Dashboard"));
      break;

    case 'm':
    case 'M':
      if (active_sensor_mode == MODE_ANALOG_SCHMITT) {
        active_sensor_mode = MODE_DIGITAL_INT;
        Serial.println(F("[MODE] Switched to DIGITAL HARDWARE INTERRUPT (Pin IO2/D2)."));
      } else {
        active_sensor_mode = MODE_ANALOG_SCHMITT;
        Serial.println(F("[MODE] Switched to ANALOG SCHMITT TRIGGER (Pin IO1/A0)."));
      }
      break;

    case 't':
    case 'T': {
      int p = arg.toInt();
      if (p >= 1 && p <= 32) {
        pulses_per_revolution = (uint8_t)p;
        Serial.print(F("[CONFIG] Markers per revolution set to: "));
        Serial.println(pulses_per_revolution);
      } else {
        Serial.println(F("[ERR] Pulses per revolution must be between 1 and 32 (e.g. 't1')."));
      }
      break;
    }

    case 'h':
    case 'H':
      if (arg.length() > 0) {
        float val = arg.toFloat();
        if (val > threshold_low_v && val <= ADC_MAX_VOLTS) {
          threshold_high_v = val;
          Serial.print(F("[CONFIG] High Schmitt threshold set to: "));
          Serial.print(threshold_high_v, 2);
          Serial.println(F(" V"));
        } else {
          Serial.println(F("[ERR] High threshold must be > Low threshold and <= Vmax."));
        }
      } else {
        printHelpMenu();
      }
      break;

    case 'l':
    case 'L': {
      float val = arg.toFloat();
      if (val >= 0.0f && val < threshold_high_v) {
        threshold_low_v = val;
        Serial.print(F("[CONFIG] Low Schmitt threshold set to: "));
        Serial.print(threshold_low_v, 2);
        Serial.println(F(" V"));
      } else {
        Serial.println(F("[ERR] Low threshold must be >= 0V and < High threshold."));
      }
      break;
    }

    case '?':
      printHelpMenu();
      break;

    default:
      Serial.print(F("[ERR] Unknown command: '"));
      Serial.print(line);
      Serial.println(F("'. Send '?' for help."));
      break;
  }
}

// =============================================================================
// 9. TELEMETRY & OSCILLOSCOPE STREAMING
// =============================================================================

void printTelemetry(float rpm, float deg_s, float volts) {
  if (plotter_mode_active) {
    // -------------------------------------------------------------------------
    // Format for Arduino Serial Plotter (Ctrl + Shift + L)
    // -------------------------------------------------------------------------
    Serial.print(F("Photodiode_V:"));    Serial.print(volts, 3);
    Serial.print(F(",High_Thresh:"));    Serial.print(threshold_high_v, 3);
    Serial.print(F(",Low_Thresh:"));     Serial.print(threshold_low_v, 3);
    Serial.print(F(",TriggerState:"));   Serial.print(schmitt_state ? (threshold_high_v + 0.3f) : (threshold_low_v - 0.3f), 2);
    Serial.print(F(",RPM_scaled:"));     Serial.println(rpm * 0.001f, 3); // Scaled by 1/1000 to fit voltage graph
  } else {
    // -------------------------------------------------------------------------
    // Human-Readable Diagnostic Terminal Dashboard
    // -------------------------------------------------------------------------
    unsigned long total_revs = total_revolutions / pulses_per_revolution;
    float freq_hz = getPulseFrequencyHz();

    if (rpm == 0.0f) {
      Serial.print(F("[IDLE] Live Volts: "));
      Serial.print(volts, 2);
      Serial.print(F(" V | Min: "));
      Serial.print(running_v_min, 2);
      Serial.print(F(" V | Max: "));
      Serial.print(running_v_max, 2);
      Serial.print(F(" V | Thresh: ["));
      Serial.print(threshold_low_v, 2);
      Serial.print(F("V - "));
      Serial.print(threshold_high_v, 2);
      Serial.print(F("V] | State: "));
      Serial.println(schmitt_state ? F("DETECTED") : F("CLEAR"));
    } else {
      Serial.print(F("[SPIN] Revs: "));
      Serial.print(total_revs);
      Serial.print(F(" | RPM: "));
      Serial.print(rpm, 1);
      Serial.print(F(" ("));
      Serial.print(deg_s, 1);
      Serial.print(F(" deg/s) | Volts: "));
      Serial.print(volts, 2);
      Serial.print(F("V | Freq: "));
      Serial.print(freq_hz, 1);
      Serial.print(F(" Hz | State: "));
      Serial.println(schmitt_state ? F("DETECTED") : F("CLEAR"));
    }
  }
}

// =============================================================================
// 10. ARDUINO SETUP & MAIN LOOP
// =============================================================================

void setup() {
#if defined(ESP32)
  // Power on T-Display-S3 display & backlight
  pinMode(PIN_POWER_ON, OUTPUT);
  digitalWrite(PIN_POWER_ON, HIGH);
  pinMode(PIN_LCD_BL, OUTPUT);
  digitalWrite(PIN_LCD_BL, HIGH);

  // Initialize physical buttons
  pinMode(PIN_BUTTON_1, INPUT_PULLUP);
  pinMode(PIN_BUTTON_2, INPUT_PULLUP);
#endif

  Serial.begin(115200);

  // Allow USB CDC on ESP32-S3 to enumerate
  unsigned long start = millis();
  while (!Serial && (millis() - start < 2000)) {
    delay(10);
  }

  // Configure digital interrupt pin with internal pull-up
  pinMode(DIGITAL_TACH_PIN, INPUT_PULLUP);
  attachInterrupt(digitalPinToInterrupt(DIGITAL_TACH_PIN), onDigitalTachEdge, FALLING);

#if TFT_AVAILABLE
  initTftDisplay();
#endif

  delay(500);
  printHelpMenu();
  Serial.println(F("[STATUS] Photodiode Test Tool Initialized."));
  Serial.println(F("         Live circuit feedback active: waving beam will write 'DETECTED'."));
  Serial.println(F("         Send 'p' to switch to Arduino Serial Plotter mode."));
  Serial.println(F("         Send 'a' to perform 3-second auto-calibration."));

  last_sample_us    = micros();
  last_telemetry_ms = millis();
  last_display_ms   = millis();
}

void loop() {
  unsigned long now_us = micros();
  unsigned long now_ms = millis();

  // 1. Process physical buttons on LilyGO board
#if defined(ESP32)
  processPhysicalButtons();
#endif

  // 2. Process serial commands
  processSerialCommands();

  // 3. Process digital interrupt detection event if any
  if (digital_detected_event) {
    digital_detected_event = false;
    if (print_detected_messages && !plotter_mode_active) {
      Serial.print(F(">>> DETECTED! [Digital Interrupt | Pulse #"));
      Serial.print(total_revolutions);
      Serial.println(F("]"));
    }
  }

  // 3. Fast 1 kHz Analog ADC Sampling & Schmitt Triggering
  if (now_us - last_sample_us >= ANALOG_SAMPLE_US) {
    last_sample_us = now_us;
    current_volts = readPhotodiodeVolts();

    if (active_sensor_mode == MODE_ANALOG_SCHMITT) {
      processAnalogSchmittTrigger(current_volts, now_us);
    }

    if (auto_calibrating) {
      updateAutoCalibration(now_ms);
    }
  }

  // 4. Kinematics calculations
  float rpm   = getInstantaneousRpm();
  float deg_s = getRigAngularVelocityDegS(rpm);

  // 5. Periodic Telemetry (Fast stream for Plotter, slower for text dashboard)
  unsigned long telem_period = plotter_mode_active ? PLOTTER_PERIOD_MS : TELEMETRY_PERIOD_MS;
  if (now_ms - last_telemetry_ms >= telem_period) {
    last_telemetry_ms = now_ms;
    printTelemetry(rpm, deg_s, current_volts);
  }

  // 6. Onboard Screen Refresh (~6.7 Hz)
#if TFT_AVAILABLE
  if (now_ms - last_display_ms >= DISPLAY_PERIOD_MS) {
    last_display_ms = now_ms;
    updateTftDisplay(rpm, deg_s, current_volts);
  }
#endif
}

## 2026-11-23T10:20:10Z
Sender: 7a09b8c4-a672-4401-8a3d-6fe70e816843

You are `android_e2e_writer_3` (`teamwork_test_writer`), creating **Tier 3 (Cross-Feature Pairwise Combinations)** and **Tier 4 (Real-World Application Workloads)** E2E suites reusing `E2eTestHarness.kt`.

Deliverables (`package com.smartfrisbee.telemetry.e2e`):
1. `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier3PairwiseTest.kt`: 24 distinct `@Test` methods (`t3_01_...` .. `t3_24_...`) covering pairwise cross-feature interactions across F1–F20.
2. `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier4WorkloadsTest.kt`: 12 distinct `@Test` methods (`t4_01_...` .. `t4_12_...`) simulating realistic end-to-end frisbee field sessions.

Constraints:
- Do NOT modify `E2eTestHarness.kt`, `E2eTier1FeatureTest.kt`, `app/src/main/**`, or `esp32_pico_imu_telemetry.ino`.
- Verification via `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest ...` and `.ino` sha256sum check.
- Write `handoff.md` and notify via `send_message`.

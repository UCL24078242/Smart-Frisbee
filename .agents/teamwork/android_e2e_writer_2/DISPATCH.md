## 2026-11-23T10:20:09Z
Sender: 7a09b8c4-a672-4401-8a3d-6fe70e816843
Task: Create Tier 2 (Boundary, Corner Case & Negative Error-Handling E2E Suite) in `app/src/test/java/com/smartfrisbee/telemetry/e2e/E2eTier2BoundaryTest.kt` reusing `E2eTestHarness.kt`.
Requirements:
- 100 distinct `@Test` methods (5 tests per feature across ALL 20 features F1–F20 from `TEST_INFRA.md`), named `t2_f01_01_...` through `t2_f20_05_...`.
- Genuine, opaque-box, requirement-driven tests covering boundary limits, malformed/truncated/misaligned binary packets, `sampleRateHz == 0`, empty lists, `NaN`/`Infinity`, negative spin (`mag_spin_dps < 0`), `Locale.FRANCE` decimal dot isolation, repository corruption/error handling, failed `saveFlight` preventing `ACK_FLIGHT`, failed `writeControl` preserving partial buffers, queue disconnect cancellation/timeout, missing flight IDs.
- Do NOT modify `E2eTestHarness.kt`, `E2eTier1FeatureTest.kt`, `app/src/main/**`, or `esp32_pico_imu_telemetry.ino`.
- Verify via `flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --tests "com.smartfrisbee.telemetry.e2e.E2eTier2BoundaryTest" --no-daemon --console=plain` and `sha256sum` on `.ino`.

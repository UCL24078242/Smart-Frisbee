# E2E Test Suite Ready

## Test Runner
- Command: `export JAVA_HOME="$HOME/Android/jdks/jdk-21" ANDROID_HOME="$HOME/Android/Sdk" && cd "/home/ayman/OneDrive/Year 3/Third Year Project/Workspace/Android App/test_app_ver1" && flock /tmp/test_app_ver1_gradle.lock ./gradlew testDebugUnitTest --tests "com.smartfrisbee.telemetry.e2e.*" --no-daemon --console=plain`
- Full Suite Command: `flock /tmp/test_app_ver1_gradle.lock ./gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks --no-daemon --console=plain`
- Expected: all `236` E2E tests (`326` total unit + E2E tests) pass with exit code `0`, `0` failures, `0` errors, `0` skipped, `0` lint errors.

## Coverage Summary
| Tier | Count | Description |
|------|------:|-------------|
| 1. Feature Coverage (`E2eTier1FeatureTest`) | 100 | 5 per feature across F1–F20 (equivalence classes) |
| 2. Boundary & Corner (`E2eTier2BoundaryTest`) | 100 | 5 per feature across F1–F20 (boundaries, malformed packets, negative cases) |
| 3. Cross-Feature (`E2eTier3PairwiseTest`) | 24 | Pairwise cross-feature interaction scenarios across F1–F20 |
| 4. Real-World Application (`E2eTier4WorkloadsTest`) | 12 | Realistic end-to-end frisbee field sessions & CSV exports |
| **E2E Total** | **236** | Minimum threshold (`11 * 20 + 10 = 230`) met & exceeded |
| Unit Tests (M1–M4) | 90 | Domain, codec, CSV, storage, GATT queue, permissions, state machine, UI formatters, ViewModel, chart math |
| **Grand Total** | **326** | All 15 JUnit XML suites passing (`0` failures, `0` skipped) |

## Feature Checklist
| Feature | Tier 1 | Tier 2 | Tier 3 | Tier 4 |
|---------|:------:|:------:|:------:|:------:|
| F1 Toolchain & Build / APK Structure | 5 | 5 | ✓ | ✓ |
| F2 AndroidManifest BLE Permissions & FileProvider | 5 | 5 | ✓ | ✓ |
| F3 Core Domain Models & UUID Contracts | 5 | 5 | ✓ | ✓ |
| F4 `STATUS` 12-Byte LE Decoder | 5 | 5 | ✓ | ✓ |
| F5 `DATA` Chunk Decoder & Unit Scaling | 5 | 5 | ✓ | ✓ |
| F6 `CONTROL` Encoder (`0x01`–`0x05`) | 5 | 5 | ✓ | ✓ |
| F7 Flight Summary Calculator | 5 | 5 | ✓ | ✓ |
| F8 15-Column CSV Formatter & Exporter | 5 | 5 | ✓ | ✓ |
| F9 Local Flight & Partial-Buffer Persistence | 5 | 5 | ✓ | ✓ |
| F10 Serialized GATT Operation Queue | 5 | 5 | ✓ | ✓ |
| F11 BLE Discovery, Connection & Auto-Reconnect | 5 | 5 | ✓ | ✓ |
| F12 Disc State Tracking (`0`–`4`) & Metrics | 5 | 5 | ✓ | ✓ |
| F13 Static-Gated Auto-Sync & Manual Sync | 5 | 5 | ✓ | ✓ |
| F14 Interruption & `next_missing_idx` Resume | 5 | 5 | ✓ | ✓ |
| F15 Verified Commit & `ACK_FLIGHT` Gating | 5 | 5 | ✓ | ✓ |
| F16 Static-Only Control Gating | 5 | 5 | ✓ | ✓ |
| F17 Screen 1 Home Status, Progress & Controls | 5 | 5 | ✓ | ✓ |
| F18 Screen 2 Summary, Plots & Handover Shading | 5 | 5 | ✓ | ✓ |
| F19 `Flights` History Tab, Delete Isolation & Nav | 5 | 5 | ✓ | ✓ |
| F20 `Export` Tab & End-to-End Flow Wiring | 5 | 5 | ✓ | ✓ |

## Verification Sign-Off
- `android_e2e_reviewer_1`: APPROVE (`326/326` passing)
- `android_e2e_auditor_1`: INTEGRITY VIOLATION (flagged `t2_f11_01` `ContextWrapper(null)` / `isReturnDefaultValues` stub masking) -> Remediated in `android_e2e_remediate_worker_1`
- `android_e2e_remediate_reviewer_1`: APPROVE (`326/326` passing, `0` stub masking)
- `android_e2e_remediate_auditor_1`: CLEAN (`javap -c -p` `ZERO_ANDROID_STUB_CALLS`, `326/326` `--rerun-tasks`, `lintDebug` `0` errors, `.ino` SHA-256 unchanged)

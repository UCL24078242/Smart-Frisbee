# Dispatch Log

## 2026-11-21T11:04:35Z
From: 935f0fad-11dd-43f4-acae-d9cf06d210f0 (Sentinel)

Research suitable UWB modules and transceiver ICs to select hardware for integration into the user's project, using both the Ai-Thinker BU03 and Qorvo DW3220 as baselines, reporting if no better options exist beyond those two, and using decision matrices (including power efficiency) to make the choices.

Working directory: /home/ayman/OneDrive/Year 3/Third Year Project/Code
Integrity mode: demo
The team must NOT:
- Copy or reuse rankings, scores, or comparisons from third-party summaries without verifying primary datasheets
- Estimate or extrapolate missing technical specifications instead of citing official vendor figures or marking them unavailable
- Conclude without searching beyond the Ai-Thinker BU03 and DW3220 baselines to verify whether better options exist

## Requirements

### R1. Baseline & Alternative UWB Candidate Research
Evaluate both the Ai-Thinker BU03 and Qorvo DW3220 as baseline options, and research alternative UWB candidates covering both pre-built UWB modules/breakout boards and bare UWB transceiver ICs using existing workspace files supplemented with online vendor datasheets. Explicitly report if no better options exist than the Ai-Thinker BU03 and DW3220.

### R2. Project Range & Integration Alignment
Determine the standard dimensions of an indoor frisbee court and derive the required maximum UWB operating distance as the diagonal of that court. Align the hardware selection with integration into the user's project (referencing existing project files in the workspace where applicable).

### R3. Decision Matrices & Power Efficiency Evaluation
Use decision matrices to compare the baselines and researched candidates and justify the final hardware choices, with power efficiency included as an explicit evaluation criterion. Let the team select the remaining evaluation criteria and weights, aligning with existing decision matrices in the workspace where applicable.

## Verification Resources
- Existing project files, datasheets, and decision matrices in `/home/ayman/OneDrive/Year 3/Third Year Project/Code` (e.g., `Decision Matrix/`, `datasheets/`).
- Official vendor datasheets/documentation and official indoor frisbee court specifications sourced online.

## Acceptance Criteria

### Candidate Coverage & Baseline Reporting
- [ ] Both the Ai-Thinker BU03 and Qorvo DW3220 are included and scored as baselines alongside researched alternative pre-built UWB modules/breakouts and bare transceiver ICs.
- [ ] An explicit conclusion states whether any candidate outperforms the Ai-Thinker BU03 and DW3220 (or explicitly reports that no better options exist), backed by the decision matrix results.

### Datasheet Traceability & Compliance
- [ ] Every numerical specification used in comparisons and scoring (including TX/RX/sleep/idle power metrics and operating range) cites a primary vendor datasheet/official documentation or is explicitly marked unavailable rather than estimated or extrapolated.
- [ ] No rankings, scores, or comparisons are copied from third-party summaries without primary datasheet verification.

### Court Range & Project Alignment
- [ ] Standard indoor frisbee court dimensions are cited from an authoritative source, and the maximum required distance is explicitly calculated as the court diagonal ($\sqrt{L^2 + W^2}$) and applied when evaluating candidate UWB range.
- [ ] Selected criteria and matrix formatting align with the project's existing workspace context and decision matrices where applicable.

### Decision Matrix Verification
- [ ] Power efficiency is an explicit weighted criterion in the decision matrix/matrices with quantitative vendor figures supporting the scores.
- [ ] Independent recalculation of every decision matrix confirms that criterion weights sum to 100% (or stated total) and every candidate's weighted total matches the arithmetic sum of its criterion scores multiplied by weights.

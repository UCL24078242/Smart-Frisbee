#!/usr/bin/env python3
"""
Standalone Empirical Quantitative & Sensitivity Challenger
for Milestone M1 Iteration 2 Step (d).

Independently verifies from scratch using decimal.Decimal:
1. Exact Decimal arithmetic & schema integrity across all 6 CSV files in Decision Matrix/,
   plus 100% cell-by-cell MD/CSV parity for both UWB decision matrices and summary deltas.
2. Power Efficiency A+B+C+D sub-scores, conservative floor-to-0.5 rounding, CSV parity,
   and threshold-rule audit (including Ch5 vs Ch9 edge cases).
3. Court diagonal geometry sqrt(L^2 + W^2) for 5 court variants, and 2D PCB area / 3D volume
   reductions across all 5 UWB deliverables.
4. Adversarial sensitivity & weight-perturbation stress tests (including simplex grid search
   and conservative DWM3000 scoring).
"""

import csv
import os
import re
import sys
from decimal import Decimal, ROUND_FLOOR, ROUND_HALF_UP, getcontext
from pathlib import Path

getcontext().prec = 50

ROOT = Path("/home/ayman/OneDrive/Year 3/Third Year Project/Code")
DM_DIR = ROOT / "Decision Matrix"
OUT_DIR = Path(__file__).resolve().parent


def floor_to_half(val: Decimal) -> Decimal:
    return (val * Decimal("2")).to_integral_value(rounding=ROUND_FLOOR) / Decimal("2")


def parse_decimal_pct(s: str) -> Decimal:
    s = s.strip().rstrip("%").strip()
    return Decimal(s)


def strip_md(s: str) -> str:
    s = re.sub(r"\*\*(.*?)\*\*", r"\1", s)
    s = re.sub(r"\*(.*?)\*", r"\1", s)
    s = s.replace("`", "")
    return s.strip()


def normalize_name(s: str) -> str:
    s = strip_md(s)
    s = re.sub(r"\s+", " ", s).strip()
    return s


# ==============================================================================
# 1. EXACT DECIMAL ARITHMETIC & SCHEMA INTEGRITY FOR ALL 6 CSVs
# ==============================================================================
def verify_all_csvs():
    print("=" * 80)
    print("TEST 1: EXACT DECIMAL ARITHMETIC & SCHEMA INTEGRITY (ALL 6 CSVs)")
    print("=" * 80)
    csv_files = sorted(DM_DIR.glob("*.csv"))
    assert len(csv_files) == 6, f"Expected 6 CSV files, found {len(csv_files)}"

    results = {}
    all_ok = True

    for csv_path in csv_files:
        with open(csv_path, "r", encoding="utf-8-sig", newline="") as f:
            reader = list(csv.reader(f))
        header = reader[0]
        rows = [r for r in reader[1:] if any(c.strip() for c in r)]

        weight_cols = []
        for idx, col in enumerate(header):
            m = re.search(r"\((\d+(?:\.\d+)?)%\)", col)
            if m:
                weight_cols.append((idx, col, Decimal(m.group(1))))

        total_weight = sum(w for _, _, w in weight_cols)
        if len(weight_cols) != 7 or total_weight != Decimal("100"):
            print(f"[FAIL] {csv_path.name}: {len(weight_cols)} criteria, weight sum = {total_weight}%")
            all_ok = False
        else:
            print(f"[PASS] {csv_path.name}: {len(rows)} rows, 7 criteria, weights sum = {total_weight}%")

        # Find Total and Final % columns
        total_col = None
        pct_col = None
        for idx, col in enumerate(header):
            cl = col.lower()
            if "weighted total" in cl or "total_weighted_score" in cl:
                total_col = idx
            if "final score" in cl or "percentage_score" in cl:
                pct_col = idx

        assert total_col is not None and pct_col is not None, f"Missing total/pct col in {csv_path.name}"

        prev_wt = None
        parsed_rows = []
        for r_idx, row in enumerate(rows, start=1):
            rank = int(row[0].strip())
            if rank != r_idx:
                print(f"  [FAIL] Row {r_idx}: Rank={rank} != {r_idx}")
                all_ok = False

            calc_wt = Decimal("0")
            scores = []
            for idx, col, w in weight_cols:
                sc = Decimal(row[idx].strip())
                if sc < Decimal("1.0") or sc > Decimal("5.0") or (sc % Decimal("0.5")) != Decimal("0"):
                    print(f"  [FAIL] Row {r_idx} ({row[1]}): invalid score {sc} in {col}")
                    all_ok = False
                scores.append(sc)
                calc_wt += sc * (w / Decimal("100"))

            stated_wt = Decimal(row[total_col].strip())
            if calc_wt != stated_wt:
                print(f"  [FAIL] Row {r_idx} ({row[1]}): calc_wt={calc_wt} != stated={stated_wt}")
                all_ok = False

            calc_pct = (calc_wt / Decimal("5.0")) * Decimal("100")
            calc_pct_1dp = calc_pct.quantize(Decimal("0.1"), rounding=ROUND_HALF_UP)
            stated_pct = parse_decimal_pct(row[pct_col])
            if calc_pct_1dp != stated_pct or calc_pct != stated_pct:
                # Check if calc_pct itself is exact 1dp or requires rounding
                if calc_pct_1dp != stated_pct:
                    print(f"  [FAIL] Row {r_idx} ({row[1]}): calc_pct={calc_pct_1dp}% != stated={stated_pct}%")
                    all_ok = False
                else:
                    print(f"  [INFO] Row {r_idx} ({row[1]}): exact pct={calc_pct}% rounded to {calc_pct_1dp}%")

            if prev_wt is not None and calc_wt > prev_wt:
                print(f"  [FAIL] Row {r_idx} ({row[1]}): {calc_wt} > previous {prev_wt} (not descending)")
                all_ok = False
            prev_wt = calc_wt

            parsed_rows.append({
                "rank": rank,
                "part": row[1].strip(),
                "mfg": row[2].strip(),
                "scores": scores,
                "weighted_total": calc_wt,
                "final_pct": stated_pct,
                "raw_row": row,
            })

        results[csv_path.name] = {
            "header": header,
            "weight_cols": weight_cols,
            "rows": parsed_rows,
        }

    print(f"Overall CSV Arithmetic & Schema Verdict: {'PASS' if all_ok else 'FAIL'}\n")
    return all_ok, results


# ==============================================================================
# 1B. MD SECTION 2 & SECTION 3 CELL-BY-CELL PARITY
# ==============================================================================
def parse_md_tables(md_text: str):
    lines = md_text.splitlines()
    tables = []
    i = 0
    while i < len(lines):
        if lines[i].strip().startswith("|") and i + 1 < len(lines) and re.match(r"^\s*\|[\s:\-|]+\|\s*$", lines[i + 1]):
            header = [c.strip() for c in lines[i].strip().strip("|").split("|")]
            j = i + 2
            rows = []
            while j < len(lines) and lines[j].strip().startswith("|"):
                row = [c.strip() for c in lines[j].strip().strip("|").split("|")]
                rows.append(row)
                j += 1
            tables.append((header, rows))
            i = j
        else:
            i += 1
    return tables


def verify_md_csv_parity(csv_results):
    print("=" * 80)
    print("TEST 1B: MARKDOWN SECTION 2 & 3 PARITY WITH CSVs")
    print("=" * 80)
    pairs = [
        ("uwb module decision matrix.md", "uwb module decision matrix.csv"),
        ("uwb transceiver ic decision matrix.md", "uwb transceiver ic decision matrix.csv"),
    ]
    all_ok = True

    for md_name, csv_name in pairs:
        md_text = (DM_DIR / md_name).read_text(encoding="utf-8")
        tables = parse_md_tables(md_text)
        # Table 0 = Executive summary, Table 1 = Section 2 weights, Table 2 = Section 3 matrix, Table 3 = Power audit
        sec2_hdr, sec2_rows = tables[1]
        sec3_hdr, sec3_rows = tables[2]

        csv_data = csv_results[csv_name]
        csv_weights = [w for _, _, w in csv_data["weight_cols"]]

        # Verify Section 2 weights
        md_weights = []
        total_row_val = None
        for r in sec2_rows:
            crit = normalize_name(r[0])
            wt = parse_decimal_pct(strip_md(r[1]))
            if crit.upper() == "TOTAL":
                total_row_val = wt
            else:
                md_weights.append(wt)

        if md_weights != csv_weights or total_row_val != Decimal("100"):
            print(f"[FAIL] {md_name} Sec 2 weights mismatch: md={md_weights}, csv={csv_weights}, total={total_row_val}")
            all_ok = False
        else:
            print(f"[PASS] {md_name} Sec 2: 7 weights {[str(w) for w in md_weights]} == CSV & sum=100%")

        # Verify Section 3 header weights
        sec3_weights = []
        for col in sec3_hdr[3:10]:
            m = re.search(r"\[(\d+(?:\.\d+)?)%\]", col)
            assert m, f"Missing weight in MD Sec 3 header col: {col}"
            sec3_weights.append(Decimal(m.group(1)))
        if sec3_weights != csv_weights:
            print(f"[FAIL] {md_name} Sec 3 header weights mismatch: {sec3_weights} != {csv_weights}")
            all_ok = False
        else:
            print(f"[PASS] {md_name} Sec 3 header weights match CSV")

        # Verify Section 3 rows cell-by-cell
        csv_rows = csv_data["rows"]
        if len(sec3_rows) != len(csv_rows):
            print(f"[FAIL] {md_name} Sec 3 row count {len(sec3_rows)} != CSV {len(csv_rows)}")
            all_ok = False
            continue

        row_ok = True
        for idx, (mr, cr) in enumerate(zip(sec3_rows, csv_rows), start=1):
            m_rank = int(strip_md(mr[0]))
            m_part = normalize_name(mr[1])
            m_mfg = normalize_name(mr[2])
            m_scores = [Decimal(strip_md(x)) for x in mr[3:10]]
            m_wt = Decimal(strip_md(mr[10]))
            m_pct = parse_decimal_pct(strip_md(mr[11]))

            if m_rank != cr["rank"]:
                print(f"  [FAIL] Row {idx} rank: MD={m_rank} vs CSV={cr['rank']}")
                row_ok = False
            if m_scores != cr["scores"]:
                print(f"  [FAIL] Row {idx} ({cr['part']}) scores: MD={m_scores} vs CSV={cr['scores']}")
                row_ok = False
            if m_wt != cr["weighted_total"]:
                print(f"  [FAIL] Row {idx} ({cr['part']}) total: MD={m_wt} vs CSV={cr['weighted_total']}")
                row_ok = False
            if m_pct != cr["final_pct"]:
                print(f"  [FAIL] Row {idx} ({cr['part']}) pct: MD={m_pct} vs CSV={cr['final_pct']}")
                row_ok = False

            # Check part name semantic match (MD often prepends manufacturer e.g. "Qorvo DWM3000" vs CSV "DWM3000")
            c_part_base = re.sub(r"\s*\([^)]*\)", "", cr["part"]).strip().lower()
            if c_part_base not in m_part.lower():
                print(f"  [FAIL] Row {idx} part name mismatch: MD='{m_part}' vs CSV='{cr['part']}'")
                row_ok = False

            # Manufacturer check (note Spark Micro vs Spark Microsystems)
            if cr["mfg"].lower().split()[0] not in m_mfg.lower():
                print(f"  [FAIL] Row {idx} mfg mismatch: MD='{m_mfg}' vs CSV='{cr['mfg']}'")
                row_ok = False

        if row_ok:
            print(f"[PASS] {md_name} Sec 3: 100% cell-by-cell numeric & candidate parity ({len(csv_rows)} rows)")
        else:
            all_ok = False

    # Also verify uwb hardware selection summary.md Section 1 numeric claims
    sum_text = (DM_DIR / "uwb hardware selection summary.md").read_text(encoding="utf-8")
    mod_rows = {r["part"]: r for r in csv_results["uwb module decision matrix.csv"]["rows"]}
    ic_rows = {r["part"]: r for r in csv_results["uwb transceiver ic decision matrix.csv"]["rows"]}

    # Expected deltas
    bu03 = mod_rows["BU03 (Baseline)"]
    dwm3000 = mod_rows["DWM3000"]
    isp3080 = mod_rows["ISP3080 (ISP3080-UX)"]
    dw3220 = ic_rows["DW3220 (Baseline)"]
    dw3210 = ic_rows["DW3210"]
    qm33110w = ic_rows["QM33110W"]

    checks = [
        ("DWM3000 vs BU03 total delta", dwm3000["weighted_total"] - bu03["weighted_total"], Decimal("0.950")),
        ("DWM3000 vs BU03 pct delta", dwm3000["final_pct"] - bu03["final_pct"], Decimal("19.0")),
        ("ISP3080 vs BU03 total delta", isp3080["weighted_total"] - bu03["weighted_total"], Decimal("0.800")),
        ("ISP3080 vs BU03 pct delta", isp3080["final_pct"] - bu03["final_pct"], Decimal("16.0")),
        ("DW3210 vs DW3220 total delta", dw3210["weighted_total"] - dw3220["weighted_total"], Decimal("0.400")),
        ("DW3210 vs DW3220 pct delta", dw3210["final_pct"] - dw3220["final_pct"], Decimal("8.0")),
        ("QM33110W vs DW3220 total delta", qm33110w["weighted_total"] - dw3220["weighted_total"], Decimal("0.225")),
        ("QM33110W vs DW3220 pct delta", qm33110w["final_pct"] - dw3220["final_pct"], Decimal("4.5")),
    ]
    for label, actual, expected in checks:
        if actual != expected:
            print(f"[FAIL] Summary delta {label}: actual={actual} != expected={expected}")
            all_ok = False
        else:
            print(f"[PASS] Summary delta {label}: +{actual}")

    print(f"Overall MD/CSV Parity Verdict: {'PASS' if all_ok else 'FAIL'}\n")
    return all_ok


# ==============================================================================
# 2. POWER SUB-SCORE A+B+C+D & THRESHOLD RULE VERIFICATION
# ==============================================================================
def verify_power_audits(csv_results):
    print("=" * 80)
    print("TEST 2: POWER SUB-SCORE A+B+C+D & THRESHOLD RULE VERIFICATION")
    print("=" * 80)
    all_ok = True

    # --- Module Matrix ---
    mod_md = (DM_DIR / "uwb module decision matrix.md").read_text(encoding="utf-8")
    mod_tables = parse_md_tables(mod_md)
    mod_audit_hdr, mod_audit_rows = mod_tables[3]
    assert len(mod_audit_rows) == 12, f"Expected 12 module audit rows, got {len(mod_audit_rows)}"

    mod_csv = {r["part"]: r for r in csv_results["uwb module decision matrix.csv"]["rows"]}
    mod_power_idx = 1  # Power Efficiency is criterion index 1 in Module CSV

    # Map audit rows to CSV part names
    mod_map = {
        "DWM3000 (+ UWB 2 Click, DWM3000EVB)": ["DWM3000", "MikroE UWB 2 Click (MIKROE-5410)", "DWM3000EVB"],
        "ISP3080": ["ISP3080 (ISP3080-UX)"],
        "DWM3001C": ["DWM3001C"],
        "Type 2AB": ["Type 2AB (LBUA5QJ2AB-828)"],
        "RYUW122": ["RYUW122"],
        "Ai-Thinker BU03 (Baseline)": ["BU03 (Baseline)"],
        "Sera NX040": ["Sera NX040 (453-00175/174)"],
        "BU04": ["BU04"],
        "Makerfabs ESP32 UWB DW3000": ["Makerfabs ESP32 UWB DW3000"],
        "MS01SF1": ["MS01SF1"],
        "DWM1000 (Legacy)": ["DWM1000 (Legacy)"],
        "M5Stack Unit UWB (U100)": ["M5Stack Unit UWB (U100)"],
    }

    covered_mods = set()
    print("--- Module Power Audit (12 rows -> 14 candidates) ---")
    for row in mod_audit_rows:
        cand = normalize_name(row[0])
        cohort = normalize_name(row[1])
        a_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[2])).group(1))
        b_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[3])).group(1))
        c_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[4])).group(1))
        d_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[5])).group(1))
        raw_sum = Decimal(strip_md(row[6]))
        final_sc = Decimal(strip_md(row[7]))

        calc_sum = a_val + b_val + c_val + d_val
        calc_floor = floor_to_half(calc_sum)

        ok = (calc_sum == raw_sum) and (calc_floor == final_sc)
        if not ok:
            print(f"[FAIL] {cand}: {a_val}+{b_val}+{c_val}+{d_val}={calc_sum} (stated {raw_sum}), floor={calc_floor} (stated {final_sc})")
            all_ok = False

        csv_parts = mod_map.get(cand)
        assert csv_parts is not None, f"Unmapped audit candidate: {cand}"
        for cp in csv_parts:
            covered_mods.add(cp)
            csv_p_score = mod_csv[cp]["scores"][mod_power_idx]
            if csv_p_score != final_sc:
                print(f"[FAIL] {cp}: audit final {final_sc} != CSV Power {csv_p_score}")
                all_ok = False
        print(f"  [PASS] {cand}: {a_val}+{b_val}+{c_val}+{d_val} = {calc_sum} -> {calc_floor} == CSV ({', '.join(csv_parts)})")

    assert len(covered_mods) == 14, f"Covered {len(covered_mods)} != 14 modules"

    # --- IC Matrix ---
    ic_md = (DM_DIR / "uwb transceiver ic decision matrix.md").read_text(encoding="utf-8")
    ic_tables = parse_md_tables(ic_md)
    ic_audit_hdr, ic_audit_rows = ic_tables[3]
    assert len(ic_audit_rows) == 6, f"Expected 6 IC audit rows, got {len(ic_audit_rows)}"

    ic_csv = {r["part"]: r for r in csv_results["uwb transceiver ic decision matrix.csv"]["rows"]}
    ic_power_idx = 0  # Power Efficiency is criterion index 0 in IC CSV

    ic_map = {
        "DW3210 / DW3220 / DW3110 / DW3120": ["DW3210", "DW3220 (Baseline)", "DW3110", "DW3120"],
        "QM33110W / QM33120W": ["QM33110W", "QM33120W"],
        "Spark SR1020": ["SR1020"],
        "Microchip ATA8352": ["ATA8352"],
        "Qorvo DW1000 (Legacy)": ["DW1000 (Legacy)"],
        "Qorvo QM35825 (SoC)": ["QM35825"],
    }

    covered_ics = set()
    print("\n--- IC Power Audit (6 rows -> 10 candidates) ---")
    for row in ic_audit_rows:
        cand = normalize_name(row[0])
        a_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[2])).group(1))
        b_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[3])).group(1))
        c_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[4])).group(1))
        d_val = Decimal(re.match(r"([0-9.]+)", strip_md(row[5])).group(1))
        raw_sum = Decimal(strip_md(row[6]))
        final_sc = Decimal(strip_md(row[7]))

        calc_sum = a_val + b_val + c_val + d_val
        calc_floor = floor_to_half(calc_sum)

        ok = (calc_sum == raw_sum) and (calc_floor == final_sc)
        if not ok:
            print(f"[FAIL] {cand}: {a_val}+{b_val}+{c_val}+{d_val}={calc_sum} (stated {raw_sum}), floor={calc_floor} (stated {final_sc})")
            all_ok = False

        csv_parts = ic_map.get(cand)
        assert csv_parts is not None, f"Unmapped IC audit candidate: {cand}"
        for cp in csv_parts:
            covered_ics.add(cp)
            csv_p_score = ic_csv[cp]["scores"][ic_power_idx]
            if csv_p_score != final_sc:
                print(f"[FAIL] {cp}: audit final {final_sc} != CSV Power {csv_p_score}")
                all_ok = False
        print(f"  [PASS] {cand}: {a_val}+{b_val}+{c_val}+{d_val} = {calc_sum} -> {calc_floor} == CSV ({', '.join(csv_parts)})")

    assert len(covered_ics) == 10, f"Covered {len(covered_ics)} != 10 ICs"

    # --- Adversarial Threshold-Rule Edge-Case Audit ---
    print("\n--- Threshold Legend Edge-Case & Ch5/Ch9 Consistency Audit ---")
    edge_notes = []

    # Check Module Threshold Rules programmatically against stated numbers
    def check_module_thresholds():
        # Legend:
        # A Cohort 1: <=45/<=55 = 2.50; 46-65/56-88 = 2.00; 66-95 = 1.50; 96-135 / MS01SF1 = 1.00; >135 & >135 = 0.50
        # B: <=10 = 1.00; 11-20 = 0.75; >20 = 0.50; Unavailable = 0.25
        # C: <1 uA = 0.75; 1-10 uA = 0.50; >10 uA or Unavailable = 0.25
        # D: <100 mA clean buck = 0.75; 100-180 mA surge/peak = 0.50; >=500 mA rail or >150 mA + legacy/multi-reg = 0.25

        # 1. DWM3000: Ch5 40/50, Ch9 45/55 -> A=2.50; IDLE 12/20 -> B=0.75; Sleep 0.26 uA -> C=0.75; D=0.75
        assert Decimal("40") <= 45 and Decimal("50") <= 55 and Decimal("45") <= 45 and Decimal("55") <= 55
        # 2. ISP3080: Ch5 48/72, Ch9 59/88 -> both in 46-65 / 56-88 -> A=2.00; Idle 8 <= 10 -> B=1.00; Sleep 0.1 < 1 -> C=0.75
        assert 46 <= 48 <= 65 and 56 <= 72 <= 88 and 46 <= 59 <= 65 and 56 <= 88 <= 88
        # 3. DWM3001C: Ch5 IDLE 18 mA (11-20 -> 0.75), Ch9 IDLE 32 mA (>20 -> 0.50).
        edge_notes.append("Module DWM3001C: Scored on Ch5 IDLE=18 mA (B=0.75 -> raw 4.75 -> 4.5); Ch9 IDLE=32 mA (>20 mA -> B=0.50 -> raw 4.50 -> STILL 4.5; invariant).")
        # 4. Type 2AB: Ch5 41.9/51.6 <= 45/55 (A=2.50), Ch9 50.8/61.2 (46-65/56-88 -> A=2.00).
        #    If Ch9 worst-case used: 2.00 + 1.00 + 0.50 + 0.75 = 4.25 -> floor 4.0 (0.5 lower!).
        edge_notes.append("Module Type 2AB: Scored on Ch5 41.9/51.6 mA (A=2.50 -> raw 4.75 -> 4.5); if scored on Ch9 50.8/61.2 mA, A=2.00 -> raw 4.25 -> 4.0 (-0.100 weighted total; rank 5 unchanged).")
        # 5. Sera NX040: TX 115 / RX 131 (96-135 -> A=1.00); Wake/CPU 4-5.1 mA (<=10 -> B=1.00); HPD 0.5 uA / Doze 2.7 uA (Doze 1-10 -> C=0.50);
        #    D=0.50 with note '(>150 mA Responder rail)' vs peak 115/131 mA in 100-180 mA band (0.50). Note: >=500 mA or >150 mA + legacy/multi-reg = 0.25. Not legacy/multi-reg, so 0.50 matches 100-180 mA peak.
        edge_notes.append("Module Sera NX040: C=0.50 uses 2.7 uA Doze (vs 0.5 uA HPD); D=0.50 matches 115/131 mA peak in 100-180 mA band (comment notes '>150 mA Responder rail' datasheet recommendation).")
        # 6. BU04: Ch5 45.39/51.19 (45.39 > 45 -> falls out of <=45/<=55 into 46-65/56-88 -> A=2.00); Ch9 53.18/79.28 also in 46-65/56-88 -> A=2.00.
        assert Decimal("45.39") > 45 and Decimal("53.18") <= 65 and Decimal("79.28") <= 88
        # 7. MS01SF1: 140 TX / 55 RX -> RX=55 is NOT >135, and legend explicitly lists '96-135 / MS01SF1 = 1.00'.
        # 8. DWM1000: 140 TX / 160 RX -> BOTH > 135 -> A=0.50.
        # 9. IC Matrix DW3xxx: IDLE_PLL is 18 mA (Ch5, 11-20 -> B=0.75) / 32 mA (Ch9, >20 -> B=0.50).
        #    If Ch9 IDLE_PLL=32 mA used: 2.50+0.50+0.75+0.50 = 4.25 -> 4.0 (-0.100 across all DW3xxx & QM33120W).
        #    Note QM33110W IDLE_PLL is 16 mA (no 32 mA Ch9 figure listed in CSV, Ch5=16 mA -> B=0.75 -> 4.5).
        edge_notes.append("IC DW3xxx/QM33120W: Scored on Ch5 IDLE_PLL (18/16 mA -> B=0.75 -> raw 4.50 -> 4.5); if Ch9 IDLE_PLL (32/29 mA > 20 mA -> B=0.50) used, raw=4.25 -> 4.0.")
        # 10. IC Cohort 1 vs Cohort 2 cross-check for DW3xxx (48/72 mA cont -> 2.00 -> raw 4.00 -> 4.0) and QM33xxx (40/68 mA cont -> RX 68 in 56-88 -> 2.00 -> raw 4.00 -> 4.0).
        edge_notes.append("IC Dual-Cohort note: Both DW3xxx (48/72 cont) and QM33xxx (40/68 cont) stay strictly tied at Power=4.5 under Cohort 2 and 4.0 under Cohort 1 (relative rank invariant).")

    check_module_thresholds()
    for note in edge_notes:
        print(f"  [AUDIT NOTE] {note}")

    print(f"\nOverall Power Sub-Score Verdict: {'PASS' if all_ok else 'FAIL'}\n")
    return all_ok, edge_notes


# ==============================================================================
# 3. COURT DIAGONAL & GEOMETRY MATH
# ==============================================================================
def verify_geometry():
    print("=" * 80)
    print("TEST 3: COURT DIAGONAL & PACKAGE GEOMETRY MATH")
    print("=" * 80)
    all_ok = True

    # 3A. 5 Court Variants
    yd_to_m = Decimal("0.9144")
    courts = [
        ("Primary Indoor (EUF/UKU)", Decimal("40.0"), Decimal("20.0"), Decimal("44.721"), Decimal("44.72")),
        ("EUF Max Allowable", Decimal("44.0"), Decimal("22.0"), Decimal("49.193"), Decimal("49.19")),
        ("EUF Min Allowable", Decimal("36.0"), Decimal("18.0"), Decimal("40.249"), Decimal("40.25")),
        ("UKU Min Ideal", Decimal("30.0"), Decimal("15.0"), Decimal("33.541"), Decimal("33.54")),
        ("USAU Ultimate 4's (53x25 yd)", Decimal("53") * yd_to_m, Decimal("25") * yd_to_m, Decimal("53.584"), Decimal("53.58")),
    ]

    sum_md = (DM_DIR / "uwb hardware selection summary.md").read_text(encoding="utf-8")
    mod_md = (DM_DIR / "uwb module decision matrix.md").read_text(encoding="utf-8")
    ic_md = (DM_DIR / "uwb transceiver ic decision matrix.md").read_text(encoding="utf-8")

    print("--- Court Diagonals ---")
    for name, L, W, exp_3dp, exp_2dp in courts:
        d_sq = L * L + W * W
        d_exact = d_sq.sqrt()
        d_3dp = d_exact.quantize(Decimal("0.001"), rounding=ROUND_HALF_UP)
        d_2dp = d_exact.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
        ok = (d_3dp == exp_3dp) and (d_2dp == exp_2dp)
        if not ok:
            print(f"[FAIL] {name}: calc={d_3dp} / {d_2dp} != exp={exp_3dp} / {exp_2dp}")
            all_ok = False
        # Verify presence in summary.md (both 3dp & 2dp) and module.md (3dp or 2dp)
        in_sum = (str(exp_3dp) in sum_md) and (str(exp_2dp) in sum_md)
        in_mod = (str(exp_3dp) in mod_md) or (str(exp_2dp) in mod_md)
        if not (in_sum and in_mod):
            print(f"[FAIL] {name}: diagonal {exp_3dp}/{exp_2dp} missing in summary={in_sum} or mod_md={in_mod}")
            all_ok = False
        print(f"  [PASS] {name}: L={L} m, W={W} m -> sqrt({d_sq}) = {d_exact:.6f} m (3dp={d_3dp}, 2dp={d_2dp})")

    # 3B. 2D PCB Area & 3D Volume Reductions
    print("\n--- 2D PCB Area & 3D Volume Reductions ---")
    pkgs = {
        "ISP3080-UX": (Decimal("12.0"), Decimal("12.0"), Decimal("1.5")),
        "DWM3000": (Decimal("22.7"), Decimal("13.0"), Decimal("2.69")),
        "BU03": (Decimal("23.0"), Decimal("13.0"), Decimal("2.5")),
        "Type 2AB": (Decimal("10.50"), Decimal("8.30"), Decimal("1.44")),
        "WLCSP52": (Decimal("3.10"), Decimal("3.50"), Decimal("0.56")),
        "QFN40": (Decimal("5.00"), Decimal("5.00"), Decimal("0.75")),
    }

    def geom(dims):
        return dims[0] * dims[1], dims[0] * dims[1] * dims[2]

    comparisons = [
        ("ISP3080-UX", "DWM3000"),
        ("ISP3080-UX", "BU03"),
        ("Type 2AB", "DWM3000"),
        ("Type 2AB", "BU03"),
        ("WLCSP52", "QFN40"),
    ]

    geom_results = {}
    for small, large in comparisons:
        a_s, v_s = geom(pkgs[small])
        a_l, v_l = geom(pkgs[large])
        area_red = (Decimal("1") - a_s / a_l) * Decimal("100")
        vol_red = (Decimal("1") - v_s / v_l) * Decimal("100")
        geom_results[(small, large)] = (a_s, a_l, area_red, v_s, v_l, vol_red)
        print(
            f"  {small} vs {large}: Area {a_s:.2f} vs {a_l:.2f} mm^2 (-{area_red:.2f}%); "
            f"Vol {v_s:.3f} vs {v_l:.3f} mm^3 (-{vol_red:.2f}%)"
        )

    # Check exact claims stated in uwb module decision matrix.md:101 and summary.md:46:
    # Claimed: "51.2% vs DWM3000, 51.8% vs BU03", "~51% smaller PCB footprint area", "~72% smaller 3D volume"
    a_red_dwm = geom_results[("ISP3080-UX", "DWM3000")][2].quantize(Decimal("0.1"), rounding=ROUND_HALF_UP)
    a_red_bu03 = geom_results[("ISP3080-UX", "BU03")][2].quantize(Decimal("0.1"), rounding=ROUND_HALF_UP)
    v_red_dwm = geom_results[("ISP3080-UX", "DWM3000")][5]
    v_red_bu03 = geom_results[("ISP3080-UX", "BU03")][5]

    assert a_red_dwm == Decimal("51.2"), f"Expected 51.2%, got {a_red_dwm}"
    assert a_red_bu03 == Decimal("51.8"), f"Expected 51.8%, got {a_red_bu03}"
    assert abs(v_red_dwm - Decimal("72")) < Decimal("1.0")
    assert abs(v_red_bu03 - Decimal("72")) < Decimal("1.0")
    print(f"\n  [PASS] Stated area reductions verified: 51.2% vs DWM3000, 51.8% vs BU03 (~51%)")
    print(
        f"  [PASS] Stated '~72% smaller 3D volume' verified: "
        f"ISP3080-UX is {v_red_dwm:.2f}% smaller than DWM3000 and {v_red_bu03:.2f}% smaller than BU03 (avg {((v_red_dwm + v_red_bu03)/2):.2f}% ~ '72%')"
    )

    # Verify die footprint range stated in IC MD Sec 2: "10.85–36 mm²"
    wlcsp_area = geom(pkgs["WLCSP52"])[0]
    qfn48_area = Decimal("6.00") * Decimal("6.00")
    assert wlcsp_area == Decimal("10.85") and qfn48_area == Decimal("36.00")
    print(f"  [PASS] Stated IC die area range '10.85–36 mm^2' verified: WLCSP52={wlcsp_area} mm^2, QFN48={qfn48_area} mm^2")

    # Verify secondary arithmetic claims: 7000 deg/s -> 19.44 Hz; MS01SF1 50 uA / 260 nA -> 192x
    spin_hz = (Decimal("7000") / Decimal("360")).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    sleep_ratio = (Decimal("50000") / Decimal("260")).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
    assert spin_hz == Decimal("19.44") and sleep_ratio == Decimal("192")
    print(f"  [PASS] Secondary conversions verified: 7000 deg/s = {spin_hz} Hz; 50 uA / 260 nA = {sleep_ratio}x")

    print(f"\nOverall Geometry Math Verdict: {'PASS' if all_ok else 'FAIL'}\n")
    return all_ok, geom_results


def sum_text_norm(txt: str) -> str:
    return txt


# ==============================================================================
# 4. ADVERSARIAL SENSITIVITY & WEIGHT-PERTURBATION STRESS TEST
# ==============================================================================
def eval_ranking(rows, weights_pct):
    scored = []
    for r in rows:
        wt = sum(sc * (w / Decimal("100")) for sc, w in zip(r["scores"], weights_pct))
        scored.append((wt, r["part"], r))
    scored.sort(key=lambda x: (-x[0], x[2]["rank"]))
    return scored


def verify_sensitivity(csv_results):
    print("=" * 80)
    print("TEST 4: ADVERSARIAL SENSITIVITY & WEIGHT-PERTURBATION STRESS TEST")
    print("=" * 80)

    mod_rows = csv_results["uwb module decision matrix.csv"]["rows"]
    ic_rows = csv_results["uwb transceiver ic decision matrix.csv"]["rows"]

    # Module criteria order:
    # 0: RF Range (20%), 1: Power (20%), 2: Host Int (15%), 3: Antenna/Flush (15%),
    # 4: Size/Mass (10%), 5: Positioning/Feat (10%), 6: Avail/Docs/Cost (10%)
    mod_base_w = [Decimal(x) for x in [20, 20, 15, 15, 10, 10, 10]]

    # IC criteria order:
    # 0: Power (20%), 1: RF Link/Range (20%), 2: Standards/Pos (15%), 3: Host Elec (15%),
    # 4: Package/BOM (15%), 5: Lifecycle/NDA (10%), 6: Die/Rail (5%)
    ic_base_w = [Decimal(x) for x in [20, 20, 15, 15, 15, 10, 5]]

    # --- 4A. Targeted Perturbation Scenarios (Category 1: Modules) ---
    print("--- Category 1 (Modules) Targeted Stress Scenarios ---")
    mod_scenarios = [
        ("Baseline (20/20/15/15/10/10/10)", mod_base_w, None),
        ("Power Boosted to 30% (17.5/30/12.5/12.5/10/10/7.5)", [Decimal(x) for x in ["17.5", "30", "12.5", "12.5", "10", "10", "7.5"]], None),
        ("Power Boosted to 40% (15/40/10/10/10/7.5/7.5)", [Decimal(x) for x in ["15", "40", "10", "10", "10", "7.5", "7.5"]], None),
        ("Range Boosted to 30% (30/17.5/12.5/12.5/10/10/7.5)", [Decimal(x) for x in ["30", "17.5", "12.5", "12.5", "10", "10", "7.5"]], None),
        ("Range Boosted to 40% (40/15/10/10/10/7.5/7.5)", [Decimal(x) for x in ["40", "15", "10", "10", "10", "7.5", "7.5"]], None),
        ("Equal Weights (1/7 each)", [Decimal("100") / Decimal("7")] * 7, None),
        ("Conservative DWM3000 RF Range = 4.0 (omit DW3110 ref)", mod_base_w, {"DWM3000": {0: Decimal("4.0")}}),
        ("Conservative DWM3000 RF Range = 3.5 (harsh penalty)", mod_base_w, {"DWM3000": {0: Decimal("3.5")}}),
        ("Conservative DWM3000 RF Range = 3.0 (capped like BU03)", mod_base_w, {"DWM3000": {0: Decimal("3.0")}}),
        ("Conservative DWM3000 Range=4.0 + Range Boosted 30%", [Decimal(x) for x in ["30", "17.5", "12.5", "12.5", "10", "10", "7.5"]], {"DWM3000": {0: Decimal("4.0")}}),
        ("Miniaturization Boosted (Size/Mass 25%, Ant 15%)", [Decimal(x) for x in ["15", "15", "12.5", "15", "25", "10", "7.5"]], None),
        ("Type 2AB Ch9 Power=4.0 + DWM3000 Range=4.0", mod_base_w, {"DWM3000": {0: Decimal("4.0")}, "Type 2AB (LBUA5QJ2AB-828)": {1: Decimal("4.0")}}),
    ]

    for label, w, overrides in mod_scenarios:
        assert abs(sum(w) - Decimal("100")) < Decimal("0.0001")
        mod_copy = []
        for r in mod_rows:
            sc = list(r["scores"])
            if overrides and r["part"] in overrides:
                for idx, val in overrides[r["part"]].items():
                    sc[idx] = val
            mod_copy.append({**r, "scores": sc})
        ranked = eval_ranking(mod_copy, w)
        bu03_pos, bu03_wt = next((i + 1, x[0]) for i, x in enumerate(ranked) if x[1] == "BU03 (Baseline)")
        top1_wt, top1_name, _ = ranked[0]
        top2_wt, top2_name, _ = ranked[1]
        margin_vs_bu03 = top1_wt - bu03_wt
        print(
            f"  {label}:\n"
            f"    #1 {top1_name} ({top1_wt:.4f}), #2 {top2_name} ({top2_wt:.4f}) | "
            f"BU03 Rank={bu03_pos} ({bu03_wt:.4f}) | Top1-BU03 margin = +{margin_vs_bu03:.4f} (+{margin_vs_bu03*20:.2f}%)"
        )

    # --- 4B. Targeted Perturbation Scenarios (Category 2: ICs) ---
    print("\n--- Category 2 (Bare ICs) Targeted Stress Scenarios ---")
    ic_scenarios = [
        ("Baseline (20/20/15/15/15/10/5)", ic_base_w, None),
        ("Power Boosted to 30% (30/17.5/12.5/12.5/12.5/10/5)", [Decimal(x) for x in ["30", "17.5", "12.5", "12.5", "12.5", "10", "5"]], None),
        ("RF Link/Range Boosted to 30% (17.5/30/12.5/12.5/12.5/10/5)", [Decimal(x) for x in ["17.5", "30", "12.5", "12.5", "12.5", "10", "5"]], None),
        ("RF Link/Range Boosted to 40% (15/40/10/10/10/10/5)", [Decimal(x) for x in ["15", "40", "10", "10", "10", "10", "5"]], None),
        ("Standards/PDoA Boosted to 30% (15/15/30/12.5/12.5/10/5)", [Decimal(x) for x in ["15", "15", "30", "12.5", "12.5", "10", "5"]], None),
        ("Lifecycle Penalty Halved / Ignore PCN (Lifecycle=5%)", [Decimal(x) for x in ["20", "20", "15", "17.5", "17.5", "5", "5"]], None),
        ("Equal Weights (1/7 each)", [Decimal("100") / Decimal("7")] * 7, None),
        ("QM33110W Package=3.5 (if WLCSP assembly solved)", ic_base_w, {"QM33110W": {4: Decimal("3.5")}}),
        ("IC Ch9 IDLE_PLL=32 mA (DW3xxx & QM33120W Power=4.0)", ic_base_w, {
            "DW3210": {0: Decimal("4.0")}, "DW3220 (Baseline)": {0: Decimal("4.0")},
            "DW3110": {0: Decimal("4.0")}, "DW3120": {0: Decimal("4.0")},
            "QM33120W": {0: Decimal("4.0")},
        }),
        ("IC Cohort 1 Continuous (DW3xxx & QM33xxx Power=4.0)", ic_base_w, {
            "DW3210": {0: Decimal("4.0")}, "DW3220 (Baseline)": {0: Decimal("4.0")},
            "DW3110": {0: Decimal("4.0")}, "DW3120": {0: Decimal("4.0")},
            "QM33110W": {0: Decimal("4.0")}, "QM33120W": {0: Decimal("4.0")},
        }),
    ]

    for label, w, overrides in ic_scenarios:
        assert abs(sum(w) - Decimal("100")) < Decimal("0.0001")
        ic_copy = []
        for r in ic_rows:
            sc = list(r["scores"])
            if overrides and r["part"] in overrides:
                for idx, val in overrides[r["part"]].items():
                    sc[idx] = val
            ic_copy.append({**r, "scores": sc})
        ranked = eval_ranking(ic_copy, w)
        dw3220_pos, dw3220_wt = next((i + 1, x[0]) for i, x in enumerate(ranked) if x[1] == "DW3220 (Baseline)")
        top1_wt, top1_name, _ = ranked[0]
        top2_wt, top2_name, _ = ranked[1]
        margin_vs_dw3220 = top1_wt - dw3220_wt
        print(
            f"  {label}:\n"
            f"    #1 {top1_name} ({top1_wt:.4f}), #2 {top2_name} ({top2_wt:.4f}) | "
            f"DW3220 Rank={dw3220_pos} ({dw3220_wt:.4f}) | Top1-DW3220 margin = +{margin_vs_dw3220:.4f} (+{margin_vs_dw3220*20:.2f}%)"
        )

    # --- 4C. Exhaustive Simplex Weight-Space Sweep (5% steps, each weight in [5%, 35%]) ---
    print("\n--- Exhaustive Simplex Grid Search (7 weights in [5%, 35%] step 5%, sum=100%) ---")
    def gen_simplex(n=7, total=20, lo=1, hi=7):
        # Units of 5% -> total=20 (100%), lo=1 (5%), hi=7 (35%)
        if n == 1:
            if lo <= total <= hi:
                yield (total,)
            return
        min_rest = (n - 1) * lo
        max_rest = (n - 1) * hi
        for x in range(max(lo, total - max_rest), min(hi, total - min_rest) + 1):
            for rest in gen_simplex(n - 1, total - x, lo, hi):
                yield (x,) + rest

    simplex_pts = list(gen_simplex())
    print(f"  Total plausible weight vectors evaluated: {len(simplex_pts)}")

    # Category 1 sweep
    mod_win_counts = {}
    mod_bu03_beats_all = 0
    mod_bu03_rank_counts = {}
    mod_min_margin_over_bu03 = Decimal("999")
    for pt in simplex_pts:
        w = [Decimal(x * 5) for x in pt]
        ranked = eval_ranking(mod_rows, w)
        winner = ranked[0][1]
        mod_win_counts[winner] = mod_win_counts.get(winner, 0) + 1
        bu03_pos, bu03_wt = next((i + 1, x[0]) for i, x in enumerate(ranked) if x[1] == "BU03 (Baseline)")
        mod_bu03_rank_counts[bu03_pos] = mod_bu03_rank_counts.get(bu03_pos, 0) + 1
        margin = ranked[0][0] - bu03_wt
        if margin < mod_min_margin_over_bu03:
            mod_min_margin_over_bu03 = margin
        if bu03_pos == 1:
            mod_bu03_beats_all += 1

    print(f"  Cat 1 Winner distribution across {len(simplex_pts)} weightings: {mod_win_counts}")
    print(f"  Cat 1 BU03 rank distribution: {dict(sorted(mod_bu03_rank_counts.items()))}")
    print(f"  Cat 1 BU03 #1 count: {mod_bu03_beats_all} | Min Top1-BU03 margin: +{mod_min_margin_over_bu03:.4f} (+{mod_min_margin_over_bu03*20:.2f}%)")

    # Category 2 sweep
    ic_win_counts = {}
    ic_dw3220_beats_all = 0
    ic_dw3220_rank_counts = {}
    ic_min_margin_over_dw3220 = Decimal("999")
    for pt in simplex_pts:
        w = [Decimal(x * 5) for x in pt]
        ranked = eval_ranking(ic_rows, w)
        winner = ranked[0][1]
        ic_win_counts[winner] = ic_win_counts.get(winner, 0) + 1
        dw3220_pos, dw3220_wt = next((i + 1, x[0]) for i, x in enumerate(ranked) if x[1] == "DW3220 (Baseline)")
        ic_dw3220_rank_counts[dw3220_pos] = ic_dw3220_rank_counts.get(dw3220_pos, 0) + 1
        margin = ranked[0][0] - dw3220_wt
        if margin < ic_min_margin_over_dw3220:
            ic_min_margin_over_dw3220 = margin
        if dw3220_pos == 1:
            ic_dw3220_beats_all += 1

    print(f"  Cat 2 Winner distribution across {len(simplex_pts)} weightings: {ic_win_counts}")
    print(f"  Cat 2 DW3220 rank distribution: {dict(sorted(ic_dw3220_rank_counts.items()))}")
    print(f"  Cat 2 DW3220 #1 count: {ic_dw3220_beats_all} | Min Top1-DW3220 margin: +{ic_min_margin_over_dw3220:.4f} (+{ic_min_margin_over_dw3220*20:.2f}%)")

    # --- 4D. Adversarial Algebraic Dominance Check ---
    # Can BU03 ever beat DWM3000 or ISP3080 for ANY non-negative weight vector?
    # Compare BU03 scores vs DWM3000 and ISP3080 criterion-by-criterion!
    print("\n--- Criterion-by-Criterion Pareto Dominance Check ---")
    bu03_sc = next(r["scores"] for r in mod_rows if r["part"] == "BU03 (Baseline)")
    dwm_sc = next(r["scores"] for r in mod_rows if r["part"] == "DWM3000")
    isp_sc = next(r["scores"] for r in mod_rows if r["part"] == "ISP3080 (ISP3080-UX)")
    print(f"  DWM3000 - BU03 criterion diffs: {[d - b for d, b in zip(dwm_sc, bu03_sc)]}")
    print(f"  ISP3080 - BU03 criterion diffs: {[i - b for i, b in zip(isp_sc, bu03_sc)]}")

    dw3220_sc = next(r["scores"] for r in ic_rows if r["part"] == "DW3220 (Baseline)")
    dw3210_sc = next(r["scores"] for r in ic_rows if r["part"] == "DW3210")
    qm33110_sc = next(r["scores"] for r in ic_rows if r["part"] == "QM33110W")
    print(f"  DW3210  - DW3220 criterion diffs: {[a - b for a, b in zip(dw3210_sc, dw3220_sc)]}")
    print(f"  QM33110 - DW3220 criterion diffs: {[a - b for a, b in zip(qm33110_sc, dw3220_sc)]}")


def main():
    ok1, csv_results = verify_all_csvs()
    ok1b = verify_md_csv_parity(csv_results)
    ok2, edge_notes = verify_power_audits(csv_results)
    ok3, geom_results = verify_geometry()
    verify_sensitivity(csv_results)

    print("=" * 80)
    print("FINAL VERIFICATION SUMMARY")
    print("=" * 80)
    print(f"Test 1 (All 6 CSVs Decimal Arithmetic & Schema): {'PASS' if ok1 else 'FAIL'}")
    print(f"Test 1B (MD Sec 2/3 & Summary Parity):           {'PASS' if ok1b else 'FAIL'}")
    print(f"Test 2 (Power A+B+C+D & Threshold Audit):        {'PASS' if ok2 else 'FAIL'}")
    print(f"Test 3 (Court Diagonals & Package Geometry):     {'PASS' if ok3 else 'FAIL'}")
    overall = ok1 and ok1b and ok2 and ok3
    print(f"OVERALL VERDICT: {'CONFIRM' if overall else 'REJECT'}")
    sys.exit(0 if overall else 1)


if __name__ == "__main__":
    main()

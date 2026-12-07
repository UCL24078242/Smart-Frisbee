import csv
import glob
import math
import os
import re

DM_DIR = "/home/ayman/OneDrive/Year 3/Third Year Project/Code/Decision Matrix"

print("=== 1. CSV AUDIT ===")
for path in sorted(glob.glob(os.path.join(DM_DIR, "*.csv"))):
    name = os.path.basename(path)
    with open(path, encoding="utf-8") as f:
        rows = [r for r in csv.reader(f) if r]
    header = rows[0]
    weights = []
    for idx, col in enumerate(header):
        m = re.search(r"\((\d+)%\)$", col.strip())
        if m:
            weights.append((idx, col, int(m.group(1))))
    w_sum = sum(w for _, _, w in weights)
    print(f"\n[{name}] rows={len(rows)-1}, criteria={len(weights)}, weight_sum={w_sum}%")
    assert len(weights) == 7, f"{name}: expected 7 criteria, got {len(weights)}"
    assert w_sum == 100, f"{name}: weights sum to {w_sum}%"

    prev_total = 10.0
    for r_idx, r in enumerate(rows[1:], start=1):
        assert len(r) == len(header), f"{name} row {r_idx}: column count {len(r)} != {len(header)}"
        rank = int(r[0])
        assert rank == r_idx, f"{name} row {r_idx}: rank {rank} != {r_idx}"
        scores = []
        calc_total = 0.0
        for col_idx, col_name, w in weights:
            val = float(r[col_idx])
            assert 1.0 <= val <= 5.0, f"{name} row {r_idx} {col_name}: {val} out of [1,5]"
            assert abs(val * 2 - round(val * 2)) < 1e-9, f"{name} row {r_idx} {col_name}: {val} not 0.5 step"
            scores.append(val)
            calc_total += val * (w / 100.0)
        csv_total = float(r[-2])
        assert abs(calc_total - csv_total) < 1e-9, f"{name} row {r_idx} ({r[1]}): calc {calc_total} != csv {csv_total}"
        assert csv_total <= prev_total + 1e-9, f"{name} row {r_idx}: non-descending order {csv_total} > {prev_total}"
        prev_total = csv_total

        expected_pct = f"{(calc_total / 5.0) * 100.0:.1f}"
        csv_pct_raw = r[-1].strip()
        if name.startswith("uwb "):
            assert csv_pct_raw.endswith("%"), f"{name} row {r_idx}: missing % in {csv_pct_raw}"
        assert csv_pct_raw.rstrip("%") == expected_pct, f"{name} row {r_idx}: pct {csv_pct_raw} != {expected_pct}"
    print(f"  PASS: All {len(rows)-1} rows exact arithmetic, bounds, 0.5-steps, ranking, and % format.")


def parse_md_table(lines, start_header_substr):
    start = None
    for i, line in enumerate(lines):
        if start_header_substr in line and line.strip().startswith("|"):
            start = i
            break
    assert start is not None, f"Could not find table with {start_header_substr}"
    table_lines = []
    for line in lines[start:]:
        if not line.strip().startswith("|"):
            break
        table_lines.append(line.strip())
    headers = [c.strip() for c in table_lines[0].strip("|").split("|")]
    data_rows = []
    for line in table_lines[2:]:
        cells = [c.strip() for c in line.strip("|").split("|")]
        data_rows.append(cells)
    return headers, data_rows


print("\n=== 2. MD <-> CSV PARITY AUDIT ===")
pairs = [
    ("uwb module decision matrix.csv", "uwb module decision matrix.md"),
    ("uwb transceiver ic decision matrix.csv", "uwb transceiver ic decision matrix.md"),
]

for csv_name, md_name in pairs:
    with open(os.path.join(DM_DIR, csv_name), encoding="utf-8") as f:
        csv_rows = [r for r in csv.reader(f) if r]
    with open(os.path.join(DM_DIR, md_name), encoding="utf-8") as f:
        md_lines = f.read().splitlines()

    # Check Section 2 weights
    s2_hdr, s2_rows = parse_md_table(md_lines, "| Evaluation Criterion |")
    s2_weights = []
    for r in s2_rows:
        if "TOTAL" in r[0].upper():
            assert "100%" in r[1], f"{md_name} S2 total != 100%: {r}"
        else:
            m = re.search(r"(\d+)%", r[1])
            assert m, f"{md_name} S2 missing %: {r}"
            s2_weights.append(int(m.group(1)))
    assert sum(s2_weights) == 100, f"{md_name} S2 sum={sum(s2_weights)}"

    csv_weights = [int(re.search(r"\((\d+)%\)$", c).group(1)) for c in csv_rows[0] if re.search(r"\((\d+)%\)$", c)]
    assert s2_weights == csv_weights, f"{md_name} S2 weights {s2_weights} != CSV {csv_weights}"

    # Check Section 3 matrix table
    s3_hdr, s3_rows = parse_md_table(md_lines, "| Rank | Component Candidate |")
    s3_weights = [int(re.search(r"\[(\d+)%\]", c).group(1)) for c in s3_hdr if re.search(r"\[(\d+)%\]", c)]
    assert s3_weights == csv_weights, f"{md_name} S3 weights {s3_weights} != CSV {csv_weights}"
    assert len(s3_rows) == len(csv_rows) - 1, f"{md_name} S3 row count {len(s3_rows)} != {len(csv_rows)-1}"

    csv_w_indices = [i for i, c in enumerate(csv_rows[0]) if re.search(r"\((\d+)%\)$", c)]
    for idx, (cr, mr) in enumerate(zip(csv_rows[1:], s3_rows), start=1):
        mr_clean = [c.replace("**", "").strip() for c in mr]
        assert int(mr_clean[0]) == int(cr[0]), f"{md_name} row {idx} rank mismatch"
        for k, ci in enumerate(csv_w_indices):
            mv = float(mr_clean[3 + k])
            cv = float(cr[ci])
            assert abs(mv - cv) < 1e-9, f"{md_name} row {idx} ({cr[1]}) crit {k+1}: md {mv} != csv {cv}"
        md_tot_str = mr_clean[-2]
        assert re.match(r"^\d\.\d{3}$", md_tot_str), f"{md_name} row {idx}: MD total {md_tot_str} not 3 decimals"
        assert abs(float(md_tot_str) - float(cr[-2])) < 1e-9, f"{md_name} row {idx} total mismatch"
        md_pct_str = mr_clean[-1]
        assert md_pct_str == cr[-1], f"{md_name} row {idx} pct {md_pct_str} != {cr[-1]}"

    # Check Power Efficiency Audit table
    pwr_hdr, pwr_rows = parse_md_table(md_lines, "Sub-Score A")
    print(f"\n[{md_name}] S2/S3/CSV exact parity PASS ({len(s3_rows)} rows). Power audit rows={len(pwr_rows)}:")
    for pr in pwr_rows:
        pr_clean = [c.replace("**", "").strip() for c in pr]
        sub_vals = []
        for cell in pr_clean[2:6]:
            m = re.match(r"^([0-9]+(?:\.[0-9]+)?)", cell)
            assert m, f"Cannot parse subscore from {cell}"
            sub_vals.append(float(m.group(1)))
        raw_sum = float(pr_clean[6].strip("`"))
        final_score = float(pr_clean[7])
        assert abs(sum(sub_vals) - raw_sum) < 1e-9, f"{md_name} power audit {pr_clean[0]}: sum {sum(sub_vals)} != {raw_sum}"
        # Check rounding rule: floor to 0.5 step? Let's print diff
        diff = raw_sum - final_score
        print(f"  - {pr_clean[0]}: {sub_vals} = {raw_sum:.2f} -> {final_score:.1f} (diff={diff:.2f})")

print("\n=== 3. COURT DIAGONALS AUDIT ===")
cases = [
    ("Primary 40x20 m", 40.0, 20.0, 44.721, "44.72"),
    ("EUF Max 44x22 m", 44.0, 22.0, 49.193, "49.19"),
    ("EUF Min 36x18 m", 36.0, 18.0, 40.249, "40.25"),
    ("UKU Min 30x15 m", 30.0, 15.0, 33.541, "33.54"),
    ("USAU 4s 53x25 yd", 53 * 0.9144, 25 * 0.9144, 53.584, "53.58"),
]
for label, L, W, exp3, exp2 in cases:
    d = math.hypot(L, W)
    print(f"  {label}: exact={d:.6f}, 3dp={d:.3f} (expected {exp3:.3f}), 2dp={d:.2f} (expected {exp2})")
    assert f"{d:.3f}" == f"{exp3:.3f}"
    assert f"{d:.2f}" == exp2

print("\n=== 4. SUMMARY DELTA AUDIT ===")
with open(os.path.join(DM_DIR, "uwb module decision matrix.csv")) as f:
    m1 = {r[1]: (int(r[0]), float(r[-2]), float(r[-1].rstrip("%"))) for r in list(csv.reader(f))[1:] if r}
with open(os.path.join(DM_DIR, "uwb transceiver ic decision matrix.csv")) as f:
    m2 = {r[1]: (int(r[0]), float(r[-2]), float(r[-1].rstrip("%"))) for r in list(csv.reader(f))[1:] if r}

bu03 = m1["BU03 (Baseline)"]
dwm3000 = m1["DWM3000"]
isp3080 = m1["ISP3080 (ISP3080-UX)"]
print(f"  Cat1 DWM3000 - BU03: +{dwm3000[1]-bu03[1]:.3f} (+{dwm3000[2]-bu03[2]:.1f}%)")
print(f"  Cat1 ISP3080 - BU03: +{isp3080[1]-bu03[1]:.3f} (+{isp3080[2]-bu03[2]:.1f}%)")
assert abs((dwm3000[1] - bu03[1]) - 0.950) < 1e-9
assert abs((dwm3000[2] - bu03[2]) - 19.0) < 1e-9
assert abs((isp3080[1] - bu03[1]) - 0.800) < 1e-9
assert abs((isp3080[2] - bu03[2]) - 16.0) < 1e-9

dw3220 = m2["DW3220 (Baseline)"]
dw3210 = m2["DW3210"]
qm33110w = m2["QM33110W"]
print(f"  Cat2 DW3210 - DW3220: +{dw3210[1]-dw3220[1]:.3f} (+{dw3210[2]-dw3220[2]:.1f}%)")
print(f"  Cat2 QM33110W - DW3220: +{qm33110w[1]-dw3220[1]:.3f} (+{qm33110w[2]-dw3220[2]:.1f}%)")
assert abs((dw3210[1] - dw3220[1]) - 0.400) < 1e-9
assert abs((dw3210[2] - dw3220[2]) - 8.0) < 1e-9
assert abs((qm33110w[1] - dw3220[1]) - 0.225) < 1e-9
assert abs((qm33110w[2] - dw3220[2]) - 4.5) < 1e-9
print("  PASS: All summary deltas verified.")

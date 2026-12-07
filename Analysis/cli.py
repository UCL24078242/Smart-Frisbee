"""Headless CLI for batch-processing Smart Frisbee telemetry CSVs."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

from frisbee_analyzer import (
    ProcessingConfig,
    SegmentationConfig,
    analyze_recording_diagnostics,
    build_session_summary,
    detect_throws,
    load_flight_csv,
    process_throw,
    slice_throw,
)


def _collect_csv_paths(inputs: list[str]) -> list[Path]:
    paths: list[Path] = []
    for item in inputs:
        p = Path(item)
        if p.is_dir():
            paths.extend(sorted(p.glob("*.csv")))
        elif p.is_file() and p.suffix.lower() == ".csv":
            paths.append(p)
        else:
            raise FileNotFoundError(f"Input path not found or not a CSV/directory: {item}")
    # Deduplicate while preserving order
    seen: set[Path] = set()
    unique: list[Path] = []
    for p in paths:
        rp = p.resolve()
        if rp not in seen:
            seen.add(rp)
            unique.append(p)
    return unique


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Batch-process Smart Frisbee IMU telemetry CSVs into summary metrics, diagnostics, and per-throw CSVs."
    )
    parser.add_argument(
        "inputs",
        nargs="+",
        help="One or more CSV files or session directories containing *.csv files.",
    )
    parser.add_argument(
        "--mode",
        choices=["minimal", "full"],
        default="full",
        help="Processing mode: 'minimal' (transparent local integration) or 'full' (filtered, world-rotated, ZUPT-detrended).",
    )
    parser.add_argument(
        "--out",
        default="Analysis/outputs",
        help="Output directory for summary.csv, summary.json, diagnostics.json, and throws/*.csv.",
    )
    parser.add_argument(
        "--inverted",
        action=argparse.BooleanOptionalAction,
        default=True,
        help="Apply 180-deg roll remap for inverted (Z-down) IMU mounting in full mode.",
    )
    parser.add_argument(
        "--filter",
        choices=["butterworth", "savgol", "none"],
        default="butterworth",
        help="Signal filter type in full mode.",
    )
    parser.add_argument(
        "--cutoff-hz",
        type=float,
        default=15.0,
        help="Butterworth low-pass cutoff frequency (Hz).",
    )
    parser.add_argument(
        "--spin-thresh",
        type=float,
        default=400.0,
        help="Spin burst threshold in deg/s for throw core detection.",
    )
    parser.add_argument(
        "--min-peak-spin",
        type=float,
        default=600.0,
        help="Minimum peak spin (deg/s) required to accept a detected throw.",
    )
    parser.add_argument(
        "--min-burst-dur",
        type=float,
        default=0.15,
        help="Minimum high-spin burst duration (seconds).",
    )
    parser.add_argument(
        "--merge-gap",
        type=float,
        default=0.25,
        help="Merge adjacent bursts separated by less than this duration (seconds).",
    )

    args = parser.parse_args()

    csv_paths = _collect_csv_paths(args.inputs)
    if not csv_paths:
        print("No CSV files found in the provided inputs.")
        return 1

    seg_cfg = SegmentationConfig(
        spin_burst_thresh_dps=args.spin_thresh,
        min_peak_spin_dps=args.min_peak_spin,
        min_burst_duration_s=args.min_burst_dur,
        merge_gap_s=args.merge_gap,
    )
    proc_cfg = ProcessingConfig(
        mode=args.mode,
        filter_type="none" if args.mode == "minimal" else args.filter,
        butter_cutoff_hz=args.cutoff_hz,
        imu_mounted_inverted=args.inverted if args.mode == "full" else False,
        apply_zupt_drift_correction=(args.mode == "full"),
    )

    out_dir = Path(args.out)
    throws_dir = out_dir / "throws"
    out_dir.mkdir(parents=True, exist_ok=True)
    throws_dir.mkdir(parents=True, exist_ok=True)

    summary_pairs = []
    diagnostics_list: list[dict[str, Any]] = []

    for csv_path in csv_paths:
        raw_df = load_flight_csv(csv_path)
        segs = detect_throws(raw_df, seg_cfg)
        file_proc = []
        for seg in segs:
            sliced = slice_throw(raw_df, seg)
            proc = process_throw(sliced, seg, proc_cfg)
            summary_pairs.append((seg, proc))
            file_proc.append(proc)
            proc.to_csv(throws_dir / f"{seg.throw_id}_{args.mode}.csv", index=False)

        diag = analyze_recording_diagnostics(raw_df, segs, file_proc, proc_cfg)
        diagnostics_list.append(diag)

    summary_df = build_session_summary(summary_pairs, proc_cfg)
    summary_df.to_csv(out_dir / "summary.csv", index=False)
    summary_df.to_json(out_dir / "summary.json", orient="records", indent=2)

    with open(out_dir / "diagnostics.json", "w", encoding="utf-8") as fp:
        json.dump(diagnostics_list, fp, indent=2, default=str)

    print(f"Processed {len(csv_paths)} file(s) -> {len(summary_df)} detected throw(s) [{args.mode} mode]")
    print(f"Outputs written to: {out_dir.resolve()}")

    if not summary_df.empty:
        cols = [
            "throw_id",
            "flight_duration_s",
            "peak_spin_rpm",
            "peak_release_accel_ms2",
            "est_release_speed_ms",
            "raw_fw_speed_at_release_ms",
            "release_hyzer_deg",
            "release_nose_pitch_deg",
        ]
        print("\n=== Throw Summary ===")
        print(summary_df[cols].to_string(index=False))

    print("\n=== Recording Diagnostics ===")
    for diag in diagnostics_list:
        print(
            f"- {diag['source_file']}: {diag['detected_throws']} throws | "
            f"max_dt={diag['max_dt_ms']}ms | fw_max_spd={diag['fw_max_speed_ms']}m/s | "
            f"mag==gyro={diag['mag_mirrors_gyro']}"
        )
        for w in diag["warnings"]:
            print(f"    * {w}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())

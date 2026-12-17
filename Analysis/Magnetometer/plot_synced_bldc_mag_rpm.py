"""Plot BLDC Measured RPM, BLDC Target RPM, Gyroscope RPM, and Magnetometer RPM from a synced BLDC CSV.

The Magnetometer RPM is computed using ``plot_mag_rpm_steps.compute_mag_rpm_steps``
with the Paper (Lee et al. 2018) ``mx_ut`` method, 60 Hz Equiripple FIR low-pass
filter, ±1.0 µT window deadband, and true mean sampling rate.
"""

from __future__ import annotations

import argparse
from pathlib import Path
import sys

import numpy as np
import pandas as pd

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from plot_mag_rpm_steps import MagRpmParams, compute_mag_rpm_steps

DEFAULT_CSV = (
    SCRIPT_DIR.parent
    / "Data Collection"
    / "15Dec"
    / "smart_frisbee_raw_flight_02_20261215_120832_synced_bldc.csv"
)
GYRO_CLIP_RPM = 4000.0 / 6.0  # 666.67 RPM for ICM-42686-P +/-4000 dps


def compute_true_mean_fs_hz(timestamp_ms: np.ndarray) -> float:
    """Compute true mean sampling rate from positive millisecond timestamp deltas."""
    pos_dt_ms = np.diff(timestamp_ms)
    pos_dt_ms = pos_dt_ms[np.isfinite(pos_dt_ms) & (pos_dt_ms > 0.0)]
    if len(pos_dt_ms) == 0:
        return 300.0
    fs_hz = float(1000.0 / np.mean(pos_dt_ms))
    return fs_hz if (np.isfinite(fs_hz) and fs_hz > 0.0) else 300.0


def build_synced_rpm_figure(
    csv_path: Path,
    output_path: Path | None = None,
    *,
    show_plot: bool = False,
) -> Path:
    """Load a synced BLDC CSV, compute Magnetometer RPM, and render the 2-panel comparison figure."""
    import matplotlib

    if not show_plot:
        matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    df = pd.read_csv(csv_path)
    required_cols = (
        "timestamp_ms",
        "sync_elapsed_s",
        "bldc_measured_rpm",
        "bldc_target_rpm",
        "frisbee_gyro_rpm",
        "mx_ut",
        "my_ut",
    )
    missing = [col for col in required_cols if col not in df.columns]
    if missing:
        raise ValueError(f"CSV missing required columns: {missing}")

    df = df.copy()
    df["timestamp_ms"] = pd.to_numeric(df["timestamp_ms"], errors="coerce")
    df = df.dropna(subset=["timestamp_ms"]).reset_index(drop=True)

    t_s = pd.to_numeric(df["sync_elapsed_s"], errors="coerce").to_numpy(dtype=float)
    bldc_meas = pd.to_numeric(df["bldc_measured_rpm"], errors="coerce").to_numpy(dtype=float)
    bldc_target = pd.to_numeric(df["bldc_target_rpm"], errors="coerce").to_numpy(dtype=float)
    gyro_rpm = pd.to_numeric(df["frisbee_gyro_rpm"], errors="coerce").to_numpy(dtype=float)

    fs_mean_hz = compute_true_mean_fs_hz(df["timestamp_ms"].to_numpy(dtype=float))
    params = MagRpmParams(
        window_size=128,
        zero_pad_k=16384 - 128,
        step_size=16,
        sampling_hz=fs_mean_hz,
        method="paper",
        paper_axis="mx_ut",
        paper_remove_mean=True,
        lowpass_enabled=True,
        lowpass_cutoff_hz=60.0,
        deadband_enabled=True,
        deadband_ut=1.0,
    )
    mag_res = compute_mag_rpm_steps(df, params)
    mag_rpm = mag_res.interp_rpm
    if len(mag_rpm) != len(df):
        raise RuntimeError(
            f"Length mismatch: compute_mag_rpm_steps returned {len(mag_rpm)} rows, expected {len(df)}"
        )

    fig, (ax1, ax2) = plt.subplots(
        2,
        1,
        figsize=(13.5, 7.8),
        sharex=True,
        gridspec_kw={"height_ratios": [2.3, 1.0]},
    )

    # Panel 1: Spin Rate Comparison
    ax1.step(
        t_s,
        bldc_target,
        where="post",
        color="#000000",
        linestyle="--",
        linewidth=1.5,
        zorder=3,
        label="BLDC Target RPM",
    )
    ax1.plot(
        t_s,
        bldc_meas,
        color="#1d4ed8",
        linewidth=2.0,
        zorder=5,
        label="BLDC Measured RPM",
    )
    ax1.plot(
        t_s,
        gyro_rpm,
        color="#16a34a",
        linewidth=1.5,
        alpha=0.9,
        zorder=6,
        label="Gyroscope RPM (|gz|/6)",
    )
    ax1.plot(
        t_s,
        mag_rpm,
        color="#9333ea",
        linewidth=1.2,
        alpha=0.82,
        zorder=4,
        label="Magnetometer RPM (Paper mx_ut, LPF 60 Hz, ±1 µT)",
    )
    ax1.axhline(
        GYRO_CLIP_RPM,
        color="#dc2626",
        linestyle=":",
        linewidth=1.2,
        zorder=2,
        label=f"Gyro Saturation Limit ({GYRO_CLIP_RPM:.1f} RPM)",
    )

    max_non_target_rpm = max(
        float(np.nanmax(bldc_meas)),
        float(np.nanmax(gyro_rpm)),
        float(np.nanmax(mag_rpm)),
    )
    y_top = max(4100.0, max_non_target_rpm * 1.22)
    ax1.set_ylim(-80.0, y_top)
    ax1.set_xlim(float(np.nanmin(t_s)), float(np.nanmax(t_s)))

    # Annotate off-scale target command spikes if any exceed y_top
    over_mask = np.isfinite(bldc_target) & (bldc_target > y_top)
    if np.any(over_mask):
        idx_over = np.flatnonzero(over_mask)
        t_spike_start = float(t_s[idx_over[0]])
        t_spike_end = float(t_s[idx_over[-1]])
        t_spike_mid = 0.5 * (t_spike_start + t_spike_end)
        peak_target = float(np.nanmax(bldc_target[idx_over]))
        ax1.annotate(
            f"Target spike: {peak_target:,.0f} RPM\n({t_spike_start:.1f}–{t_spike_end:.1f} s)",
            xy=(t_spike_mid, y_top),
            xytext=(max(float(t_s[0]) + 1.0, t_spike_mid - 16.0), y_top * 0.88),
            fontsize=8.5,
            fontweight="bold",
            color="#111827",
            bbox=dict(boxstyle="round,pad=0.3", facecolor="#f3f4f6", edgecolor="#374151", alpha=0.94),
            arrowprops=dict(arrowstyle="->", color="#000000", lw=1.3),
        )

    ax1.set_title(
        f"{csv_path.name} — Spin Rate Comparison\n"
        f"Mag: Paper mx_ut | n=128, N=16,384, fs={fs_mean_hz:.1f} Hz | Equiripple LPF 60 Hz | Deadband ±1.0 µT",
        loc="left",
        fontsize=10.5,
        fontweight="bold",
    )
    ax1.set_ylabel("Spin Rate (RPM)", fontsize=9.5)
    ax1.grid(True, alpha=0.3)
    ax1.legend(loc="upper left", ncol=2, fontsize=8.5, framealpha=0.92)

    # Panel 2: Error vs BLDC Measured RPM
    mag_err = mag_rpm - bldc_meas
    gyro_err = gyro_rpm - bldc_meas

    ax2.plot(
        t_s,
        mag_err,
        color="#9333ea",
        linewidth=1.0,
        alpha=0.8,
        label="Magnetometer − BLDC (RPM)",
    )
    ax2.plot(
        t_s,
        gyro_err,
        color="#16a34a",
        linewidth=1.1,
        alpha=0.88,
        label="Gyroscope − BLDC (RPM)",
    )
    ax2.axhline(0.0, color="#111827", linewidth=0.8, alpha=0.55)

    active_mask = np.isfinite(bldc_meas) & (bldc_meas > 50.0)
    unsat_mask = active_mask & (bldc_meas < 650.0) & np.isfinite(gyro_rpm)
    mag_mae = float(np.mean(np.abs(mag_err[active_mask]))) if np.any(active_mask) else float("nan")
    mag_med = float(np.median(mag_err[active_mask])) if np.any(active_mask) else float("nan")
    gyro_mae = float(np.mean(np.abs(gyro_err[unsat_mask]))) if np.any(unsat_mask) else float("nan")

    ax2.text(
        0.012,
        0.06,
        f"Active (BLDC > 50 RPM): Mag MAE = {mag_mae:.1f} RPM, Median err = {mag_med:+.1f} RPM  |  "
        f"Unsat Gyro (50–650 RPM) MAE = {gyro_mae:.1f} RPM",
        transform=ax2.transAxes,
        va="bottom",
        ha="left",
        fontsize=8.3,
        fontweight="bold",
        color="#1e293b",
        bbox=dict(boxstyle="round,pad=0.25", facecolor="#f8fafc", edgecolor="#94a3b8", alpha=0.92),
    )

    ax2.set_ylabel("Error vs BLDC (RPM)", fontsize=9.5)
    ax2.set_xlabel("Synchronized Time (s)", fontsize=9.5)
    ax2.grid(True, alpha=0.3)
    ax2.legend(loc="upper left", fontsize=8.5, framealpha=0.92)

    fig.tight_layout()
    out_path = output_path or (csv_path.parent / f"{csv_path.stem}_rpm_comparison.png")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(out_path, dpi=250)
    if show_plot:
        plt.show()
    plt.close(fig)

    print(f"Input CSV        : {csv_path}")
    print(f"Output PNG       : {out_path}")
    print(f"True mean fs     : {fs_mean_hz:.3f} Hz ({len(df)} samples)")
    print(f"Peak BLDC Meas   : {float(np.nanmax(bldc_meas)):.1f} RPM")
    print(f"Peak Gyroscope   : {float(np.nanmax(gyro_rpm)):.1f} RPM")
    print(f"Peak Magnetometer: {float(np.nanmax(mag_rpm)):.1f} RPM")
    print(f"Active Mag MAE   : {mag_mae:.1f} RPM (Median err: {mag_med:+.1f} RPM)")
    print(f"Unsat Gyro MAE   : {gyro_mae:.1f} RPM")
    return out_path


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Plot BLDC measured/target RPM, gyroscope RPM, and magnetometer RPM from a synced BLDC CSV."
    )
    parser.add_argument(
        "csv_path",
        nargs="?",
        type=Path,
        default=DEFAULT_CSV,
        help="Path to *_synced_bldc.csv file.",
    )
    parser.add_argument(
        "-o",
        "--output",
        type=Path,
        default=None,
        help="Output PNG path (default: <csv_dir>/<csv_stem>_rpm_comparison.png).",
    )
    parser.add_argument(
        "--show",
        action="store_true",
        help="Display the figure interactively after saving.",
    )
    args = parser.parse_args(argv)
    build_synced_rpm_figure(args.csv_path, args.output, show_plot=args.show)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

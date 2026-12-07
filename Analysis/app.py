"""Smart Frisbee Telemetry Analyzer — 4-Tab Interactive Streamlit Dashboard."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd
import streamlit as st

from frisbee_analyzer import (
    MagSpinConfig,
    ProcessingConfig,
    SegmentationConfig,
    ThrowSegment,
    analyze_recording_diagnostics,
    apply_mag_spin_config,
    build_session_summary,
    compute_throw_metrics,
    detect_throws,
    discover_sessions,
    load_flight_csv,
    process_throw,
    slice_throw,
)
from frisbee_analyzer.plots import (
    plot_diagnostics_overview,
    plot_multi_throw_overlay,
    plot_raw_recording_overview,
    plot_session_distributions,
    plot_throw_deep_dive,
)

WORKSPACE_ROOT = Path(__file__).resolve().parent.parent
DATA_ROOT = WORKSPACE_ROOT / "Data Collection"

st.set_page_config(
    page_title="Smart Frisbee Telemetry Analyzer",
    page_icon="🥏",
    layout="wide",
)


def _fmt_mean_sd(series: pd.Series, decimals: int = 1, suffix: str = "") -> str:
    clean = series.dropna()
    if clean.empty:
        return "N/A"
    mean = float(clean.mean())
    std = float(clean.std(ddof=1)) if len(clean) > 1 else 0.0
    return f"{mean:.{decimals}f} ± {std:.{decimals}f}{suffix}"


def _run_pipeline(
    raw_recordings: list[pd.DataFrame],
    seg_cfg: SegmentationConfig,
    proc_cfg: ProcessingConfig,
    mag_cfg: MagSpinConfig | None = None,
) -> tuple[
    dict[str, pd.DataFrame],
    dict[str, list[ThrowSegment]],
    list[tuple[ThrowSegment, pd.DataFrame, pd.DataFrame]],
    pd.DataFrame,
    pd.DataFrame,
]:
    raw_by_name: dict[str, pd.DataFrame] = {}
    throws_by_file: dict[str, list[ThrowSegment]] = {}
    all_throws: list[tuple[ThrowSegment, pd.DataFrame, pd.DataFrame]] = []
    summary_pairs: list[tuple[ThrowSegment, pd.DataFrame]] = []
    diag_rows: list[dict[str, Any]] = []

    for orig_df in raw_recordings:
        raw_df = apply_mag_spin_config(orig_df, mag_cfg)
        name = str(raw_df.attrs.get("source_name", "recording.csv"))
        raw_by_name[name] = raw_df

        segs = detect_throws(raw_df, seg_cfg)
        throws_by_file[name] = segs

        file_proc_throws: list[pd.DataFrame] = []
        for seg in segs:
            sliced = slice_throw(raw_df, seg)
            proc = process_throw(sliced, seg, proc_cfg)
            all_throws.append((seg, raw_df, proc))
            summary_pairs.append((seg, proc))
            file_proc_throws.append(proc)

        diag_rows.append(
            analyze_recording_diagnostics(raw_df, segs, file_proc_throws, proc_cfg)
        )

    summary_df = build_session_summary(summary_pairs, proc_cfg)
    diag_df = pd.DataFrame(diag_rows) if diag_rows else pd.DataFrame()
    return raw_by_name, throws_by_file, all_throws, summary_df, diag_df


def main() -> None:
    st.title("Smart Frisbee IMU Telemetry Analyzer")
    st.caption(
        "Offline post-processing, multi-throw segmentation, and firmware diagnostics "
        "for 100 Hz ESP32 + ICM-42686-P flight CSVs."
    )

    # ------------------------------------------------------------------
    # Sidebar: Data Source, Processing Mode, Segmentation Controls
    # ------------------------------------------------------------------
    with st.sidebar:
        st.header("1. Data Source")
        source_mode = st.radio(
            "Load telemetry from",
            options=["Workspace Session (Data Collection/)", "Upload CSV Files"],
            index=0,
        )

        raw_recordings: list[pd.DataFrame] = []
        active_session_label = "Uploaded Files"

        if source_mode == "Workspace Session (Data Collection/)":
            sessions = discover_sessions(DATA_ROOT)
            if not sessions:
                st.warning(f"No CSV sessions found under `{DATA_ROOT}`.")
            else:
                session_keys = list(sessions.keys())
                default_idx = (
                    session_keys.index("3Dec/SmallRoom_Backhand")
                    if "3Dec/SmallRoom_Backhand" in session_keys
                    else 0
                )
                selected_session = st.selectbox(
                    "Session folder",
                    options=session_keys,
                    index=default_idx,
                )
                active_session_label = selected_session
                for csv_path in sessions[selected_session]:
                    try:
                        raw_recordings.append(load_flight_csv(csv_path))
                    except Exception as exc:
                        st.error(f"Failed to load {csv_path.name}: {exc}")
        else:
            uploaded = st.file_uploader(
                "Drop one or more Smart Frisbee CSVs",
                type=["csv"],
                accept_multiple_files=True,
            )
            if uploaded:
                for up in uploaded:
                    try:
                        raw_recordings.append(load_flight_csv(up, name=up.name))
                    except Exception as exc:
                        st.error(f"Failed to load {up.name}: {exc}")

        st.divider()
        st.header("2. Processing Mode")
        mode_choice = st.radio(
            "Pipeline Mode",
            options=["Full", "Minimal"],
            index=0,
            help=(
                "Full: Butterworth/SavGol filtering, inverted mount roll remap, "
                "ZYX world-frame rotation, and ZUPT velocity detrending. "
                "Minimal: Transparent phase slicing, angle unwrapping, and local "
                "body-frame bias-subtracted integration."
            ),
        )

        if mode_choice == "Full":
            with st.expander("Full Processing Options", expanded=True):
                filter_type = st.selectbox(
                    "Signal Filter",
                    options=["butterworth", "savgol", "none"],
                    index=0,
                )
                cutoff_hz = st.slider(
                    "Butterworth Cutoff (Hz)",
                    min_value=5.0,
                    max_value=40.0,
                    value=15.0,
                    step=1.0,
                    disabled=(filter_type != "butterworth"),
                )
                savgol_win = st.slider(
                    "Savitzky-Golay Window (samples)",
                    min_value=5,
                    max_value=21,
                    value=9,
                    step=2,
                    disabled=(filter_type != "savgol"),
                )
                imu_inverted = st.checkbox(
                    "IMU Mounted Inverted (Z-down)",
                    value=True,
                    help="Remaps resting ~+-170° roll to ~0° for true hyzer/anhyzer angle.",
                )
                zero_att = st.checkbox(
                    "Zero Attitude to Pre-Throw",
                    value=False,
                    help="Subtract median pre-throw roll & pitch from each throw.",
                )
                zupt_detrend = st.checkbox(
                    "ZUPT Drift Detrending",
                    value=True,
                    help="Linearly removes residual velocity drift between wind-up and rest.",
                )
            proc_cfg = ProcessingConfig(
                mode="full",
                filter_type=filter_type,  # type: ignore[arg-type]
                butter_cutoff_hz=cutoff_hz,
                savgol_window=savgol_win,
                imu_mounted_inverted=imu_inverted,
                zero_attitude_to_prethrow=zero_att,
                apply_zupt_drift_correction=zupt_detrend,
            )
        else:
            with st.expander("Minimal Processing Options", expanded=True):
                minimal_smooth = st.checkbox(
                    "Light Savitzky-Golay Smoothing (5-pt)",
                    value=False,
                )
            proc_cfg = ProcessingConfig(
                mode="minimal",
                filter_type="none",
                minimal_smooth=minimal_smooth,
                imu_mounted_inverted=False,
                zero_attitude_to_prethrow=False,
                apply_zupt_drift_correction=False,
            )

        st.divider()
        st.header("3. Throw Segmentation")
        with st.expander("Segmentation Thresholds", expanded=False):
            spin_burst_thresh = st.number_input(
                "Spin burst threshold (deg/s)",
                min_value=100.0,
                max_value=1000.0,
                value=400.0,
                step=25.0,
            )
            min_peak_spin = st.number_input(
                "Min peak spin (deg/s)",
                min_value=200.0,
                max_value=1500.0,
                value=600.0,
                step=50.0,
            )
            min_burst_dur = st.number_input(
                "Min burst duration (s)",
                min_value=0.05,
                max_value=1.0,
                value=0.15,
                step=0.05,
            )
            merge_gap = st.number_input(
                "Merge gap (s)",
                min_value=0.05,
                max_value=1.0,
                value=0.25,
                step=0.05,
            )
            pad_pre_post = st.number_input(
                "Pre/Post context padding (s)",
                min_value=0.10,
                max_value=1.50,
                value=0.50,
                step=0.10,
            )

        seg_cfg = SegmentationConfig(
            spin_burst_thresh_dps=float(spin_burst_thresh),
            min_peak_spin_dps=float(min_peak_spin),
            min_burst_duration_s=float(min_burst_dur),
            merge_gap_s=float(merge_gap),
            pad_pre_s=float(pad_pre_post),
            pad_post_s=float(pad_pre_post),
        )

        with st.sidebar.expander("Magnetometer RPM (FFT & Gates)", expanded=False):
            mag_sampling_hz = st.number_input(
                "Sampling Hz override (0 = Auto)",
                min_value=0.0,
                max_value=2000.0,
                value=0.0,
                step=50.0,
            )
            mag_window_n = st.number_input(
                "Window size n (samples)",
                min_value=16,
                max_value=2048,
                value=128,
                step=16,
            )
            pad_preset = st.selectbox(
                "Zero-padding k (FFT length)",
                options=[
                    "512 total (fast default)",
                    "2048 total",
                    "16384 = 2^14 (paper rec.)",
                    "Custom k",
                ],
                index=0,
            )
            if pad_preset == "512 total (fast default)":
                mag_zero_pad_k = max(0, 512 - int(mag_window_n))
            elif pad_preset == "2048 total":
                mag_zero_pad_k = max(0, 2048 - int(mag_window_n))
            elif pad_preset == "16384 = 2^14 (paper rec.)":
                mag_zero_pad_k = max(0, 16384 - int(mag_window_n))
            else:
                mag_zero_pad_k = int(
                    st.number_input(
                        "Custom zero-padding k (samples)",
                        min_value=0,
                        max_value=65536,
                        value=384,
                        step=128,
                    )
                )
            padded_total = int(mag_window_n) + int(mag_zero_pad_k)
            ref_fs = float(mag_sampling_hz) if mag_sampling_hz > 0.0 else 300.0
            st.caption(
                f"FFT length n+k = {padded_total} | Δf ≈ {ref_fs / max(1, padded_total):.4f} Hz "
                f"({60.0 * ref_fs / max(1, padded_total):.2f} RPM/bin @ {ref_fs:.0f} Hz)"
            )
            mag_step_size = st.number_input(
                "Window step size (samples)",
                min_value=1,
                max_value=256,
                value=16,
                step=4,
            )
            mag_min_ac_ut = st.number_input(
                "Min AC field (µT)",
                min_value=0.0,
                max_value=25.0,
                value=4.5,
                step=0.5,
            )
            mag_min_snr = st.number_input(
                "Min FFT peak-to-median SNR",
                min_value=1.0,
                max_value=15.0,
                value=3.0,
                step=0.5,
            )
            mag_min_spin_hz = st.number_input(
                "Min spin frequency (Hz)",
                min_value=0.0,
                max_value=5.0,
                value=0.5,
                step=0.25,
            )

        mag_cfg = MagSpinConfig(
            window_size=int(mag_window_n),
            zero_pad_k=int(mag_zero_pad_k),
            step_size=int(mag_step_size),
            sampling_hz=float(mag_sampling_hz) if mag_sampling_hz > 0.0 else None,
            min_spin_hz=float(mag_min_spin_hz),
            min_ac_field_ut=float(mag_min_ac_ut),
            min_peak_snr=float(mag_min_snr),
        )

    if not raw_recordings:
        st.info("Select a workspace session or upload CSV files in the sidebar to begin.")
        return

    raw_by_name, throws_by_file, all_throws, summary_df, diag_df = _run_pipeline(
        raw_recordings, seg_cfg, proc_cfg, mag_cfg
    )

    throw_map: dict[str, tuple[ThrowSegment, pd.DataFrame, pd.DataFrame]] = {
        seg.throw_id: (seg, raw_df, proc_df) for seg, raw_df, proc_df in all_throws
    }

    tab1, tab2, tab3, tab4 = st.tabs(
        [
            "Session Overview",
            "Single-Throw & Raw Inspector",
            "Multi-Throw Overlay",
            "Firmware Diagnostics",
        ]
    )

    # ------------------------------------------------------------------
    # Tab 1: Session Overview & Summary Table
    # ------------------------------------------------------------------
    with tab1:
        st.subheader(f"Session: {active_session_label} ({proc_cfg.mode.title()} Mode)")

        c1, c2, c3, c4, c5, c6 = st.columns(6)
        c1.metric("Recordings", len(raw_recordings))
        c2.metric("Detected Throws", len(all_throws))
        if not summary_df.empty:
            c3.metric("Peak Spin (RPM)", _fmt_mean_sd(summary_df["peak_spin_rpm"], 1))
            c4.metric("Flight Dur (s)", _fmt_mean_sd(summary_df["flight_duration_s"], 2, "s"))
            c5.metric(
                "Est. Release Speed",
                _fmt_mean_sd(summary_df["est_release_speed_ms"], 2, " m/s"),
            )
            c6.metric(
                "Release Hyzer",
                _fmt_mean_sd(summary_df["release_hyzer_deg"], 1, "°"),
            )
        else:
            c3.metric("Peak Spin (RPM)", "N/A")
            c4.metric("Flight Dur (s)", "N/A")
            c5.metric("Est. Release Speed", "N/A")
            c6.metric("Release Hyzer", "N/A")

        if summary_df.empty:
            st.warning(
                "No throws matched the current segmentation thresholds. "
                "Lower the spin burst / peak spin thresholds in the sidebar."
            )
        else:
            with st.expander("Filter Summary Table", expanded=False):
                file_opts = sorted(summary_df["source_file"].unique().tolist())
                sel_files = st.multiselect(
                    "Filter by source file",
                    options=file_opts,
                    default=file_opts,
                )
                dir_opts = sorted(summary_df["spin_direction"].unique().tolist())
                sel_dirs = st.multiselect(
                    "Filter by spin direction",
                    options=dir_opts,
                    default=dir_opts,
                )
                filtered_summary = summary_df[
                    summary_df["source_file"].isin(sel_files)
                    & summary_df["spin_direction"].isin(sel_dirs)
                ]
            if "filtered_summary" not in locals():
                filtered_summary = summary_df

            st.dataframe(filtered_summary, width="stretch", hide_index=True)

            dl1, dl2, _ = st.columns([1, 1, 4])
            dl1.download_button(
                label="Download Summary CSV",
                data=filtered_summary.to_csv(index=False).encode("utf-8"),
                file_name="frisbee_session_summary.csv",
                mime="text/csv",
            )
            dl2.download_button(
                label="Download Summary JSON",
                data=filtered_summary.to_json(orient="records", indent=2).encode("utf-8"),
                file_name="frisbee_session_summary.json",
                mime="application/json",
            )

            st.plotly_chart(
                plot_session_distributions(filtered_summary),
                width="stretch",
            )

    # ------------------------------------------------------------------
    # Tab 2: Single-Throw & Raw Inspector
    # ------------------------------------------------------------------
    with tab2:
        inspect_mode = st.radio(
            "Inspector View",
            options=["Individual Throw Deep Dive", "Full Raw Recording Timeline"],
            horizontal=True,
        )

        if inspect_mode == "Individual Throw Deep Dive":
            if not throw_map:
                st.warning("No detected throws available to inspect.")
            else:
                sel_throw_id = st.selectbox(
                    "Select Throw",
                    options=list(throw_map.keys()),
                )
                seg, raw_df, base_proc_df = throw_map[sel_throw_id]

                t_rel_min = float(base_proc_df["t_rel_s"].iloc[0])
                t_rel_max = float(base_proc_df["t_rel_s"].iloc[-1])

                col_trim, col_yaw = st.columns([4, 1])
                with col_trim:
                    if t_rel_max > t_rel_min + 0.05:
                        trim_range = st.slider(
                            "Manual Trim Window (seconds relative to Release t=0)",
                            min_value=round(t_rel_min, 2),
                            max_value=round(t_rel_max, 2),
                            value=(round(t_rel_min, 2), round(t_rel_max, 2)),
                            step=0.02,
                            key=f"trim_{sel_throw_id}_{proc_cfg.mode}",
                        )
                    else:
                        trim_range = (t_rel_min, t_rel_max)
                with col_yaw:
                    show_yaw = st.checkbox("Show Yaw", value=False)

                trimmed_slice = slice_throw(raw_df, seg, trim_rel_range=trim_range)
                proc_df = process_throw(trimmed_slice, seg, proc_cfg)
                m = compute_throw_metrics(proc_df, seg, proc_cfg)

                k1, k2, k3, k4, k5, k6 = st.columns(6)
                k1.metric("Peak Spin", f"{m['peak_spin_rpm']:.1f} RPM", f"{m['peak_spin_hz']:.2f} Hz")
                k2.metric("Flight Duration", f"{m['flight_duration_s']:.3f} s")
                k3.metric("Release Hyzer", f"{m['release_hyzer_deg']:.1f}°")
                k4.metric("Release Pitch", f"{m['release_nose_pitch_deg']:.1f}°")
                k5.metric(
                    "Est. Release Speed",
                    f"{m['est_release_speed_ms']:.2f} m/s",
                    f"Raw FW: {m['raw_fw_speed_at_release_ms']:.1f} m/s",
                    delta_color="off",
                )
                k6.metric("Peak Impact |a|", f"{m['peak_impact_accel_ms2']:.1f} m/s²")

                st.plotly_chart(
                    plot_throw_deep_dive(proc_df, seg, proc_cfg, show_yaw=show_yaw),
                    width="stretch",
                )

                st.download_button(
                    label=f"Download {sel_throw_id} Processed CSV",
                    data=proc_df.to_csv(index=False).encode("utf-8"),
                    file_name=f"{sel_throw_id}_{proc_cfg.mode}.csv",
                    mime="text/csv",
                )
        else:
            sel_file_name = st.selectbox(
                "Select Raw CSV File",
                options=list(raw_by_name.keys()),
            )
            raw_df = raw_by_name[sel_file_name]
            file_throws = throws_by_file.get(sel_file_name, [])

            st.plotly_chart(
                plot_raw_recording_overview(raw_df, file_throws),
                width="stretch",
            )
            with st.expander("Raw CSV Data Preview", expanded=False):
                st.dataframe(raw_df.head(500), width="stretch", hide_index=True)

    # ------------------------------------------------------------------
    # Tab 3: Multi-Throw Overlay
    # ------------------------------------------------------------------
    with tab3:
        if not throw_map:
            st.warning("No detected throws available to overlay.")
        else:
            throw_ids = list(throw_map.keys())
            o1, o2, o3 = st.columns([1, 2, 1])
            with o1:
                select_all = st.checkbox("Select All Throws", value=False)
            with o2:
                signal_choices = {
                    "Spin Rate (RPM)": ("spin_rpm_proc", "Spin Rate (RPM)"),
                    "|a_lin| Magnitude (m/s²)": ("a_lin_mag_proc", "|a_lin| (m/s²)"),
                    "Recomputed Speed (m/s)": ("speed_recomp_ms", "Recomputed Speed (m/s)"),
                    "Hyzer / Roll (°)": ("hyzer_deg", "Hyzer / Roll (°)"),
                    "Nose / Pitch (°)": ("nose_pitch_deg", "Nose / Pitch (°)"),
                }
                sig_label = st.selectbox(
                    "Signal to Overlay",
                    options=list(signal_choices.keys()),
                    index=0,
                )
            with o3:
                show_mean_band = st.checkbox("Show Mean ± 1 SD Band", value=True)

            default_sel = throw_ids if select_all else throw_ids[: min(5, len(throw_ids))]
            selected_ids = st.multiselect(
                "Throws to Overlay (aligned at Release t=0)",
                options=throw_ids,
                default=default_sel,
            )

            metric_col, y_label = signal_choices[sig_label]
            selected_dfs = {tid: throw_map[tid][2] for tid in selected_ids if tid in throw_map}
            st.plotly_chart(
                plot_multi_throw_overlay(
                    selected_dfs,
                    metric_col=metric_col,
                    y_label=y_label,
                    show_mean_band=show_mean_band,
                ),
                width="stretch",
            )

    # ------------------------------------------------------------------
    # Tab 4: Firmware & Data Quality Diagnostics
    # ------------------------------------------------------------------
    with tab4:
        st.subheader("Firmware & Telemetry Data Quality Audit")
        if diag_df.empty:
            st.info("No diagnostic data available.")
        else:
            gap_files = int((diag_df["packet_gap_count"] > 0).sum())
            drift_files = int(diag_df["severe_velocity_drift"].sum())
            mag_mirror_files = int(diag_df["mag_mirrors_gyro"].sum())

            d1, d2, d3, d4 = st.columns(4)
            d1.metric("Files Audited", len(diag_df))
            d2.metric("Velocity Drift Flagged", f"{drift_files} / {len(diag_df)}")
            d3.metric("Files with dt > 20 ms Gaps", f"{gap_files} / {len(diag_df)}")
            d4.metric("6-DoF Mag=Gyro Mirror", f"{mag_mirror_files} / {len(diag_df)}")

            display_cols = [
                "source_file",
                "rows",
                "duration_s",
                "detected_throws",
                "median_dt_ms",
                "max_dt_ms",
                "packet_gap_count",
                "fw_max_speed_ms",
                "fw_end_speed_ms",
                "roll_wrap_jumps",
                "inverted_mount_detected",
                "median_est_radial_offset_cm",
                "mag_mirrors_gyro",
            ]
            st.dataframe(
                diag_df[[c for c in display_cols if c in diag_df.columns]],
                width="stretch",
                hide_index=True,
            )

            st.plotly_chart(plot_diagnostics_overview(diag_df), width="stretch")

            with st.expander("Engineering Notes: Artifacts Observed in prototype_thomas_code.ino", expanded=True):
                st.markdown(
                    """
- **Severe Velocity Drift (up to ~190 m/s):** `prototype_thomas_code.ino` integrates body-frame `lin_ax/y/z` directly (`vel_x_ms += ...`) without rotating into the world frame. During high-spin flight, any off-center IMU mounting produces continuous radial centripetal acceleration ($a_c = \\omega^2 r$) along body X/Y, and high-g flight prevents ZUPT from resetting velocity before transfer/logging stops.
- **6-DoF `mag_spin_dps == gyro_spin_dps`:** In `appendCurrentSample()`, the ICM-42686-P prototype has no magnetometer (`STATUS_FLAG_MAG_OK = 0`), so `wz_dps` is intentionally mirrored into `mag_spin_dps`.
- **Inverted Mount & ±180° Roll Wrap:** Resting `roll` sits around `±167–170°` (Z-down mount). The firmware complementary filter wraps across `±180°`, creating artificial `~360°` jumps in raw plots unless unwrapped and offset by `180°`.
- **High-G Pitch Drift:** During flight (`|a| > 1.25g`), the firmware disables accelerometer gravity tilt fusion (`ACCEL_TRUST_MAX_G = 1.25`), so `pitch` relies purely on gyro integration while spinning.
- **Timestamp Gaps (`dt > 20 ms`):** Any `max_dt_ms > 20` (e.g. `210 ms` in `flight_09`) indicates an occasional loop stall or BLE/I2C timing gap; post-processing uses actual per-sample `dt_s` during integration.
                    """
                )

            with st.expander("Per-File Warning Log", expanded=False):
                for _, row in diag_df.iterrows():
                    st.markdown(f"**{row['source_file']}**")
                    warns = row.get("warnings", [])
                    if warns:
                        for w in warns:
                            st.write(f"- {w}")
                    else:
                        st.write("- No warnings detected.")


if __name__ == "__main__":
    main()

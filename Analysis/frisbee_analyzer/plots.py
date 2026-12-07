"""Reusable Plotly figure builders for Smart Frisbee telemetry visualization."""

from __future__ import annotations

import numpy as np
import pandas as pd
import plotly.graph_objects as go
from plotly.subplots import make_subplots

from .processing import ProcessingConfig
from .segmentation import ThrowSegment

PHASE_COLORS: dict[str, str] = {
    "Wind-up": "rgba(245, 158, 11, 0.14)",
    "Flight": "rgba(16, 185, 129, 0.14)",
    "Impact": "rgba(239, 68, 68, 0.15)",
}


def plot_session_distributions(summary_df: pd.DataFrame) -> go.Figure:
    """Create a 2x2 distribution grid across all detected throws in a session."""
    fig = make_subplots(
        rows=2,
        cols=2,
        subplot_titles=(
            "Peak Spin Rate (RPM)",
            "Flight Duration (s)",
            "Release Hyzer / Roll Angle (°)",
            "Est. Release Speed vs Peak Impact |a_lin|",
        ),
        horizontal_spacing=0.10,
        vertical_spacing=0.18,
    )

    if summary_df.empty:
        fig.update_layout(title="No throws detected in session", height=520)
        return fig

    ids = summary_df["throw_id"].tolist()

    fig.add_trace(
        go.Box(
            y=summary_df["peak_spin_rpm"],
            boxpoints="all",
            jitter=0.35,
            pointpos=0,
            text=ids,
            name="Peak Spin (RPM)",
            marker_color="#2563eb",
            hovertemplate="%{text}<br>Peak Spin: %{y:.1f} RPM<extra></extra>",
        ),
        row=1,
        col=1,
    )

    fig.add_trace(
        go.Box(
            y=summary_df["flight_duration_s"],
            boxpoints="all",
            jitter=0.35,
            pointpos=0,
            text=ids,
            name="Flight Duration (s)",
            marker_color="#10b981",
            hovertemplate="%{text}<br>Flight Dur: %{y:.3f} s<extra></extra>",
        ),
        row=1,
        col=2,
    )

    fig.add_trace(
        go.Box(
            y=summary_df["release_hyzer_deg"],
            boxpoints="all",
            jitter=0.35,
            pointpos=0,
            text=ids,
            name="Release Hyzer (°)",
            marker_color="#8b5cf6",
            hovertemplate="%{text}<br>Hyzer: %{y:.2f}°<extra></extra>",
        ),
        row=2,
        col=1,
    )

    fig.add_trace(
        go.Scatter(
            x=summary_df["est_release_speed_ms"],
            y=summary_df["peak_impact_accel_ms2"],
            mode="markers+text",
            text=ids,
            textposition="top center",
            textfont=dict(size=9),
            name="Throws",
            marker=dict(
                size=10,
                color=summary_df["peak_spin_rpm"],
                colorscale="Viridis",
                showscale=True,
                colorbar=dict(title="RPM", len=0.42, y=0.2),
            ),
            hovertemplate=(
                "%{text}<br>Est Release Speed: %{x:.2f} m/s"
                "<br>Peak Impact |a|: %{y:.1f} m/s²<extra></extra>"
            ),
        ),
        row=2,
        col=2,
    )

    fig.update_yaxes(title_text="RPM", row=1, col=1)
    fig.update_yaxes(title_text="Seconds", row=1, col=2)
    fig.update_yaxes(title_text="Degrees", row=2, col=1)
    fig.update_xaxes(title_text="Est. Release Speed (m/s)", row=2, col=2)
    fig.update_yaxes(title_text="Peak Impact |a_lin| (m/s²)", row=2, col=2)

    fig.update_layout(
        height=640,
        showlegend=False,
        template="plotly_white",
        margin=dict(t=55, b=40, l=55, r=30),
    )
    return fig


def plot_throw_deep_dive(
    proc_df: pd.DataFrame,
    seg: ThrowSegment,
    config: ProcessingConfig,
    show_yaw: bool = False,
) -> go.Figure:
    """Create a 4-row synced interactive plot for a single processed throw."""
    fig = make_subplots(
        rows=4,
        cols=1,
        shared_xaxes=True,
        vertical_spacing=0.05,
        subplot_titles=(
            "Linear Acceleration (Body Frame, m/s²)",
            "Spin Rate (RPM & Signed deg/s)",
            "Velocity Reconstruction vs Raw Firmware Speed (m/s)",
            "Disc Attitude — Hyzer/Roll & Nose Pitch (°)",
        ),
    )

    t = proc_df["t_rel_s"]

    # Row 1: Linear Accel
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["a_lin_mag_proc"],
            name="|a_lin|",
            line=dict(color="#111827", width=2.2),
        ),
        row=1,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["a_lin_x_proc"],
            name="a_lin_x",
            line=dict(color="#ef4444", width=1.2, dash="dot"),
            opacity=0.8,
        ),
        row=1,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["a_lin_y_proc"],
            name="a_lin_y",
            line=dict(color="#10b981", width=1.2, dash="dot"),
            opacity=0.8,
        ),
        row=1,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["a_lin_z_proc"],
            name="a_lin_z",
            line=dict(color="#3b82f6", width=1.2, dash="dot"),
            opacity=0.8,
        ),
        row=1,
        col=1,
    )

    # Row 2: Spin
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["spin_rpm_proc"],
            name="Gyro Spin (RPM)",
            line=dict(color="#2563eb", width=2.2),
        ),
        row=2,
        col=1,
    )
    if "mag_spin_rpm" in proc_df.columns:
        fig.add_trace(
            go.Scatter(
                x=t,
                y=proc_df["mag_spin_rpm"],
                name="Mag Spin (RPM)",
                line=dict(color="#9333ea", width=2.0, dash="dash"),
            ),
            row=2,
            col=1,
        )

    # Row 3: Recomputed vs Raw Firmware Speed
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["speed_recomp_ms"],
            name=f"Recomputed Speed ({config.mode})",
            line=dict(color="#059669", width=2.5),
        ),
        row=3,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["speed_raw_fw_ms"],
            name="Raw Firmware Speed (Drifted)",
            line=dict(color="#dc2626", width=1.6, dash="dash"),
        ),
        row=3,
        col=1,
    )

    # Row 4: Attitude
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["hyzer_deg"],
            name="Hyzer / Roll (°)",
            line=dict(color="#7c3aed", width=2.0),
        ),
        row=4,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=proc_df["nose_pitch_deg"],
            name="Nose / Pitch (°)",
            line=dict(color="#ea580c", width=2.0),
        ),
        row=4,
        col=1,
    )
    if show_yaw:
        fig.add_trace(
            go.Scatter(
                x=t,
                y=proc_df["yaw_unwrapped"],
                name="Yaw Unwrapped (°)",
                line=dict(color="#6b7280", width=1.4, dash="dot"),
            ),
            row=4,
            col=1,
        )

    # Shade Wind-up, Flight, Impact in relative time
    t_min_plot = float(t.iloc[0])
    t_max_plot = float(t.iloc[-1])
    rel_windup = seg.windup_start_s - seg.release_s
    rel_impact = seg.impact_s - seg.release_s
    rel_rest = seg.rest_start_s - seg.release_s

    bands = [
        ("Wind-up", max(t_min_plot, rel_windup), min(t_max_plot, 0.0)),
        ("Flight", max(t_min_plot, 0.0), min(t_max_plot, rel_impact)),
        ("Impact", max(t_min_plot, rel_impact), min(t_max_plot, rel_rest)),
    ]
    for label, x0, x1 in bands:
        if x1 > x0:
            ann_pos = "top right" if label == "Flight" else "top left"
            fig.add_vrect(
                x0=x0,
                x1=x1,
                fillcolor=PHASE_COLORS[label],
                layer="below",
                line_width=0,
                annotation_text=label if label != "Impact" else "",
                annotation_position=ann_pos,
                row=1,
                col=1,
            )
            for r in (2, 3, 4):
                fig.add_vrect(
                    x0=x0,
                    x1=x1,
                    fillcolor=PHASE_COLORS[label],
                    layer="below",
                    line_width=0,
                    row=r,
                    col=1,
                )

    if t_min_plot <= 0.0 <= t_max_plot:
        for r in (1, 2, 3, 4):
            kwargs = dict(
                x=0.0,
                line_dash="dash",
                line_color="#1f2937",
                line_width=1.5,
                row=r,
                col=1,
            )
            if r == 1:
                kwargs["annotation_text"] = "Release (t=0)"
                kwargs["annotation_position"] = "bottom right"
            fig.add_vline(**kwargs)

    if t_min_plot <= rel_impact <= t_max_plot:
        for r in (1, 2, 3, 4):
            kwargs = dict(
                x=rel_impact,
                line_dash="dash",
                line_color="#dc2626",
                line_width=1.5,
                row=r,
                col=1,
            )
            if r == 1:
                kwargs["annotation_text"] = f"Impact (+{rel_impact:.2f}s)"
                kwargs["annotation_position"] = "bottom right"
            fig.add_vline(**kwargs)

    fig.update_yaxes(title_text="m/s²", row=1, col=1)
    fig.update_yaxes(title_text="RPM", row=2, col=1)
    fig.update_yaxes(title_text="m/s", row=3, col=1)
    fig.update_yaxes(title_text="Degrees", row=4, col=1)
    fig.update_xaxes(title_text="Time Relative to Release (s)", row=4, col=1)

    fig.update_layout(
        title=dict(
            text=f"{seg.throw_id} — Deep Dive ({config.mode.title()} Mode)",
            y=0.985,
            yanchor="top",
        ),
        height=940,
        template="plotly_white",
        hovermode="x unified",
        legend=dict(orientation="h", yanchor="bottom", y=1.035, xanchor="left", x=0),
        margin=dict(t=145, b=50, l=60, r=25),
    )
    return fig


def plot_raw_recording_overview(
    raw_df: pd.DataFrame,
    throws: list[ThrowSegment],
) -> go.Figure:
    """Plot the full raw CSV timeline with shaded boxes for each detected throw."""
    fig = make_subplots(
        rows=3,
        cols=1,
        shared_xaxes=True,
        vertical_spacing=0.06,
        subplot_titles=(
            "Spin Rate (RPM)",
            "Linear Acceleration Magnitude |a_lin| (m/s²)",
            "Raw Logged Firmware Speed (m/s) — Drift Demonstration",
        ),
    )

    t = raw_df["t_s"]
    fig.add_trace(
        go.Scatter(x=t, y=raw_df["spin_rpm"], name="Gyro Spin (RPM)", line=dict(color="#2563eb")),
        row=1,
        col=1,
    )
    if "mag_spin_rpm" in raw_df.columns:
        fig.add_trace(
            go.Scatter(
                x=t,
                y=raw_df["mag_spin_rpm"],
                name="Mag Spin (RPM)",
                line=dict(color="#9333ea", width=1.8, dash="dash"),
            ),
            row=1,
            col=1,
        )
    fig.add_trace(
        go.Scatter(x=t, y=raw_df["a_lin_mag"], name="|a_lin| (m/s²)", line=dict(color="#111827")),
        row=2,
        col=1,
    )
    fig.add_trace(
        go.Scatter(
            x=t,
            y=raw_df["speed"],
            name="Firmware Speed (m/s)",
            line=dict(color="#dc2626"),
        ),
        row=3,
        col=1,
    )

    for seg in throws:
        for r in (1, 2, 3):
            vrect_kw = dict(
                x0=seg.windup_start_s,
                x1=seg.rest_start_s,
                fillcolor="rgba(16, 185, 129, 0.16)",
                line_color="rgba(16, 185, 129, 0.55)",
                line_width=1,
                row=r,
                col=1,
            )
            rel_kw = dict(
                x=seg.release_s,
                line_dash="dash",
                line_color="#1f2937",
                line_width=1.2,
                row=r,
                col=1,
            )
            imp_kw = dict(
                x=seg.impact_s,
                line_dash="dash",
                line_color="#dc2626",
                line_width=1.2,
                row=r,
                col=1,
            )
            if r == 1:
                vrect_kw["annotation_text"] = f"T{seg.throw_index:02d}"
                vrect_kw["annotation_position"] = "top left"
                rel_kw["annotation_text"] = "Rel"
                rel_kw["annotation_position"] = "bottom left"
                imp_kw["annotation_text"] = "Imp"
                imp_kw["annotation_position"] = "bottom right"
            fig.add_vrect(**vrect_kw)
            fig.add_vline(**rel_kw)
            fig.add_vline(**imp_kw)

    source_name = raw_df.attrs.get("source_name", "recording.csv")
    fig.update_yaxes(title_text="RPM", row=1, col=1)
    fig.update_yaxes(title_text="m/s²", row=2, col=1)
    fig.update_yaxes(title_text="m/s", row=3, col=1)
    fig.update_xaxes(title_text="Elapsed Recording Time (s)", row=3, col=1)

    fig.update_layout(
        title=f"Full Raw Recording: {source_name} ({len(throws)} detected throw(s))",
        height=720,
        template="plotly_white",
        hovermode="x unified",
        showlegend=False,
        margin=dict(t=65, b=45, l=60, r=25),
    )
    return fig


def plot_multi_throw_overlay(
    selected_throws: dict[str, pd.DataFrame],
    metric_col: str,
    y_label: str,
    show_mean_band: bool = True,
) -> go.Figure:
    """Overlay multiple throws aligned at t_rel_s = 0 (Release), with optional Mean ± 1 SD."""
    fig = go.Figure()

    if not selected_throws:
        fig.update_layout(title="Select at least one throw to overlay", height=460)
        return fig

    for throw_id, df in selected_throws.items():
        if metric_col not in df.columns:
            continue
        fig.add_trace(
            go.Scatter(
                x=df["t_rel_s"],
                y=df[metric_col],
                mode="lines",
                name=throw_id,
                opacity=0.45 if show_mean_band else 0.85,
                line=dict(width=1.6),
            )
        )

    if show_mean_band and len(selected_throws) >= 2:
        # Interpolate onto a common 100 Hz relative time grid across overlapping core
        t_mins = [float(df["t_rel_s"].iloc[0]) for df in selected_throws.values()]
        t_maxs = [float(df["t_rel_s"].iloc[-1]) for df in selected_throws.values()]
        grid_start = max(-0.6, min(t_mins))
        grid_end = min(1.5, max(t_maxs))
        if grid_end > grid_start + 0.05:
            grid_t = np.arange(grid_start, grid_end, 0.01)
            interp_mat = np.full((len(selected_throws), len(grid_t)), np.nan)
            for row_i, df in enumerate(selected_throws.values()):
                if metric_col not in df.columns:
                    continue
                x_vals = df["t_rel_s"].to_numpy(dtype=float)
                y_vals = df[metric_col].to_numpy(dtype=float)
                valid_mask = (grid_t >= x_vals[0]) & (grid_t <= x_vals[-1])
                interp_mat[row_i, valid_mask] = np.interp(grid_t[valid_mask], x_vals, y_vals)

            counts = np.sum(np.isfinite(interp_mat), axis=0)
            valid_cols = counts >= max(2, len(selected_throws) // 2)
            if np.any(valid_cols):
                g_t = grid_t[valid_cols]
                mean_y = np.nanmean(interp_mat[:, valid_cols], axis=0)
                std_y = np.nanstd(interp_mat[:, valid_cols], axis=0)

                fig.add_trace(
                    go.Scatter(
                        x=np.concatenate([g_t, g_t[::-1]]),
                        y=np.concatenate([mean_y + std_y, (mean_y - std_y)[::-1]]),
                        fill="toself",
                        fillcolor="rgba(17, 24, 39, 0.14)",
                        line=dict(color="rgba(255,255,255,0)"),
                        hoverinfo="skip",
                        showlegend=True,
                        name="±1 SD Band",
                    )
                )
                fig.add_trace(
                    go.Scatter(
                        x=g_t,
                        y=mean_y,
                        mode="lines",
                        name="Session Mean",
                        line=dict(color="#111827", width=3.2),
                    )
                )

    fig.add_vline(
        x=0.0,
        line_dash="dash",
        line_color="#1f2937",
        line_width=1.8,
        annotation_text="Release (t=0)",
        annotation_position="top left",
    )

    impact_times = []
    for df in selected_throws.values():
        if "phase" in df.columns and "t_rel_s" in df.columns:
            imp_rows = df[(df["phase"] == "Impact") & (df["t_rel_s"] > 0)]
            if imp_rows.empty:
                imp_rows = df[df["phase"].isin(["Impact", "Rest"]) & (df["t_rel_s"] > 0)]
            if not imp_rows.empty:
                impact_times.append(float(imp_rows["t_rel_s"].iloc[0]))

    if impact_times:
        med_imp = float(np.median(impact_times))
        fig.add_vline(
            x=med_imp,
            line_dash="dash",
            line_color="#dc2626",
            line_width=1.8,
            annotation_text=f"Median Impact (+{med_imp:.2f}s)",
            annotation_position="top right",
        )

    fig.update_layout(
        title=f"Multi-Throw Aligned Overlay: {y_label}",
        xaxis_title="Time Relative to Release (s)",
        yaxis_title=y_label,
        height=540,
        template="plotly_white",
        hovermode="x unified",
        margin=dict(t=55, b=45, l=60, r=25),
    )
    return fig


def plot_diagnostics_overview(diag_df: pd.DataFrame) -> go.Figure:
    """Plot per-file firmware drift, max dt gaps, and estimated IMU radial offset."""
    fig = make_subplots(
        rows=1,
        cols=3,
        subplot_titles=(
            "Max Firmware Speed Drift (m/s)",
            "Max Timestamp Gap dt (ms)",
            "Est. IMU Radial Offset from Spin Center (cm)",
        ),
        horizontal_spacing=0.09,
    )

    if diag_df.empty:
        fig.update_layout(title="No recordings loaded", height=380)
        return fig

    labels = [
        name.replace("smart_frisbee_", "").rsplit("_", 2)[0]
        for name in diag_df["source_file"].tolist()
    ]

    fig.add_trace(
        go.Bar(
            x=labels,
            y=diag_df["fw_max_speed_ms"],
            name="FW Max Speed",
            marker_color="#ef4444",
        ),
        row=1,
        col=1,
    )
    fig.add_trace(
        go.Bar(
            x=labels,
            y=diag_df["fw_end_speed_ms"],
            name="FW End Speed",
            marker_color="#f59e0b",
        ),
        row=1,
        col=1,
    )

    fig.add_trace(
        go.Bar(
            x=labels,
            y=diag_df["max_dt_ms"],
            name="Max dt (ms)",
            marker_color="#3b82f6",
        ),
        row=1,
        col=2,
    )
    fig.add_hline(y=20.0, line_dash="dash", line_color="#dc2626", row=1, col=2)

    fig.add_trace(
        go.Bar(
            x=labels,
            y=diag_df["median_est_radial_offset_cm"],
            name="Est. Radius (cm)",
            marker_color="#10b981",
        ),
        row=1,
        col=3,
    )

    fig.update_xaxes(tickangle=-35)
    fig.update_yaxes(title_text="m/s", row=1, col=1)
    fig.update_yaxes(title_text="ms", row=1, col=2)
    fig.update_yaxes(title_text="cm", row=1, col=3)

    fig.update_layout(
        height=400,
        template="plotly_white",
        showlegend=True,
        legend=dict(orientation="h", yanchor="bottom", y=1.08, x=0),
        margin=dict(t=70, b=75, l=55, r=25),
    )
    return fig

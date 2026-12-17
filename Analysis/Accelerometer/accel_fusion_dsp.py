"""Pure DSP & Sensor Fusion engine for Smart-Frisbee accelerometer data.

Provides CSV discovery, two-stage gravity removal (3D Complementary Filter and
9-DoF Quaternion Error-State Kalman Filter / MEKF), and second-stage noise
filtering (Normal Median Filter and Cascaded Median -> Equiripple FIR LPF).
"""

from __future__ import annotations

import csv
from dataclasses import dataclass
import math
from pathlib import Path
import re

import numpy as np
import pandas as pd
from scipy import ndimage as sp_ndimage
from scipy import signal as sp_signal

DEFAULT_DATA_DIR = Path(__file__).resolve().parent.parent.parent / "Data Collection"
ALL_FOLDERS_LABEL = "All folders"
G_MPS2 = 9.80665

ACCEL_UNIT_MPS2 = "m/s²"
ACCEL_UNIT_G = "g"
ACCEL_UNIT_OPTIONS: tuple[str, ...] = (ACCEL_UNIT_MPS2, ACCEL_UNIT_G)

FUSION_COMPLEMENTARY = "Complementary Filter (3D Gyro+Accel)"
FUSION_KALMAN = "Kalman Filter (9-DoF MEKF)"
FUSION_OPTIONS: tuple[str, ...] = (FUSION_COMPLEMENTARY, FUSION_KALMAN)

FILTER_MEDIAN = "Normal Median Filter"
FILTER_CASCADED = "Cascaded (Median → Equiripple FIR)"
FILTER_OPTIONS: tuple[str, ...] = (FILTER_MEDIAN, FILTER_CASCADED)

ACCEL_MPS2_COLS: tuple[str, str, str] = ("ax_mps2", "ay_mps2", "az_mps2")
ACCEL_G_COLS: tuple[str, str, str] = ("ax_g", "ay_g", "az_g")
GYRO_COLS: tuple[str, str, str] = ("gx_dps", "gy_dps", "gz_dps")
MAG_COLS: tuple[str, str, str] = ("mx_ut", "my_ut", "mz_ut")

ALPHA_MIN = 0.0
ALPHA_MAX = 0.9999
_MIN_COV = 1e-9
_EYE3 = np.eye(3, dtype=float)


@dataclass(frozen=True)
class CsvEntry:
    """Metadata for a discovered CSV containing raw accelerometer columns."""

    path: Path
    rel_path: str
    folder: str


@dataclass(frozen=True)
class FusionFilterParams:
    """Configuration parameters for the two-stage fusion and filtering pipeline."""

    accel_unit: str = ACCEL_UNIT_MPS2
    stage1_enabled: bool = True
    fusion_method: str = "complementary"  # "complementary" or "kalman"
    comp_alpha: float = 0.98
    kalman_q_gyro: float = 0.01
    kalman_r_accel: float = 0.05
    kalman_r_mag: float = 0.10
    gate_min_g: float = 0.75
    gate_max_g: float = 1.25
    stage2_enabled: bool = True
    filter_method: str = "cascaded"  # "median" or "cascaded"
    median_window: int = 9
    cascade_median_window: int = 3
    fir_cutoff_hz: float = 30.0
    fir_numtaps: int = 51
    fir_zero_phase: bool = True


@dataclass
class FusionFilterResult:
    """Full pipeline output across Raw, Stage 1 (gravity-removed), and Stage 2 (filtered)."""

    t_s: np.ndarray
    dt_s: np.ndarray
    fs_hz: float
    raw_mps2: tuple[np.ndarray, np.ndarray, np.ndarray]
    raw_mag_mps2: np.ndarray
    g_body_mps2: tuple[np.ndarray, np.ndarray, np.ndarray]
    stage1_mps2: tuple[np.ndarray, np.ndarray, np.ndarray]
    stage1_mag_mps2: np.ndarray
    stage2_mps2: tuple[np.ndarray, np.ndarray, np.ndarray]
    stage2_mag_mps2: np.ndarray
    has_gyro_3axis: bool
    has_mag_3axis: bool
    stage1_applied: bool
    stage1_method_used: str  # "complementary", "kalman_9dof", "kalman_6dof", "bypassed", "fallback_no_gyro"
    stage2_applied: bool
    stage2_method_used: str  # "median", "cascaded", "cascaded_median_only", "bypassed"
    fir_applied: bool
    effective_median_window: int
    effective_fir_taps: int


def _natural_sort_key(text: str) -> list[int | str]:
    """Order embedded integers numerically so flight_2 precedes flight_10."""
    parts = re.split(r"(\d+)", text)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def has_accel_columns(csv_path: Path) -> bool:
    """Return True if the CSV header has timestamp_ms and either m/s² or g accel columns."""
    try:
        with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
            header = next(csv.reader(handle), None)
    except (OSError, UnicodeDecodeError):
        return False

    if not header:
        return False

    columns = {col.strip() for col in header}
    if "timestamp_ms" not in columns:
        return False
    return set(ACCEL_MPS2_COLS).issubset(columns) or set(ACCEL_G_COLS).issubset(columns)


def discover_accel_csvs(root_dir: Path) -> tuple[list[CsvEntry], int]:
    """Recursively find CSVs with raw accelerometer columns under ``root_dir``."""
    entries: list[CsvEntry] = []
    skipped = 0
    if not root_dir.exists() or not root_dir.is_dir():
        return entries, skipped

    for csv_path in sorted(root_dir.rglob("*.csv"), key=lambda p: _natural_sort_key(str(p))):
        if not csv_path.is_file():
            continue
        if not has_accel_columns(csv_path):
            skipped += 1
            continue

        rel_path = csv_path.relative_to(root_dir).as_posix()
        rel_parent = csv_path.parent.relative_to(root_dir).as_posix()
        folder = "(root)" if rel_parent == "." else rel_parent
        entries.append(CsvEntry(path=csv_path, rel_path=rel_path, folder=folder))

    entries.sort(key=lambda item: _natural_sort_key(item.rel_path))
    return entries, skipped


def resolve_target(arg: str | None) -> tuple[Path, Path | None]:
    """Resolve optional CLI file or directory path into ``(root_dir, preselect)``."""
    if arg is None:
        return DEFAULT_DATA_DIR, None

    target = Path(arg).expanduser().resolve()
    if target.is_file():
        try:
            default_resolved = DEFAULT_DATA_DIR.resolve()
            if target.is_relative_to(default_resolved):
                return default_resolved, target
        except OSError:
            pass
        return target.parent, target

    return target, None


def _compute_dt_columns(millis: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Return relative time ``t_s`` and sample interval ``dt_s`` in seconds."""
    t_s = (millis - millis[0]) / 1000.0
    dt_ms = np.empty_like(millis)
    if len(millis) > 1:
        diffs = np.diff(millis)
        valid_diffs = diffs[diffs > 0]
        nominal_dt = float(np.median(valid_diffs)) if len(valid_diffs) > 0 else 10.0
        dt_ms[0] = nominal_dt
        dt_ms[1:] = np.where(diffs > 0, diffs, nominal_dt)
    else:
        dt_ms[0] = 10.0
    return t_s, dt_ms / 1000.0


def _extract_accel_mps2(df: pd.DataFrame) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Extract ``(ax_mps2, ay_mps2, az_mps2)`` converting from ``g`` if needed."""
    if all(col in df.columns for col in ACCEL_MPS2_COLS):
        return (
            df["ax_mps2"].to_numpy(dtype=float),
            df["ay_mps2"].to_numpy(dtype=float),
            df["az_mps2"].to_numpy(dtype=float),
        )
    if all(col in df.columns for col in ACCEL_G_COLS):
        return (
            df["ax_g"].to_numpy(dtype=float) * G_MPS2,
            df["ay_g"].to_numpy(dtype=float) * G_MPS2,
            df["az_g"].to_numpy(dtype=float) * G_MPS2,
        )
    raise ValueError("CSV is missing required accelerometer columns (ax/ay/az in m/s² or g).")


def _normalize_gate_bounds(gate_min_g: float, gate_max_g: float) -> tuple[float, float]:
    """Return ordered non-negative gravity gating bounds ``(low, high)``."""
    low = max(0.0, float(gate_min_g))
    high = max(0.0, float(gate_max_g))
    return (low, high) if low <= high else (high, low)


def _rodrigues_rotate(vx: float, vy: float, vz: float, rx: float, ry: float, rz: float) -> tuple[float, float, float]:
    """Rotate 3D vector ``(vx, vy, vz)`` by axis-angle ``(rx, ry, rz)`` in radians."""
    ang = math.sqrt(rx * rx + ry * ry + rz * rz)
    if ang <= 1e-12:
        return vx, vy, vz
    ux, uy, uz = rx / ang, ry / ang, rz / ang
    c = math.cos(ang)
    s = math.sin(ang)
    one_m_c = 1.0 - c
    dot = ux * vx + uy * vy + uz * vz
    cx = uy * vz - uz * vy
    cy = uz * vx - ux * vz
    cz = ux * vy - uy * vx
    return (
        vx * c + cx * s + ux * dot * one_m_c,
        vy * c + cy * s + uy * dot * one_m_c,
        vz * c + cz * s + uz * dot * one_m_c,
    )


def estimate_gravity_complementary(
    ax_mps2: np.ndarray,
    ay_mps2: np.ndarray,
    az_mps2: np.ndarray,
    gx_dps: np.ndarray,
    gy_dps: np.ndarray,
    gz_dps: np.ndarray,
    dt_s: np.ndarray,
    alpha: float = 0.98,
    gate_min_g: float = 0.75,
    gate_max_g: float = 1.25,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Estimate body-frame gravity ``(gx_b, gy_b, gz_b)`` in m/s² via 3D complementary filter.

    Tracks the unit gravity vector directly in body coordinates using Rodrigues rotation
    by ``-omega * dt`` fused with normalized accelerometer readings gated to
    ``[gate_min_g, gate_max_g]``.
    """
    n = len(ax_mps2)
    if n == 0:
        empty = np.array([], dtype=float)
        return empty, empty.copy(), empty.copy()

    alpha_clamped = max(ALPHA_MIN, min(ALPHA_MAX, float(alpha)))
    one_minus_alpha = 1.0 - alpha_clamped
    gate_lo, gate_hi = _normalize_gate_bounds(gate_min_g, gate_max_g)

    gvx = np.zeros(n, dtype=float)
    gvy = np.zeros(n, dtype=float)
    gvz = np.zeros(n, dtype=float)

    vx, vy, vz = 0.0, 0.0, 1.0
    for idx in range(n):
        ax0, ay0, az0 = float(ax_mps2[idx]), float(ay_mps2[idx]), float(az_mps2[idx])
        if math.isfinite(ax0) and math.isfinite(ay0) and math.isfinite(az0):
            an0 = math.sqrt(ax0 * ax0 + ay0 * ay0 + az0 * az0)
            if an0 > 1e-6:
                vx, vy, vz = ax0 / an0, ay0 / an0, az0 / an0
                break

    gvx[0], gvy[0], gvz[0] = vx, vy, vz

    for i in range(1, n):
        dt = float(dt_s[i])
        gxi, gyi, gzi = float(gx_dps[i]), float(gy_dps[i]), float(gz_dps[i])

        if (
            math.isfinite(dt)
            and dt > 0.0
            and math.isfinite(gxi)
            and math.isfinite(gyi)
            and math.isfinite(gzi)
        ):
            px, py, pz = _rodrigues_rotate(
                vx, vy, vz,
                -math.radians(gxi) * dt,
                -math.radians(gyi) * dt,
                -math.radians(gzi) * dt,
            )
        else:
            px, py, pz = vx, vy, vz

        axi, ayi, azi = float(ax_mps2[i]), float(ay_mps2[i]), float(az_mps2[i])
        if math.isfinite(axi) and math.isfinite(ayi) and math.isfinite(azi):
            an = math.sqrt(axi * axi + ayi * ayi + azi * azi)
            amag_g = an / G_MPS2
            if gate_lo <= amag_g <= gate_hi and an > 1e-6:
                px = alpha_clamped * px + one_minus_alpha * (axi / an)
                py = alpha_clamped * py + one_minus_alpha * (ayi / an)
                pz = alpha_clamped * pz + one_minus_alpha * (azi / an)

        nm = math.sqrt(px * px + py * py + pz * pz)
        if nm > 1e-9:
            vx, vy, vz = px / nm, py / nm, pz / nm
        gvx[i], gvy[i], gvz[i] = vx, vy, vz

    return G_MPS2 * gvx, G_MPS2 * gvy, G_MPS2 * gvz


# ---------------------------------------------------------------------------
# Quaternion & Rotation Helpers for 9-DoF MEKF
# Convention: q = [w, x, y, z] represents body-to-world rotation R(q) so that
# v_world = R(q) @ v_body and v_body = R(q).T @ v_world.
# ---------------------------------------------------------------------------


def _quat_normalize(q: np.ndarray) -> np.ndarray:
    """Return unit-norm quaternion, falling back to identity if degenerate."""
    norm = float(np.linalg.norm(q))
    if not math.isfinite(norm) or norm < 1e-12:
        return np.array([1.0, 0.0, 0.0, 0.0], dtype=float)
    return q / norm


def _quat_mul(q1: np.ndarray, q2: np.ndarray) -> np.ndarray:
    """Hamilton product of two scalar-first quaternions ``[w, x, y, z]``."""
    w1, x1, y1, z1 = q1
    w2, x2, y2, z2 = q2
    return np.array(
        [
            w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2,
            w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
            w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
            w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2,
        ],
        dtype=float,
    )


def _quat_from_rotvec(rotvec: np.ndarray) -> np.ndarray:
    """Quaternion exponential ``exp(0.5 * rotvec)`` for 3D rotation vector."""
    angle = float(np.linalg.norm(rotvec))
    if angle < 1e-12:
        half = 0.5 * rotvec
        return _quat_normalize(np.array([1.0, half[0], half[1], half[2]], dtype=float))
    half_angle = 0.5 * angle
    scale = math.sin(half_angle) / angle
    return np.array(
        [
            math.cos(half_angle),
            rotvec[0] * scale,
            rotvec[1] * scale,
            rotvec[2] * scale,
        ],
        dtype=float,
    )


def _rotmat_from_quat(q: np.ndarray) -> np.ndarray:
    """Convert unit quaternion ``[w, x, y, z]`` to 3x3 body-to-world rotation matrix."""
    w, x, y, z = q
    xx, yy, zz = x * x, y * y, z * z
    xy, xz, yz = x * y, x * z, y * z
    wx, wy, wz = w * x, w * y, w * z
    return np.array(
        [
            [1.0 - 2.0 * (yy + zz), 2.0 * (xy - wz), 2.0 * (xz + wy)],
            [2.0 * (xy + wz), 1.0 - 2.0 * (xx + zz), 2.0 * (yz - wx)],
            [2.0 * (xz - wy), 2.0 * (yz + wx), 1.0 - 2.0 * (xx + yy)],
        ],
        dtype=float,
    )


def _rotmat_to_quat(rot: np.ndarray) -> np.ndarray:
    """Convert proper orthogonal 3x3 rotation matrix to unit quaternion (Shepperd)."""
    trace = float(rot[0, 0] + rot[1, 1] + rot[2, 2])
    if trace > 0.0:
        s = 2.0 * math.sqrt(trace + 1.0)
        q = np.array(
            [
                0.25 * s,
                (rot[2, 1] - rot[1, 2]) / s,
                (rot[0, 2] - rot[2, 0]) / s,
                (rot[1, 0] - rot[0, 1]) / s,
            ],
            dtype=float,
        )
    elif rot[0, 0] > rot[1, 1] and rot[0, 0] > rot[2, 2]:
        s = 2.0 * math.sqrt(max(1e-12, 1.0 + rot[0, 0] - rot[1, 1] - rot[2, 2]))
        q = np.array(
            [
                (rot[2, 1] - rot[1, 2]) / s,
                0.25 * s,
                (rot[0, 1] + rot[1, 0]) / s,
                (rot[0, 2] + rot[2, 0]) / s,
            ],
            dtype=float,
        )
    elif rot[1, 1] > rot[2, 2]:
        s = 2.0 * math.sqrt(max(1e-12, 1.0 + rot[1, 1] - rot[0, 0] - rot[2, 2]))
        q = np.array(
            [
                (rot[0, 2] - rot[2, 0]) / s,
                (rot[0, 1] + rot[1, 0]) / s,
                0.25 * s,
                (rot[1, 2] + rot[2, 1]) / s,
            ],
            dtype=float,
        )
    else:
        s = 2.0 * math.sqrt(max(1e-12, 1.0 + rot[2, 2] - rot[0, 0] - rot[1, 1]))
        q = np.array(
            [
                (rot[1, 0] - rot[0, 1]) / s,
                (rot[0, 2] + rot[2, 0]) / s,
                (rot[1, 2] + rot[2, 1]) / s,
                0.25 * s,
            ],
            dtype=float,
        )
    return _quat_normalize(q)


def _skew(v: np.ndarray) -> np.ndarray:
    """Skew-symmetric cross-product matrix ``[v]_x`` such that ``[v]_x @ u = v x u``."""
    return np.array(
        [
            [0.0, -v[2], v[1]],
            [v[2], 0.0, -v[0]],
            [-v[1], v[0], 0.0],
        ],
        dtype=float,
    )


def _init_mekf_quaternion(
    ax_mps2: np.ndarray,
    ay_mps2: np.ndarray,
    az_mps2: np.ndarray,
    mx_ut: np.ndarray | None,
    my_ut: np.ndarray | None,
    mz_ut: np.ndarray | None,
) -> np.ndarray:
    """Initialize body-to-world quaternion from first valid accel (and mag if available)."""
    n = len(ax_mps2)
    b_z = np.array([0.0, 0.0, 1.0], dtype=float)
    for idx in range(n):
        a0 = np.array([float(ax_mps2[idx]), float(ay_mps2[idx]), float(az_mps2[idx])], dtype=float)
        if np.all(np.isfinite(a0)):
            an0 = float(np.linalg.norm(a0))
            if an0 > 1e-6:
                b_z = a0 / an0
                break

    b_y: np.ndarray | None = None
    if mx_ut is not None and my_ut is not None and mz_ut is not None:
        for idx in range(n):
            m0 = np.array([float(mx_ut[idx]), float(my_ut[idx]), float(mz_ut[idx])], dtype=float)
            if np.all(np.isfinite(m0)):
                mn0 = float(np.linalg.norm(m0))
                if mn0 > 1e-3:
                    m_b = m0 / mn0
                    cross_zy = np.cross(b_z, m_b)
                    cn = float(np.linalg.norm(cross_zy))
                    if cn > 1e-6:
                        b_y = cross_zy / cn
                    break

    if b_y is None:
        ref = np.array([1.0, 0.0, 0.0], dtype=float) if abs(b_z[0]) < 0.9 else np.array([0.0, 1.0, 0.0], dtype=float)
        cross_zy = np.cross(b_z, ref)
        b_y = cross_zy / float(np.linalg.norm(cross_zy))

    b_x = np.cross(b_y, b_z)
    b_x = b_x / float(np.linalg.norm(b_x))

    # Rows are world basis axes expressed in body frame so R @ b_z = [0, 0, 1]^T.
    rot_b2w = np.vstack([b_x, b_y, b_z])
    return _rotmat_to_quat(rot_b2w)


def _mekf_vector_update(
    q: np.ndarray,
    cov_p: np.ndarray,
    z_meas: np.ndarray,
    v_hat: np.ndarray,
    r_var: float,
) -> tuple[np.ndarray, np.ndarray]:
    """Perform one MEKF vector measurement update with Joseph-form covariance update.

    Under right-multiplicative error ``q_true = q * exp(0.5 * dtheta)``,
    ``R(q_true)^T @ v_w ≈ v_hat - dtheta x v_hat = v_hat + [v_hat]_x @ dtheta``,
    giving ``H = [v_hat]_x``.
    """
    h_jac = _skew(v_hat)
    innov = z_meas - v_hat
    r_mat = r_var * _EYE3
    s_mat = h_jac @ cov_p @ h_jac.T + r_mat

    ph_t = cov_p @ h_jac.T
    try:
        gain_k = np.linalg.solve(s_mat.T, ph_t.T).T
    except np.linalg.LinAlgError:
        gain_k = ph_t @ np.linalg.pinv(s_mat)

    dtheta = gain_k @ innov
    q_next = _quat_normalize(_quat_mul(q, _quat_from_rotvec(dtheta)))

    i_kh = _EYE3 - gain_k @ h_jac
    cov_next = i_kh @ cov_p @ i_kh.T + gain_k @ r_mat @ gain_k.T
    cov_next = 0.5 * (cov_next + cov_next.T)
    return q_next, cov_next


def estimate_gravity_kalman_9dof(
    ax_mps2: np.ndarray,
    ay_mps2: np.ndarray,
    az_mps2: np.ndarray,
    gx_dps: np.ndarray,
    gy_dps: np.ndarray,
    gz_dps: np.ndarray,
    dt_s: np.ndarray,
    mx_ut: np.ndarray | None = None,
    my_ut: np.ndarray | None = None,
    mz_ut: np.ndarray | None = None,
    q_gyro: float = 0.01,
    r_accel: float = 0.05,
    r_mag: float = 0.10,
    gate_min_g: float = 0.75,
    gate_max_g: float = 1.25,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, bool]:
    """Estimate body-frame gravity ``(gx_b, gy_b, gz_b)`` in m/s² via 9-DoF (or 6-DoF) MEKF.

    Returns ``(gx_b_mps2, gy_b_mps2, gz_b_mps2, used_mag)``.
    """
    n = len(ax_mps2)
    if n == 0:
        empty = np.array([], dtype=float)
        return empty, empty.copy(), empty.copy(), False

    q_gyro_safe = max(_MIN_COV, float(q_gyro))
    r_accel_safe = max(_MIN_COV, float(r_accel))
    r_mag_safe = max(_MIN_COV, float(r_mag))
    gate_lo, gate_hi = _normalize_gate_bounds(gate_min_g, gate_max_g)
    has_mag_arrays = mx_ut is not None and my_ut is not None and mz_ut is not None

    q = _init_mekf_quaternion(ax_mps2, ay_mps2, az_mps2, mx_ut, my_ut, mz_ut)
    cov_p = 0.05 * _EYE3.copy()
    world_up = np.array([0.0, 0.0, 1.0], dtype=float)

    gvx = np.zeros(n, dtype=float)
    gvy = np.zeros(n, dtype=float)
    gvz = np.zeros(n, dtype=float)

    rot_0 = _rotmat_from_quat(q)
    g0 = rot_0.T @ world_up
    gvx[0], gvy[0], gvz[0] = g0[0], g0[1], g0[2]

    used_mag = False

    for i in range(1, n):
        dt = float(dt_s[i])
        gxi, gyi, gzi = float(gx_dps[i]), float(gy_dps[i]), float(gz_dps[i])

        # 1. Gyro prediction step.
        if (
            math.isfinite(dt)
            and dt > 0.0
            and math.isfinite(gxi)
            and math.isfinite(gyi)
            and math.isfinite(gzi)
        ):
            omega_dt = np.array(
                [math.radians(gxi) * dt, math.radians(gyi) * dt, math.radians(gzi) * dt],
                dtype=float,
            )
            q = _quat_normalize(_quat_mul(q, _quat_from_rotvec(omega_dt)))
            f_mat = _rotmat_from_quat(_quat_from_rotvec(-omega_dt))
            cov_p = f_mat @ cov_p @ f_mat.T + (q_gyro_safe * dt) * _EYE3
            cov_p = 0.5 * (cov_p + cov_p.T)

        # 2. Gated accelerometer update when |a| is near 1g.
        a_vec = np.array([float(ax_mps2[i]), float(ay_mps2[i]), float(az_mps2[i])], dtype=float)
        if np.all(np.isfinite(a_vec)):
            a_norm = float(np.linalg.norm(a_vec))
            amag_g = a_norm / G_MPS2
            if gate_lo <= amag_g <= gate_hi and a_norm > 1e-6:
                z_a = a_vec / a_norm
                g_hat = _rotmat_from_quat(q).T @ world_up
                q, cov_p = _mekf_vector_update(q, cov_p, z_a, g_hat, r_accel_safe)

        # 3. Tilt-compensated magnetometer update (if 3-axis mag is present & valid).
        if has_mag_arrays:
            m_vec = np.array([float(mx_ut[i]), float(my_ut[i]), float(mz_ut[i])], dtype=float)
            if np.all(np.isfinite(m_vec)):
                m_norm = float(np.linalg.norm(m_vec))
                if m_norm > 1e-3:
                    z_m = m_vec / m_norm
                    rot = _rotmat_from_quat(q)
                    h_world = rot @ z_m
                    m_ref = np.array([math.hypot(h_world[0], h_world[1]), 0.0, h_world[2]], dtype=float)
                    m_hat = rot.T @ m_ref
                    q, cov_p = _mekf_vector_update(q, cov_p, z_m, m_hat, r_mag_safe)
                    used_mag = True

        g_body = _rotmat_from_quat(q).T @ world_up
        gvx[i], gvy[i], gvz[i] = g_body[0], g_body[1], g_body[2]

    return G_MPS2 * gvx, G_MPS2 * gvy, G_MPS2 * gvz, used_mag


# ---------------------------------------------------------------------------
# Stage 2 Filters: Median & Equiripple FIR Low-Pass
# ---------------------------------------------------------------------------


def apply_median_filter(x: np.ndarray, window: int) -> tuple[np.ndarray, int]:
    """Apply 1D median filter with an odd window >= 3, returning ``(y, effective_window)``."""
    eff_win = max(3, int(window))
    if eff_win % 2 == 0:
        eff_win += 1

    n = len(x)
    if n == 0:
        return x.astype(float, copy=True), eff_win

    x_clean = x.astype(float, copy=True)
    if not np.all(np.isfinite(x_clean)):
        valid = np.isfinite(x_clean)
        if not np.any(valid):
            return x.astype(float, copy=True), eff_win
        x_clean = np.interp(np.arange(n, dtype=float), np.flatnonzero(valid), x_clean[valid])

    y = sp_ndimage.median_filter(x_clean, size=eff_win, mode="nearest")
    return y, eff_win


def apply_equiripple_lpf(
    x: np.ndarray,
    fs_hz: float,
    cutoff_hz: float,
    numtaps: int = 51,
    zero_phase: bool = True,
) -> tuple[np.ndarray, bool, int]:
    """Apply an Equiripple FIR low-pass filter (Parks-McClellan + filtfilt or lfilter).

    Returns ``(filtered_signal, applied, effective_taps)``.
    """
    n = len(x)
    if n < 12 or fs_hz <= 0.0 or cutoff_hz <= 0.0:
        return x.astype(float, copy=True), False, 0

    nyquist = 0.5 * fs_hz
    if cutoff_hz >= nyquist * 0.96:
        return x.astype(float, copy=True), False, 0

    x_clean = x.astype(float, copy=True)
    if not np.all(np.isfinite(x_clean)):
        valid = np.isfinite(x_clean)
        if int(np.sum(valid)) < 12:
            return x.astype(float, copy=True), False, 0
        x_clean = np.interp(np.arange(n, dtype=float), np.flatnonzero(valid), x_clean[valid])

    tw = max(0.05 * nyquist, min(0.15 * nyquist, 0.20 * cutoff_hz))
    f_pass = cutoff_hz - 0.5 * tw
    f_stop = cutoff_hz + 0.5 * tw
    if f_pass < 0.01 * nyquist:
        f_pass = max(0.25 * cutoff_hz, 0.005 * nyquist)
        f_stop = min(nyquist * 0.99, max(cutoff_hz + 0.5 * tw, f_pass + 0.02 * nyquist))
    if f_stop > nyquist * 0.985:
        f_stop = nyquist * 0.985
        f_pass = max(0.005 * nyquist, min(f_pass, f_stop - 0.02 * nyquist))
    if not (0.0 < f_pass < f_stop < nyquist):
        return x.astype(float, copy=True), False, 0

    taps = min(max(5, int(numtaps)), (n - 2) // 3)
    if taps % 2 == 0:
        taps -= 1
    if taps < 5:
        return x.astype(float, copy=True), False, 0

    used_taps = taps
    try:
        coeffs = sp_signal.remez(used_taps, [0.0, f_pass, f_stop, nyquist], [1.0, 0.0], fs=fs_hz)
    except ValueError:
        fallback_taps = min(taps, 31)
        if fallback_taps % 2 == 0:
            fallback_taps -= 1
        if fallback_taps < 5:
            return x.astype(float, copy=True), False, 0
        fb_pass = max(0.005 * nyquist, cutoff_hz - 0.08 * nyquist)
        fb_stop = min(0.99 * nyquist, cutoff_hz + 0.08 * nyquist)
        if not (0.0 < fb_pass < fb_stop < nyquist):
            return x.astype(float, copy=True), False, 0
        try:
            coeffs = sp_signal.remez(
                fallback_taps, [0.0, fb_pass, fb_stop, nyquist], [1.0, 0.0], fs=fs_hz
            )
            used_taps = fallback_taps
        except ValueError:
            return x.astype(float, copy=True), False, 0

    dc_gain = float(np.sum(coeffs))
    if abs(dc_gain) > 1e-12:
        coeffs = coeffs / dc_gain

    x_mean = float(np.mean(x_clean))
    centered = x_clean - x_mean
    if zero_phase:
        y = sp_signal.filtfilt(coeffs, [1.0], centered) + x_mean
    else:
        y = sp_signal.lfilter(coeffs, [1.0], centered) + x_mean
    return y, True, int(used_taps)


# ---------------------------------------------------------------------------
# Full Two-Stage Pipeline
# ---------------------------------------------------------------------------


def _has_valid_triplet(df: pd.DataFrame, cols: tuple[str, str, str]) -> bool:
    """Return True if all 3 columns exist and each has at least one finite value."""
    return all(
        col in df.columns and bool(np.any(np.isfinite(df[col].to_numpy(dtype=float))))
        for col in cols
    )


def _normalize_fusion_method(method: str) -> str:
    """Map display or internal fusion method name to ``'complementary'`` or ``'kalman'``."""
    lower = method.strip().lower()
    if method == FUSION_KALMAN or "kalman" in lower:
        return "kalman"
    return "complementary"


def _normalize_filter_method(method: str) -> str:
    """Map display or internal filter method name to ``'median'`` or ``'cascaded'``."""
    lower = method.strip().lower()
    if method == FILTER_MEDIAN or lower == "median" or "normal median" in lower:
        return "median"
    return "cascaded"


def _vec_mag(x: np.ndarray, y: np.ndarray, z: np.ndarray) -> np.ndarray:
    """Compute Euclidean 3-axis magnitude ``sqrt(x^2 + y^2 + z^2)``."""
    return np.sqrt(x * x + y * y + z * z)


def compute_fusion_filter_pipeline(
    df: pd.DataFrame,
    params: FusionFilterParams,
) -> FusionFilterResult:
    """Run Stage 1 sensor-fusion gravity removal and Stage 2 filtering on ``df``."""
    work = df.copy()
    numeric_cols = [
        "timestamp_ms",
        *ACCEL_MPS2_COLS,
        *ACCEL_G_COLS,
        *GYRO_COLS,
        *MAG_COLS,
    ]
    for col in numeric_cols:
        if col in work.columns:
            work[col] = pd.to_numeric(work[col], errors="coerce")

    if "timestamp_ms" not in work.columns:
        raise ValueError("CSV is missing required column: timestamp_ms")

    work = work.dropna(subset=["timestamp_ms"]).reset_index(drop=True)
    millis = work["timestamp_ms"].to_numpy(dtype=float)
    n = len(millis)

    if n == 0:
        empty = np.array([], dtype=float)
        empty3 = (empty, empty.copy(), empty.copy())
        return FusionFilterResult(
            t_s=empty,
            dt_s=empty.copy(),
            fs_hz=300.0,
            raw_mps2=empty3,
            raw_mag_mps2=empty.copy(),
            g_body_mps2=(empty.copy(), empty.copy(), empty.copy()),
            stage1_mps2=(empty.copy(), empty.copy(), empty.copy()),
            stage1_mag_mps2=empty.copy(),
            stage2_mps2=(empty.copy(), empty.copy(), empty.copy()),
            stage2_mag_mps2=empty.copy(),
            has_gyro_3axis=False,
            has_mag_3axis=False,
            stage1_applied=False,
            stage1_method_used="bypassed" if not params.stage1_enabled else "fallback_no_gyro",
            stage2_applied=False,
            stage2_method_used="bypassed",
            fir_applied=False,
            effective_median_window=0,
            effective_fir_taps=0,
        )

    t_s, dt_s = _compute_dt_columns(millis)
    pos_dt = dt_s[dt_s > 0]
    fs_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) > 0 else 300.0
    if not np.isfinite(fs_hz) or fs_hz <= 0.0:
        fs_hz = 300.0

    ax_raw, ay_raw, az_raw = _extract_accel_mps2(work)
    raw_mps2 = (ax_raw, ay_raw, az_raw)
    raw_mag_mps2 = _vec_mag(ax_raw, ay_raw, az_raw)

    has_gyro_3axis = _has_valid_triplet(work, GYRO_COLS)
    has_mag_3axis = _has_valid_triplet(work, MAG_COLS)

    # --- Stage 1: Sensor Fusion (Gravity Estimation & Subtraction) ---
    fusion_mode = _normalize_fusion_method(params.fusion_method)
    if not params.stage1_enabled:
        zeros = np.zeros(n, dtype=float)
        g_body_mps2 = (zeros, zeros.copy(), zeros.copy())
        stage1_mps2 = (ax_raw.copy(), ay_raw.copy(), az_raw.copy())
        stage1_applied = False
        stage1_method_used = "bypassed"
    elif not has_gyro_3axis:
        zeros = np.zeros(n, dtype=float)
        g_body_mps2 = (zeros, zeros.copy(), zeros.copy())
        stage1_mps2 = (ax_raw.copy(), ay_raw.copy(), az_raw.copy())
        stage1_applied = False
        stage1_method_used = "fallback_no_gyro"
    else:
        gx_dps = work["gx_dps"].to_numpy(dtype=float)
        gy_dps = work["gy_dps"].to_numpy(dtype=float)
        gz_dps = work["gz_dps"].to_numpy(dtype=float)
        if fusion_mode == "kalman":
            mx_ut = work["mx_ut"].to_numpy(dtype=float) if has_mag_3axis else None
            my_ut = work["my_ut"].to_numpy(dtype=float) if has_mag_3axis else None
            mz_ut = work["mz_ut"].to_numpy(dtype=float) if has_mag_3axis else None
            gbx, gby, gbz, used_mag = estimate_gravity_kalman_9dof(
                ax_raw,
                ay_raw,
                az_raw,
                gx_dps,
                gy_dps,
                gz_dps,
                dt_s,
                mx_ut=mx_ut,
                my_ut=my_ut,
                mz_ut=mz_ut,
                q_gyro=params.kalman_q_gyro,
                r_accel=params.kalman_r_accel,
                r_mag=params.kalman_r_mag,
                gate_min_g=params.gate_min_g,
                gate_max_g=params.gate_max_g,
            )
            stage1_method_used = "kalman_9dof" if used_mag else "kalman_6dof"
        else:
            gbx, gby, gbz = estimate_gravity_complementary(
                ax_raw,
                ay_raw,
                az_raw,
                gx_dps,
                gy_dps,
                gz_dps,
                dt_s,
                alpha=params.comp_alpha,
                gate_min_g=params.gate_min_g,
                gate_max_g=params.gate_max_g,
            )
            stage1_method_used = "complementary"

        g_body_mps2 = (gbx, gby, gbz)
        stage1_mps2 = (ax_raw - gbx, ay_raw - gby, az_raw - gbz)
        stage1_applied = True

    stage1_mag_mps2 = _vec_mag(*stage1_mps2)

    # --- Stage 2: Second-Stage Filtering ---
    filter_mode = _normalize_filter_method(params.filter_method)
    if not params.stage2_enabled:
        stage2_mps2 = (stage1_mps2[0].copy(), stage1_mps2[1].copy(), stage1_mps2[2].copy())
        stage2_applied = False
        stage2_method_used = "bypassed"
        fir_applied = False
        effective_median_window = 0
        effective_fir_taps = 0
    elif filter_mode == "median":
        s2x, eff_win = apply_median_filter(stage1_mps2[0], params.median_window)
        s2y, _ = apply_median_filter(stage1_mps2[1], params.median_window)
        s2z, _ = apply_median_filter(stage1_mps2[2], params.median_window)
        stage2_mps2 = (s2x, s2y, s2z)
        stage2_applied = True
        stage2_method_used = "median"
        fir_applied = False
        effective_median_window = eff_win
        effective_fir_taps = 0
    else:
        mx, eff_win = apply_median_filter(stage1_mps2[0], params.cascade_median_window)
        my, _ = apply_median_filter(stage1_mps2[1], params.cascade_median_window)
        mz, _ = apply_median_filter(stage1_mps2[2], params.cascade_median_window)

        fx, ok_x, taps_x = apply_equiripple_lpf(
            mx, fs_hz, params.fir_cutoff_hz, numtaps=params.fir_numtaps, zero_phase=params.fir_zero_phase
        )
        fy, ok_y, _ = apply_equiripple_lpf(
            my, fs_hz, params.fir_cutoff_hz, numtaps=params.fir_numtaps, zero_phase=params.fir_zero_phase
        )
        fz, ok_z, _ = apply_equiripple_lpf(
            mz, fs_hz, params.fir_cutoff_hz, numtaps=params.fir_numtaps, zero_phase=params.fir_zero_phase
        )

        fir_applied = bool(ok_x and ok_y and ok_z)
        if fir_applied:
            stage2_mps2 = (fx, fy, fz)
            stage2_method_used = "cascaded"
            effective_fir_taps = taps_x
        else:
            stage2_mps2 = (mx, my, mz)
            stage2_method_used = "cascaded_median_only"
            effective_fir_taps = 0

        stage2_applied = True
        effective_median_window = eff_win

    stage2_mag_mps2 = _vec_mag(*stage2_mps2)

    return FusionFilterResult(
        t_s=t_s,
        dt_s=dt_s,
        fs_hz=fs_hz,
        raw_mps2=raw_mps2,
        raw_mag_mps2=raw_mag_mps2,
        g_body_mps2=g_body_mps2,
        stage1_mps2=stage1_mps2,
        stage1_mag_mps2=stage1_mag_mps2,
        stage2_mps2=stage2_mps2,
        stage2_mag_mps2=stage2_mag_mps2,
        has_gyro_3axis=has_gyro_3axis,
        has_mag_3axis=has_mag_3axis,
        stage1_applied=stage1_applied,
        stage1_method_used=stage1_method_used,
        stage2_applied=stage2_applied,
        stage2_method_used=stage2_method_used,
        fir_applied=fir_applied,
        effective_median_window=effective_median_window,
        effective_fir_taps=effective_fir_taps,
    )

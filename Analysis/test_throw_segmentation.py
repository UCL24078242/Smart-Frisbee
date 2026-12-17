"""Comprehensive test suite for throw_segmentation_engine and plot_throw_segmentation."""

from __future__ import annotations

import io
from pathlib import Path
import sys
import time
import tkinter as tk
import unittest

import matplotlib

matplotlib.use("Agg")
from matplotlib.figure import Figure  # noqa: E402
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

ANALYSIS_DIR = Path(__file__).resolve().parent
DATA_DIR = ANALYSIS_DIR.parent / "Data Collection"
if str(ANALYSIS_DIR) not in sys.path:
    sys.path.insert(0, str(ANALYSIS_DIR))

import plot_throw_segmentation as pts  # noqa: E402
import throw_segmentation_engine as tse  # noqa: E402


def _brute_force_window_extrema(
    t_s: np.ndarray, signal: np.ndarray, window_s: float
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Reference O(N^2) sliding-window extrema over [t_s[i], t_s[i] + window_s]."""
    n = len(t_s)
    if n == 0:
        return (
            np.empty(0, dtype=float),
            np.empty(0, dtype=int),
            np.empty(0, dtype=int),
        )
    win_diff = np.empty(n, dtype=float)
    win_argmax = np.empty(n, dtype=int)
    win_argmin = np.empty(n, dtype=int)
    for i in range(n):
        j = min(n - 1, max(i, int(np.searchsorted(t_s, t_s[i] + window_s, side="right")) - 1))
        seg = signal[i : j + 1]
        imax = i + int(np.argmax(seg))
        imin = i + int(np.argmin(seg))
        win_argmax[i] = imax
        win_argmin[i] = imin
        win_diff[i] = float(signal[imax] - signal[imin])
    return win_diff, win_argmax, win_argmin


def _make_synthetic_recording(
    duration_s: float = 6.0,
    fs_hz: float = 200.0,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Create a quiet baseline time series (t_s, accel, gyro_rpm)."""
    n = int(round(duration_s * fs_hz)) + 1
    t_s = np.linspace(0.0, duration_s, n, dtype=float)
    accel = np.zeros(n, dtype=float)
    rpm = np.zeros(n, dtype=float)
    return t_s, accel, rpm


def _inject_throw(
    t_s: np.ndarray,
    accel: np.ndarray,
    rpm: np.ndarray,
    release_s: float,
    landing_s: float,
    *,
    release_amp: float = 30.0,
    landing_amp: float = 55.0,
    spin_rpm: float = 400.0,
) -> tuple[int, int]:
    """Inject a single throw with sharp release & landing spikes and sustained spin."""
    rel_idx = int(np.argmin(np.abs(t_s - release_s)))
    land_idx = int(np.argmin(np.abs(t_s - landing_s)))

    # Negative-then-positive impulse around release so argmax is exactly rel_idx
    if rel_idx >= 2:
        accel[rel_idx - 2] = -5.0
    accel[rel_idx] = release_amp

    # Negative-then-positive impulse around landing so argmin is land_idx-2 and argmax is land_idx
    if land_idx >= 2:
        accel[land_idx - 2] = -10.0
    accel[land_idx] = landing_amp

    # Spin ramps up shortly after release and drops to 0 at landing
    spin_mask = (t_s >= release_s + 0.02) & (t_s < landing_s)
    rpm[spin_mask] = spin_rpm
    return rel_idx, land_idx


class TestDefaultsAndExports(unittest.TestCase):
    """Verify default fusion/segmentation parameters and module exports."""

    def test_default_fusion_params(self) -> None:
        p = tse.default_fusion_params()
        self.assertEqual(p.accel_unit, tse.ACCEL_UNIT_MPS2)
        self.assertTrue(p.stage1_enabled)
        self.assertEqual(p.fusion_method, "kalman")
        self.assertAlmostEqual(p.kalman_q_gyro, 0.01)
        self.assertAlmostEqual(p.kalman_r_accel, 0.05)
        self.assertAlmostEqual(p.kalman_r_mag, 0.1)
        self.assertAlmostEqual(p.gate_min_g, 0.75)
        self.assertAlmostEqual(p.gate_max_g, 1.25)
        self.assertTrue(p.stage2_enabled)
        self.assertEqual(p.filter_method, "cascaded")
        self.assertEqual(p.cascade_median_window, 11)
        self.assertAlmostEqual(p.fir_cutoff_hz, 50.0)
        self.assertEqual(p.fir_numtaps, 101)
        self.assertTrue(p.fir_zero_phase)
        self.assertEqual(tse.DEFAULT_FUSION_PARAMS, p)

    def test_default_segmentation_params(self) -> None:
        sp = tse.ThrowSegmentationParams()
        self.assertEqual(sp.accel_axis, "ax")
        self.assertAlmostEqual(sp.window_s, 0.2)
        self.assertAlmostEqual(sp.release_diff_thresh, 18.0)
        self.assertAlmostEqual(sp.release_gyro_delay_s, 0.1)
        self.assertAlmostEqual(sp.release_rpm_thresh, 100.0)
        self.assertAlmostEqual(sp.min_release_rpm_hold_s, 0.2)
        self.assertAlmostEqual(sp.landing_diff_thresh, 35.0)
        self.assertAlmostEqual(sp.landing_gyro_delay_s, 0.5)
        self.assertAlmostEqual(sp.landing_rpm_thresh, 100.0)
        self.assertAlmostEqual(sp.max_throw_duration_s, 10.0)
        self.assertAlmostEqual(sp.exit_rpm_interrupt_thresh, 40.0)
        self.assertAlmostEqual(sp.post_release_cooldown_s, 0.2)
        self.assertAlmostEqual(sp.post_landing_cooldown_s, 0.5)

    def test_axis_options_and_reexports(self) -> None:
        self.assertEqual(tse.ACCEL_AXIS_OPTIONS, ("ax", "ay", "az", "amag"))
        for ax_key in tse.ACCEL_AXIS_OPTIONS:
            self.assertIn(ax_key, tse.ACCEL_AXIS_LABELS)
        for symbol in (
            "CsvEntry",
            "DEFAULT_DATA_DIR",
            "ALL_FOLDERS_LABEL",
            "discover_accel_csvs",
            "has_accel_columns",
            "resolve_target",
            "FusionFilterParams",
            "FusionFilterResult",
            "G_MPS2",
            "ACCEL_UNIT_MPS2",
            "ACCEL_UNIT_G",
        ):
            self.assertTrue(hasattr(tse, symbol), f"Missing re-export {symbol}")


class TestSlidingWindowExtrema(unittest.TestCase):
    """Verify O(N) deque sliding-window extrema against brute force and edge cases."""

    def test_uniform_timestamps_matches_brute_force(self) -> None:
        rng = np.random.default_rng(42)
        t_s = np.linspace(0.0, 5.0, 1001)
        signal = rng.normal(0.0, 10.0, size=t_s.size) + 5.0 * np.sin(2.0 * np.pi * 1.7 * t_s)

        diff, argmax, argmin = tse.compute_sliding_window_extrema(t_s, signal, 0.2)
        ref_diff, ref_argmax, ref_argmin = _brute_force_window_extrema(t_s, signal, 0.2)

        np.testing.assert_allclose(diff, ref_diff, rtol=1e-12, atol=1e-12)
        np.testing.assert_array_equal(argmax, ref_argmax)
        np.testing.assert_array_equal(argmin, ref_argmin)

    def test_non_uniform_timestamps_matches_brute_force(self) -> None:
        rng = np.random.default_rng(123)
        dt = rng.uniform(0.001, 0.035, size=600)
        t_s = np.concatenate(([0.0], np.cumsum(dt)))
        signal = rng.uniform(-50.0, 50.0, size=t_s.size)

        diff, argmax, argmin = tse.compute_sliding_window_extrema(t_s, signal, 0.2)
        ref_diff, ref_argmax, ref_argmin = _brute_force_window_extrema(t_s, signal, 0.2)

        np.testing.assert_allclose(diff, ref_diff, rtol=1e-12, atol=1e-12)
        np.testing.assert_array_equal(argmax, ref_argmax)
        np.testing.assert_array_equal(argmin, ref_argmin)

    def test_duplicate_values_and_ties_valid_indices(self) -> None:
        t_s = np.linspace(0.0, 1.0, 101)
        signal = np.array([0.0, 5.0, 5.0, -3.0, -3.0, 2.0] * 17)[:101]
        diff, argmax, argmin = tse.compute_sliding_window_extrema(t_s, signal, 0.15)
        ref_diff, _, _ = _brute_force_window_extrema(t_s, signal, 0.15)

        np.testing.assert_allclose(diff, ref_diff, rtol=1e-12, atol=1e-12)
        for i in range(len(t_s)):
            j = min(len(t_s) - 1, max(i, int(np.searchsorted(t_s, t_s[i] + 0.15, side="right")) - 1))
            self.assertGreaterEqual(argmax[i], i)
            self.assertLessEqual(argmax[i], j)
            self.assertGreaterEqual(argmin[i], i)
            self.assertLessEqual(argmin[i], j)
            self.assertAlmostEqual(signal[argmax[i]] - signal[argmin[i]], diff[i])

    def test_edge_cases_empty_single_constant_nan(self) -> None:
        # Empty
        diff, amax, amin = tse.compute_sliding_window_extrema(
            np.empty(0, dtype=float), np.empty(0, dtype=float), 0.2
        )
        self.assertEqual(diff.size, 0)
        self.assertEqual(amax.size, 0)
        self.assertEqual(amin.size, 0)

        # Single sample
        diff, amax, amin = tse.compute_sliding_window_extrema(
            np.array([1.5]), np.array([42.0]), 0.2
        )
        np.testing.assert_allclose(diff, [0.0])
        np.testing.assert_array_equal(amax, [0])
        np.testing.assert_array_equal(amin, [0])

        # Constant signal
        t_const = np.linspace(0.0, 2.0, 200)
        sig_const = np.full(200, 7.25)
        diff, amax, amin = tse.compute_sliding_window_extrema(t_const, sig_const, 0.2)
        np.testing.assert_allclose(diff, np.zeros(200))
        self.assertTrue(np.all((amax >= 0) & (amax < 200)))
        self.assertTrue(np.all((amin >= 0) & (amin < 200)))

        # NaN handling (partial NaNs and all-NaNs)
        sig_nan = np.array([1.0, np.nan, 10.0, np.nan, -5.0, 2.0])
        t_nan = np.linspace(0.0, 0.5, 6)
        diff, amax, amin = tse.compute_sliding_window_extrema(t_nan, sig_nan, 0.2)
        self.assertEqual(diff.shape, (6,))
        self.assertTrue(np.all(np.isfinite(diff)))
        self.assertTrue(np.all((amax >= 0) & (amax < 6)))
        self.assertTrue(np.all((amin >= 0) & (amin < 6)))

        sig_all_nan = np.full(5, np.nan)
        diff_all, _, _ = tse.compute_sliding_window_extrema(np.linspace(0.0, 0.4, 5), sig_all_nan, 0.2)
        self.assertEqual(diff_all.shape, (5,))
        self.assertTrue(np.all(np.isfinite(diff_all)))

    def test_large_signal_linear_time_performance(self) -> None:
        rng = np.random.default_rng(7)
        t_s = np.linspace(0.0, 100.0, 30000)
        signal = rng.normal(0.0, 5.0, size=t_s.size)
        t0 = time.perf_counter()
        diff, amax, amin = tse.compute_sliding_window_extrema(t_s, signal, 0.2)
        elapsed = time.perf_counter() - t0
        self.assertEqual(diff.size, 30000)
        self.assertEqual(amax.size, 30000)
        self.assertEqual(amin.size, 30000)
        self.assertLess(elapsed, 1.5, f"O(N) extrema took too long: {elapsed:.3f}s")


class TestSegmentThrowsStateMachine(unittest.TestCase):
    """Exact state-machine verification for throw segmentation."""

    def test_single_clean_throw(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=5.0, fs_hz=200.0)
        rel_idx, land_idx = _inject_throw(
            t_s, accel, rpm, release_s=1.2, landing_s=2.8, release_amp=26.0, landing_amp=50.0, spin_rpm=360.0
        )
        params = tse.ThrowSegmentationParams()
        throws, win_diff, _, _ = tse.segment_throws(t_s, accel, rpm, params)

        self.assertEqual(len(throws), 1)
        th = throws[0]
        self.assertEqual(th.throw_index, 1)
        self.assertTrue(th.is_closed)
        self.assertEqual(th.close_reason, "landing")
        self.assertEqual(th.release_idx, rel_idx)
        self.assertEqual(th.landing_idx, land_idx)
        self.assertAlmostEqual(th.release_s, float(t_s[rel_idx]), places=6)
        self.assertAlmostEqual(th.landing_s, float(t_s[land_idx]), places=6)
        self.assertAlmostEqual(th.duration_s, float(t_s[land_idx] - t_s[rel_idx]), places=6)
        self.assertGreater(th.release_win_diff, 18.0)
        self.assertGreater(th.release_check_rpm, 100.0)
        self.assertIsNotNone(th.landing_win_diff)
        self.assertGreater(th.landing_win_diff, 35.0)
        self.assertIsNotNone(th.landing_check_rpm)
        self.assertLess(th.landing_check_rpm, 100.0)
        self.assertAlmostEqual(th.peak_rpm, 360.0)
        self.assertAlmostEqual(th.peak_abs_accel, 50.0)
        self.assertEqual(win_diff.shape, t_s.shape)

    def test_false_positive_rejection_release_and_midflight_landing(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=6.0, fs_hz=200.0)

        # False positive 1: strong accel bump (> 20 m/s^2) at t=0.6s while RPM <= 100 at +0.1s
        bump_idx = int(np.argmin(np.abs(t_s - 0.6)))
        accel[bump_idx - 2] = -5.0
        accel[bump_idx] = 28.0
        rpm[(t_s >= 0.5) & (t_s <= 0.9)] = 100.0  # boundary <= 100 must NOT trigger

        # Real throw from 2.0s to 4.2s
        rel_idx, land_idx = _inject_throw(
            t_s, accel, rpm, release_s=2.0, landing_s=4.2, release_amp=30.0, landing_amp=60.0, spin_rpm=420.0
        )

        # False positive 2: strong mid-flight spike (> 40 m/s^2) at t=3.0s while RPM >= 100 at +0.5s
        wobble_idx = int(np.argmin(np.abs(t_s - 3.0)))
        accel[wobble_idx - 2] = -10.0
        accel[wobble_idx] = 48.0  # win_diff = 58 > 40, but spin is 420 at 3.5s

        params = tse.ThrowSegmentationParams()
        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, params)

        self.assertEqual(len(throws), 1)
        self.assertEqual(throws[0].release_idx, rel_idx)
        self.assertEqual(throws[0].landing_idx, land_idx)
        self.assertTrue(throws[0].is_closed)

    def test_multi_throw_recording_clean_separation(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=10.0, fs_hz=200.0)
        rel1, land1 = _inject_throw(
            t_s, accel, rpm, release_s=1.0, landing_s=2.4, release_amp=28.0, landing_amp=52.0, spin_rpm=350.0
        )
        # Add minor post-landing bounce inside 0.5s cooldown that must NOT re-trigger
        bounce_idx = int(np.argmin(np.abs(t_s - 2.65)))
        accel[bounce_idx] = 25.0

        rel2, land2 = _inject_throw(
            t_s, accel, rpm, release_s=4.5, landing_s=6.2, release_amp=32.0, landing_amp=65.0, spin_rpm=480.0
        )
        rel3, land3 = _inject_throw(
            t_s, accel, rpm, release_s=7.6, landing_s=9.0, release_amp=24.0, landing_amp=48.0, spin_rpm=300.0
        )

        params = tse.ThrowSegmentationParams()
        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, params)

        self.assertEqual(len(throws), 3)
        self.assertEqual([(t.throw_index, t.release_idx, t.landing_idx) for t in throws], [
            (1, rel1, land1),
            (2, rel2, land2),
            (3, rel3, land3),
        ])
        self.assertTrue(all(t.is_closed for t in throws))

    def test_unclosed_throw_at_recording_end(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=3.5, fs_hz=200.0)
        rel_idx = int(np.argmin(np.abs(t_s - 1.5)))
        accel[rel_idx - 2] = -6.0
        accel[rel_idx] = 26.0
        rpm[t_s >= 1.52] = 320.0  # Never lands before recording ends

        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, tse.ThrowSegmentationParams())

        self.assertEqual(len(throws), 1)
        th = throws[0]
        self.assertFalse(th.is_closed)
        self.assertEqual(th.close_reason, "unclosed")
        self.assertEqual(th.release_idx, rel_idx)
        self.assertEqual(th.landing_idx, len(t_s) - 1)
        self.assertAlmostEqual(th.landing_s, float(t_s[-1]), places=6)
        self.assertIsNone(th.landing_win_diff)
        self.assertIsNone(th.landing_check_rpm)

    def test_threshold_boundaries_19_release_and_37_landing(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=6.0, fs_hz=200.0)

        # Sub-threshold release spike (17 m/s^2 <= 18) must NOT trigger even with high spin
        sub_rel_idx = int(np.argmin(np.abs(t_s - 0.6)))
        accel[sub_rel_idx] = 17.0
        rpm[(t_s >= 0.6) & (t_s <= 1.0)] = 250.0

        # Valid release spike: 19 m/s^2 (> 18) at t=1.8s
        rel_idx = int(np.argmin(np.abs(t_s - 1.8)))
        accel[rel_idx] = 19.0
        rpm[(t_s >= 1.82) & (t_s < 3.4)] = 300.0

        # Sub-threshold landing spike (34 m/s^2 <= 35) at t=2.6s while RPM drops to 50 (>= 40, < 100)
        sub_land_idx = int(np.argmin(np.abs(t_s - 2.6)))
        accel[sub_land_idx] = 34.0
        rpm[(t_s >= 2.6) & (t_s < 3.4)] = 50.0  # stays >= 40 so interrupt does not fire

        # Valid landing spike: 37 m/s^2 (> 35) at t=3.4s with RPM dropping to 0
        land_idx = int(np.argmin(np.abs(t_s - 3.4)))
        accel[land_idx] = 37.0

        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, tse.ThrowSegmentationParams())
        self.assertEqual(len(throws), 1)
        th = throws[0]
        self.assertEqual(th.release_idx, rel_idx)
        self.assertEqual(th.landing_idx, land_idx)
        self.assertTrue(th.is_closed)
        self.assertEqual(th.close_reason, "landing")
        self.assertAlmostEqual(th.release_win_diff, 19.0, places=5)
        self.assertAlmostEqual(th.landing_win_diff, 37.0, places=5)

    def test_release_rpm_hold_0_2s_discards_brief_spike_accepts_sustained(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=7.0, fs_hz=200.0)

        # Brief 0.12s spike > 100 RPM around t=1.0s (starts at 1.05s, ends at 1.17s) -> must discard
        brief_rel = int(np.argmin(np.abs(t_s - 1.0)))
        accel[brief_rel] = 25.0
        rpm[(t_s >= 1.05) & (t_s <= 1.17)] = 250.0

        # Sustained 0.25s+ spin > 100 RPM for real throw at t=3.0s..4.2s -> must accept
        rel_idx, land_idx = _inject_throw(
            t_s, accel, rpm, release_s=3.0, landing_s=4.2, release_amp=25.0, landing_amp=45.0, spin_rpm=320.0
        )

        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, tse.ThrowSegmentationParams())
        self.assertEqual(len(throws), 1)
        self.assertEqual(throws[0].release_idx, rel_idx)
        self.assertEqual(throws[0].landing_idx, land_idx)

    def test_max_throw_duration_10s_reality_check_discards_closed_and_unclosed(self) -> None:
        # Case A: Closed throw lasting 11.0s (> 10.0s) is discarded, valid 2.0s throw kept
        t_s, accel, rpm = _make_synthetic_recording(duration_s=18.0, fs_hz=100.0)
        _inject_throw(
            t_s, accel, rpm, release_s=1.0, landing_s=12.0, release_amp=25.0, landing_amp=45.0, spin_rpm=280.0
        )
        rel_ok, land_ok = _inject_throw(
            t_s, accel, rpm, release_s=14.0, landing_s=16.0, release_amp=25.0, landing_amp=45.0, spin_rpm=280.0
        )
        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, tse.ThrowSegmentationParams())
        self.assertEqual(len(throws), 1)
        self.assertEqual(throws[0].release_idx, rel_ok)
        self.assertEqual(throws[0].landing_idx, land_ok)

        # Case B: Unclosed throw lasting > 10.0s at EOF is discarded
        t_s2, accel2, rpm2 = _make_synthetic_recording(duration_s=13.0, fs_hz=100.0)
        rel_long = int(np.argmin(np.abs(t_s2 - 1.0)))
        accel2[rel_long] = 25.0
        rpm2[t_s2 >= 1.02] = 260.0
        throws2, _, _, _ = tse.segment_throws(t_s2, accel2, rpm2, tse.ThrowSegmentationParams())
        self.assertEqual(throws2, [])

        # Case C: Boundary <= 10.0s is kept
        t_s3, accel3, rpm3 = _make_synthetic_recording(duration_s=12.0, fs_hz=100.0)
        rel_b, land_b = _inject_throw(
            t_s3, accel3, rpm3, release_s=1.0, landing_s=11.0, release_amp=25.0, landing_amp=45.0, spin_rpm=280.0
        )
        throws3, _, _, _ = tse.segment_throws(t_s3, accel3, rpm3, tse.ThrowSegmentationParams())
        self.assertEqual(len(throws3), 1)
        self.assertEqual(throws3[0].release_idx, rel_b)
        self.assertEqual(throws3[0].landing_idx, land_b)

    def test_rpm_interrupt_exits_soft_landing_without_affecting_hard_landing(self) -> None:
        t_s, accel, rpm = _make_synthetic_recording(duration_s=8.0, fs_hz=200.0)

        # Throw 1: soft catch/slide (no > 35 m/s^2 spike), spin drops below 40 RPM at t=2.2s
        rel1 = int(np.argmin(np.abs(t_s - 1.0)))
        accel[rel1] = 25.0
        rpm[(t_s >= 1.02) & (t_s < 2.2)] = 300.0
        # At t=2.2s, rpm drops to 20 (< 40) with zero landing spike
        rpm[(t_s >= 2.2) & (t_s < 4.0)] = 20.0
        expected_int_idx = int(np.argmin(np.abs(t_s - 2.2)))

        # Throw 2: normal hard landing (> 35 m/s^2) at t=5.4s -> close_reason="landing"
        rel2, land2 = _inject_throw(
            t_s, accel, rpm, release_s=4.2, landing_s=5.4, release_amp=25.0, landing_amp=50.0, spin_rpm=350.0
        )

        throws, _, _, _ = tse.segment_throws(t_s, accel, rpm, tse.ThrowSegmentationParams())
        self.assertEqual(len(throws), 2)

        th1, th2 = throws
        self.assertEqual(th1.release_idx, rel1)
        self.assertEqual(th1.landing_idx, expected_int_idx)
        self.assertTrue(th1.is_closed)
        self.assertEqual(th1.close_reason, "rpm_interrupt")
        self.assertLess(th1.landing_check_rpm, 40.0)

        self.assertEqual(th2.release_idx, rel2)
        self.assertEqual(th2.landing_idx, land2)
        self.assertTrue(th2.is_closed)
        self.assertEqual(th2.close_reason, "landing")


class TestPipelineGyroAndAxes(unittest.TestCase):
    """Test missing gyro, gyro preprocessing, and axis selection in the full pipeline."""

    @staticmethod
    def _make_df(n: int = 500, fs_hz: float = 200.0, *, include_gyro: bool = True) -> pd.DataFrame:
        t_ms = np.arange(n, dtype=float) * (1000.0 / fs_hz)
        data = {
            "timestamp_ms": t_ms,
            "ax_mps2": np.sin(2.0 * np.pi * 1.0 * (t_ms / 1000.0)),
            "ay_mps2": 0.5 * np.cos(2.0 * np.pi * 1.0 * (t_ms / 1000.0)),
            "az_mps2": np.full(n, tse.G_MPS2),
        }
        if include_gyro:
            data["gx_dps"] = np.zeros(n)
            data["gy_dps"] = np.zeros(n)
            data["gz_dps"] = np.zeros(n)
        return pd.DataFrame(data)

    def test_missing_gyro_handled_gracefully(self) -> None:
        df = self._make_df(include_gyro=False)
        res = tse.run_throw_segmentation_pipeline(df)
        self.assertFalse(res.has_gyro)
        self.assertEqual(res.throws, [])
        self.assertEqual(res.gyro_rpm.shape, res.t_s.shape)
        np.testing.assert_array_equal(res.gyro_rpm, np.zeros_like(res.t_s))

    def test_all_nan_gyro_handled_gracefully(self) -> None:
        df = self._make_df(include_gyro=True)
        df["gz_dps"] = np.nan
        res = tse.run_throw_segmentation_pipeline(df)
        self.assertFalse(res.has_gyro)
        self.assertEqual(res.throws, [])

    def test_gyro_bias_removal_and_lpf(self) -> None:
        df = self._make_df(n=600, fs_hz=200.0, include_gyro=True)
        t_s = df["timestamp_ms"].to_numpy() / 1000.0
        # Constant bias of 120 dps + high-freq 70 Hz noise
        df["gz_dps"] = 120.0 + 30.0 * np.sin(2.0 * np.pi * 70.0 * t_s)
        gp = tse.GyroPreprocessParams(
            bias_removal_enabled=True,
            bias_samples=50,
            lowpass_enabled=True,
            lowpass_cutoff_hz=20.0,
            lowpass_numtaps=51,
        )
        res = tse.run_throw_segmentation_pipeline(df, gyro_params=gp)
        self.assertTrue(res.has_gyro)
        self.assertTrue(res.gyro_bias_applied)
        self.assertAlmostEqual(res.gyro_bias_dps, 120.0, delta=15.0)
        self.assertTrue(res.gyro_lpf_applied)
        self.assertLess(float(np.std(res.gz_proc_dps[100:-100])), 5.0)

    def test_axis_selection_and_canonical_mps2_segmentation(self) -> None:
        df = self._make_df(n=400, fs_hz=200.0, include_gyro=True)
        fp_g = tse.FusionFilterParams(
            **{**tse.default_fusion_params().__dict__, "accel_unit": tse.ACCEL_UNIT_G}
        )
        for ax in tse.ACCEL_AXIS_OPTIONS:
            res = tse.run_throw_segmentation_pipeline(
                df,
                fusion_params=fp_g,
                seg_params=tse.ThrowSegmentationParams(accel_axis=ax),
            )
            self.assertEqual(res.selected_axis, ax)
            if ax == "amag":
                expected = res.fusion.stage2_mag_mps2
            else:
                idx = {"ax": 0, "ay": 1, "az": 2}[ax]
                expected = res.fusion.stage2_mps2[idx]
            np.testing.assert_allclose(res.accel_signal_mps2, expected)


class TestRealCsvIntegrationAndRendering(unittest.TestCase):
    """End-to-end integration on real flight CSVs and headless Agg figure rendering."""

    REAL_CSVS = (
        DATA_DIR / "10Dec" / "Outdoor_Backhand" / "smart_frisbee_raw_flight_03_20261210_110221.csv",
        DATA_DIR / "7Dec" / "Indoor_Backhand" / "smart_frisbee_raw_flight_03_20261207_2throws.csv",
        DATA_DIR / "14Dec" / "Court_Throws" / "smart_frisbee_raw_flight_01_20261214_170550.csv",
    )

    def test_real_csvs_pipeline_and_rendering(self) -> None:
        fusion_params = tse.default_fusion_params()
        gyro_params = tse.GyroPreprocessParams()
        seg_params = tse.ThrowSegmentationParams()

        for csv_path in self.REAL_CSVS:
            with self.subTest(csv=csv_path.name):
                self.assertTrue(csv_path.exists(), f"Missing real CSV: {csv_path}")
                df = pd.read_csv(csv_path)
                t0 = time.perf_counter()
                res = tse.run_throw_segmentation_pipeline(
                    df,
                    fusion_params=fusion_params,
                    gyro_params=gyro_params,
                    seg_params=seg_params,
                )
                elapsed = time.perf_counter() - t0

                self.assertLess(elapsed, 5.0, f"Pipeline latency too high ({elapsed:.2f}s) for {csv_path.name}")
                self.assertTrue(res.has_gyro)
                self.assertGreater(res.t_s.size, 100)
                self.assertTrue(np.all(np.isfinite(res.accel_signal_mps2)))
                self.assertTrue(np.all(np.isfinite(res.win_diff_mps2)))
                self.assertTrue(np.all(np.isfinite(res.gyro_rpm)))
                self.assertGreaterEqual(len(res.throws), 1, f"Expected throws in {csv_path.name}")

                # 2-panel rendering
                fig2 = Figure(figsize=(10, 6), dpi=100)
                axes2 = pts.render_throw_segmentation_figure(
                    fig2,
                    res,
                    fusion_params,
                    gyro_params,
                    seg_params,
                    csv_path.name,
                    show_diag_plot=False,
                    show_overlay=True,
                    selected_throw_idx=res.throws[0].throw_index,
                )
                self.assertEqual(len(axes2), 2)
                buf2 = io.BytesIO()
                fig2.savefig(buf2, format="png")
                self.assertGreater(buf2.tell(), 1000)

                # 3-panel diagnostic rendering (including Exit RPM int threshold line & signed RPM)
                fig3 = Figure(figsize=(10, 8), dpi=100)
                axes3 = pts.render_throw_segmentation_figure(
                    fig3,
                    res,
                    fusion_params,
                    gyro_params,
                    seg_params,
                    csv_path.name,
                    show_diag_plot=True,
                    show_overlay=True,
                    signed_rpm=True,
                    xlim=(float(res.t_s[0]), float(res.t_s[-1])),
                )
                self.assertEqual(len(axes3), 3)
                gyro_labels = [line.get_label() for line in axes3[-1].get_lines()]
                self.assertTrue(
                    any("Exit RPM int" in lbl for lbl in gyro_labels),
                    f"Missing Exit RPM int legend line in {gyro_labels}",
                )
                buf3 = io.BytesIO()
                fig3.savefig(buf3, format="png")
                self.assertGreater(buf3.tell(), 1000)

    def test_2throws_csv_detects_two_closed_throws(self) -> None:
        csv_path = self.REAL_CSVS[1]
        df = pd.read_csv(csv_path)
        res = tse.run_throw_segmentation_pipeline(df)
        self.assertEqual(len(res.throws), 2)
        self.assertTrue(all(th.is_closed for th in res.throws))
        self.assertTrue(all(th.close_reason == "landing" for th in res.throws))
        self.assertLess(res.throws[0].landing_s, res.throws[1].release_s)


class TestGuiSmoke(unittest.TestCase):
    """GUI smoke test for ThrowSegmentationApp (skips only if no display is available)."""

    def test_app_lifecycle_navigation_zoom_and_throw_selection(self) -> None:
        try:
            root = tk.Tk()
        except tk.TclError as exc:
            raise unittest.SkipTest(f"Tk display unavailable: {exc}") from exc

        root.withdraw()
        target_csv = (
            DATA_DIR / "7Dec" / "Indoor_Backhand" / "smart_frisbee_raw_flight_03_20261207_2throws.csv"
        )
        root_dir, _ = tse.resolve_target(str(DATA_DIR))
        entries, skipped = tse.discover_accel_csvs(root_dir)
        app = None
        try:
            app = pts.ThrowSegmentationApp(root, root_dir, entries, skipped, preselect=target_csv)
            root.update_idletasks()

            # Discovery populated
            self.assertGreater(len(app.all_entries), 1)
            self.assertGreater(len(app.filtered_entries), 1)
            self.assertIsNotNone(app._current_result)
            self.assertEqual(len(app._current_result.throws), 2)

            # New segmentation parameter fields & apply/reset lifecycle
            self.assertAlmostEqual(float(app.seg_rel_diff_var.get()), 18.0)
            self.assertAlmostEqual(float(app.seg_land_diff_var.get()), 35.0)
            self.assertAlmostEqual(float(app.seg_rel_rpm_hold_var.get()), 0.2)
            self.assertAlmostEqual(float(app.seg_max_dur_var.get()), 10.0)
            self.assertAlmostEqual(float(app.seg_exit_rpm_int_var.get()), 40.0)

            app.seg_rel_rpm_hold_var.set("0.25")
            app.seg_max_dur_var.set("8.5")
            app.seg_exit_rpm_int_var.set("45")
            app._apply_params()
            root.update_idletasks()
            self.assertAlmostEqual(app.seg_params.min_release_rpm_hold_s, 0.25)
            self.assertAlmostEqual(app.seg_params.max_throw_duration_s, 8.5)
            self.assertAlmostEqual(app.seg_params.exit_rpm_interrupt_thresh, 45.0)

            app._reset_params()
            root.update_idletasks()
            self.assertAlmostEqual(app.seg_params.release_diff_thresh, 18.0)
            self.assertAlmostEqual(app.seg_params.landing_diff_thresh, 35.0)
            self.assertAlmostEqual(app.seg_params.min_release_rpm_hold_s, 0.2)
            self.assertAlmostEqual(app.seg_params.max_throw_duration_s, 10.0)
            self.assertAlmostEqual(app.seg_params.exit_rpm_interrupt_thresh, 40.0)
            self.assertEqual(app.seg_rel_rpm_hold_var.get(), "0.2")
            self.assertEqual(app.seg_max_dur_var.get(), "10")
            self.assertEqual(app.seg_exit_rpm_int_var.get(), "40")

            # Treeview State column shows "OK" for closed landing throws
            items = app.throws_tree.get_children()
            self.assertEqual(len(items), 2)
            self.assertEqual(app.throws_tree.item(items[0], "values")[-1], "OK")

            # CSV switching
            first_idx = app.current_csv_index
            app.next_csv()
            root.update_idletasks()
            self.assertNotEqual(app.current_csv_index, first_idx)

            app.prev_csv()
            root.update_idletasks()
            self.assertEqual(app.current_csv_index, first_idx)

            # Zoom / scrub _apply_xlim
            t_min = float(app._current_result.t_s[0])
            t_max = float(app._current_result.t_s[-1])
            t_mid = 0.5 * (t_min + t_max)
            half_w = 0.125 * (t_max - t_min)
            app._apply_xlim(t_mid - half_w, t_mid + half_w)
            root.update_idletasks()
            xmin, xmax = app._axes[0].get_xlim()
            self.assertLess(xmax - xmin, (t_max - t_min) * 0.5)

            # Throw selection zoom via Treeview & select_throw
            items = app.throws_tree.get_children()
            self.assertEqual(len(items), 2)
            app.select_throw(int(items[0]))
            root.update_idletasks()
            th0 = app._current_result.throws[0]
            zmin, zmax = app._axes[0].get_xlim()
            self.assertLessEqual(zmin, th0.release_s)
            self.assertGreaterEqual(zmax, th0.landing_s)
            self.assertAlmostEqual(app._cursor_t, th0.release_s, places=5)
        finally:
            if app is not None or root is not None:
                try:
                    root.destroy()
                except tk.TclError:
                    pass


if __name__ == "__main__":
    unittest.main(verbosity=2)

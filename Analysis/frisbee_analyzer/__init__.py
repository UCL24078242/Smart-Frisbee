"""Smart Frisbee IMU telemetry processing, segmentation, and visualization package."""

from .diagnostics import analyze_recording_diagnostics
from .io import REQUIRED_COLUMNS, MagSpinConfig, apply_mag_spin_config, discover_sessions, load_flight_csv
from .metrics import build_session_summary, compute_throw_metrics
from .processing import ProcessingConfig, process_throw
from .segmentation import PHASE_ORDER, SegmentationConfig, ThrowSegment, detect_throws, slice_throw

__all__ = [
    "MagSpinConfig",
    "PHASE_ORDER",
    "ProcessingConfig",
    "REQUIRED_COLUMNS",
    "SegmentationConfig",
    "ThrowSegment",
    "analyze_recording_diagnostics",
    "apply_mag_spin_config",
    "build_session_summary",
    "compute_throw_metrics",
    "detect_throws",
    "discover_sessions",
    "load_flight_csv",
    "process_throw",
    "slice_throw",
]

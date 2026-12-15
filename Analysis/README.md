# Smart Frisbee Telemetry Analyzer

Offline signal-processing pipeline, CLI batch processor, and 4-tab Streamlit dashboard for 100 Hz ESP32 (`prototype_thomas_code.ino`) + ICM-42686-P flight CSVs.

## Setup

A local Python virtual environment is pre-configured at `Analysis/.venv`:

```bash
python3 -m venv Analysis/.venv
Analysis/.venv/bin/pip install -r Analysis/requirements.txt
```

## Launch the Interactive Dashboard

```bash
./Analysis/run_app.sh
```

Or directly via Streamlit:

```bash
Analysis/.venv/bin/streamlit run Analysis/app.py
```

## Run the Rig Sync Logger in VS Code

The workspace selects `Analysis/.venv` as its Python environment. Open **Run and
Debug** and choose one of the **Rig Sync Logger** configurations:

- **List Serial Ports** detects the LilyGO's serial port.
- **Capture** prompts for the serial port, then starts a capture session.
- **Sync CSVs** prompts for the rig and disc CSV paths.

The environment needs the dependencies in `Analysis/requirements.txt`. To install
them into the configured environment, run:

```bash
.\Analysis\.venv\Scripts\python.exe -m pip install -r Analysis\requirements.txt
```

### Dashboard Tabs
1. **Session Overview:** KPI cards (`Mean ± SD`), filterable per-throw summary table, distribution plots, and CSV/JSON exports.
2. **Single-Throw & Raw Inspector:** Synced 4-panel throw deep-dive with shaded throw phases (`Wind-up`, `Flight`, `Impact`), a live **Manual Trim Slider** centered at Release (`t = 0`), and a Full Raw Recording Timeline inspector.
3. **Multi-Throw Overlay:** Align multiple throws at Release (`t = 0`) with an optional `Mean ± 1 SD` band.
4. **Firmware Diagnostics:** Per-file audit flagging multi-throw concatenation, `dt > 20 ms` timestamp gaps, firmware velocity integration drift, inverted-mount `±180°` roll wraps, estimated IMU radial offset from centripetal acceleration, and the 6-DoF `mag == gyro` mirror.

## Headless CLI Usage

Process an entire session folder in `full` mode:

```bash
Analysis/.venv/bin/python Analysis/cli.py "Data Collection/3Dec/SmallRoom_Backhand" --mode full --out Analysis/outputs/SmallRoom_Backhand
```

Process in `minimal` mode:

```bash
Analysis/.venv/bin/python Analysis/cli.py "Data Collection/3Dec/SmallRoom_Backhand" --mode minimal --out Analysis/outputs/SmallRoom_Backhand_min
```

## Minimal vs. Full Processing Modes
- **`Minimal`:** Transparent segmentation into `Pre-Throw / Wind-up / Flight / Impact / Rest`, degree unwrapping across `±180°`, optional light Savitzky-Golay smoothing, and local body-frame bias-subtracted velocity integration.
- **`Full`:** Adds zero-phase Butterworth (or Savitzky-Golay) filtering, `180°` roll remapping for Z-down inverted IMU mounting (`hyzer_deg`), optional pre-throw attitude zeroing, ZYX Euler body-to-world acceleration rotation, and linear ZUPT drift detrending between wind-up and landing rest.

## Folder Structure

```text
Analysis/
├── .gitignore
├── README.md
├── requirements.txt
├── run_app.sh
├── app.py                     # 4-tab Streamlit UI
├── cli.py                     # Headless batch CLI
└── frisbee_analyzer/
    ├── __init__.py
    ├── io.py                  # Session discovery & CSV validation
    ├── segmentation.py        # Multi-throw burst detection & phase labeling
    ├── processing.py          # Minimal & Full signal processing pipelines
    ├── metrics.py             # Per-throw summary metrics & session tables
    ├── diagnostics.py         # Firmware & telemetry artifact audit
    └── plots.py               # Reusable Plotly figure builders
```

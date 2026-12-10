"""Plot calibrated magnetometer data (mx_ut, my_ut, mz_ut) from a smart frisbee flight CSV."""
import sys
from pathlib import Path
import pandas as pd
import matplotlib.pyplot as plt

DEFAULT_CSV = (
    r"C:\Users\ayman\Documents\UCL\Third Year\Third Year Project\Smart-Frisbee\Data Collection\8Dec\Rotating_Rig\smart_frisbee_raw_flight_10_20261208_142231.csv"
)


def main(path=DEFAULT_CSV):
    df = pd.read_csv(path)
    t = (df["timestamp_ms"] - df["timestamp_ms"].iloc[0]) / 1000.0

    fig, axes = plt.subplots(4, 1, figsize=(11, 9), sharex=True)
    for ax, col, color in zip(axes[:3], ["mx_ut", "my_ut", "mz_ut"], ["r", "g", "b"]):
        ax.plot(t, df[col], color=color, lw=0.9)
        ax.set_ylabel(f"{col} (µT)")
        ax.grid(alpha=0.3)

    for col, color in zip(["mx_ut", "my_ut", "mz_ut"], ["r", "g", "b"]):
        axes[3].plot(t, df[col], color=color, lw=0.8, label=col)
    axes[3].set_ylabel("All axes (µT)")
    axes[3].set_xlabel("Time (s)")
    axes[3].legend(loc="upper right", ncol=3)
    axes[3].grid(alpha=0.3)

    fig.suptitle("Calibrated Magnetometer Data\n" + Path(path).name)
    fig.tight_layout()
    plt.show()


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else DEFAULT_CSV)

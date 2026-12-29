import csv
import re
from datetime import datetime
from pathlib import Path
from typing import Optional


RESULTS_DIR = Path(__file__).parent / "Results"
RESULTS_DIR.mkdir(parents=True, exist_ok=True)


def sanitize_scenario_name(name: str) -> str:
    """Normalizes a scenario label into a clean, lowercase, filesystem-safe filename stem."""
    cleaned = re.sub(r"[^a-zA-Z0-9]+", "_", name.strip().lower()).strip("_")
    return cleaned or "attack_run"


def create_log_file(scenario_name: Optional[str] = None, results_dir: Optional[Path] = None):
    """
    Creates a CSV telemetry log file inside Results/.

    Follows the Project Janus convention of descriptive scenario filenames
    (e.g., `benchmark_legacy_sha256_unprotected.csv`) when `scenario_name` is supplied.
    """
    target_dir = results_dir or RESULTS_DIR
    target_dir.mkdir(parents=True, exist_ok=True)

    if scenario_name:
        stem = sanitize_scenario_name(scenario_name)
        filename = target_dir / f"{stem}.csv"
    else:
        timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
        filename = target_dir / f"experiment_{timestamp}.csv"

    file = open(
        filename,
        "w",
        newline="",
        encoding="utf-8"
    )

    writer = csv.writer(file)

    writer.writerow([
        "timestamp",
        "pin",
        "success",
        "server_attempt",
        "response_time_ms",
        "network_time_ms",
        "algorithm",
        "constant_time",
        "hardware_backed"
    ])

    return file, writer, filename

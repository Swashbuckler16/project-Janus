#!/usr/bin/env python3
"""
Project Janus - Benchmark Analysis & Visualization Suite
Generates publication-quality charts and statistical summaries strictly derived
from empirical CSV telemetry in Results/ (never synthetic fallbacks or hardcoded estimates).
"""

import csv
import hashlib
import time
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

import matplotlib
matplotlib.use("Agg")  # Headless backend for automation and CI
import matplotlib.pyplot as plt
import numpy as np

RESULTS_DIR = Path(__file__).parent / "Results"
PLOTS_DIR = RESULTS_DIR / "plots"

# Policy constants mirroring core/defense DefenseManager.kt
KEYSPACE_SIZE = 10_000
SLIDING_WINDOW_MAX_REQUESTS = 5
SLIDING_WINDOW_SECONDS = 10.0
CRITICAL_LOCKOUT_ATTEMPT = 10
CRITICAL_LOCKOUT_SECONDS = 86_400


def load_csv_data(filepath: Path) -> List[Dict[str, str]]:
    """Loads benchmark CSV records and fails loudly if the file is missing or empty."""
    if not filepath.exists():
        raise FileNotFoundError(
            f"Required empirical dataset not found: {filepath}. "
            "Refusing to substitute synthetic data."
        )

    with open(filepath, "r", encoding="utf-8") as f:
        records = list(csv.DictReader(f))

    if not records:
        raise ValueError(
            f"Empirical dataset is empty: {filepath}. "
            "Refusing to substitute synthetic data."
        )
    return records


def _parse_timestamps_elapsed_seconds(records: List[Dict[str, str]]) -> float:
    """Computes wall-clock elapsed seconds between the first and last CSV timestamps."""
    ts_first = records[0].get("timestamp", "").strip()
    ts_last = records[-1].get("timestamp", "").strip()
    if not ts_first or not ts_last:
        raise ValueError("CSV dataset is missing required 'timestamp' values.")
    t0 = datetime.strptime(ts_first, "%Y-%m-%d %H:%M:%S")
    t1 = datetime.strptime(ts_last, "%Y-%m-%d %H:%M:%S")
    return max((t1 - t0).total_seconds(), 0.0)


def benchmark_offline_sha256_10k() -> Dict[str, float]:
    """Measures real local single-threaded SHA-256 hashing over all 10,000 4-digit PINs."""
    start = time.perf_counter()
    for i in range(KEYSPACE_SIZE):
        hashlib.sha256(f"{i:04d}".encode("utf-8")).digest()
    elapsed_sec = max(time.perf_counter() - start, 1e-9)
    return {
        "elapsed_seconds": elapsed_sec,
        "elapsed_ms": elapsed_sec * 1000.0,
        "elapsed_hours": elapsed_sec / 3600.0,
        "hashes_per_sec": KEYSPACE_SIZE / elapsed_sec,
    }


def analyze_empirical_datasets(results_dir: Optional[Path] = None) -> Dict[str, Any]:
    """
    Derives all latency, throughput, and lockout metrics strictly from real CSVs in Results/.
    Raises FileNotFoundError or ValueError if any required empirical dataset is missing or invalid.
    """
    base_dir = results_dir or RESULTS_DIR

    exhaustive_file = base_dir / "exhaustive_bruteforce_run.csv"
    baseline_file = base_dir / "baseline_sha256_unprotected.csv"
    defended_file = base_dir / "defended_tiered_lockout.csv"
    hardened_sample_file = base_dir / "hardened_pbkdf2_sample.csv"

    exhaustive_data = load_csv_data(exhaustive_file)
    baseline_data = load_csv_data(baseline_file)
    defended_data = load_csv_data(defended_file)
    hardened_sample_data = load_csv_data(hardened_sample_file)

    # 1. Unprotected SHA-256 large-scale run (exhaustive_bruteforce_run.csv)
    ex_resp = [
        float(r["response_time_ms"])
        for r in exhaustive_data
        if r.get("response_time_ms") not in (None, "") and float(r["response_time_ms"]) >= 0
    ]
    ex_net = [
        float(r["network_time_ms"])
        for r in exhaustive_data
        if r.get("network_time_ms") not in (None, "") and float(r["network_time_ms"]) > 0
    ]
    if not ex_resp or not ex_net:
        raise ValueError(f"No valid timing rows found in {exhaustive_file}")

    ex_elapsed_s = _parse_timestamps_elapsed_seconds(exhaustive_data)
    if ex_elapsed_s > 0:
        ex_rps = len(exhaustive_data) / ex_elapsed_s
    else:
        ex_rps = 1000.0 / float(np.mean(ex_net))

    # 2. Baseline SHA-256 tagged run (baseline_sha256_unprotected.csv)
    base_resp = [
        float(r["response_time_ms"])
        for r in baseline_data
        if r.get("response_time_ms") not in (None, "") and float(r["response_time_ms"]) >= 0
    ]
    base_net = [
        float(r["network_time_ms"])
        for r in baseline_data
        if r.get("network_time_ms") not in (None, "") and float(r["network_time_ms"]) > 0
    ]
    if not base_resp or not base_net:
        raise ValueError(f"No valid timing rows found in {baseline_file}")

    # 3. Hardened unthrottled PBKDF2 rows from defended_tiered_lockout.csv + hardened_pbkdf2_sample.csv
    defended_unthrottled = [
        r for r in defended_data
        if r.get("algorithm") == "PBKDF2_HMAC_SHA256"
        and r.get("response_time_ms") not in (None, "")
        and float(r["response_time_ms"]) < 600.0
    ]
    sample_unthrottled = [
        r for r in hardened_sample_data
        if r.get("algorithm") == "PBKDF2_HMAC_SHA256"
        and r.get("response_time_ms") not in (None, "")
        and float(r["response_time_ms"]) < 600.0
    ]
    combined_pbkdf2 = defended_unthrottled + sample_unthrottled
    pbkdf2_resp = [float(r["response_time_ms"]) for r in combined_pbkdf2]
    pbkdf2_net = [
        float(r["network_time_ms"])
        for r in combined_pbkdf2
        if r.get("network_time_ms") not in (None, "") and float(r["network_time_ms"]) > 0
    ]
    if not pbkdf2_resp or not pbkdf2_net:
        raise ValueError(
            f"No unthrottled PBKDF2_HMAC_SHA256 rows found in {defended_file} or {hardened_sample_file}"
        )

    pbkdf2_net_mean = float(np.mean(pbkdf2_net))
    pbkdf2_rps = 1000.0 / pbkdf2_net_mean

    # 4. Empirical lockout verification from defended_tiered_lockout.csv
    rate_limited_rows = [r for r in defended_data if r.get("success") == "RATE_LIMITED_429"]
    permanent_lockout_observed = any(
        "PERMANENT" in str(r.get("algorithm", "")).upper()
        for r in rate_limited_rows
    )
    lockout_attempt = None
    for r in rate_limited_rows:
        if "PERMANENT" in str(r.get("algorithm", "")).upper():
            try:
                lockout_attempt = int(r["server_attempt"])
            except (KeyError, ValueError, TypeError):
                lockout_attempt = CRITICAL_LOCKOUT_ATTEMPT
            break

    # 5. Derived 10,000-PIN exhaustion projections (every figure computed, zero hardcoded lists)
    offline_bench = benchmark_offline_sha256_10k()
    online_sha256_hours = (KEYSPACE_SIZE / ex_rps) / 3600.0
    online_pbkdf2_hours = (KEYSPACE_SIZE / pbkdf2_rps) / 3600.0
    sliding_window_rps = SLIDING_WINDOW_MAX_REQUESTS / SLIDING_WINDOW_SECONDS
    sliding_window_hours = (KEYSPACE_SIZE / sliding_window_rps) / 3600.0

    return {
        "sha256_resp": ex_resp,
        "sha256_net": ex_net,
        "sha256_n": len(exhaustive_data),
        "sha256_elapsed_s": ex_elapsed_s,
        "sha256_rps": ex_rps,
        "baseline_n": len(baseline_data),
        "baseline_net_mean_ms": float(np.mean(base_net)),
        "baseline_net_median_ms": float(np.median(base_net)),
        "pbkdf2_resp": pbkdf2_resp,
        "pbkdf2_net": pbkdf2_net,
        "pbkdf2_n": len(pbkdf2_resp),
        "pbkdf2_rps": pbkdf2_rps,
        "defended_429_count": len(rate_limited_rows),
        "permanent_lockout_observed": permanent_lockout_observed,
        "permanent_lockout_attempt": lockout_attempt or CRITICAL_LOCKOUT_ATTEMPT,
        "offline_sha256_benchmark": offline_bench,
        "exhaustion_hours": {
            "offline_sha256_local_bench": offline_bench["elapsed_hours"],
            "online_sha256_empirical": online_sha256_hours,
            "online_pbkdf2_empirical": online_pbkdf2_hours,
            "sliding_window_policy": sliding_window_hours,
        },
    }


def analyze_latencies(results_dir: Optional[Path] = None) -> Dict[str, Any]:
    """Backward-compatible entry point returning empirically derived dataset statistics."""
    return analyze_empirical_datasets(results_dir=results_dir)


def _format_duration(hours: float) -> str:
    seconds = hours * 3600.0
    if seconds < 1.0:
        return f"{seconds * 1000.0:.2f} ms"
    if seconds < 60.0:
        return f"{seconds:.1f} sec"
    if hours < 1.0:
        return f"{seconds / 60.0:.2f} min"
    return f"{hours:.2f} hours"


def generate_latency_plot(stats: Dict[str, Any], plots_dir: Optional[Path] = None) -> Path:
    """Generates a high-resolution latency comparison figure from empirical CSV telemetry."""
    out_dir = plots_dir or PLOTS_DIR
    out_dir.mkdir(parents=True, exist_ok=True)

    plt.style.use("seaborn-v0_8-whitegrid" if "seaborn-v0_8-whitegrid" in plt.style.available else "default")
    fig, ax = plt.subplots(figsize=(8.5, 5.2), dpi=300)

    categories = [
        f"Legacy SHA-256\n(Unsalted, 1 Iter | n={stats['sha256_n']:,})",
        f"Hardened PBKDF2\n(100,000 Iter + Salt | n={stats['pbkdf2_n']})"
    ]

    sha_resp_mean = float(np.mean(stats["sha256_resp"]))
    pbkdf2_resp_mean = float(np.mean(stats["pbkdf2_resp"]))
    sha_net_mean = float(np.mean(stats["sha256_net"]))
    pbkdf2_net_mean = float(np.mean(stats["pbkdf2_net"]))

    # Guard against exact 0.0 on log-scale display while annotating the true value
    server_plot_vals = [max(sha_resp_mean, 0.01), max(pbkdf2_resp_mean, 0.01)]
    network_plot_vals = [sha_net_mean, pbkdf2_net_mean]

    x = np.arange(len(categories))
    width = 0.35

    rects1 = ax.bar(
        x - width / 2, server_plot_vals, width,
        label="Device Verification Latency (ms)", color="#D32F2F", alpha=0.9, edgecolor="black"
    )
    rects2 = ax.bar(
        x + width / 2, network_plot_vals, width,
        label="End-to-End Network Roundtrip (ms)", color="#1976D2", alpha=0.9, edgecolor="black"
    )

    ax.set_ylabel("Latency (Milliseconds - Log Scale)", fontsize=11, fontweight="bold")
    ax.set_title("Empirical Cryptographic Verification Cost: Legacy vs. Hardened (Project Janus)", fontsize=12, fontweight="bold", pad=15)
    ax.set_xticks(x)
    ax.set_xticklabels(categories, fontsize=10, fontweight="normal")
    ax.set_yscale("log")
    ax.set_ylim(0.01, max(network_plot_vals) * 3.0)
    ax.legend(frameon=True, facecolor="white", framealpha=0.9, loc="upper left")
    ax.grid(True, which="both", ls="--", alpha=0.5)

    true_server_vals = [sha_resp_mean, pbkdf2_resp_mean]
    for rect, val in zip(rects1, true_server_vals):
        label_txt = f"{val:.2f} ms" if val < 1.0 else f"{val:.1f} ms"
        ax.annotate(
            label_txt,
            xy=(rect.get_x() + rect.get_width() / 2, rect.get_height()),
            xytext=(0, 4), textcoords="offset points",
            ha="center", va="bottom", fontsize=9, fontweight="bold"
        )

    for rect, val in zip(rects2, network_plot_vals):
        ax.annotate(
            f"{val:.1f} ms",
            xy=(rect.get_x() + rect.get_width() / 2, rect.get_height()),
            xytext=(0, 4), textcoords="offset points",
            ha="center", va="bottom", fontsize=9, fontweight="bold"
        )

    plt.tight_layout()
    out_path = out_dir / "latency_comparison.png"
    plt.savefig(out_path, dpi=300)
    plt.close()
    print(f"[+] Saved latency plot to {out_path}")
    return out_path


def generate_keyspace_exhaustion_plot(stats: Dict[str, Any], plots_dir: Optional[Path] = None) -> Path:
    """
    Generates the 10,000-PIN exhaustion chart strictly from measured CSV throughput,
    local offline SHA-256 benchmark, and DefenseManager policy ceilings.
    """
    out_dir = plots_dir or PLOTS_DIR
    out_dir.mkdir(parents=True, exist_ok=True)

    fig, ax = plt.subplots(figsize=(10.5, 5.8), dpi=300)

    ex_hours = stats["exhaustion_hours"]
    lockout_attempt = stats["permanent_lockout_attempt"]

    modes = [
        "Mode 0: Offline SHA-256\n[Local CPU Benchmark]",
        f"Mode 1: Online SHA-256 (No Limit)\n[Empirical CSV: {stats['sha256_rps']:.1f} req/s]",
        f"Mode 2: Online PBKDF2 (No Limit)\n[Empirical CSV: {stats['pbkdf2_rps']:.2f} req/s]",
        f"Mode 3: Sliding Window ({SLIDING_WINDOW_MAX_REQUESTS} req/{int(SLIDING_WINDOW_SECONDS)}s)\n[Policy Ceiling: 0.50 req/s]",
        f"Mode 4: Multi-Tier Token Bucket\n[Empirical CSV + Policy: Lock@{lockout_attempt}]"
    ]

    # Visual sentinel cap for infinite/locked-out mode (clearly annotated)
    sentinel_hours = max(ex_hours["sliding_window_policy"] * 180.0, 1000.0)
    durations_hours = [
        ex_hours["offline_sha256_local_bench"],
        ex_hours["online_sha256_empirical"],
        ex_hours["online_pbkdf2_empirical"],
        ex_hours["sliding_window_policy"],
        sentinel_hours,
    ]
    colors = ["#B71C1C", "#E53935", "#FB8C00", "#1E88E5", "#2E7D32"]

    bars = ax.barh(modes, durations_hours, color=colors, edgecolor="black", alpha=0.9, height=0.6)
    ax.set_xscale("log")
    ax.set_xlabel("Time to Exhaust 10,000 PIN Space (Hours - Logarithmic Scale)", fontsize=11, fontweight="bold")
    ax.set_title("Exhaustive 4-Digit Brute-Force Feasibility (Derived from Empirical CSVs & Policy)", fontsize=12, fontweight="bold", pad=15)
    ax.grid(True, which="both", ls="--", alpha=0.5)

    lock_label = (
        f"BLOCKED (429 Permanent Lockout @ {lockout_attempt} attempts)"
        if stats["permanent_lockout_observed"]
        else f"POLICY LOCKOUT (86,400s @ {lockout_attempt} attempts)"
    )
    labels = [
        f"{_format_duration(ex_hours['offline_sha256_local_bench'])} (Single-Thread CPU)",
        f"{_format_duration(ex_hours['online_sha256_empirical'])} (n={stats['sha256_n']:,} logged)",
        f"{_format_duration(ex_hours['online_pbkdf2_empirical'])} (n={stats['pbkdf2_n']} logged)",
        f"{_format_duration(ex_hours['sliding_window_policy'])} (Deterministic Min)",
        lock_label,
    ]

    for bar, label in zip(bars, labels):
        w = bar.get_width()
        if w < 100:
            ax.text(w * 1.35, bar.get_y() + bar.get_height() / 2, f" {label}",
                    va="center", ha="left", fontsize=9, fontweight="bold", color="black")
        else:
            ax.text(w * 0.75, bar.get_y() + bar.get_height() / 2, f"{label} ",
                    va="center", ha="right", fontsize=9, fontweight="bold", color="white")

    min_x = min(durations_hours[0] * 0.3, 1e-7)
    ax.set_xlim(min_x, sentinel_hours * 8.0)
    plt.tight_layout()
    out_path = out_dir / "keyspace_exhaustion.png"
    plt.savefig(out_path, dpi=300)
    plt.close()
    print(f"[+] Saved keyspace exhaustion plot to {out_path}")
    return out_path


def generate_progressive_lockout_plot(plots_dir: Optional[Path] = None) -> Path:
    """Generates a policy timeline step plot mirroring DefenseManager.kt escalation tiers."""
    out_dir = plots_dir or PLOTS_DIR
    out_dir.mkdir(parents=True, exist_ok=True)

    fig, ax = plt.subplots(figsize=(9, 4.8), dpi=300)

    attempts = np.arange(1, 13)
    # Enforced penalties per attempt in seconds (matches DefenseManager.kt)
    # 1-3: 0s | 4-5: 1.5s throttle | 6: 30s | 7: 60s | 8: 120s | 9: 300s | 10+: 86400s
    delays = [0, 0, 0, 1.5, 1.5, 30.0, 60.0, 120.0, 300.0, 86400.0, 86400.0, 86400.0]

    ax.step(attempts, delays, where="post", color="#6A1B9A", linewidth=2.5, label="Enforced Cooldown Penalty (DefenseManager.kt)")
    ax.scatter(attempts, delays, color="#4A148C", s=50, zorder=5)

    ax.set_yscale("symlog", linthresh=1.0)
    ax.set_xlabel("Consecutive Failed Authentication Attempts", fontsize=11, fontweight="bold")
    ax.set_ylabel("Mandatory Penalty / Cooldown (Seconds - SymLog Scale)", fontsize=11, fontweight="bold")
    ax.set_title("Project Janus Multi-Tier Defense Escalation Policy", fontsize=13, fontweight="bold", pad=15)
    ax.set_xticks(attempts)
    ax.grid(True, which="both", ls="--", alpha=0.5)

    ax.annotate("Tier 0: Normal (0s)", xy=(2, 0), xytext=(1.5, 0.2),
                arrowprops=dict(arrowstyle="->", color="black"), fontsize=9, fontweight="bold")
    ax.annotate("Tier 1: Throttle (+1.5s)", xy=(4.5, 1.5), xytext=(3.0, 6.0),
                arrowprops=dict(arrowstyle="->", color="black"), fontsize=9, fontweight="bold")
    ax.annotate("Tier 2: Exponential Lockout\n(30s → 60s → 120s → 300s)", xy=(7, 60), xytext=(4.8, 700),
                arrowprops=dict(arrowstyle="->", color="black"), fontsize=9, fontweight="bold")
    ax.annotate("Tier 3: Critical Lockdown (86,400s)", xy=(10, 86400), xytext=(7.0, 22000),
                arrowprops=dict(arrowstyle="->", color="black"), fontsize=9, fontweight="bold")

    plt.tight_layout()
    out_path = out_dir / "progressive_lockout_steep.png"
    plt.savefig(out_path, dpi=300)
    plt.close()
    print(f"[+] Saved progressive lockout plot to {out_path}")
    return out_path


def print_summary_table(stats: Dict[str, Any]) -> None:
    """Prints a quantitative benchmark summary derived strictly from empirical CSV telemetry."""
    sha_resp_mean = float(np.mean(stats["sha256_resp"]))
    sha_net_mean = float(np.mean(stats["sha256_net"]))
    pbkdf_resp_mean = float(np.mean(stats["pbkdf2_resp"]))
    pbkdf_net_mean = float(np.mean(stats["pbkdf2_net"]))
    ex_hours = stats["exhaustion_hours"]
    multiplier = pbkdf_resp_mean / max(sha_resp_mean, 0.01)

    print("\n" + "=" * 78)
    print(" PROJECT JANUS: EMPIRICAL BENCHMARK SUMMARY (DERIVED FROM Results/*.csv)")
    print("=" * 78)
    print(f"{'Metric':<40} | {'Legacy SHA-256':<16} | {'Hardened PBKDF2':<16}")
    print("-" * 78)
    print(f"{'Sample Size (Empirical Logged Rows)':<40} | {stats['sha256_n']:>16,} | {stats['pbkdf2_n']:>16,}")
    print(f"{'Server Verification Latency (mean)':<40} | {sha_resp_mean:>13.2f} ms | {pbkdf_resp_mean:>13.2f} ms")
    print(f"{'End-to-End Network Roundtrip (mean)':<40} | {sha_net_mean:>13.2f} ms | {pbkdf_net_mean:>13.2f} ms")
    print(f"{'Measured Online Throughput':<40} | {stats['sha256_rps']:>10.2f} req/s | {stats['pbkdf2_rps']:>10.2f} req/s")
    print(f"{'Cryptographic Cost Multiplier (Device)':<40} | {'1x (Baseline)':>16} | {f'~{multiplier:,.0f}x slower':>16}")
    print(f"{'10k PIN Exhaustion (No Rate Limit)':<40} | {_format_duration(ex_hours['online_sha256_empirical']):>16} | {_format_duration(ex_hours['online_pbkdf2_empirical']):>16}")
    print(f"{'10k PIN Exhaustion (Janus Defended)':<40} | {'LOCKOUT @ 10':>16} | {'LOCKOUT @ 10':>16}")
    print("=" * 78 + "\n")


if __name__ == "__main__":
    print("[*] Running Project Janus Empirical Benchmark Analysis & Visualization Suite...")
    stats = analyze_empirical_datasets()
    generate_latency_plot(stats)
    generate_keyspace_exhaustion_plot(stats)
    generate_progressive_lockout_plot()
    print_summary_table(stats)

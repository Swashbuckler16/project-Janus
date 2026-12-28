#!/usr/bin/env python3
"""
Project Janus - Statistical Timing Side-Channel Evaluator (Dudect / Welch's t-Test)
Interleaves verification probes across two candidate classes and computes Welch's
two-sample t-statistic on device `executionTimeNanos` telemetry to empirically
distinguish vulnerable early-exit comparisons from constant-time verification.
"""

import argparse
import math
import random
import statistics
from pathlib import Path
from typing import Any, Dict, List, Tuple

from main import configure_lab, test_pin, DEFAULT_LAB_PIN, TARGET_IP, TARGET_PORT

# Dudect standard threshold for high-confidence timing leakage detection
DUDECT_T_THRESHOLD = 4.5


def welch_t_test(sample_a: List[float], sample_b: List[float]) -> Dict[str, Any]:
    """
    Computes Welch's two-sample t-statistic (unequal variances) and two-tailed p-value
    approximation using pure Python standard library math.
    """
    n_a = len(sample_a)
    n_b = len(sample_b)
    if n_a < 2 or n_b < 2:
        raise ValueError("Each timing class requires at least 2 samples")

    mean_a = statistics.mean(sample_a)
    mean_b = statistics.mean(sample_b)
    var_a = statistics.variance(sample_a)
    var_b = statistics.variance(sample_b)

    se_sq = (var_a / n_a) + (var_b / n_b)
    if se_sq <= 0.0:
        t_stat = 0.0 if mean_a == mean_b else float("inf")
        p_val = 1.0 if mean_a == mean_b else 0.0
    else:
        t_stat = (mean_a - mean_b) / math.sqrt(se_sq)
        # Normal approximation to two-tailed p-value (accurate for n >= 30)
        p_val = math.erfc(abs(t_stat) / math.sqrt(2.0))

    return {
        "n_a": n_a,
        "n_b": n_b,
        "mean_a": mean_a,
        "mean_b": mean_b,
        "std_a": math.sqrt(var_a),
        "std_b": math.sqrt(var_b),
        "delta": mean_a - mean_b,
        "t_stat": t_stat,
        "p_value": p_val,
        "leak_detected": abs(t_stat) >= DUDECT_T_THRESHOLD,
    }


def collect_interleaved_timings(
    ip: str,
    port: int,
    pin_a: str,
    pin_b: str,
    samples_per_class: int = 100,
    seed: int = 1337
) -> Tuple[List[float], List[float]]:
    """
    Randomly interleaves probes for pin_a and pin_b to cancel thermal throttling
    and garbage-collection drift, returning device executionTimeNanos lists.
    """
    rng = random.Random(seed)
    schedule = ([("A", pin_a)] * samples_per_class) + ([("B", pin_b)] * samples_per_class)
    rng.shuffle(schedule)

    timings_a: List[float] = []
    timings_b: List[float] = []

    for label, pin in schedule:
        res = test_pin(pin, ip, port)
        if not res or res.get("rate_limited"):
            continue
        exec_ns = res.get("execution_time_nanos")
        if exec_ns is not None:
            if label == "A":
                timings_a.append(float(exec_ns))
            else:
                timings_b.append(float(exec_ns))

    return timings_a, timings_b


def save_timing_histogram(timings_a: List[float], timings_b: List[float], algorithm: str, out_path: Path):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig, ax = plt.subplots(figsize=(8.5, 4.5), dpi=300)
    ax.hist([t / 1000.0 for t in timings_a], bins=25, alpha=0.65, label="Class A (Wrong PIN)", color="#1976D2")
    ax.hist([t / 1000.0 for t in timings_b], bins=25, alpha=0.65, label="Class B (Target PIN)", color="#D32F2F")
    ax.set_xlabel("Device Verification Time (Microseconds)")
    ax.set_ylabel("Sample Count")
    ax.set_title(f"Timing Side-Channel Distribution ({algorithm})")
    ax.legend()
    ax.grid(True, linestyle="--", alpha=0.4)
    plt.tight_layout()
    plt.savefig(out_path, dpi=300)
    plt.close()


def run_evaluation(ip: str, port: int, lab_pin: str, algorithm: str, target_pin: str, wrong_pin: str, samples: int, plot: bool):
    print(f"\n[*] Configuring device: algorithm={algorithm}, defenseMode=NONE, targetPin={target_pin}")
    configure_lab(
        target_ip=ip,
        target_port=port,
        target_pin=target_pin,
        algorithm=algorithm,
        defense_mode="NONE",
        reset=True,
        lab_pin=lab_pin,
    )

    print(f"[*] Collecting {samples} interleaved probes per class (A={wrong_pin} vs B={target_pin})...")
    timings_a, timings_b = collect_interleaved_timings(ip, port, wrong_pin, target_pin, samples)
    stats = welch_t_test(timings_a, timings_b)

    verdict = "TIMING LEAK DETECTED (|t| >= 4.5)" if stats["leak_detected"] else "CONSTANT-TIME (No significant leak)"
    print(f"    Class A mean : {stats['mean_a'] / 1000.0:10.2f} us (std {stats['std_a'] / 1000.0:.2f} us)")
    print(f"    Class B mean : {stats['mean_b'] / 1000.0:10.2f} us (std {stats['std_b'] / 1000.0:.2f} us)")
    print(f"    Welch t-stat : {stats['t_stat']:+.3f} (p = {stats['p_value']:.3e})")
    print(f"    Verdict      : {verdict}")

    if plot:
        out_path = Path(__file__).parent / "Results" / "plots" / f"timing_{algorithm.lower()}.png"
        save_timing_histogram(timings_a, timings_b, algorithm, out_path)
        print(f"    [+] Histogram saved to {out_path}")

    return stats


def main():
    parser = argparse.ArgumentParser(description="Project Janus - Welch's t-Test Timing Side-Channel Evaluator")
    parser.add_argument("--ip", default=TARGET_IP, help="Target Android device IP")
    parser.add_argument("--port", type=int, default=TARGET_PORT, help="Target LabServer port")
    parser.add_argument("--lab-pin", default=DEFAULT_LAB_PIN, help="Lab control passkey")
    parser.add_argument("--target-pin", default="1234", help="Target PIN configured on device")
    parser.add_argument("--wrong-pin", default="0000", help="Non-matching candidate PIN")
    parser.add_argument("--samples", type=int, default=60, help="Samples per timing class")
    parser.add_argument("--compare-modes", action="store_true", help="Evaluate both LEGACY_SHA256 and PBKDF2_HMAC_SHA256")
    parser.add_argument("--algorithm", choices=["LEGACY_SHA256", "PBKDF2_HMAC_SHA256"], default="LEGACY_SHA256")
    parser.add_argument("--plot", action="store_true", help="Save timing distribution histograms to Results/plots/")
    args = parser.parse_args()

    print("=" * 65)
    print(" PROJECT JANUS - WELCH'S t-TEST TIMING SIDE-CHANNEL EVALUATOR")
    print("=" * 65)

    if args.compare_modes:
        run_evaluation(args.ip, args.port, args.lab_pin, "LEGACY_SHA256", args.target_pin, args.wrong_pin, args.samples, args.plot)
        run_evaluation(args.ip, args.port, args.lab_pin, "PBKDF2_HMAC_SHA256", args.target_pin, args.wrong_pin, min(args.samples, 25), args.plot)
    else:
        run_evaluation(args.ip, args.port, args.lab_pin, args.algorithm, args.target_pin, args.wrong_pin, args.samples, args.plot)


if __name__ == "__main__":
    main()

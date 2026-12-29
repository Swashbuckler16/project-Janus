#!/usr/bin/env python3
"""
Project Janus - One-Command Automated Benchmark Suite
Remotely configures the Android 'lab' device across all 4 security tiers,
executes sequential, dictionary, and concurrent burst attacks, records CSV telemetry,
and prints a live empirical comparison table.
"""

import argparse
import time
from pathlib import Path

from attack_strategies import sequential_pins, dictionary_pins, run_concurrent_burst
from logger import create_log_file
from main import configure_lab, get_lab_status, test_pin, DEFAULT_LAB_PIN, TARGET_IP, TARGET_PORT


SCENARIOS = [
    {
        "name": "1. Legacy SHA-256 (Unprotected)",
        "slug": "benchmark_legacy_sha256_unprotected",
        "algorithm": "LEGACY_SHA256",
        "defense_mode": "NONE",
        "target_pin": "0015",
        "strategy": "sequential",
        "max_attempts": 20,
    },
    {
        "name": "2. Dictionary Attack vs Common PIN (1234)",
        "slug": "benchmark_dictionary_pbkdf2_unprotected",
        "algorithm": "PBKDF2_HMAC_SHA256",
        "defense_mode": "NONE",
        "target_pin": "1234",
        "strategy": "dictionary",
        "max_attempts": 10,
    },
    {
        "name": "3. PBKDF2 + Sliding Window (5 req/10s)",
        "slug": "benchmark_sliding_window_pbkdf2",
        "algorithm": "PBKDF2_HMAC_SHA256",
        "defense_mode": "SLIDING_WINDOW",
        "target_pin": "9999",
        "strategy": "sequential",
        "max_attempts": 8,
    },
    {
        "name": "4. PBKDF2 + Enterprise Token-Bucket (Burst Flood)",
        "slug": "benchmark_token_bucket_concurrent_burst",
        "algorithm": "PBKDF2_HMAC_SHA256",
        "defense_mode": "ENTERPRISE_TOKEN_BUCKET",
        "target_pin": "9999",
        "strategy": "concurrent",
        "max_attempts": 12,
        "workers": 6,
    },
]


def run_scenario(ip: str, port: int, lab_pin: str, scenario: dict, generate_pdf: bool = False):
    print(f"\n[*] Running Scenario: {scenario['name']}")
    configure_lab(
        target_ip=ip,
        target_port=port,
        target_pin=scenario["target_pin"],
        algorithm=scenario["algorithm"],
        defense_mode=scenario["defense_mode"],
        reset=True,
        lab_pin=lab_pin,
    )

    log_file, writer, filename = create_log_file(scenario_name=scenario.get("slug", scenario["name"]))
    start_ts = time.perf_counter()
    completed = 0
    blocked = 0
    total_resp_ms = 0.0
    found = None

    try:
        strategy = scenario["strategy"]
        if strategy == "concurrent":
            pins = list(sequential_pins(0, scenario["max_attempts"] - 1))
            outcomes = run_concurrent_burst(
                pins=pins,
                probe_fn=lambda p: test_pin(p, ip, port),
                workers=scenario.get("workers", 6),
            )
            for pin, res in outcomes:
                if res is None:
                    continue
                _write_row(writer, log_file, pin, res)
                if res.get("rate_limited"):
                    blocked += 1
                else:
                    completed += 1
                    total_resp_ms += res.get("response_time_ms") or 0
                    if res.get("success"):
                        found = pin
        else:
            gen = dictionary_pins() if strategy == "dictionary" else sequential_pins(0, 9999)
            for _ in range(scenario["max_attempts"]):
                pin = next(gen)
                res = test_pin(pin, ip, port)
                if res is None:
                    break
                _write_row(writer, log_file, pin, res)
                if res.get("rate_limited"):
                    blocked += 1
                else:
                    completed += 1
                    total_resp_ms += res.get("response_time_ms") or 0
                    if res.get("success"):
                        found = pin
                        break
    finally:
        log_file.close()

    elapsed = time.perf_counter() - start_ts
    avg_ms = (total_resp_ms / completed) if completed > 0 else 0.0

    if generate_pdf:
        try:
            from generate_attack_report import parse_csv_run, create_pdf_report
            csv_path = Path(filename)
            data = parse_csv_run(csv_path)
            if data:
                out_pdf = csv_path.with_name(f"{csv_path.stem}_audit_report.pdf")
                create_pdf_report(data, out_pdf)
        except Exception as e:
            print(f"    [-] PDF skipped: {e}")

    return {
        "name": scenario["name"],
        "completed": completed,
        "blocked": blocked,
        "avg_ms": avg_ms,
        "elapsed_s": elapsed,
        "cracked": found or "Blocked/Safe",
        "csv": str(filename),
    }


def _write_row(writer, log_file, pin: str, res: dict):
    if res.get("rate_limited"):
        writer.writerow([
            time.strftime("%Y-%m-%d %H:%M:%S"),
            pin,
            "RATE_LIMITED_429",
            res.get("failed_attempts"),
            res["response_time_ms"],
            res["network_time_ms"],
            res.get("tier", "RATE_LIMIT"),
            "N/A",
            "N/A",
        ])
    else:
        writer.writerow([
            time.strftime("%Y-%m-%d %H:%M:%S"),
            pin,
            res["success"],
            res["attempt"],
            res["response_time_ms"],
            res["network_time_ms"],
            res.get("algorithm"),
            res.get("constant_time"),
            res.get("hardware_backed"),
        ])
    log_file.flush()


def main():
    parser = argparse.ArgumentParser(description="Run full automated Project Janus benchmark matrix")
    parser.add_argument("--ip", default=TARGET_IP, help="Target Android device IP (or 127.0.0.1 via adb forward)")
    parser.add_argument("--port", type=int, default=TARGET_PORT, help="Target LabServer port (default: 8080)")
    parser.add_argument("--lab-pin", default=DEFAULT_LAB_PIN, help="Lab control passkey (default: 2468)")
    parser.add_argument("--pdf", action="store_true", help="Generate forensic PDF reports for each scenario")
    args = parser.parse_args()

    print("=" * 72)
    print(" PROJECT JANUS - AUTOMATED END-TO-END BENCHMARK SUITE")
    print("=" * 72)

    status = get_lab_status(args.ip, args.port, args.lab_pin)
    print(f"[+] Connected to target {args.ip}:{args.port} (Hardware Backed: {status.get('hardwareBacked')})")

    results = [run_scenario(args.ip, args.port, args.lab_pin, s, args.pdf) for s in SCENARIOS]

    print("\n" + "=" * 96)
    print(f"{'Scenario':<48} | {'Done':>4} | {'429s':>4} | {'Avg ms':>7} | {'Outcome':<14}")
    print("-" * 96)
    for r in results:
        print(f"{r['name']:<48} | {r['completed']:>4} | {r['blocked']:>4} | {r['avg_ms']:>7.1f} | {r['cracked']:<14}")
    print("=" * 96)


if __name__ == "__main__":
    main()

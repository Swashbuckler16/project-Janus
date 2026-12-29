import json
import time
import argparse
from typing import Any, Dict, Optional
from urllib.request import Request, urlopen
from urllib.error import URLError, HTTPError
from attack_strategies import sequential_pins, dictionary_pins, run_concurrent_burst
from logger import create_log_file


TARGET_IP = "192.168.1.45"
TARGET_PORT = 8080
DEFAULT_LAB_PIN = "2468"


def _lab_control_request(
    method: str,
    path: str,
    target_ip: str,
    target_port: int,
    lab_pin: str = DEFAULT_LAB_PIN,
    payload: Optional[Dict[str, Any]] = None,
    timeout: float = 10.0
):
    """Calls an authenticated Project Janus Lab control endpoint (GET /lab/status, POST /lab/configure, /lab/reset)."""
    url = f"http://{target_ip}:{target_port}{path}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"X-Lab-Pin": lab_pin}
    if data is not None:
        headers["Content-Type"] = "application/json"

    req = Request(url, data=data, headers=headers, method=method)
    with urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def get_lab_status(target_ip: str, target_port: int, lab_pin: str = DEFAULT_LAB_PIN):
    return _lab_control_request("GET", "/lab/status", target_ip, target_port, lab_pin)


def reset_lab(target_ip: str, target_port: int, lab_pin: str = DEFAULT_LAB_PIN):
    return _lab_control_request("POST", "/lab/reset", target_ip, target_port, lab_pin, payload={})


def configure_lab(
    target_ip: str,
    target_port: int,
    target_pin: Optional[str] = None,
    algorithm: Optional[str] = None,
    defense_mode: Optional[str] = None,
    reset: bool = True,
    lab_pin: str = DEFAULT_LAB_PIN
):
    body: Dict[str, Any] = {"reset": reset}
    if target_pin is not None:
        body["targetPin"] = target_pin
    if algorithm is not None:
        body["algorithm"] = algorithm
    if defense_mode is not None:
        body["defenseMode"] = defense_mode
    return _lab_control_request("POST", "/lab/configure", target_ip, target_port, lab_pin, payload=body)


def test_pin(pin: str, target_ip: str, target_port: int):
    url = f"http://{target_ip}:{target_port}/lab/verify"

    payload = json.dumps({
        "pin": pin
    }).encode("utf-8")

    request = Request(
        url,
        data=payload,
        headers={
            "Content-Type": "application/json"
        },
        method="POST"
    )

    start = time.perf_counter()

    try:
        with urlopen(request, timeout=10) as response:
            result = json.loads(response.read().decode("utf-8"))

        elapsed_ms = (time.perf_counter() - start) * 1000

        return {
            "success": result.get("success", False),
            "attempt": result.get("attempt"),
            "response_time_ms": result.get("responseTimeMs"),
            "execution_time_nanos": result.get("executionTimeNanos"),
            "algorithm": result.get("algorithm", "UNKNOWN"),
            "constant_time": result.get("constantTime", False),
            "hardware_backed": result.get("hardwareBacked", False),
            "defense_tier": result.get("defenseTier", "NORMAL"),
            "network_time_ms": round(elapsed_ms, 2)
        }

    except HTTPError as e:
        elapsed_ms = (time.perf_counter() - start) * 1000
        try:
            if e.code == 429:
                try:
                    error_body = json.loads(e.read().decode("utf-8"))
                except Exception:
                    error_body = {}
                retry_header = e.headers.get("Retry-After")
                retry_after = int(retry_header) if retry_header and retry_header.isdigit() else int(error_body.get("retryAfterSeconds") or 1)
                return {
                    "success": False,
                    "rate_limited": True,
                    "tier": error_body.get("tier", "RATE_LIMIT"),
                    "failed_attempts": error_body.get("failedAttempts"),
                    "retry_after": retry_after,
                    "reason": error_body.get("reason", "Defensive rate limit triggered"),
                    "attempt": None,
                    "response_time_ms": round(elapsed_ms, 2),
                    "execution_time_nanos": None,
                    "algorithm": None,
                    "constant_time": None,
                    "hardware_backed": None,
                    "network_time_ms": round(elapsed_ms, 2)
                }
            print(f"HTTP error: {e.code}")
            return None
        finally:
            e.close()

    except URLError as e:
        print(f"Connection error: {e.reason}")
        return None


def get_config():
    parser = argparse.ArgumentParser(
        description="Project Janus - Controlled authentication security research testbed"
    )

    parser.add_argument("--ip", default=TARGET_IP, help="Target Android device IP address")
    parser.add_argument("--port", type=int, default=TARGET_PORT, help="Target server port")
    parser.add_argument(
        "--strategy",
        choices=["sequential", "dictionary", "concurrent"],
        default="sequential",
        help="Attack strategy: sequential range, frequency-ranked dictionary, or concurrent burst flood"
    )
    parser.add_argument("--workers", type=int, default=8, help="Concurrent worker threads (for --strategy concurrent)")
    parser.add_argument("--start", type=int, default=0, help="Starting PIN number (sequential/concurrent)")
    parser.add_argument("--end", type=int, default=9, help="Ending PIN number (sequential/concurrent)")
    parser.add_argument("--delay", type=float, default=0.0, help="Delay between sequential requests in seconds")
    parser.add_argument("--max-attempts", type=int, default=100, help="Maximum number of authentication attempts")
    parser.add_argument(
        "--wait-on-rate-limit",
        action="store_true",
        help="If rate limited (HTTP 429), sleep for the cooldown duration and retry"
    )
    parser.add_argument(
        "--pdf",
        action="store_true",
        help="Automatically generate a detailed forensic PDF audit report upon experiment completion"
    )

    # Optional remote lab configuration flags
    parser.add_argument("--lab-pin", default=DEFAULT_LAB_PIN, help="Lab control passkey header (default: 2468)")
    parser.add_argument("--configure-pin", default=None, help="Remotely set target 4-digit PIN before attack")
    parser.add_argument(
        "--configure-algo",
        choices=["LEGACY_SHA256", "PBKDF2_HMAC_SHA256"],
        default=None,
        help="Remotely configure target KDF algorithm before attack"
    )
    parser.add_argument(
        "--configure-mode",
        choices=["NONE", "SLIDING_WINDOW", "ENTERPRISE_TOKEN_BUCKET"],
        default=None,
        help="Remotely configure target defense mode before attack"
    )
    parser.add_argument("--reset-first", action="store_true", help="Remotely reset counters & lockouts before attack")
    parser.add_argument(
        "--output-name",
        default=None,
        help="Descriptive scenario filename stem inside Results/ (e.g., defended_sliding_window_test)"
    )

    return parser.parse_args()


def _log_result_row(writer, log_file, pin: str, result: dict):
    if result.get("rate_limited"):
        writer.writerow([
            time.strftime("%Y-%m-%d %H:%M:%S"),
            pin,
            "RATE_LIMITED_429",
            result.get("failed_attempts"),
            result["response_time_ms"],
            result["network_time_ms"],
            result.get("tier", "RATE_LIMIT"),
            "N/A",
            "N/A"
        ])
    else:
        writer.writerow([
            time.strftime("%Y-%m-%d %H:%M:%S"),
            pin,
            result["success"],
            result["attempt"],
            result["response_time_ms"],
            result["network_time_ms"],
            result.get("algorithm"),
            result.get("constant_time"),
            result.get("hardware_backed")
        ])
    log_file.flush()


if __name__ == "__main__":

    config = get_config()

    if not 0 <= config.start <= 9999:
        raise ValueError("Start PIN must be between 0000 and 9999")
    if not 0 <= config.end <= 9999:
        raise ValueError("End PIN must be between 0000 and 9999")
    if config.start > config.end:
        raise ValueError("Start PIN cannot be greater than end PIN")
    if config.max_attempts <= 0:
        raise ValueError("Maximum attempts must be greater than zero")

    print()
    print("PROJECT JANUS - SECURITY RESEARCH HARNESS")
    print("=" * 50)
    print(f"Target IP        : {config.ip}:{config.port}")
    print(f"Attack Strategy  : {config.strategy.upper()}")
    if config.strategy == "concurrent":
        print(f"Worker Threads   : {config.workers}")
    if config.strategy != "dictionary":
        print(f"PIN Range        : {config.start:04d} - {config.end:04d}")
    print(f"Maximum Attempts : {config.max_attempts}")
    print()

    # Optional remote configuration via authenticated Lab Control Plane
    if config.configure_pin or config.configure_algo or config.configure_mode:
        print("[*] Remotely configuring Project Janus Lab target...")
        status = configure_lab(
            target_ip=config.ip,
            target_port=config.port,
            target_pin=config.configure_pin,
            algorithm=config.configure_algo,
            defense_mode=config.configure_mode,
            reset=True,
            lab_pin=config.lab_pin
        )
        print(f"    -> Algorithm={status.get('algorithm')} | DefenseMode={status.get('defenseMode')}\n")
    elif config.reset_first:
        print("[*] Remotely resetting Project Janus Lab state...")
        reset_lab(config.ip, config.port, config.lab_pin)

    scenario_name = config.output_name
    if not scenario_name and (config.configure_algo or config.configure_mode):
        parts = [config.strategy]
        if config.configure_algo:
            parts.append(config.configure_algo.lower())
        if config.configure_mode:
            parts.append(config.configure_mode.lower())
        scenario_name = "_".join(parts)

    log_file, writer, filename = create_log_file(scenario_name=scenario_name)
    experiment_start = time.perf_counter()

    total_attempts = 0
    rate_limit_events = 0
    found_pin = None
    total_response_time = 0.0

    try:
        if config.strategy == "concurrent":
            pins = list(sequential_pins(config.start, config.end))[:config.max_attempts]
            print(f"[*] Firing {len(pins)} concurrent requests across {config.workers} worker threads...")
            outcomes = run_concurrent_burst(
                pins=pins,
                probe_fn=lambda p: test_pin(p, config.ip, config.port),
                workers=config.workers
            )
            for pin, result in outcomes:
                if result is None:
                    continue
                _log_result_row(writer, log_file, pin, result)
                if result.get("rate_limited"):
                    rate_limit_events += 1
                    print(f"  [!] 429 BLOCKED PIN {pin} | Tier: {result.get('tier')} | Retry-After: {result.get('retry_after')}s")
                else:
                    total_attempts += 1
                    if result["response_time_ms"] is not None:
                        total_response_time += result["response_time_ms"]
                    if result["success"]:
                        found_pin = pin
                        print(f"  [+] CONCURRENT MATCH -> PIN {pin}")
        else:
            pin_iterator = (
                dictionary_pins(fallback_sequential=True, start=config.start, end=config.end)
                if config.strategy == "dictionary"
                else sequential_pins(config.start, config.end)
            )
            current_pin = next(pin_iterator, None)

            while current_pin is not None:
                if total_attempts + rate_limit_events >= config.max_attempts and not config.wait_on_rate_limit:
                    print("Maximum attempt limit reached.")
                    break
                if total_attempts >= config.max_attempts:
                    print("Maximum attempt limit reached.")
                    break

                print(f"Testing PIN: {current_pin}")
                result = test_pin(current_pin, config.ip, config.port)

                if result is None:
                    print("Connection failed.")
                    break

                _log_result_row(writer, log_file, current_pin, result)

                if result.get("rate_limited"):
                    rate_limit_events += 1
                    tier = result.get("tier", "RATE_LIMIT")
                    retry_after = result.get("retry_after", 1)
                    reason = result.get("reason", "Throttled")
                    print(f"  [!] HTTP 429 DEFENSE INTERVENTION: Level: {tier} | Cooldown: {retry_after}s | {reason}")

                    if config.wait_on_rate_limit:
                        print(f"  [*] Waiting {retry_after}s for defense cooldown before retry...")
                        time.sleep(retry_after)
                        continue
                    else:
                        print("  [*] --wait-on-rate-limit not set. Continuing to next PIN candidate.\n")
                else:
                    if total_attempts == 0:
                        print("[*] Target Profile:")
                        print(f"    - Algorithm       : {result.get('algorithm')}")
                        print(f"    - Constant Time   : {result.get('constant_time')}")
                        print(f"    - Hardware-Backed : {result.get('hardware_backed')}\n")

                    total_attempts += 1
                    if result["response_time_ms"] is not None:
                        total_response_time += result["response_time_ms"]

                    if result["success"]:
                        found_pin = current_pin
                        print(f"\nSUCCESS -> PIN {current_pin}\n")
                        break

                if config.delay > 0:
                    time.sleep(config.delay)

                current_pin = next(pin_iterator, None)
    finally:
        log_file.close()

    elapsed = time.perf_counter() - experiment_start

    print()
    print("=" * 50)
    print("EXPERIMENT SUMMARY")
    print("=" * 50)
    print(f"Strategy              : {config.strategy}")
    print(f"Attempts Completed    : {total_attempts}")
    print(f"Defense Interventions : {rate_limit_events} (HTTP 429)")
    print(f"Elapsed Time          : {elapsed:.2f} seconds")
    if elapsed > 0:
        print(f"Effective Rate        : {total_attempts / elapsed:.2f} req/s")
    if total_attempts > 0:
        print(f"Avg Response Time     : {total_response_time / total_attempts:.2f} ms")
    print(f"PIN Discovered        : {found_pin or 'No'}")
    print(f"Log File              : {filename}")

    if config.pdf:
        try:
            from generate_attack_report import parse_csv_run, create_pdf_report
            from pathlib import Path
            csv_path = Path(filename)
            out_pdf = csv_path.with_name(f"{csv_path.stem}_audit_report.pdf")
            print("\n[*] Generating forensic audit PDF report...")
            data = parse_csv_run(csv_path)
            if data:
                create_pdf_report(data, out_pdf)
                print(f"[+] Audit PDF Report saved: {out_pdf}")
        except Exception as e:
            print(f"[-] Warning: Failed to generate PDF report: {e}")

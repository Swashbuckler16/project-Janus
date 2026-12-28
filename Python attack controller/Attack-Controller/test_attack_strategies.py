import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

import attack_strategies as strategies
import main as attack_main


class _ControlMockHandler(BaseHTTPRequestHandler):
    state = {
        "defenseMode": "NONE",
        "algorithm": "PBKDF2_HMAC_SHA256",
        "targetPin": "1234",
        "hardwareBacked": True,
        "resetCount": 0,
    }

    def log_message(self, format, *args):
        pass

    def _check_auth(self):
        if self.headers.get("X-Lab-Pin") != "2468":
            self.send_response(401)
            self.end_headers()
            return False
        return True

    def do_GET(self):
        if self.path == "/lab/status" and self._check_auth():
            body = json.dumps(self.state).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    def do_POST(self):
        if not self._check_auth():
            return
        length = int(self.headers.get("Content-Length", "0"))
        payload = json.loads(self.rfile.read(length).decode("utf-8") or "{}")
        if self.path == "/lab/configure":
            if "defenseMode" in payload:
                self.state["defenseMode"] = payload["defenseMode"]
            if "algorithm" in payload:
                self.state["algorithm"] = payload["algorithm"]
            if "targetPin" in payload:
                self.state["targetPin"] = payload["targetPin"]
        elif self.path == "/lab/reset":
            self.state["resetCount"] += 1

        body = json.dumps(self.state).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class TestAttackStrategies(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), _ControlMockHandler)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def test_dictionary_pins_prioritizes_top_leaked_and_deduplicates(self):
        pins = list(strategies.dictionary_pins(include_birth_years=True))
        self.assertEqual(pins[0], "1234")
        self.assertIn("0000", pins[:5])
        self.assertIn("1995", pins)
        self.assertEqual(len(pins), len(set(pins)), "Dictionary PINs must not contain duplicates")

    def test_random_sample_is_deterministic_with_seed(self):
        sample1 = strategies.random_sample_pins(25, seed=42)
        sample2 = strategies.random_sample_pins(25, seed=42)
        self.assertEqual(sample1, sample2)
        self.assertEqual(len(set(sample1)), 25)

    def test_concurrent_burst_executes_all_candidates(self):
        pins = ["0001", "0002", "0003", "0004", "0005", "0006"]
        outcomes = strategies.run_concurrent_burst(
            pins=pins,
            probe_fn=lambda p: {"success": p == "0004", "rate_limited": p == "0006"},
            workers=4,
        )
        self.assertEqual(len(outcomes), len(pins))
        matched = [p for p, r in outcomes if r and r.get("success")]
        blocked = [p for p, r in outcomes if r and r.get("rate_limited")]
        self.assertEqual(matched, ["0004"])
        self.assertEqual(blocked, ["0006"])

    def test_lab_control_client_helpers(self):
        configured = attack_main.configure_lab(
            "127.0.0.1",
            self.port,
            target_pin="0099",
            algorithm="LEGACY_SHA256",
            defense_mode="ENTERPRISE_TOKEN_BUCKET",
        )
        self.assertEqual(configured["targetPin"], "0099")
        self.assertEqual(configured["algorithm"], "LEGACY_SHA256")
        self.assertEqual(configured["defenseMode"], "ENTERPRISE_TOKEN_BUCKET")

        status = attack_main.get_lab_status("127.0.0.1", self.port)
        self.assertEqual(status["targetPin"], "0099")

        reset_res = attack_main.reset_lab("127.0.0.1", self.port)
        self.assertGreaterEqual(reset_res["resetCount"], 1)


if __name__ == "__main__":
    unittest.main()

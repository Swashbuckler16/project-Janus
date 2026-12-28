import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

import main as attack_main


class _MockLabHandler(BaseHTTPRequestHandler):
    mode = "ok"

    def log_message(self, format, *args):
        pass  # Suppress test noise

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(length).decode("utf-8"))
        pin = body.get("pin", "")

        if self.mode == "rate_limit":
            payload = json.dumps({
                "error": "rate_limit_exceeded",
                "tier": "TEMPORARY_LOCKOUT",
                "failedAttempts": 6,
                "retryAfterSeconds": 30,
                "reason": "Device locked"
            }).encode("utf-8")
            self.send_response(429)
            self.send_header("Content-Type", "application/json")
            self.send_header("Retry-After", "30")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
            return

        payload = json.dumps({
            "success": pin == "0042",
            "attempt": 1,
            "responseTimeMs": 440,
            "executionTimeNanos": 440000000,
            "algorithm": "PBKDF2_HMAC_SHA256",
            "constantTime": True,
            "hardwareBacked": True
        }).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


class TestAttackController(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), _MockLabHandler)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def test_valid_pin_parses_telemetry(self):
        _MockLabHandler.mode = "ok"
        res = attack_main.test_pin("0042", "127.0.0.1", self.port)
        self.assertIsNotNone(res)
        self.assertTrue(res["success"])
        self.assertEqual(res["algorithm"], "PBKDF2_HMAC_SHA256")
        self.assertTrue(res["constant_time"])
        self.assertTrue(res["hardware_backed"])

    def test_wrong_pin_returns_failure(self):
        _MockLabHandler.mode = "ok"
        res = attack_main.test_pin("0000", "127.0.0.1", self.port)
        self.assertIsNotNone(res)
        self.assertFalse(res["success"])

    def test_http_429_parses_retry_after_and_tier(self):
        _MockLabHandler.mode = "rate_limit"
        res = attack_main.test_pin("0000", "127.0.0.1", self.port)
        self.assertIsNotNone(res)
        self.assertFalse(res["success"])
        self.assertTrue(res["rate_limited"])
        self.assertEqual(res["retry_after"], 30)
        self.assertEqual(res["tier"], "TEMPORARY_LOCKOUT")


if __name__ == "__main__":
    unittest.main()

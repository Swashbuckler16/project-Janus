import tempfile
import unittest
from pathlib import Path

import analyze_results
import logger


def _write_csv(path: Path, header: str, rows: list[str]) -> None:
    content = "\n".join([header] + rows) + "\n"
    path.write_text(content, encoding="utf-8")


class TestAnalyzeResultsEmpiricalIntegrity(unittest.TestCase):

    def test_missing_csv_raises_file_not_found_instead_of_synthetic_fallback(self):
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(FileNotFoundError):
                analyze_results.analyze_empirical_datasets(results_dir=Path(tmp))

    def test_empty_csv_raises_value_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            header = "timestamp,pin,success,server_attempt,response_time_ms,network_time_ms,algorithm,constant_time,hardware_backed"
            for name in (
                "exhaustive_bruteforce_run.csv",
                "baseline_sha256_unprotected.csv",
                "defended_tiered_lockout.csv",
                "hardened_pbkdf2_sample.csv",
            ):
                _write_csv(tmp_dir / name, header, [])

            with self.assertRaises(ValueError):
                analyze_results.analyze_empirical_datasets(results_dir=tmp_dir)

    def test_metrics_are_derived_from_csv_not_hardcoded(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            # 10 requests over 10 seconds => 1.0 req/s => 10,000 PINs = 10,000 s = 2.7778 hours
            _write_csv(
                tmp_dir / "exhaustive_bruteforce_run.csv",
                "timestamp,pin,success,server_attempt,response_time_ms,network_time_ms",
                [
                    f"2026-10-24 10:00:{i:02d},{i:04d},False,{i+1},1,100.0"
                    for i in range(10)
                ] + ["2026-10-24 10:00:10,0010,False,11,1,100.0"],
            )
            _write_csv(
                tmp_dir / "baseline_sha256_unprotected.csv",
                "timestamp,pin,success,server_attempt,response_time_ms,network_time_ms,algorithm,constant_time,hardware_backed",
                ["2026-10-24 10:00:00,0000,False,1,0,50.0,LEGACY_SHA256,False,True"],
            )
            # Unthrottled PBKDF2 at 500ms net roundtrip => 2.0 req/s => 10,000 / 2 / 3600 = 1.3889 hours
            _write_csv(
                tmp_dir / "defended_tiered_lockout.csv",
                "timestamp,pin,success,server_attempt,response_time_ms,network_time_ms,algorithm,constant_time,hardware_backed",
                [
                    "2026-10-24 10:00:00,0000,False,1,450,500.0,PBKDF2_HMAC_SHA256,True,True",
                    "2026-10-24 10:00:01,0001,RATE_LIMITED_429,10,4.0,5.0,PERMANENT_LOCKOUT_TIER_4,N/A,N/A",
                ],
            )
            _write_csv(
                tmp_dir / "hardened_pbkdf2_sample.csv",
                "timestamp,pin,success,server_attempt,response_time_ms,network_time_ms,algorithm,constant_time,hardware_backed",
                ["2026-10-24 10:00:00,0000,False,1,450,500.0,PBKDF2_HMAC_SHA256,True,True"],
            )

            stats = analyze_results.analyze_empirical_datasets(results_dir=tmp_dir)
            # 11 rows across 10s => 1.1 req/s
            self.assertAlmostEqual(stats["sha256_rps"], 1.1, places=3)
            self.assertAlmostEqual(
                stats["exhaustion_hours"]["online_sha256_empirical"],
                (10_000 / 1.1) / 3600.0,
                places=4,
            )
            self.assertAlmostEqual(stats["pbkdf2_rps"], 2.0, places=3)
            self.assertAlmostEqual(
                stats["exhaustion_hours"]["online_pbkdf2_empirical"],
                (10_000 / 2.0) / 3600.0,
                places=4,
            )
            self.assertTrue(stats["permanent_lockout_observed"])
            self.assertEqual(stats["permanent_lockout_attempt"], 10)

    def test_real_results_datasets_parse_and_render_plots(self):
        stats = analyze_results.analyze_empirical_datasets()
        self.assertGreater(stats["sha256_n"], 1000)
        self.assertGreater(stats["pbkdf2_n"], 0)
        self.assertTrue(stats["permanent_lockout_observed"])

        with tempfile.TemporaryDirectory() as tmp:
            plots_dir = Path(tmp)
            p1 = analyze_results.generate_latency_plot(stats, plots_dir=plots_dir)
            p2 = analyze_results.generate_keyspace_exhaustion_plot(stats, plots_dir=plots_dir)
            p3 = analyze_results.generate_progressive_lockout_plot(plots_dir=plots_dir)
            self.assertTrue(p1.exists() and p1.stat().st_size > 0)
            self.assertTrue(p2.exists() and p2.stat().st_size > 0)
            self.assertTrue(p3.exists() and p3.stat().st_size > 0)


class TestDescriptiveLoggerNaming(unittest.TestCase):

    def test_scenario_name_generates_descriptive_csv(self):
        with tempfile.TemporaryDirectory() as tmp:
            f, _, path = logger.create_log_file(
                scenario_name="Sliding Window PBKDF2 (5 req/10s)",
                results_dir=Path(tmp),
            )
            f.close()
            self.assertEqual(path.name, "sliding_window_pbkdf2_5_req_10s.csv")
            self.assertTrue(path.exists())


if __name__ == "__main__":
    unittest.main()

import unittest

import timing_attack 


class TestTimingAttackEvaluator(unittest.TestCase):

    def test_welch_t_test_detects_significant_timing_leak(self):
        # Simulate early-exit vs full-match timing distributions (in nanoseconds)
        early_exit = [1200.0 + (i % 7) * 5.0 for i in range(60)]
        full_match = [1550.0 + (i % 7) * 5.0 for i in range(60)]

        result = timing_attack.welch_t_test(early_exit, full_match)
        self.assertTrue(result["leak_detected"])
        self.assertGreater(abs(result["t_stat"]), timing_attack.DUDECT_T_THRESHOLD)
        self.assertLess(result["p_value"], 1e-4)

    def test_welch_t_test_accepts_constant_time_distributions(self):
        # Simulate identical constant-time timing distributions with symmetric noise
        class_a = [440_000.0 + ((i % 10) - 4.5) * 100.0 for i in range(60)]
        class_b = [440_000.0 + (((i + 3) % 10) - 4.5) * 100.0 for i in range(60)]

        result = timing_attack.welch_t_test(class_a, class_b)
        self.assertFalse(result["leak_detected"])
        self.assertLess(abs(result["t_stat"]), timing_attack.DUDECT_T_THRESHOLD)

    def test_welch_t_test_requires_at_least_two_samples(self):
        with self.assertRaises(ValueError):
            timing_attack.welch_t_test([100.0], [200.0, 210.0])


if __name__ == "__main__":
    unittest.main()

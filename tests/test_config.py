import unittest
from grid_engine import default_config, load_config


class ConfigTests(unittest.TestCase):
    def test_defaults_include_forty_levels(self):
        cfg = default_config()
        self.assertEqual(len(cfg["level_amounts"]), 40)
        self.assertEqual(cfg["scan_seconds"], 60)
        self.assertEqual(cfg["level0_amount_usdt"], "50")

    def test_checked_in_config_is_valid(self):
        cfg = load_config("config.json")
        self.assertEqual(len(cfg["level_amounts"]), 40)
        self.assertFalse(cfg["require_all_timeframes_agree"])


if __name__ == "__main__":
    unittest.main()

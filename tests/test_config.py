import json, tempfile, unittest
from bot import load_config

class ConfigTests(unittest.TestCase):
    def test_defaults(self):
        cfg = load_config(None)
        self.assertEqual(cfg["order_usdt"], "5")
        self.assertEqual(cfg["leverage"], 1)

    def test_rejects_excessive_leverage(self):
        with tempfile.NamedTemporaryFile(mode="w", suffix=".json") as f:
            json.dump({"leverage": 20}, f)
            f.flush()
            with self.assertRaises(ValueError):
                load_config(f.name)

if __name__ == "__main__":
    unittest.main()

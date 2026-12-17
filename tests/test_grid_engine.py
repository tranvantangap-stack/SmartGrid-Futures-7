import json
import tempfile
import unittest
from decimal import Decimal
from pathlib import Path
from unittest.mock import patch
from grid_engine import DirectionScanner

from grid_engine import DualGridBot, default_config, load_config


class FakeAPI:
    qty_step = Decimal("0.001")

    def __init__(self):
        self.open_qty = {"LONG": Decimal("0"), "SHORT": Decimal("0")}
        self.orders = []
        self.close_limit = None

    def quantity(self, notional, price):
        return Decimal(str(notional)) / Decimal(str(price))

    def market(self, side, position_side, quantity, client_id):
        qty = Decimal(str(quantity))
        self.open_qty[position_side] += qty
        self.orders.append((side, position_side, qty, client_id))
        return {"executedQty": str(qty), "avgPrice": "100"}

    def close_side(self, position_side, quantity, client_id):
        qty = min(Decimal(str(quantity)), self.open_qty[position_side])
        if self.close_limit is not None:
            qty = min(qty, self.close_limit)
        self.open_qty[position_side] -= qty
        self.orders.append(("CLOSE", position_side, qty, client_id))
        return {"executedQty": str(qty), "avgPrice": "100"}

    def positions(self):
        return [
            {"positionSide": side, "positionAmt": str(qty)}
            for side, qty in self.open_qty.items() if qty > 0
        ]

    def pnl(self):
        return Decimal("0")


class DualGridTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.cfg = default_config()
        self.cfg.update({
            "step_pct": "1",
            "level0_amount_usdt": "100",
            "max_total_exposure_usdt": "10000",
            "state_file": str(Path(self.temp.name) / "state.json"),
        })
        self.api = FakeAPI()
        self.bot = DualGridBot(self.api, self.cfg)

    def tearDown(self):
        self.temp.cleanup()

    def test_initial_level_zero_opens_only_one_direction(self):
        self.bot.start_cycle("LONG", Decimal("100"), {"1m": "LONG"})
        self.assertEqual(len(self.api.orders), 1)
        self.assertEqual(self.api.orders[0][1], "LONG")
        self.assertEqual(self.bot.state["consumed"], ["0"])

    def test_long_grid_and_opposite_short_activation(self):
        self.bot.start_cycle("LONG", Decimal("100"), {"1m": "LONG"})
        self.bot.process_entries(2, Decimal("102"))
        self.assertIn("+1", self.bot.state["consumed"])
        self.assertIn("+2", self.bot.state["consumed"])
        self.bot.process_entries(-2, Decimal("98"))
        self.assertIn("SHORT", self.bot.state["active_sides"])
        self.assertIn("-1", self.bot.state["consumed"])
        self.assertIn("-2", self.bot.state["consumed"])

    def test_short_grid_and_opposite_long_activation(self):
        self.bot.start_cycle("SHORT", Decimal("100"), {"1m": "SHORT"})
        self.bot.process_entries(-2, Decimal("98"))
        self.bot.process_entries(2, Decimal("102"))
        self.assertIn("LONG", self.bot.state["active_sides"])
        self.assertIn("+1", self.bot.state["consumed"])
        self.assertIn("+2", self.bot.state["consumed"])

    def test_two_step_take_profit_then_return_to_entry_level(self):
        self.bot.start_cycle("LONG", Decimal("100"), {"1m": "LONG"})
        lot = self.bot.state["lots"][0]
        self.bot.process_take_profit(Decimal("102.009"))
        self.assertFalse(lot["armed"])
        self.bot.process_take_profit(Decimal("102.01"))
        self.assertTrue(lot["armed"])
        self.bot.process_take_profit(Decimal("100"))
        self.assertEqual(Decimal(lot["remaining_qty"]), Decimal("0"))
        # Level zero remains consumed; a closed level cannot re-enter this cycle.
        self.bot.submit_entry(0, "LONG", Decimal("100"))
        self.assertEqual(len(self.api.orders), 2)  # one entry + one close

    def test_one_minute_scan_selects_long_when_all_context_agrees(self):
        clock = [0.0]
        class ScanAPI:
            def price(self):
                return Decimal(str(100 + clock[0] / 100))
            def klines(self, interval, limit):
                return [[0, "100", "101", "99", "101"]] * 3
        def fake_sleep(seconds):
            clock[0] += seconds
        scanner = DirectionScanner(ScanAPI(), self.cfg)
        with patch("grid_engine.time.monotonic", side_effect=lambda: clock[0]), patch("grid_engine.time.sleep", side_effect=fake_sleep):
            direction, details = scanner.scan()
        self.assertEqual(direction, "LONG")
        self.assertEqual(details["1m"], "LONG")
        self.assertEqual(details["4h"], "LONG")

    def test_one_minute_scan_waits_when_higher_timeframe_disagrees(self):
        clock = [0.0]
        class ScanAPI:
            def price(self):
                return Decimal(str(100 + clock[0] / 100))
            def klines(self, interval, limit):
                close = "99" if interval == "4h" else "101"
                return [[0, "100", "101", "99", close]] * 3
        def fake_sleep(seconds):
            clock[0] += seconds
        strict_cfg = dict(self.cfg, require_all_timeframes_agree=True)
        scanner = DirectionScanner(ScanAPI(), strict_cfg)
        with patch("grid_engine.time.monotonic", side_effect=lambda: clock[0]), patch("grid_engine.time.sleep", side_effect=fake_sleep):
            direction, details = scanner.scan()
        self.assertIsNone(direction)
        self.assertEqual(details["4h"], "SHORT")

    def test_cycle_pnl_includes_realized_estimate_and_unrealized_pnl(self):
        self.bot.start_cycle("LONG", Decimal("100"), {"1m": "LONG"})
        lot = self.bot.state["lots"][0]
        self.bot.add_realized_estimate(lot, Decimal("0.5"), Decimal("105"))
        self.api.pnl_value = Decimal("2")
        self.api.pnl = lambda: self.api.pnl_value
        self.assertEqual(self.bot.cycle_pnl(), Decimal("4.5"))

    def test_level_detection_requires_crossing_the_actual_grid_boundary(self):
        self.bot.state = {"anchor": "100"}
        self.assertEqual(self.bot.current_level(Decimal("100.5")), 0)
        self.assertEqual(self.bot.current_level(Decimal("101")), 1)
        self.assertEqual(self.bot.current_level(Decimal("99.5")), 0)
        self.assertEqual(self.bot.current_level(Decimal("100") / Decimal("1.01")), -1)
        self.assertEqual(self.bot.current_level(Decimal("100") / (Decimal("1.01") ** 2)), -2)

    def test_geometric_levels_remain_positive_at_max_step(self):
        self.cfg["step_pct"] = "100"
        self.bot.state = {"anchor": "100"}
        self.assertEqual(self.bot.level_price(-1), Decimal("50"))
        self.assertEqual(self.bot.level_price(1), Decimal("200"))
        self.assertGreater(self.bot.level_price(-20), Decimal("0"))

    def test_partial_global_close_persists_reconciled_remaining_quantity(self):
        self.bot.start_cycle("LONG", Decimal("100"), {"1m": "LONG"})
        self.api.close_limit = Decimal("0.5")
        with self.assertRaises(RuntimeError):
            self.bot.close_all_bot_positions()
        saved = json.loads(Path(self.cfg["state_file"]).read_text(encoding="utf-8"))
        self.assertEqual(Decimal(saved["lots"][0]["remaining_qty"]), Decimal("0.5"))
        self.bot.state = saved
        self.bot.reconcile()

    def test_global_close_marks_virtual_lots_flat_and_removes_state(self):
        self.bot.start_cycle("SHORT", Decimal("100"), {"1m": "SHORT"})
        self.bot.close_all_bot_positions()
        self.assertFalse(Path(self.cfg["state_file"]).exists())
        self.assertEqual(self.api.open_qty["SHORT"], Decimal("0"))

    def test_config_has_40_independent_amounts_and_rejects_bad_step(self):
        cfg = default_config()
        self.assertEqual(len(cfg["level_amounts"]), 40)
        cfg["step_pct"] = "0.001"
        path = Path(self.temp.name) / "bad.json"
        path.write_text(json.dumps(cfg), encoding="utf-8")
        with self.assertRaises(ValueError):
            load_config(str(path))
        cfg = default_config()
        cfg["level_amounts"]["+1"] = "5.99"
        path.write_text(json.dumps(cfg), encoding="utf-8")
        with self.assertRaises(ValueError):
            load_config(str(path))
        cfg = default_config()
        cfg["level0_amount_usdt"] = "5.99"
        path.write_text(json.dumps(cfg), encoding="utf-8")
        with self.assertRaises(ValueError):
            load_config(str(path))


if __name__ == "__main__":
    unittest.main()

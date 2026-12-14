import unittest
import json
import tempfile
from decimal import Decimal

from bot import GridBot, load_config


class FakeAPI:
    def __init__(self):
        self.pnl = Decimal("0")
        self.closed = 0
        self.opened = []
        self.current_price = Decimal("100")

    def market(self, side, position_side, notional, price, tag):
        self.opened.append((side, position_side, str(notional), str(price), tag))
        return {"orderId": len(self.opened)}

    def unrealized_pnl(self):
        return self.pnl

    def close_all(self):
        self.closed += 1

    def price(self):
        return self.current_price


def config():
    return {
        "step_pct": "1",
        "order_usdt": "5",
        "leverage": 1,
        "poll_seconds": 2,
        "max_orders_per_cycle": 10,
        "max_cycle_loss_usdt": "15",
    }


class GridBotTests(unittest.TestCase):
    def make_bot(self):
        api = FakeAPI()
        bot = GridBot(api, config())
        bot.start_cycle(Decimal("100"))
        return bot, api

    def test_negative_levels_truncate_toward_zero(self):
        bot, _ = self.make_bot()
        self.assertEqual(bot.level(Decimal("99.9")), 0)
        self.assertEqual(bot.level(Decimal("99")), -1)
        self.assertEqual(bot.level(Decimal("98")), -2)

    def test_upper_first_reversal_sequence(self):
        bot, api = self.make_bot()
        bot.on_price(Decimal("101"))
        bot.on_price(Decimal("102"))
        self.assertEqual(bot.phase, "WAIT_RETRACE_FROM_UP")
        bot.on_price(Decimal("100"))
        self.assertEqual(bot.phase, "REVERSAL_DOWN")
        self.assertIn(("SELL", "SHORT"), [(x[0], x[1]) for x in api.opened])
        bot.on_price(Decimal("99"))
        self.assertTrue(any(x[4] == "revSm1" for x in api.opened))
        api.current_price = Decimal("100")
        bot.on_price(Decimal("102"))
        self.assertEqual(api.closed, 1)
        self.assertEqual(bot.anchor, Decimal("100"))
        self.assertEqual(bot.phase, "INITIAL")

    def test_lower_first_reversal_sequence(self):
        bot, api = self.make_bot()
        bot.on_price(Decimal("99"))
        bot.on_price(Decimal("98"))
        self.assertEqual(bot.phase, "WAIT_RETRACE_FROM_DOWN")
        bot.on_price(Decimal("100"))
        self.assertEqual(bot.phase, "REVERSAL_UP")
        bot.on_price(Decimal("101"))
        self.assertTrue(any(x[4] == "revLp1" for x in api.opened))
        api.current_price = Decimal("100")
        bot.on_price(Decimal("98"))
        self.assertEqual(api.closed, 1)
        self.assertEqual(bot.phase, "INITIAL")

    def test_plus_three_closes_cycle(self):
        bot, api = self.make_bot()
        api.current_price = Decimal("100")
        bot.on_price(Decimal("103"))
        self.assertEqual(api.closed, 1)
        self.assertEqual(bot.phase, "INITIAL")

    def test_loss_limit_closes_and_raises(self):
        bot, api = self.make_bot()
        api.pnl = Decimal("-15")
        with self.assertRaises(RuntimeError):
            bot.on_price(Decimal("100"))
        self.assertEqual(api.closed, 1)

    def test_config_defaults_and_leverage_guard(self):
        cfg = load_config(None)
        self.assertEqual(cfg["order_usdt"], "50")
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", suffix=".json", delete=False) as f:
            json.dump({"order_usdt": "75"}, f)
            custom_path = f.name
        try:
            self.assertEqual(load_config(custom_path)["order_usdt"], "75")
        finally:
            import os
            os.unlink(custom_path)
        self.assertEqual(cfg["leverage"], 1)


if __name__ == "__main__":
    unittest.main()

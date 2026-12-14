#!/usr/bin/env python3
"""Indicator-free BTCUSDT grid/reversal bot for Binance USD-M Futures Demo only."""
import argparse
import hashlib
import hmac
import json
import logging
import os
import signal
import sys
import time
import uuid
from decimal import Decimal, ROUND_DOWN
from urllib.parse import urlencode

import requests

BASE_URL = "https://demo-fapi.binance.com"  # Deliberately no live endpoint option.
SYMBOL = "BTCUSDT"
STOP = False


def D(value):
    return Decimal(str(value))


class BinanceDemo:
    def __init__(self, key, secret):
        self.secret = secret.encode("utf-8")
        self.session = requests.Session()
        self.session.headers.update({"X-MBX-APIKEY": key})
        self.time_offset = 0

        info = self.public("GET", "/fapi/v1/exchangeInfo")
        matches = [s for s in info["symbols"] if s["symbol"] == SYMBOL]
        if not matches:
            raise RuntimeError(f"{SYMBOL} is not listed on Binance Demo Futures.")
        self.filters = {f["filterType"]: f for f in matches[0]["filters"]}
        lot = self.filters.get("MARKET_LOT_SIZE") or self.filters["LOT_SIZE"]
        self.qty_step = D(lot["stepSize"])
        self.min_qty = D(lot["minQty"])
        self.max_qty = D(lot["maxQty"])
        mn = self.filters.get("MIN_NOTIONAL", {})
        no = self.filters.get("NOTIONAL", {})
        self.min_notional = D(mn.get("notional", "0"))
        if no and str(no.get("applyMinToMarket", "true")).lower() != "false":
            self.min_notional = max(self.min_notional, D(no.get("minNotional", "0")))

    def public(self, method, path, params=None):
        response = self.session.request(
            method, BASE_URL + path, params=params, timeout=15
        )
        response.raise_for_status()
        return response.json()

    def signed(self, method, path, params=None):
        payload = dict(params or {})
        payload["timestamp"] = int(time.time() * 1000) + self.time_offset
        payload["recvWindow"] = 10000
        query = urlencode(payload)
        payload["signature"] = hmac.new(
            self.secret, query.encode("utf-8"), hashlib.sha256
        ).hexdigest()
        response = self.session.request(
            method, BASE_URL + path, params=payload, timeout=15
        )
        if not response.ok:
            raise RuntimeError(f"Binance API {response.status_code}: {response.text}")
        return response.json() if response.text else {}

    def sync_time(self):
        server_time = self.public("GET", "/fapi/v1/time")["serverTime"]
        self.time_offset = server_time - int(time.time() * 1000)

    def price(self):
        return D(self.public(
            "GET", "/fapi/v1/ticker/price", {"symbol": SYMBOL}
        )["price"])

    def ensure_hedge(self):
        result = self.signed("GET", "/fapi/v1/positionSide/dual")
        if not result.get("dualSidePosition"):
            raise RuntimeError(
                "Hedge Mode is OFF. Enable Hedge Mode in Binance Demo Futures, "
                "close any positions, then restart."
            )

    def set_leverage(self, leverage):
        self.signed("POST", "/fapi/v1/leverage", {
            "symbol": SYMBOL, "leverage": int(leverage)
        })

    def quantity(self, notional, price):
        notional = D(notional)
        if self.min_notional and notional < self.min_notional:
            raise RuntimeError(
                f"Configured order {notional} USDT is below the current "
                f"Binance BTCUSDT Demo minimum {self.min_notional} USDT. "
                "Change order_usdt only after reviewing the larger exposure."
            )
        qty = (notional / price / self.qty_step).to_integral_value(
            rounding=ROUND_DOWN
        ) * self.qty_step
        if qty < self.min_qty:
            raise RuntimeError(
                f"Calculated quantity {qty} is below market minQty {self.min_qty}."
            )
        if self.max_qty and qty > self.max_qty:
            raise RuntimeError(
                f"Calculated quantity {qty} exceeds market maxQty {self.max_qty}."
            )
        return format(qty, "f")

    def market(self, side, position_side, notional, price, tag):
        qty = self.quantity(notional, price)
        params = {
            "symbol": SYMBOL,
            "side": side,
            "positionSide": position_side,
            "type": "MARKET",
            "quantity": qty,
            "newOrderRespType": "RESULT",
            "newClientOrderId": ("sg7" + tag + uuid.uuid4().hex[:20])[:36],
        }
        result = self.signed("POST", "/fapi/v1/order", params)
        logging.info(
            "OPEN %s %s qty=%s avgPrice=%s orderId=%s",
            side, position_side, qty, result.get("avgPrice"), result.get("orderId")
        )
        return result

    def positions(self):
        rows = self.signed("GET", "/fapi/v2/positionRisk", {"symbol": SYMBOL})
        return [
            p for p in rows
            if p.get("symbol") == SYMBOL and D(p.get("positionAmt", "0")) != 0
        ]

    def unrealized_pnl(self):
        return sum(
            (D(p.get("unRealizedProfit", "0")) for p in self.positions()),
            D("0")
        )

    def close_all(self):
        """Close both Hedge Mode sides; no reduceOnly parameter in Hedge Mode."""
        errors = []
        for position in self.positions():
            amount = D(position["positionAmt"])
            close_side = "SELL" if amount > 0 else "BUY"
            params = {
                "symbol": SYMBOL,
                "side": close_side,
                "positionSide": position["positionSide"],
                "type": "MARKET",
                "quantity": format(abs(amount), "f"),
                "newClientOrderId": "sg7close" + uuid.uuid4().hex[:20],
            }
            try:
                result = self.signed("POST", "/fapi/v1/order", params)
                logging.warning(
                    "CLOSE %s qty=%s orderId=%s",
                    position["positionSide"], abs(amount), result.get("orderId")
                )
            except Exception as exc:
                errors.append(str(exc))
                logging.exception("Could not close %s position", position["positionSide"])
        remaining = self.positions()
        if remaining or errors:
            raise RuntimeError(
                f"Close-all not confirmed. Remaining positions={remaining}; errors={errors}"
            )


class GridBot:
    """
    State machine based on the user's examples:
      level 0: open LONG and SHORT.
      first excursion: add in the direction of movement at +/-1 and +/-2.
      +/-3: close all and begin a new cycle.
      if price first reaches +/-2 then reverses through 0: open the opposite side;
      add that side at the opposite +/-1; close the whole cycle on return to +/-2
      on the original side. The lower-first path is mirrored.
    """

    def __init__(self, api, config):
        self.api = api
        self.cfg = config
        self.anchor = None
        self.phase = "INITIAL"
        self.visited = set()
        self.order_count = 0

    def level(self, price):
        if self.anchor is None:
            return 0
        step_fraction = D(self.cfg["step_pct"]) / D("100")
        relative_move = (D(price) / self.anchor - D("1")) / step_fraction
        # ROUND_DOWN for Decimal means toward zero for both positive and negative values.
        return int(relative_move.to_integral_value(rounding=ROUND_DOWN))

    def open_order(self, side, position_side, price, tag, reason):
        if self.order_count >= int(self.cfg["max_orders_per_cycle"]):
            logging.error("Order cap reached; no more entries this cycle.")
            return False
        self.api.market(
            side, position_side, self.cfg["order_usdt"], price, tag
        )
        self.order_count += 1
        logging.info("%s %s: %s", position_side, side, reason)
        return True

    def close_and_restart(self, reason):
        logging.warning("CYCLE CLOSE: %s", reason)
        self.api.close_all()
        time.sleep(1)
        self.start_cycle(self.api.price())

    def start_cycle(self, anchor):
        self.anchor = D(anchor)
        self.phase = "INITIAL"
        self.visited = {0}
        self.order_count = 0
        logging.warning("NEW CYCLE anchor=%s", self.anchor)
        # If either initial order fails, do not leave a knowingly one-sided start.
        try:
            self.open_order("BUY", "LONG", self.anchor, "L0", "level 0 initial LONG")
            self.open_order("SELL", "SHORT", self.anchor, "S0", "level 0 initial SHORT")
        except Exception:
            logging.exception("Initial hedge could not be completed; closing positions.")
            self.api.close_all()
            raise

    def on_price(self, price):
        level = self.level(price)
        pnl = self.api.unrealized_pnl()
        logging.info(
            "price=%s level=%+d phase=%s unrealizedPnL=%s orders=%d",
            price, level, self.phase, pnl, self.order_count
        )

        if pnl <= -abs(D(self.cfg["max_cycle_loss_usdt"])):
            self.api.close_all()
            raise RuntimeError(
                "Cycle loss limit reached. All positions were closed; bot stopped "
                "for manual review and will NOT automatically reopen."
            )

        cap = int(self.cfg["max_orders_per_cycle"])

        if self.phase == "INITIAL":
            if level >= 1 and 1 not in self.visited:
                if self.open_order("BUY", "LONG", price, "Lp1", "price reached +1"):
                    self.visited.add(1)
            if level >= 2 and 2 not in self.visited:
                if self.open_order("BUY", "LONG", price, "Lp2", "price reached +2"):
                    self.visited.add(2)
            if level <= -1 and -1 not in self.visited:
                if self.open_order("SELL", "SHORT", price, "Sm1", "price reached -1"):
                    self.visited.add(-1)
            if level <= -2 and -2 not in self.visited:
                if self.open_order("SELL", "SHORT", price, "Sm2", "price reached -2"):
                    self.visited.add(-2)

            if level >= 3:
                self.close_and_restart("upper boundary +3")
            elif level <= -3:
                self.close_and_restart("lower boundary -3")
            elif level >= 2:
                self.phase = "WAIT_RETRACE_FROM_UP"
                logging.info("Reached +2; waiting for reversal to level 0.")
            elif level <= -2:
                self.phase = "WAIT_RETRACE_FROM_DOWN"
                logging.info("Reached -2; waiting for reversal to level 0.")

        elif self.phase == "WAIT_RETRACE_FROM_UP":
            if level <= 0 and "reverse_short_0" not in self.visited:
                if self.open_order("SELL", "SHORT", price, "revS0", "reversal crossed 0; open SHORT"):
                    self.visited.add("reverse_short_0")
                    self.phase = "REVERSAL_DOWN"

        elif self.phase == "REVERSAL_DOWN":
            if level <= -1 and "reverse_short_m1" not in self.visited:
                if self.open_order("SELL", "SHORT", price, "revSm1", "reversal reached -1; add SHORT"):
                    self.visited.add("reverse_short_m1")
            if level >= 2:
                self.close_and_restart("completed upper-first reversal; returned to +2")

        elif self.phase == "WAIT_RETRACE_FROM_DOWN":
            if level >= 0 and "reverse_long_0" not in self.visited:
                if self.open_order("BUY", "LONG", price, "revL0", "reversal crossed 0; open LONG"):
                    self.visited.add("reverse_long_0")
                    self.phase = "REVERSAL_UP"

        elif self.phase == "REVERSAL_UP":
            if level >= 1 and "reverse_long_p1" not in self.visited:
                if self.open_order("BUY", "LONG", price, "revLp1", "reversal reached +1; add LONG"):
                    self.visited.add("reverse_long_p1")
            if level <= -2:
                self.close_and_restart("completed lower-first reversal; returned to -2")

    def run(self):
        global STOP
        self.api.sync_time()
        self.api.ensure_hedge()
        self.api.set_leverage(int(self.cfg["leverage"]))
        if self.api.positions():
            raise RuntimeError(
                "Existing BTCUSDT positions found. Close them manually in Demo Futures "
                "before starting; bot will not manage positions it did not open."
            )
        self.start_cycle(self.api.price())
        logging.info(
            "DEMO ONLY | %s | spacing=%s%% | order=%s USDT | leverage=%sx",
            SYMBOL, self.cfg["step_pct"], self.cfg["order_usdt"], self.cfg["leverage"]
        )
        while not STOP:
            time.sleep(float(self.cfg["poll_seconds"]))
            try:
                self.on_price(self.api.price())
            except Exception:
                logging.exception("Bot stopped after a trading/runtime error.")
                STOP = True
        logging.warning("Stop requested. Attempting to close all bot positions.")
        self.api.close_all()


def load_config(path):
    config = {
        "step_pct": "0.1",
        "order_usdt": "50",
        "leverage": 1,
        "poll_seconds": 2,
        "max_orders_per_cycle": 10,
        "max_cycle_loss_usdt": "15",
    }
    if path and os.path.exists(path):
        with open(path, encoding="utf-8") as stream:
            config.update(json.load(stream))
    if D(config["step_pct"]) <= 0 or D(config["order_usdt"]) <= 0:
        raise ValueError("step_pct and order_usdt must be positive.")
    if not 1 <= int(config["leverage"]) <= 5:
        raise ValueError("Demo safety limit: leverage must be between 1 and 5.")
    if float(config["poll_seconds"]) < 1:
        raise ValueError("poll_seconds must be at least 1.")
    if int(config["max_orders_per_cycle"]) < 2:
        raise ValueError("max_orders_per_cycle must be at least 2.")
    if D(config["max_cycle_loss_usdt"]) <= 0:
        raise ValueError("max_cycle_loss_usdt must be positive.")
    return config


def main():
    global STOP
    parser = argparse.ArgumentParser(description="BTCUSDT Binance Futures Demo grid bot")
    parser.add_argument("--config", default="config.json")
    args = parser.parse_args()
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(message)s"
    )
    key = os.getenv("BINANCE_DEMO_API_KEY")
    secret = os.getenv("BINANCE_DEMO_API_SECRET")
    if not key or not secret:
        sys.exit(
            "Missing credentials. Set BINANCE_DEMO_API_KEY and "
            "BINANCE_DEMO_API_SECRET environment variables."
        )
    config = load_config(args.config)
    api = BinanceDemo(key, secret)

    def request_stop(*_):
        global STOP
        STOP = True

    signal.signal(signal.SIGINT, request_stop)
    signal.signal(signal.SIGTERM, request_stop)
    GridBot(api, config).run()


if __name__ == "__main__":
    main()

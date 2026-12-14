#!/usr/bin/env python3
"""BTCUSDT Binance USD-M Futures Demo grid bot. Demo endpoint is hard-coded."""
import argparse, hashlib, hmac, json, logging, os, signal, sys, time
from decimal import Decimal, ROUND_DOWN
from urllib.parse import urlencode
import requests

BASE_URL = "https://demo-fapi.binance.com"
SYMBOL = "BTCUSDT"
STOP = False

def D(x): return Decimal(str(x))

class BinanceDemo:
    def __init__(self, key, secret):
        self.key, self.secret = key, secret.encode()
        self.s = requests.Session()
        self.s.headers.update({"X-MBX-APIKEY": key})
        self.time_offset = 0
        self.exchange = self.public("GET", "/fapi/v1/exchangeInfo")
        self.symbol_info = next(x for x in self.exchange["symbols"] if x["symbol"] == SYMBOL)
        self.filters = {x["filterType"]: x for x in self.symbol_info["filters"]}
        market_lot = self.filters.get("MARKET_LOT_SIZE", self.filters["LOT_SIZE"])
        self.step = D(market_lot["stepSize"])
        self.min_qty = D(market_lot["minQty"])
        min_filter = self.filters.get("MIN_NOTIONAL", {})
        self.min_notional = D(min_filter.get("notional", min_filter.get("minNotional", "0")))
        # Apply a conservative BTCUSDT notional floor if the Demo exchangeInfo
        # does not expose a MIN_NOTIONAL filter.
        if self.min_notional == 0:
            self.min_notional = D("50")

    def public(self, method, path, params=None):
        r = self.s.request(method, BASE_URL + path, params=params, timeout=15)
        r.raise_for_status()
        return r.json()

    def signed(self, method, path, params=None):
        p = dict(params or {})
        p["timestamp"] = int(time.time() * 1000) + self.time_offset
        p["recvWindow"] = 10000
        query = urlencode(p)
        p["signature"] = hmac.new(self.secret, query.encode(), hashlib.sha256).hexdigest()
        r = self.s.request(method, BASE_URL + path, params=p, timeout=15)
        if not r.ok:
            raise RuntimeError(f"Binance API {r.status_code}: {r.text}")
        return r.json() if r.text else {}

    def sync_time(self):
        server = self.public("GET", "/fapi/v1/time")["serverTime"]
        self.time_offset = server - int(time.time() * 1000)

    def price(self):
        return D(self.public("GET", "/fapi/v1/ticker/price", {"symbol": SYMBOL})["price"])

    def ensure_hedge(self):
        state = self.signed("GET", "/fapi/v1/positionSide/dual")
        if not state.get("dualSidePosition"):
            raise RuntimeError("Account is not in Hedge Mode. Enable Hedge Mode in Binance Demo Futures first.")

    def set_leverage(self, leverage):
        self.signed("POST", "/fapi/v1/leverage", {"symbol": SYMBOL, "leverage": leverage})

    def quantity_for_notional(self, notional, price):
        if D(notional) < self.min_notional:
            raise RuntimeError(
                f"Requested order is {notional} USDT, but Binance Demo BTCUSDT minimum notional is "
                f"{self.min_notional} USDT. Increase order_usdt in config.json or use a symbol with a lower minimum."
            )
        raw = D(notional) / price
        qty = (raw / self.step).to_integral_value(rounding=ROUND_DOWN) * self.step
        if qty < self.min_qty:
            raise RuntimeError(f"Order notional too small for BTCUSDT: quantity {qty} < minQty {self.min_qty}.")
        return format(qty, "f")

    def market(self, side, position_side, notional, price):
        qty = self.quantity_for_notional(notional, price)
        result = self.signed("POST", "/fapi/v1/order", {
            "symbol": SYMBOL, "side": side, "positionSide": position_side,
            "type": "MARKET", "quantity": qty, "newOrderRespType": "RESULT"
        })
        logging.info("ORDER %s %s qty=%s avgPrice=%s", side, position_side, qty, result.get("avgPrice"))
        return result

    def positions(self):
        rows = self.signed("GET", "/fapi/v2/positionRisk", {"symbol": SYMBOL})
        return [x for x in rows if x.get("symbol") == SYMBOL and D(x["positionAmt"]) != 0]

    def close_all(self):
        closed = []
        for p in self.positions():
            amt = D(p["positionAmt"])
            side = "SELL" if amt > 0 else "BUY"
            qty = abs(amt)
            res = self.signed("POST", "/fapi/v1/order", {
                "symbol": SYMBOL, "side": side, "positionSide": p["positionSide"],
                "type": "MARKET", "quantity": format(qty, "f")
            })
            closed.append(res)
            logging.warning("CLOSE %s %s qty=%s", side, p["positionSide"], qty)
        return closed

    def unrealized_pnl(self):
        return sum((D(p.get("unRealizedProfit", "0")) for p in self.positions()), D("0"))

class GridBot:
    def __init__(self, api, cfg):
        self.api, self.cfg = api, cfg
        self.anchor = None
        self.visited = set()
        self.phase = "INITIAL"
        self.orders = 0

    def level(self, price):
        step = D(self.cfg["step_pct"]) / D("100")
        if self.anchor is None: return 0
        move = (price / self.anchor - D("1")) / step
        return int(move.to_integral_value(rounding=ROUND_DOWN)) if move >= 0 else int(move.to_integral_value(rounding="ROUND_UP"))

    def open(self, side, pos_side, price, reason):
        self.api.market(side, pos_side, self.cfg["order_usdt"], price)
        self.orders += 1
        logging.info("%s %s: %s", pos_side, side, reason)

    def reset(self, price):
        logging.warning("New cycle anchor: %s", price)
        self.anchor, self.visited, self.orders = price, {0}, 0
        self.phase = "INITIAL"
        self.open("BUY", "LONG", price, "initial level 0")
        self.open("SELL", "SHORT", price, "initial level 0")

    def run(self):
        global STOP
        self.api.sync_time()
        self.api.ensure_hedge()
        self.api.set_leverage(int(self.cfg["leverage"]))
        existing = self.api.positions()
        if existing:
            raise RuntimeError("Existing BTCUSDT positions detected. Close them manually in Demo Futures before starting this bot; it will not add to unknown positions.")
        self.reset(self.api.price())
        logging.info("DEMO ONLY | BTCUSDT | step=%s%% | order=%s USDT", self.cfg["step_pct"], self.cfg["order_usdt"])
        while not STOP:
            try:
                time.sleep(float(self.cfg["poll_seconds"]))
                price = self.api.price()
                level = self.level(price)
                pnl = self.api.unrealized_pnl()
                logging.info("price=%s level=%s phase=%s unrealizedPnL=%s", price, level, self.phase, pnl)

                if pnl <= -abs(D(self.cfg["max_cycle_loss_usdt"])):
                    logging.error("Cycle loss limit reached; closing all demo positions.")
                    self.api.close_all()
                    self.reset(self.api.price())
                    continue

                cap = int(self.cfg["max_orders_per_cycle"])
                if self.phase == "INITIAL":
                    if level >= 1 and 1 not in self.visited and self.orders < cap:
                        self.open("BUY", "LONG", price, "up-cross +1"); self.visited.add(1)
                    if level >= 2 and 2 not in self.visited and self.orders < cap:
                        self.open("BUY", "LONG", price, "up-cross +2"); self.visited.add(2)
                    if level <= -1 and -1 not in self.visited and self.orders < cap:
                        self.open("SELL", "SHORT", price, "down-cross -1"); self.visited.add(-1)
                    if level <= -2 and -2 not in self.visited and self.orders < cap:
                        self.open("SELL", "SHORT", price, "down-cross -2"); self.visited.add(-2)
                    if level >= 3 or level <= -3:
                        logging.warning("Outer level +/-3 reached; closing the full cycle.")
                        self.api.close_all()
                        self.reset(self.api.price())
                        continue
                    elif level >= 2:
                        self.phase = "EXTENDED_UP"
                    elif level <= -2:
                        self.phase = "EXTENDED_DOWN"

                elif self.phase == "EXTENDED_UP":
                    if level <= 0 and "revS0" not in self.visited and self.orders < cap:
                        self.open("SELL", "SHORT", price, "reversal crossed 0")
                        self.visited.add("revS0"); self.phase = "REVERSAL_FROM_UP"
                elif self.phase == "REVERSAL_FROM_UP":
                    if level <= -1 and "revSm1" not in self.visited and self.orders < cap:
                        self.open("SELL", "SHORT", price, "reversal reached -1"); self.visited.add("revSm1")
                    if level >= 2:
                        logging.warning("Completed swing; close all positions.")
                        self.api.close_all(); self.reset(self.api.price())

                elif self.phase == "EXTENDED_DOWN":
                    if level >= 0 and "revL0" not in self.visited and self.orders < cap:
                        self.open("BUY", "LONG", price, "reversal crossed 0")
                        self.visited.add("revL0"); self.phase = "REVERSAL_FROM_DOWN"
                elif self.phase == "REVERSAL_FROM_DOWN":
                    if level >= 1 and "revLp1" not in self.visited and self.orders < cap:
                        self.open("BUY", "LONG", price, "reversal reached +1"); self.visited.add("revLp1")
                    if level <= -2:
                        logging.warning("Completed swing; close all positions.")
                        self.api.close_all(); self.reset(self.api.price())
            except Exception:
                logging.exception("Loop error; pausing before retry.")
                time.sleep(5)
        logging.warning("Stop requested; closing all demo positions.")
        self.api.close_all()

def load_config(path):
    cfg = {"step_pct":"0.1","order_usdt":"5","leverage":1,"poll_seconds":2,
           "max_orders_per_cycle":10,"max_cycle_loss_usdt":"15"}
    if path and os.path.exists(path):
        with open(path, encoding="utf-8") as f: cfg.update(json.load(f))
    if D(cfg["step_pct"]) <= 0 or D(cfg["order_usdt"]) <= 0: raise ValueError("step_pct and order_usdt must be positive")
    if not 1 <= int(cfg["leverage"]) <= 5: raise ValueError("Demo safety limit: leverage must be 1..5")
    return cfg

def main():
    global STOP
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", default="config.json")
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    key, secret = os.getenv("BINANCE_DEMO_API_KEY"), os.getenv("BINANCE_DEMO_API_SECRET")
    if not key or not secret: sys.exit("Set BINANCE_DEMO_API_KEY and BINANCE_DEMO_API_SECRET environment variables.")
    cfg = load_config(args.config)
    api = BinanceDemo(key, secret)
    def stop_handler(*_):
        global STOP
        STOP = True
    signal.signal(signal.SIGINT, stop_handler)
    signal.signal(signal.SIGTERM, stop_handler)
    GridBot(api, cfg).run()

if __name__ == "__main__": main()

#!/usr/bin/env python3
"""BTCUSDT 40-level dual grid engine. Binance USD-M Futures Demo only."""
import argparse
import hashlib
import hmac
import json
import logging
import os
import signal
import time
import uuid
from decimal import Decimal, ROUND_DOWN
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError
import io


class _HttpResponse:
    def __init__(self, status, body, url):
        self.status_code = status
        self.text = body.decode("utf-8", errors="replace")
        self.ok = 200 <= status < 400
        self.url = url

    def json(self):
        return json.loads(self.text) if self.text else {}

    def raise_for_status(self):
        if not self.ok:
            raise HTTPError(self.url, self.status_code, self.text, None, io.BytesIO(self.text.encode("utf-8")))


class _HttpSession:
    def __init__(self):
        self.headers = {}

    def request(self, method, url, params=None, timeout=12):
        if params:
            query = urlencode(params)
            url += ("&" if "?" in url else "?") + query
        request = Request(url, headers=dict(self.headers), method=method.upper())
        try:
            with urlopen(request, timeout=timeout) as result:
                return _HttpResponse(result.status, result.read(), url)
        except HTTPError as error:
            return _HttpResponse(error.code, error.read(), url)


BASE_URL = "https://demo-fapi.binance.com"
SYMBOL = "BTCUSDT"
STOP = False
D = lambda value: Decimal(str(value))


def default_config():
    return {
        "step_pct": "0.1",
        "leverage": 1,
        "poll_seconds": 2,
        "scan_seconds": 60,
        "direction_timeframes": ["1m", "5m", "30m", "4h"],
        "require_all_timeframes_agree": False,
        "level_amounts": {
            **{f"+{i}": "50" for i in range(1, 21)},
            **{f"-{i}": "50" for i in range(1, 21)},
        },
        "level0_amount_usdt": "50",
        "max_total_exposure_usdt": "2500",
        "take_profit_enabled": True,
        "global_take_profit_usdt": "30",
        "global_stop_loss_usdt": "30",
        "state_file": "grid_state.json",
    }


def load_config(path):
    cfg = default_config()
    if path and Path(path).exists():
        supplied = json.loads(Path(path).read_text(encoding="utf-8"))
        cfg.update(supplied)
    step = D(cfg["step_pct"])
    if not D("0.01") <= step <= D("100"):
        raise ValueError("step_pct must be between 0.01 and 100 percent.")
    if not 1 <= int(cfg["leverage"]) <= 5:
        raise ValueError("Demo leverage is limited to 1x–5x.")
    if float(cfg["poll_seconds"]) < 1 or int(cfg["scan_seconds"]) != 60:
        raise ValueError("poll_seconds must be >= 1 and scan_seconds must equal 60.")
    if D(cfg["level0_amount_usdt"]) < D("6"):
        raise ValueError("level0_amount_usdt must be at least 6 USDT.")
    if D(cfg["max_total_exposure_usdt"]) <= 0:
        raise ValueError("max_total_exposure_usdt must be positive.")
    if D(cfg["global_take_profit_usdt"]) <= 0 or D(cfg["global_stop_loss_usdt"]) <= 0:
        raise ValueError("Global TP and SL thresholds must be positive.")
    if len(cfg["level_amounts"]) != 40:
        raise ValueError("level_amounts must contain exactly 40 values (+1..+20 and -1..-20).")
    for i in range(1, 21):
        for key in (f"+{i}", f"-{i}"):
            if key not in cfg["level_amounts"] or D(cfg["level_amounts"][key]) < D("6"):
                raise ValueError(f"Missing or invalid level amount (minimum 6 USDT): {key}")
    return cfg


class BinanceDemo:
    def __init__(self, key, secret):
        self.secret = secret.encode()
        self.session = _HttpSession()
        self.session.headers.update({"X-MBX-APIKEY": key})
        self.offset = 0
        info = self.public("GET", "/fapi/v1/exchangeInfo")
        symbol = next((x for x in info["symbols"] if x["symbol"] == SYMBOL), None)
        if not symbol:
            raise RuntimeError("BTCUSDT is not available on Binance Demo Futures.")
        filters = {x["filterType"]: x for x in symbol["filters"]}
        lot = filters.get("MARKET_LOT_SIZE") or filters["LOT_SIZE"]
        self.qty_step = D(lot["stepSize"])
        self.min_qty = D(lot["minQty"])
        self.max_qty = D(lot["maxQty"])
        self.min_notional = D(filters.get("MIN_NOTIONAL", {}).get("notional", "0"))
        notional = filters.get("NOTIONAL", {})
        if notional and str(notional.get("applyMinToMarket", "true")).lower() != "false":
            self.min_notional = max(self.min_notional, D(notional.get("minNotional", "0")))

    def public(self, method, path, params=None):
        response = self.session.request(method, BASE_URL + path, params=params, timeout=12)
        response.raise_for_status()
        return response.json()

    def signed(self, method, path, params=None):
        p = dict(params or {})
        p["timestamp"] = int(time.time() * 1000) + self.offset
        p["recvWindow"] = 10000
        query = urlencode(p)
        p["signature"] = hmac.new(self.secret, query.encode(), hashlib.sha256).hexdigest()
        response = self.session.request(method, BASE_URL + path, params=p, timeout=12)
        if not response.ok:
            raise RuntimeError(f"Binance {response.status_code}: {response.text}")
        return response.json() if response.text else {}

    def sync_time(self):
        self.offset = self.public("GET", "/fapi/v1/time")["serverTime"] - int(time.time() * 1000)

    def price(self):
        return D(self.public("GET", "/fapi/v1/ticker/price", {"symbol": SYMBOL})["price"])

    def klines(self, interval, limit=3):
        return self.public("GET", "/fapi/v1/klines", {
            "symbol": SYMBOL, "interval": interval, "limit": limit
        })

    def ensure_hedge(self):
        if not self.signed("GET", "/fapi/v1/positionSide/dual").get("dualSidePosition"):
            raise RuntimeError("Please enable Hedge Mode in Binance Demo Futures.")

    def set_leverage(self, value):
        self.signed("POST", "/fapi/v1/leverage", {"symbol": SYMBOL, "leverage": int(value)})

    def positions(self):
        rows = self.signed("GET", "/fapi/v2/positionRisk", {"symbol": SYMBOL})
        return [p for p in rows if p.get("symbol") == SYMBOL and D(p.get("positionAmt", "0")) != 0]

    def pnl(self):
        return sum((D(p.get("unRealizedProfit", "0")) for p in self.positions()), D("0"))

    def side_quantity(self, position_side):
        for p in self.positions():
            if p.get("positionSide") == position_side:
                return abs(D(p["positionAmt"]))
        return D("0")

    def quantity(self, notional, price):
        notional = D(notional)
        if self.min_notional and notional < self.min_notional:
            raise RuntimeError(
                f"Order {notional} USDT is below exchange minimum {self.min_notional}; "
                "bot will not silently increase it."
            )
        qty = (notional / price / self.qty_step).to_integral_value(rounding=ROUND_DOWN) * self.qty_step
        if qty < self.min_qty or (self.max_qty and qty > self.max_qty):
            raise RuntimeError(f"Quantity {qty} violates exchange quantity filters.")
        return qty

    def market(self, side, position_side, quantity, client_id):
        return self.signed("POST", "/fapi/v1/order", {
            "symbol": SYMBOL, "side": side, "positionSide": position_side,
            "type": "MARKET", "quantity": format(quantity, "f"),
            "newOrderRespType": "RESULT", "newClientOrderId": client_id,
        })

    def find_order(self, client_id):
        return self.signed("GET", "/fapi/v1/order", {
            "symbol": SYMBOL, "origClientOrderId": client_id
        })

    def close_side(self, position_side, quantity, client_id):
        # Hedge Mode disallows reduceOnly. Clamp against the live side position
        # immediately before sending so this close cannot intentionally flip it.
        current = self.side_quantity(position_side)
        qty = min(D(quantity), current)
        qty = (qty / self.qty_step).to_integral_value(rounding=ROUND_DOWN) * self.qty_step
        if qty <= 0:
            return {"executedQty": "0", "avgPrice": "0"}
        side = "SELL" if position_side == "LONG" else "BUY"
        return self.market(side, position_side, qty, client_id)


class DirectionScanner:
    def __init__(self, api, config):
        self.api, self.cfg = api, config

    def scan(self):
        deadline = time.monotonic() + 60
        samples = []
        while time.monotonic() < deadline and not STOP:
            samples.append(self.api.price())
            time.sleep(min(2, max(0, deadline - time.monotonic())))
        if len(samples) < 2:
            return None, {"1m": "insufficient"}
        one_min = "LONG" if samples[-1] > samples[0] else "SHORT" if samples[-1] < samples[0] else None
        details = {"1m": one_min or "FLAT"}
        for interval in ("5m", "30m", "4h"):
            try:
                rows = self.api.klines(interval, 3)
                candle = rows[-2]  # Last fully closed candle, not the live candle.
                o, close = D(candle[1]), D(candle[4])
                details[interval] = "LONG" if close > o else "SHORT" if close < o else "FLAT"
            except Exception as exc:
                details[interval] = "UNAVAILABLE"
                logging.warning("Could not read %s context candle: %s", interval, exc)
        if not one_min:
            return None, details
        if self.cfg.get("require_all_timeframes_agree", True):
            if any(details[t] != one_min for t in ("5m", "30m", "4h")):
                return None, details
        return one_min, details


class DualGridBot:
    def __init__(self, api, cfg):
        self.api, self.cfg = api, cfg
        self.state_path = Path(cfg["state_file"])
        self.state = None

    def save(self):
        tmp = self.state_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self.state, indent=2), encoding="utf-8")
        tmp.replace(self.state_path)

    def level_price(self, level):
        factor = D("1") + D(self.cfg["step_pct"]) / D("100")
        anchor = D(self.state["anchor"])
        if level >= 0:
            return anchor * (factor ** level)
        return anchor / (factor ** abs(level))

    def current_level(self, price):
        # Downside levels trigger only after price falls to/below them;
        # upside levels trigger only after price rises to/above them.
        price = D(price)
        anchor = D(self.state["anchor"])
        if price >= anchor:
            current = 0
            for level in range(1, 21):
                if price >= self.level_price(level):
                    current = level
                else:
                    break
            return current
        current = 0
        for level in range(-1, -21, -1):
            if price <= self.level_price(level):
                current = level
            else:
                break
        return current

    def side_for(self, direction):
        return "LONG" if direction == "LONG" else "SHORT"

    def amount_for(self, level):
        return self.cfg["level0_amount_usdt"] if level == 0 else self.cfg["level_amounts"][f"{level:+d}"]

    def total_open_notional(self):
        total = D("0")
        for lot in self.state["lots"]:
            original = D(lot["quantity"])
            remaining = D(lot["remaining_qty"])
            if original > 0 and remaining > 0:
                total += D(lot["notional"]) * remaining / original
        return total

    def cycle_pnl(self):
        return self.api.pnl() + D(self.state.get("realized_pnl_estimate", "0"))

    def add_realized_estimate(self, lot, quantity, exit_price):
        entry = D(lot["entry_price"])
        exit_price = D(exit_price or entry)
        qty = D(quantity)
        gross = (exit_price - entry) * qty if lot["side"] == "LONG" else (entry - exit_price) * qty
        self.state["realized_pnl_estimate"] = str(
            D(self.state.get("realized_pnl_estimate", "0")) + gross
        )

    def submit_entry(self, level, direction, price):
        key = "0" if level == 0 else f"{level:+d}"
        if key in self.state["consumed"]:
            return
        amount = D(self.amount_for(level))
        if self.total_open_notional() + amount > D(self.cfg["max_total_exposure_usdt"]):
            raise RuntimeError("Maximum total exposure reached; refusing new grid entry.")
        position_side = self.side_for(direction)
        qty = self.api.quantity(amount, price)
        client_id = ("sg7e" + uuid.uuid4().hex[:24])[:36]
        try:
            result = self.api.market("BUY" if direction == "LONG" else "SELL",
                                     position_side, qty, client_id)
        except (URLError, TimeoutError, OSError):
            # A timeout may happen after exchange acceptance. Query by the same
            # client ID; never blindly send a replacement market order.
            try:
                result = self.api.find_order(client_id)
            except Exception as exc:
                raise RuntimeError("Entry outcome is ambiguous. Stop and reconcile Demo orders manually.") from exc
        executed = D(result.get("executedQty", "0"))
        if executed <= 0:
            raise RuntimeError(f"Entry {key} was not confirmed filled: {result}")
        fill = D(result.get("avgPrice", "0")) or D(price)
        self.state["lots"].append({
            "level": level, "side": position_side, "entry_price": str(fill),
            "target_price": str(fill), "quantity": str(executed),
            "remaining_qty": str(executed), "notional": str(amount), "armed": False,
            "client_order_id": client_id,
        })
        self.state["consumed"].append(key)
        self.save()
        logging.info("FILLED level=%+d %s qty=%s fill=%s", level, position_side, executed, fill)

    def close_lot(self, lot, price):
        self.reconcile()
        remaining = D(lot["remaining_qty"])
        if remaining <= 0:
            return
        client_id = ("sg7x" + uuid.uuid4().hex[:24])[:36]
        result = self.api.close_side(lot["side"], remaining, client_id)
        executed = D(result.get("executedQty", "0"))
        if executed <= 0:
            raise RuntimeError("TP close was not confirmed; stopping for reconciliation.")
        self.add_realized_estimate(lot, executed, result.get("avgPrice", lot["entry_price"]))
        lot["remaining_qty"] = str(max(D("0"), remaining - executed))
        self.save()
        logging.info("TAKE PROFIT level=%+d closed=%s remaining=%s", lot["level"], executed, lot["remaining_qty"])

    def process_take_profit(self, price):
        if not self.cfg.get("take_profit_enabled", True):
            return
        factor = D("1") + D(self.cfg["step_pct"]) / D("100")
        for lot in self.state["lots"]:
            remaining = D(lot["remaining_qty"])
            if remaining <= 0:
                continue
            level_price = D(lot["target_price"])
            if lot["side"] == "LONG":
                if D(price) >= level_price * (factor ** 2):
                    lot["armed"] = True
                if lot["armed"] and D(price) <= level_price:
                    self.close_lot(lot, price)
            else:
                if D(price) <= level_price / (factor ** 2):
                    lot["armed"] = True
                if lot["armed"] and D(price) >= level_price:
                    self.close_lot(lot, price)
        self.save()

    def start_cycle(self, direction, anchor, details):
        self.state = {
            "version": 2, "anchor": str(anchor), "initial_direction": direction,
            "active_sides": [direction], "consumed": [],
            "lots": [], "realized_pnl_estimate": "0",
            "signal": details, "started_at": int(time.time()),
        }
        self.save()
        self.submit_entry(0, direction, anchor)

    def activate_opposite(self, level):
        if level <= -1 and "SHORT" not in self.state["active_sides"]:
            self.state["active_sides"].append("SHORT")
            logging.warning("Opposite SHORT grid activated at -1.")
            self.save()
        if level >= 1 and "LONG" not in self.state["active_sides"]:
            self.state["active_sides"].append("LONG")
            logging.warning("Opposite LONG grid activated at +1.")
            self.save()

    def process_entries(self, level, price):
        initial = self.state["initial_direction"]
        if initial == "LONG":
            if level >= 1:
                for n in range(1, min(level, 20) + 1):
                    self.submit_entry(n, "LONG", price)
            if level <= -1:
                self.activate_opposite(level)
                for n in range(-1, max(level, -20) - 1, -1):
                    self.submit_entry(n, "SHORT", price)
        else:
            if level <= -1:
                for n in range(-1, max(level, -20) - 1, -1):
                    self.submit_entry(n, "SHORT", price)
            if level >= 1:
                self.activate_opposite(level)
                for n in range(1, min(level, 20) + 1):
                    self.submit_entry(n, "LONG", price)

    def reconcile(self):
        positions = self.api.positions()
        actual = {"LONG": D("0"), "SHORT": D("0")}
        for p in positions:
            actual[p["positionSide"]] = abs(D(p["positionAmt"]))
        expected = {"LONG": D("0"), "SHORT": D("0")}
        for lot in self.state["lots"]:
            expected[lot["side"]] += D(lot["remaining_qty"])
        for side in actual:
            if abs(actual[side] - expected[side]) > self.api.qty_step:
                raise RuntimeError(
                    f"Restart reconciliation mismatch for {side}: exchange={actual[side]}, "
                    f"saved bot state={expected[side]}. Stop and review manually."
                )

    def run(self):
        global STOP
        self.api.sync_time()
        self.api.ensure_hedge()
        self.api.set_leverage(self.cfg["leverage"])
        if self.state_path.exists():
            self.state = json.loads(self.state_path.read_text(encoding="utf-8"))
            if self.state.get("version") != 2:
                raise RuntimeError("Unsupported saved bot state. Manual review required.")
            self.reconcile()
            if not self.state.get("lots"):
                raise RuntimeError("Saved cycle has no confirmed fills. Stop for manual order-history review; do not auto-enter.")
            logging.warning("Recovered saved Demo state; exchange positions reconciled.")
        else:
            if self.api.positions():
                raise RuntimeError("Unmanaged BTCUSDT positions exist. Close them manually before starting.")
            scanner = DirectionScanner(self.api, self.cfg)
            direction, details = None, {}
            while not STOP and not direction:
                logging.info("WAIT_SIGNAL: scanning BTCUSDT for 60 seconds.")
                try:
                    direction, details = scanner.scan()
                except (URLError, TimeoutError, OSError) as exc:
                    logging.warning("Connection lost during signal scan; retrying safely: %s", exc)
                    while not STOP:
                        try:
                            time.sleep(5)
                            self.api.sync_time()
                            break
                        except (URLError, TimeoutError, OSError):
                            logging.warning("Still reconnecting during signal scan...")
                    continue
                if not direction:
                    logging.info("1m scan is flat; no order. Starting another 60-second scan.")
                    time.sleep(5)
            if STOP:
                return
            logging.warning("Signal=%s timeframes=%s", direction, details)
            self.start_cycle(direction, self.api.price(), details)

        while not STOP:
            try:
                price = self.api.price()
                pnl = self.cycle_pnl()
                logging.info("price=%s cyclePnL_est=%s direction=%s", price, pnl, self.state["initial_direction"])
                if pnl >= D(self.cfg["global_take_profit_usdt"]):
                    logging.warning("Global take-profit reached. Stopping new entries.")
                    self.close_all_bot_positions()
                    return
                if pnl <= -abs(D(self.cfg["global_stop_loss_usdt"])):
                    logging.warning("Global stop-loss reached. Stopping new entries.")
                    self.close_all_bot_positions()
                    return
                self.reconcile()
                level = self.current_level(price)
                self.process_take_profit(price)
                self.process_entries(level, price)
                time.sleep(float(self.cfg["poll_seconds"]))
            except ((URLError, TimeoutError, OSError), TimeoutError) as exc:
                logging.error("Connection issue; waiting before safe reconciliation: %s", exc)
                while not STOP:
                    try:
                        time.sleep(5)
                        self.api.sync_time()
                        self.reconcile()
                        logging.info("Connection restored and positions reconciled.")
                        break
                    except (URLError, TimeoutError, OSError):
                        logging.warning("Still reconnecting; no new orders will be sent.")
            except Exception:
                logging.exception("Bot stopped: state needs review.")
                raise
        self.close_all_bot_positions()

    def close_all_bot_positions(self):
        # Startup required a flat account; persisted lots therefore identify the
        # bot-owned exposure. Refuse to close if exchange quantity drifted.
        self.reconcile()
        for side in ("LONG", "SHORT"):
            qty = sum((D(x["remaining_qty"]) for x in self.state["lots"]
                       if x["side"] == side and D(x["remaining_qty"]) > 0), D("0"))
            if qty > 0:
                result = self.api.close_side(side, qty, ("sg7stop" + uuid.uuid4().hex[:20])[:36])
                executed = D(result.get("executedQty", "0"))
                exit_price = D(result.get("avgPrice", "0"))
                remaining_to_allocate = executed
                for lot in self.state["lots"]:
                    if lot["side"] == side and remaining_to_allocate > 0:
                        lot_qty = D(lot["remaining_qty"])
                        allocated = min(lot_qty, remaining_to_allocate)
                        self.add_realized_estimate(lot, allocated, exit_price)
                        lot["remaining_qty"] = str(lot_qty - allocated)
                        remaining_to_allocate -= allocated
                self.save()
                if executed < qty:
                    raise RuntimeError(f"Partial final {side} close ({executed}/{qty}); updated state retained for safe recovery.")
        self.save()
        self.reconcile()
        self.state_path.unlink(missing_ok=True)
        logging.warning("All bot-owned Demo positions verified closed.")


def main():
    global STOP
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", default="config.json")
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    key, secret = os.getenv("BINANCE_DEMO_API_KEY"), os.getenv("BINANCE_DEMO_API_SECRET")
    if not key or not secret:
        raise SystemExit("Set BINANCE_DEMO_API_KEY and BINANCE_DEMO_API_SECRET (Demo credentials only).")
    cfg = load_config(args.config)
    api = BinanceDemo(key, secret)
    def stop(*_):
        global STOP
        STOP = True
    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)
    DualGridBot(api, cfg).run()


if __name__ == "__main__":
    main()

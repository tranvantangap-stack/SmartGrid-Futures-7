# Dual Grid V2 — Approved Design

This document records the agreed behavior before changing the order executor. The existing bot is not compliant: it opens LONG and SHORT together at level 0 and only implements a small three-level cycle.

## 1. Safety boundary
- Binance USD-M Futures Demo endpoint only: `https://demo-fapi.binance.com`.
- No live endpoint or live-key fallback.
- Require Hedge Mode and an empty BTCUSDT position at startup.
- Validate exchange quantity/notional filters before every order; never silently increase a requested amount.
- On API ambiguity (timeout after order submission), reconcile open orders/positions before retrying. Never blindly resubmit.
- Network recovery must reconcile exchange state before any new entry.
- Loss limit, maximum exposure, and emergency stop take priority over strategy entries.

## 2. Startup direction scan and level 0
- On Start, collect BTCUSDT market data for a one-minute scan before placing the first order.
- Determine one direction only: rising => LONG; falling => SHORT. Flat/ambiguous data => remain in WAIT_SIGNAL and place no order.
- Keep the previously agreed 4H, 30m and 5m trend context as direction filters; the one-minute scan is the final entry timing check. Do not open both sides at level 0.
- Open exactly one initial market position at level 0 on the selected side.

## 3. Grid map
- Anchor price at level 0.
- Configurable step percentage: 0.01% through 100%.
- Long ladder: +1 through +20; only LONG entries.
- Short ladder: -1 through -20; only SHORT entries.
- Each of the 40 levels has its own editable USDT notional.
- Levels are derived from the fixed cycle anchor and configured step. The bot must not silently shift the anchor after each fill.

## 4. Opposite-side activation
- If the initial LONG ladder is active and price reaches -1, activate the SHORT ladder and permit entries at -1 through -20.
- If the initial SHORT ladder is active and price reaches +1, activate the LONG ladder and permit entries at +1 through +20.
- Each level may be entered only once per cycle unless a new cycle is explicitly started after the prior cycle is fully reconciled and closed.

## 5. Per-entry two-step take-profit rule
- For each entry, arm its take-profit only after price has moved two grid steps favorably from that entry's fill level.
- Once armed, close that entry's allocated quantity when price returns to its entry level.
- Do not immediately re-enter a level that has just been closed; it remains consumed for the current cycle.
- A close must be reduce-only in effect and must never increase/reverse exposure. In Hedge Mode, use the correct positionSide and reconcile actual position quantity before sending a close.
- TP logic is per entry lot, not an instruction to close every position in the account.

## 6. Shared risk controls and operations
- Shared account-level TP/SL controls apply to the combined bot exposure and PnL.
- Enforce a configurable maximum order count and maximum notional exposure.
- On global TP/SL, stop new entries, cancel only bot-owned pending orders, close only bot-owned BTCUSDT exposure after confirming ownership, and verify flat state.
- Display price, direction, active ladders, level fills, per-side and total PnL, exposure, and status: RUNNING / ERROR / RECONNECTING / WAIT_SIGNAL / STOPPED.
- Reconnect and restart recovery must load persisted cycle state and reconcile it against Binance Demo before continuing. If state cannot be reconciled safely, stop for manual review.

## 7. Test acceptance criteria
- Signal scan chooses only one initial side; flat data creates no order.
- All 40 level prices and per-level amounts validate correctly.
- Long and short ladder activation at opposite level -1/+1 is symmetric.
- Two-step TP arms only after two favorable steps and closes only on return to that entry level.
- Closed levels do not re-enter in the same cycle.
- Global TP/SL, order caps, exchange filters, API timeouts, reconnect, restart recovery, and partial fills are tested with mocked exchange responses.
- CI tests are not proof of profitability. End-to-end verification must use Binance Demo only.

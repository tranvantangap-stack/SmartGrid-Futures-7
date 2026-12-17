# SmartGrid Futures 7 — Dual Grid V2 (Binance Demo only)

This branch contains the V2 implementation in progress. It is restricted to Binance USD-M Futures Demo at `https://demo-fapi.binance.com`; there is no live endpoint switch.

## Agreed strategy

1. On Start, scan BTCUSDT prices for 60 seconds. Rising scan = LONG; falling scan = SHORT. The last fully closed 5m, 30m and 4h candles are recorded as context. By default the 1m scan alone selects LONG or SHORT as requested; an optional strict setting can require all timeframes to agree. If the 1m scan is flat, no order is placed; the bot stays in WAIT_SIGNAL and repeats 60-second scans until a direction appears.
2. Level 0 opens exactly one market position in the selected direction. It never opens both sides at level 0.
3. Long ladder levels are +1 to +20; Short ladder levels are -1 to -20. Each level has an independent USDT amount in `config.json` and in the Android "CẤU HÌNH 40 MỨC LƯỚI" panel.
4. If the initial Long cycle falls through -1, the Short ladder activates. If the initial Short cycle rises through +1, the Long ladder activates.
5. Percentage spacing is geometric: `price(level) = anchor × (1 + step_pct/100)^level`. This keeps all downside prices positive even when step_pct is 100%.
6. Each filled entry lot arms take profit only after price moves two grid steps favorably from its actual exchange fill price. It closes that lot's remaining quantity when price returns to that fill price. A level is consumed for the whole cycle and is not re-entered after take profit.
7. Combined unrealized PnL is checked against the shared global TP and SL. The configured exposure cap is checked before each entry.

## Important implementation limits

- Binance Hedge Mode is required.
- Binance aggregates same-side entries into a single position. The bot maintains a virtual per-fill ledger and reconciles aggregate exchange quantities before entries and closes. It cannot designate exchange-side FIFO lots individually; the ledger tracks the quantity assigned to each entry.
- Market orders are used when a level is crossed. In a fast price gap, the actual fill may differ from the theoretical grid price; TP is therefore based on the actual fill price.
- The shared cycle TP/SL combines exchange unrealized PnL with a locally estimated realized gross PnL from bot-managed closes. Exchange commissions and funding are not yet included, so this is not an exact net-PnL figure.
- A timeout during an exit can leave the state requiring manual reconciliation. The bot must stop rather than assume an uncertain close succeeded.
- State is persisted locally. On restart, the exchange position quantities must match the saved ledger. Any mismatch stops the bot for manual review.
- This is a test implementation, not approved for real funds. CI tests use a fake exchange; no real Demo order has been placed by CI.

## Setup (Windows)

1. Install Python 3.10+.
2. Download this branch and open PowerShell in the project folder.
3. Install dependencies: `pip install -r requirements.txt`.
4. Set Demo-only credentials:
   ```powershell
   $env:BINANCE_DEMO_API_KEY="your_demo_key"
   $env:BINANCE_DEMO_API_SECRET="your_demo_secret"
   python bot.py
   ```
5. Enable Hedge Mode in Binance Futures Demo. Do not enable withdrawals on the API key.

## Configuration

- `step_pct`: 0.01 through 100.
- `level0_amount_usdt`: initial level 0 amount.
- `level_amounts`: exactly 40 independent per-order notionals named +1..+20 and -1..-20. These USDT values are order notional, not isolated margin; leverage changes the required margin.
- `max_total_exposure_usdt`: maximum open notional tracked by the bot.
- `global_take_profit_usdt` and `global_stop_loss_usdt`: shared unrealized-PnL thresholds.
- `leverage`: limited to 1x–5x in this Demo implementation.
- The exchange's current minimum notional/quantity filters are checked before entries. The bot never silently increases an amount.

## Android

The Kivy interface includes API connection checks, Start/Stop controls, logs, and a scrollable editor for all 40 level amounts plus grid step, level 0, exposure cap, global TP and SL. The app stores its config and state in its private app data directory. It is not an Android foreground trading service; Android may suspend or terminate it, so use a supervised PC/VPS for continuous operation and always check Demo positions after an unexpected app shutdown.

## Testing

GitHub Actions runs `python -m unittest discover -s tests -v`. These tests validate local state-machine behavior only. Before any live-money consideration, complete supervised Demo testing for signal scans, fills, partial fills, TP, global exits, disconnections, restart recovery and exchange filters. No strategy guarantees profit; Futures can lose the full margin and may be liquidated.

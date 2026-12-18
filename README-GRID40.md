# BTC Grid 40 — experimental Android DEMO variant

Branch: `feature/btc-40-grid-v2`. New code in `android-app/app/src/main/java/com/smartgrid/futures/Grid40*.kt`.
Only `https://demo-fapi.binance.com`, with BTCUSDT. The existing V1 files remain preserved.

## Requested behavior / current implementation
- Grid anchor 0, positive levels +1..+20 buy LONG, negative levels -1..-20 sell SHORT, 40 editable USDT amounts. Configured 0.01%..100% step. Defaults: 0.2%, $6 per level, two entries allowed per level.
- Scan latest closed 4h/30m/5m candles using the sign of 3-candle returns; only start if directions agree.
- LONG at positive levels; SHORT at negative levels. Each open leg closes when moving +2 cells for LONG / -2 cells for SHORT, or on retrace to cell after excursion. Two openings per cell maximum, per app run.
- Manual button close all BTCUSDT Demo positions; optional combined PnL thresholds (unrealized only, **not net fees**). Stop/pause keep positions open.
- Simulation mode is default and sends no trading orders. DEMO API mode trades on demo-fapi.binance.com only. Price scan uses same Demo endpoint.
- Handles only simple single BTCUSDT Hedge Mode account and requires no previous positions/open orders. Stored state is in-memory, so **do not restart Demo mode with positions open**; review Binance after interruptions.

## Important current limitations
1. **Not a verified executable build** until Android GitHub Actions succeeds. This is an experimental implementation that requires additional checks before Demo orders.
2. User's phrase 'two loops' interpreted as maximum **two orders per grid level**, rather than two complete long/short cycles. This may need adjustment.
3. Android 15+ limits dataSync foreground services to six hours per 24-hour period. The app cannot guarantee continuous 24/7 operation or automatically resume trades after an Android force-stop.
4. This version does not reconcile orders after ambiguous HTTP timeouts, or persist per-order fills across process restarts. The state model is therefore **not robust enough for unattended trading**.
5. Closing a leg may fail if a short entry was not filled or if another trader changes the account. Don't manually trade BTCUSDT in the same Demo account.
6. Demo BTCUSDT may require orders greater than $6 notional. The app fails rather than silently enlarging trades. Determine actual min notional from live Demo exchangeInfo.
7. Combined unrealized P/L excludes realized commissions/funding; a zero or positive target is not guaranteed to be profitable.
8. No stop-loss orders reside at exchange. Phone/network failure can leave open Futures positions. There is no liquidation protection.
9. APK is built as GitHub Actions artifact at `Actions → Build Android APK → run → Artifacts`; never place API keys in GitHub code.
10. Do not use live account keys. Futures trading is high risk; paper test and verify all resulting positions independently.

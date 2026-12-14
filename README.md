# SmartGrid Futures 7 — Binance Futures Demo

Indicator-free BTCUSDT grid/reversal bot. The endpoint is hard-coded to Binance USD-M Futures Demo: https://demo-fapi.binance.com. It cannot send orders to the live Futures endpoint.

## Strategy
- At level 0, open LONG 5 USDT and SHORT 5 USDT.
- Default spacing: 0.1% per point (editable in config.json).
- First upward excursion: add LONG at +1 and +2. First downward excursion: add SHORT at -1 and -2.
- After reaching +3, wait for reversal through 0, add SHORT, add another SHORT at -1, and close all positions on return to +2. The down-first path mirrors this.
- Close all positions if unrealized PnL reaches the configured cycle-loss brake.
- No indicators and no exchange-side SL/TP orders.

This is a mechanical interpretation of the described examples, not a claim of positive expectancy. Fees, funding, slippage, liquidation and repeated oscillations can cause losses.

## Minimum order size warning
Binance announced a 50 USDT minimum notional for BTCUSDT USDⓈ-M perpetual orders effective 14 April 2026. The Demo environment can have its own live exchange filters; this bot reads the Demo exchangeInfo at startup and refuses to submit an order if the configured 5 USDT is below the current minimum. If it refuses, do not assume a 5 USDT BTCUSDT order is possible; check the live Demo filter and adjust order_usdt only if you explicitly accept the larger order size. See the official Binance notice: https://www.binance.com/en-AE/support/announcement/detail/10999fd17dc045de801c0c78ab29e6fc

## Requirements
- Python 3.10+
- Binance USD-M Futures Demo API key/secret
- Hedge Mode enabled in the Demo Futures account
- API key with Futures trading permission only; never enable withdrawals.

## Run on a PC
Install Python, then run:
pip install -r requirements.txt

Windows PowerShell:
$env:BINANCE_DEMO_API_KEY="your_demo_key"
$env:BINANCE_DEMO_API_SECRET="your_demo_secret"
python bot.py

macOS/Linux:
export BINANCE_DEMO_API_KEY="your_demo_key"
export BINANCE_DEMO_API_SECRET="your_demo_secret"
python bot.py

Edit config.json to change spacing, order size, leverage, polling interval, order cap and cycle loss brake. Press Ctrl+C to stop; the bot attempts to close its demo positions.

## GitHub
GitHub Actions runs unit tests only. It is not a persistent 24/7 trading server; the workflow does not connect to Binance or place orders. Run the process on a PC/VPS you control. Test only on Demo and verify order fills, fees and funding. A loss brake is not a guaranteed execution price.


## Android APK (Demo)
The Android app is a Kivy interface for entering the Demo API credentials, checking the connection, and starting/stopping the existing BTCUSDT bot. It stores the API Key in the app's private data directory; the API Secret is not saved and must be entered again after reopening the app. The bot runs only while the app process remains active; this build is not a guaranteed background/24-hour service.

To build: open GitHub Actions → **Build Android APK** → **Run workflow**. When the run completes successfully, open the run's Artifacts section and download **SmartGrid-Futures-7-Demo-APK**. This is a debug APK for testing, not a Play Store release.

Safety: use only Binance Futures Demo credentials with Futures trading permission. Never enable withdrawals. The app targets the hard-coded Demo API host and must not be used with live credentials.

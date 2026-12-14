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

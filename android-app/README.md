> **LEGACY / ARCHIVED — DO NOT INSTALL FOR THE CURRENT DUAL GRID V2 PROJECT.**
> This folder is an older, separate Kotlin prototype with different trading rules (including a two-sided level-0 entry). It is not the current 40-level, one-direction-at-level-0 implementation and is not built by the active `build-apk.yml` workflow. Use the root project and the APK artifact from **Build Android APK** only after that workflow succeeds and the Demo tests are completed.

# Smart Grid Futures Demo Android

Android app for Binance USD-M Futures **Demo only**. The API endpoint is hard-coded to `https://demo-fapi.binance.com`; there is no live endpoint or live-account switch.

## Current controls
- User-selectable USD-M Futures symbol (for example BTCUSDT, ETHUSDT, SOLUSDT); the symbol must exist and be trading on Demo.
- Configurable order notional in USDT, leverage 1–5x, and grid step as a percentage.
- API key and secret are stored locally using Android EncryptedSharedPreferences. The secret field is masked. Configuration is saved automatically after edits.
- No automatic-background-run setting. The bot loop runs only while the app process remains alive; Android may stop it. Do not leave open positions unattended.
- Hedge Mode is required. The app refuses to start if the selected symbol already has open positions.

## Agreed directional cycle logic in this revision
- At the starting price (level 0), open one LONG and one SHORT.
- If price reaches +1 grid step, add one LONG.
- If price reaches -1 grid step, add one SHORT.
- If price reaches +2 or -2 grid steps, close all positions for the selected symbol and immediately start a fresh cycle.
- If price first reaches +1 and then returns to level 0, close all positions and start a fresh cycle. The same applies symmetrically after -1.
- No fixed 15 USDT cycle-loss setting and no exchange-side per-order SL/TP.

## Important limitations
- This revision has not yet completed an end-to-end Binance Demo execution test. A successful Android build alone does not prove order placement, fee handling, fills, or close behavior.
- Closing positions is based on the selected symbol's account position data. Do not manually trade the same symbol while the bot is running; the close operation can close all positions for that symbol, not just positions opened by this app.
- Market orders can incur fees, slippage, and losses. Closing at a price level does not guarantee a profitable cycle.
- This build does not implement a separate range/sideways market-making mode. It implements the agreed directional +1/-1 and exit-at-2-or-retrace-to-zero rules only.
- If the app is killed, the loop stops and positions may remain open. Check Binance Demo manually after stopping or reopening the app.

## API key safety
Create credentials for Binance Futures Demo only. Do not paste the secret into chat, do not enable withdrawals, and never reuse live-account credentials. If encrypted storage cannot initialize, the app exits without accepting credentials.

# Smart Grid Futures Demo Android

Native Android app for BTCUSDT on Binance USD-M Futures Demo only. The API base URL is hard-coded to `https://demo-fapi.binance.com`; there is no live endpoint selector.

## Build
Open this folder in Android Studio with JDK 17, or use the repository GitHub Actions workflow. The debug APK is uploaded as the `SmartGrid-Futures-Demo-APK` artifact when the workflow succeeds.

## Implemented in this revision
- Demo API connection check and encrypted local credential storage (fails closed if encrypted storage cannot initialize).
- BTCUSDT only; Hedge Mode required; leverage limited to 1–5x.
- Configurable USDT order size, grid spacing, and cycle loss limit.
- Initial LONG and SHORT, directional grid adds, reversal logic, cycle close/restart, and loss brake.
- Exchange quantity/minimum-notional checks; bot does not silently increase order size.
- Close-all action and runtime error handling.

## Important limitations before use
This is an initial Android port and has **not yet been verified by a successful Android build or end-to-end Demo execution**. Do not use it with funds or treat it as production-ready. The bot loop currently runs while the app process is alive and the screen is kept awake; Android may still terminate the process. Do not leave positions unattended. The user must manually verify that Demo Hedge Mode is enabled, test all grid/reversal paths, check actual exchange minimums/fees/slippage, and confirm that stop/close-all works. A cycle loss limit is not a guaranteed maximum loss because market orders, network failures, and gaps can cause slippage or prevent timely closing.

## API key safety
Create API credentials for Binance Futures Demo only. Do not paste the secret into chat, do not enable withdrawals, and do not reuse live account credentials. Credentials are stored using Android EncryptedSharedPreferences; if encryption setup fails, saving is not allowed.

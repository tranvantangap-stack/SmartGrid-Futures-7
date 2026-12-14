# Smart Grid Futures Demo Android

Android Studio project. The endpoint is hard-coded to Binance USD-M Futures Demo (`https://demo-fapi.binance.com`).

## Build
Open this folder in Android Studio (JDK 17), then run:
`gradle :app:assembleDebug`

GitHub Actions builds a debug APK and uploads it as an artifact.

## Current safety status
This first APK build is a connection/configuration shell only. The Start button does NOT submit orders. It must not be described or used as an active trading bot until the grid engine, Hedge Mode checks, exchange filters, order sizing, cycle-loss brake, and close-all flow are implemented and tested on Demo.

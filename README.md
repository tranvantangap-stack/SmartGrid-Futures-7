# SmartGrid Futures 7 — Binance USD-M Futures Demo

Indicator-free BTCUSDT grid/reversal bot. The API endpoint is hard-coded to Binance Futures Demo (`https://demo-fapi.binance.com`); the program has no live trading endpoint option.

## Strategy implemented

- Start a cycle at price level 0 and open LONG + SHORT.
- Default grid spacing is 0.1% of the cycle anchor per point. Change `step_pct` in `config.json`.
- On the first move upward, add LONG at +1 and +2. If price reaches +3, close all positions and start a fresh cycle.
- If price reaches +2 and then reverses through 0, add SHORT at 0 and another SHORT at -1. When price returns to +2, close all positions and start a fresh cycle.
- The first move downward is mirrored: add SHORT at -1/-2; at -3 close the cycle; if it first reaches -2 and reverses through 0, add LONG at 0 and +1, then close all on return to -2.
- If total unrealized PnL reaches `max_cycle_loss_usdt`, close positions and STOP for manual review. The bot does not automatically restart after this loss brake.
- No RSI, MACD, EMA, or other technical indicators. No exchange-side SL/TP orders.

This is a literal, mechanical interpretation of the examples. It is not a prediction model and does not establish a win probability. Fees, funding, spread, slippage, liquidation and fast price gaps can cause losses.

## Important: BTCUSDT minimum order size

Binance announced that the minimum notional for BTCUSDT USDⓈ-M perpetual orders changed to **50 USDT** effective 14 April 2026. The default order size in this project is 50 USDT per order. You can change it in `config.json`; the bot checks the Demo exchange minimum before every order. The bot reads the Demo Futures `exchangeInfo` filter and blocks orders below the Demo minimum; it will not silently increase the requested size. Leverage changes required margin, not the order's notional value.

Official Binance notice: https://www.binance.com/en-AU/support/announcement/detail/10999fd17dc045de801c0c78ab29e6fc
Official Futures filter documentation: https://developers.binance.me/en/docs/products/derivatives-trading-usds-futures/common-definition

## Requirements

- Python 3.10+
- Binance USD-M Futures Demo API key and secret
- Hedge Mode enabled in Demo Futures
- API key with Futures trading permission only. Never enable withdrawals.

## Run on a Windows PC

1. Download this repository and extract it.
2. Install Python 3.10 or newer.
3. Open PowerShell in the project folder.
4. Install dependencies:
   `pip install -r requirements.txt`
5. Set your Demo credentials in the current PowerShell window (do not paste them into GitHub files):
   ```powershell
   $env:BINANCE_DEMO_API_KEY="your_demo_key"
   $env:BINANCE_DEMO_API_SECRET="your_demo_secret"
   python bot.py
   ```
6. Stop with Ctrl+C. The program attempts to close all BTCUSDT positions it can see in the Demo account.

macOS/Linux:
```bash
export BINANCE_DEMO_API_KEY="your_demo_key"
export BINANCE_DEMO_API_SECRET="your_demo_secret"
python bot.py
```

Edit `config.json` to change spacing, notional per order (default 50 USDT per order), leverage, polling interval, maximum entries per cycle and the cycle-loss brake. For example, set `"order_usdt": "100"` to use 100 USDT per order. Demo leverage is capped at 5x in this version.

## Safety and limitations

- Use Demo credentials only. The code uses `demo-fapi.binance.com` and never the live Futures host.
- At startup, the bot refuses to run if it finds existing BTCUSDT positions. Close those positions manually first.
- The bot requires Hedge Mode because it holds LONG and SHORT simultaneously.
- The default is 50 USDT per order. If you lower it below the Demo minimum, the bot stops before placing the initial orders. The value is editable in `config.json`; the bot never silently increases it.
- The cycle-loss brake is based on unrealized PnL and cannot guarantee a particular exit price.
- A network interruption during a market order can still require manual reconciliation. Check the Demo positions and order history after any unexpected stop.
- GitHub Actions runs offline unit tests only. It is not a 24/7 trading server and does not submit orders. To trade continuously, run the bot on a PC or VPS that stays on.

## GitHub Actions

Pushes and pull requests run the test suite. A successful test run verifies the local state-machine tests only; it does not prove profitability, validate your API permissions or place a Demo order.

## Chạy trực tiếp trên điện thoại Android (Termux)

Cách nhanh nhất hiện tại là chạy chính bot Python trên Android bằng Termux. Đây **chưa phải APK**; bot chạy trong cửa sổ Termux và điện thoại phải có mạng, không bị Android đóng ứng dụng nền.

1. Cài **Termux từ F-Droid hoặc trang GitHub chính thức** (không dùng bản Play Store cũ): https://f-droid.org/packages/com.termux/ hoặc https://github.com/termux/termux-app/releases
2. Mở Termux và chạy lần lượt:
   ```sh
   pkg update -y && pkg upgrade -y
   pkg install python git -y
   git clone https://github.com/tranvantangap-stack/SmartGrid-Futures-7.git
   cd SmartGrid-Futures-7
   pip install -r requirements.txt
   chmod +x run_android.sh
   ```
3. Trước khi chạy, kiểm tra tài khoản Binance Futures **Demo** đã bật Hedge Mode, không còn vị thế BTCUSDT đang mở, và API key chỉ có quyền Futures trading (tắt quyền rút tiền).
4. Chạy:
   ```sh
   ./run_android.sh
   ```
   Nhập Demo API Key và Secret khi được hỏi. Secret sẽ không hiện trên màn hình và launcher không ghi khóa vào file. Không gửi khóa cho bất kỳ ai.
5. Để bot tiếp tục chạy khi màn hình tắt, mở một phiên Termux khác và chạy `termux-wake-lock` (cài thêm Termux:API nếu lệnh chưa có). Tắt tối ưu pin cho Termux trong cài đặt Android. Để dừng bot, quay lại cửa sổ đang chạy và nhấn Ctrl+C; sau đó kiểm tra vị thế Demo trên Binance.

**Quan trọng:** Termux có thể bị Android hoặc hệ thống tiết kiệm pin dừng; đây không phải máy chủ 24/7. Ban đầu hãy chạy Demo dưới sự giám sát và xác nhận vị thế trên Binance. Bot tự gọi đóng vị thế khi dừng bình thường, nhưng mất mạng hoặc Android buộc dừng đột ngột có thể khiến vị thế còn mở. Không chạy bản Live.

## Android APK

If the separate **Build Android APK** workflow is present in the Actions tab, it builds the app interface. The Python bot in this repository is a PC/VPS process; a successful APK build does not mean this Python bot is embedded in or running inside that APK.

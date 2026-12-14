#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
echo "SMARTGRID FUTURES 7 - BINANCE FUTURES DEMO ONLY"
echo "Chi su dung API key/secret cua tai khoan DEMO."
read -r -p "Nhap Demo API Key: " BINANCE_DEMO_API_KEY
read -r -s -p "Nhap Demo API Secret: " BINANCE_DEMO_API_SECRET
echo
export BINANCE_DEMO_API_KEY BINANCE_DEMO_API_SECRET
python bot.py

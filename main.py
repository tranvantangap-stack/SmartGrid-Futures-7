import json
import logging
import os
import queue
import threading
import time
from pathlib import Path

from kivy.app import App
from kivy.clock import Clock
from kivy.lang import Builder
from kivy.uix.boxlayout import BoxLayout
from kivy.uix.label import Label
from kivy.uix.textinput import TextInput
from kivy.uix.button import Button
from kivy.uix.scrollview import ScrollView
from kivy.uix.gridlayout import GridLayout
from kivy.uix.popup import Popup
from kivy.metrics import dp

import grid_engine as trading_bot

KV = """
<Root>:
    orientation: "vertical"
    padding: "12dp"
    spacing: "8dp"
    Label:
        text: "[b]SMARTGRID FUTURES 7 — DEMO[/b]\\nBTCUSDT • Binance Futures Demo only"
        markup: True
        size_hint_y: None
        height: "54dp"
        halign: "center"
        valign: "middle"
        text_size: self.size
    Label:
        text: "API Key (được lưu trên điện thoại; hiển thị để bạn kiểm tra)"
        size_hint_y: None
        height: "24dp"
        halign: "left"
        text_size: self.size
    TextInput:
        id: api_key
        multiline: False
        size_hint_y: None
        height: "44dp"
        hint_text: "Dán Binance Demo API Key"
    Label:
        text: "API Secret (chỉ giữ trong bộ nhớ khi ứng dụng đang mở)"
        size_hint_y: None
        height: "24dp"
        halign: "left"
        text_size: self.size
    TextInput:
        id: api_secret
        multiline: False
        password: True
        size_hint_y: None
        height: "44dp"
        hint_text: "Dán Binance Demo API Secret"
    Label:
        text: "Mặc định 50 USDT/lệnh. Bot sẽ từ chối mức vốn thấp hơn mức tối thiểu sàn, không tự tăng."
        size_hint_y: None
        height: "48dp"
        text_size: self.width, None
        halign: "left"
        valign: "middle"
    BoxLayout:
        size_hint_y: None
        height: "46dp"
        spacing: "8dp"
        Button:
            text: "LƯU API KEY"
            on_release: app.save_key()
        Button:
            text: "KIỂM TRA API"
            on_release: app.check_api()
    Button:
        text: "CẤU HÌNH 40 MỨC LƯỚI"
        size_hint_y: None
        height: "46dp"
        on_release: app.show_grid_config()
    BoxLayout:
        size_hint_y: None
        height: "46dp"
        spacing: "8dp"
        Button:
            text: "CHẠY BOT DEMO"
            on_release: app.start_bot()
        Button:
            text: "DỪNG BOT"
            on_release: app.stop_bot()
    Label:
        id: status
        text: "Trạng thái: chưa kết nối"
        size_hint_y: None
        height: "30dp"
        halign: "left"
        text_size: self.size
    Label:
        id: metrics
        text: "BTCUSDT: -- | PnL chu kỳ ước tính: -- USDT"
        size_hint_y: None
        height: "30dp"
        halign: "left"
        text_size: self.size
    Label:
        text: "Nhật ký hoạt động"
        size_hint_y: None
        height: "24dp"
        halign: "left"
        text_size: self.size
    ScrollView:
        do_scroll_x: False
        Label:
            id: logs
            text: "Chỉ sử dụng API Demo. Không bật quyền rút tiền.\\n"
            size_hint_y: None
            height: self.texture_size[1] + dp(16)
            text_size: self.width, None
            halign: "left"
            valign: "top"
Root:
"""

class Root(BoxLayout):
    pass

class QueueLogHandler(logging.Handler):
    def __init__(self, target):
        super().__init__()
        self.target = target
    def emit(self, record):
        try:
            self.target.put(self.format(record))
        except Exception:
            pass

class SmartGridApp(App):
    def build(self):
        self.title = "SmartGrid Futures 7 Demo"
        self.log_queue = queue.Queue()
        self.worker = None
        self.test_worker = None
        self.root_widget = Builder.load_string(KV)
        self.key_path = Path(self.user_data_dir) / "api_key.json"
        self.config_path = Path(self.user_data_dir) / "config.json"
        self.state_path = Path(self.user_data_dir) / "grid_state.json"
        if not self.config_path.exists():
            self.config_path.write_text(json.dumps(trading_bot.default_config(), indent=2), encoding="utf-8")
        self.load_key()
        self.log_handler = QueueLogHandler(self.log_queue)
        self.log_handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s: %(message)s", "%H:%M:%S"))
        logging.getLogger().addHandler(self.log_handler)
        logging.getLogger().setLevel(logging.INFO)
        Clock.schedule_interval(self.flush_logs, 0.4)
        return self.root_widget

    def load_key(self):
        try:
            if self.key_path.exists():
                saved = json.loads(self.key_path.read_text(encoding="utf-8"))
                self.root_widget.ids.api_key.text = saved.get("api_key", "")
        except Exception as exc:
            self.set_status("Không đọc được API Key đã lưu: " + str(exc))

    def save_key(self):
        key = self.root_widget.ids.api_key.text.strip()
        if not key:
            self.set_status("Chưa nhập API Key.")
            return
        self.key_path.parent.mkdir(parents=True, exist_ok=True)
        self.key_path.write_text(json.dumps({"api_key": key}), encoding="utf-8")
        self.set_status("Đã lưu API Key trong vùng dữ liệu riêng của ứng dụng.")

    def credentials(self):
        key = self.root_widget.ids.api_key.text.strip()
        secret = self.root_widget.ids.api_secret.text.strip()
        if not key or not secret:
            raise ValueError("Vui lòng nhập cả API Key và API Secret.")
        return key, secret

    def set_status(self, message):
        self.root_widget.ids.status.text = "Trạng thái: " + message

    def show_grid_config(self):
        cfg = trading_bot.load_config(str(self.config_path))
        outer = BoxLayout(orientation="vertical", spacing=dp(6), padding=dp(8))
        top = GridLayout(cols=2, size_hint_y=None, row_default_height=dp(38), row_force_default=True)
        top.bind(minimum_height=top.setter("height"))
        fields = {}
        for key, label in [
            ("step_pct", "Bước lưới (%)"),
            ("level0_amount_usdt", "Vốn mốc 0 (USDT)"),
            ("max_total_exposure_usdt", "Tổng vốn tối đa (USDT)"),
            ("global_take_profit_usdt", "Chốt lời tổng (USDT)"),
            ("global_stop_loss_usdt", "Cắt lỗ tổng (USDT)"),
        ]:
            top.add_widget(Label(text=label, size_hint_y=None, height=dp(38)))
            field = TextInput(text=str(cfg[key]), multiline=False, size_hint_y=None, height=dp(38))
            fields[key] = field
            top.add_widget(field)
        outer.add_widget(top)
        scroll = ScrollView(do_scroll_x=False)
        grid = GridLayout(cols=4, spacing=dp(4), size_hint_y=None, row_default_height=dp(36), row_force_default=True)
        grid.bind(minimum_height=grid.setter("height"))
        for heading in ("LONG mức", "USDT/lệnh", "SHORT mức", "USDT/lệnh"):
            grid.add_widget(Label(text=heading, size_hint_y=None, height=dp(36)))
        amount_fields = {}
        for i in range(1, 21):
            for key in (f"+{i}", f"-{i}"):
                grid.add_widget(Label(text=key, size_hint_y=None, height=dp(36)))
                field = TextInput(text=str(cfg["level_amounts"][key]), multiline=False, input_filter="float",
                                  size_hint_y=None, height=dp(36))
                amount_fields[key] = field
                grid.add_widget(field)
        scroll.add_widget(grid)
        outer.add_widget(scroll)
        actions = BoxLayout(size_hint_y=None, height=dp(44), spacing=dp(8))
        popup = Popup(title="Cấu hình Dual Grid — Demo", content=outer, size_hint=(0.96, 0.94), auto_dismiss=False)
        def save_config(_button):
            try:
                for key, field in fields.items():
                    cfg[key] = field.text.strip()
                cfg["level_amounts"] = {key: field.text.strip() for key, field in amount_fields.items()}
                cfg["state_file"] = str(self.state_path)
                tmp_path = self.config_path.with_suffix(".validate.json")
                tmp_path.write_text(json.dumps(cfg), encoding="utf-8")
                trading_bot.load_config(str(tmp_path))
                tmp_path.unlink(missing_ok=True)
                self.config_path.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
                self.set_status("Đã lưu cấu hình 40 mức lưới.")
                popup.dismiss()
            except Exception as exc:
                self.set_status("Cấu hình không hợp lệ: " + str(exc))
        save_button = Button(text="LƯU CẤU HÌNH")
        save_button.bind(on_release=save_config)
        close_button = Button(text="ĐÓNG")
        close_button.bind(on_release=lambda *_: popup.dismiss())
        actions.add_widget(save_button)
        actions.add_widget(close_button)
        outer.add_widget(actions)
        popup.open()

    def check_api(self):
        if self.test_worker and self.test_worker.is_alive():
            self.set_status("Đang kiểm tra, vui lòng đợi.")
            return
        try:
            key, secret = self.credentials()
        except Exception as exc:
            self.set_status(str(exc))
            return
        self.save_key()
        self.set_status("Đang kiểm tra kết nối Demo...")
        def task():
            try:
                api = trading_bot.BinanceDemo(key, secret)
                api.sync_time()
                api.ensure_hedge()
                price = api.price()
                Clock.schedule_once(lambda _dt: self.set_status("KẾT NỐI DEMO THÀNH CÔNG • BTCUSDT " + str(price)), 0)
            except Exception as exc:
                msg = str(exc)
                Clock.schedule_once(lambda _dt, m=msg: self.set_status("Lỗi kết nối: " + m), 0)
        self.test_worker = threading.Thread(target=task, daemon=True)
        self.test_worker.start()

    def start_bot(self):
        if self.worker and self.worker.is_alive():
            self.set_status("Bot đang chạy.")
            return
        try:
            key, secret = self.credentials()
            self.save_key()
        except Exception as exc:
            self.set_status(str(exc))
            return
        self.root_widget.ids.api_secret.text = ""
        self.set_status("Đang khởi động bot Futures Demo...")
        def task():
            try:
                trading_bot.STOP = False
                cfg_path = self.config_path
                cfg = trading_bot.load_config(str(cfg_path))
                cfg["state_file"] = str(self.state_path)
                os.environ["BINANCE_DEMO_API_KEY"] = key
                os.environ["BINANCE_DEMO_API_SECRET"] = secret
                Clock.schedule_once(lambda _dt: self.set_status("BOT ĐANG CHẠY • chỉ Futures Demo"), 0)
                api = trading_bot.BinanceDemo(key, secret)
                trading_bot.DualGridBot(api, cfg).run()
                Clock.schedule_once(lambda _dt: self.set_status("BOT ĐÃ DỪNG • kiểm tra vị thế Demo"), 0)
            except Exception as exc:
                msg = str(exc)
                Clock.schedule_once(lambda _dt, m=msg: self.set_status("Bot dừng do lỗi: " + m), 0)
            finally:
                os.environ.pop("BINANCE_DEMO_API_KEY", None)
                os.environ.pop("BINANCE_DEMO_API_SECRET", None)
        self.worker = threading.Thread(target=task, daemon=True)
        self.worker.start()

    def stop_bot(self):
        trading_bot.STOP = True
        self.set_status("Đã gửi yêu cầu dừng; bot sẽ thử đóng vị thế Demo.")

    def flush_logs(self, _dt):
        lines = []
        while True:
            try:
                lines.append(self.log_queue.get_nowait())
            except queue.Empty:
                break
        if lines:
            widget = self.root_widget.ids.logs
            widget.text = (widget.text + "\n".join(lines) + "\n")[-12000:]
            for line in lines:
                if "price=" in line and "cyclePnL_est=" in line:
                    try:
                        price = line.split("price=", 1)[1].split()[0]
                        pnl = line.split("cyclePnL_est=", 1)[1].split()[0]
                        direction = line.split("direction=", 1)[1].split()[0]
                        self.root_widget.ids.metrics.text = (
                            f"BTCUSDT: {price} | PnL chu kỳ ước tính: {pnl} USDT | {direction}"
                        )
                    except (IndexError, ValueError):
                        pass

    def on_stop(self):
        trading_bot.STOP = True

if __name__ == "__main__":
    SmartGridApp().run()

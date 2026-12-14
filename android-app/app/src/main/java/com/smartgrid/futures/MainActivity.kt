package com.smartgrid.futures

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import android.content.SharedPreferences
import android.text.Editable
import android.text.TextWatcher
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.net.URLEncoder
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val demoBase = "https://demo-fapi.binance.com"
    private lateinit var prefs: SharedPreferences
    private lateinit var key: EditText
    private lateinit var secret: EditText
    private lateinit var symbol: EditText
    private lateinit var size: EditText
    private lateinit var lev: EditText
    private lateinit var step: EditText
    private lateinit var status: TextView
    private lateinit var log: TextView
    private var connected = false
    private var running = false
    private var botJob: Job? = null
    private var api: DemoApi? = null
    private var engine: GridEngine? = null
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 23, 42)
        try { prefs = securePrefs() } catch (e: Exception) {
            Toast.makeText(this, "Không khởi tạo được lưu trữ mã hóa. Không nhập API.", Toast.LENGTH_LONG).show()
            finish(); return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 18, 22, 24)
            setBackgroundColor(Color.rgb(245, 247, 250))
        }
        root.addView(TextView(this).apply {
            text = "SMART GRID FUTURES"
            textSize = 23f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(15, 23, 42)); setPadding(0, 8, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = "BINANCE USDⓈ-M FUTURES • DEMO ONLY"
            textSize = 11f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(180, 45, 45))
        })
        key = field("Demo API Key").apply { setText(prefs.getString("key", "") ?: "") }
        secret = field("Demo API Secret (được che)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("secret", "") ?: "")
        }
        symbol = field("Coin Futures, ví dụ BTCUSDT").apply { setText(prefs.getString("symbol", "BTCUSDT") ?: "BTCUSDT") }
        size = field("USDT mỗi lệnh (mặc định 50)").apply { setText(prefs.getString("size", "50") ?: "50") }
        lev = field("Đòn bẩy 1–5x").apply { setText(prefs.getString("lev", "1") ?: "1") }
        step = field("Bước giá mỗi cấp (%) ví dụ 0.1").apply { setText(prefs.getString("step", "0.1") ?: "0.1") }
        listOf(key, secret, symbol, size, lev, step).forEach { root.addView(it) }
        status = TextView(this).apply {
            text = "Trạng thái: Chưa kết nối"; textSize = 14f
            setTextColor(Color.DKGRAY); setPadding(0, 12, 0, 8)
        }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "LƯU & KIỂM TRA API DEMO"
            setOnClickListener {
                try { savePrefs(); scope.launch { connectDemo() } }
                catch (e: Exception) { append("Không lưu được: " + (e.message ?: "lỗi")) }
            }
        })
        root.addView(Button(this).apply {
            text = "BẮT ĐẦU BOT DEMO"
            setOnClickListener { startBot() }
        })
        root.addView(Button(this).apply {
            text = "DỪNG BOT & ĐÓNG VỊ THẾ"
            setOnClickListener { stopBot(true) }
        })
        log = TextView(this).apply {
            text = "Nhật ký bot:"; textSize = 12f
            setTextColor(Color.DKGRAY); setPadding(0, 12, 0, 0)
        }
        root.addView(log)
        val scroll = ScrollView(this); scroll.addView(root); setContentView(scroll)
        listOf(key, secret, symbol, size, lev, step).forEach { view ->
            view.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!saving) scope.launch { delay(500); try { savePrefs(false) } catch (_: Exception) {} }
                }
            })
        }
        append("Chỉ kết nối máy chủ Binance Futures Demo: " + demoBase)
        append("Không có chế độ tự chạy nền. Bot chỉ được giám sát khi ứng dụng còn hoạt động.")
        append("Quy tắc: mốc 0 mở LONG + SHORT; +1 thêm LONG; -1 thêm SHORT; chạm +2/-2 đóng tất cả; từ +1/-1 quay về 0 cũng đóng tất cả.")
        append("Tự lưu cấu hình được mã hóa trên điện thoại. Không gửi API Secret cho bất kỳ ai.")
    }

    private fun field(h: String) = EditText(this).apply {
        hint = h; textSize = 14f; isSingleLine = true; setPadding(12, 8, 12, 8)
    }

    private fun securePrefs(): SharedPreferences {
        val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            this, "smartgrid_secure", mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun savePrefs(showMessage: Boolean = true) {
        saving = true
        prefs.edit()
            .putString("key", key.text.toString().trim())
            .putString("secret", secret.text.toString())
            .putString("symbol", symbol.text.toString().trim().uppercase())
            .putString("size", size.text.toString().trim())
            .putString("lev", lev.text.toString().trim())
            .putString("step", step.text.toString().trim())
            .apply()
        saving = false
        if (showMessage) append("Đã lưu cấu hình mã hóa trên điện thoại.")
    }

    private data class Config(
        val symbol: String, val amount: BigDecimal,
        val leverage: Int, val stepPct: BigDecimal
    )

    private fun validate(): Config {
        val sym = symbol.text.toString().trim().uppercase()
        require(Regex("^[A-Z0-9]{5,20}$").matches(sym)) { "Mã coin không hợp lệ, ví dụ BTCUSDT." }
        val amount = BigDecimal(size.text.toString().trim())
        val leverage = lev.text.toString().trim().toInt()
        val spacing = BigDecimal(step.text.toString().trim())
        require(amount > BigDecimal.ZERO) { "Tiền mỗi lệnh phải lớn hơn 0." }
        require(leverage in 1..5) { "Đòn bẩy chỉ cho phép 1–5x." }
        require(spacing > BigDecimal.ZERO && spacing <= BigDecimal("20")) { "Bước giá % phải lớn hơn 0 và không quá 20%." }
        return Config(sym, amount, leverage, spacing)
    }

    private suspend fun connectDemo() {
        val k = key.text.toString().trim()
        val s = secret.text.toString()
        if (k.isBlank() || s.isBlank()) { append("Thiếu API Key/Secret Demo."); return }
        val cfg = try { validate() } catch (e: Exception) { append("Thông số không hợp lệ: " + e.message); return }
        status.text = "Đang kiểm tra API Demo…"
        try {
            val a = DemoApi(k, s, cfg.symbol)
            withContext(Dispatchers.IO) {
                a.checkSymbol()
                a.signed("GET", "/fapi/v2/account")
            }
            api = a; connected = true
            status.text = "Đã kết nối Demo: " + cfg.symbol
            append("API Demo hợp lệ. Chưa đặt lệnh.")
        } catch (e: Exception) {
            connected = false; api = null
            status.text = "Kết nối thất bại"
            append("Lỗi API: " + (e.message ?: "không rõ"))
        }
    }

    private fun startBot() {
        if (running) { append("Bot đang chạy."); return }
        val cfg = try { validate() } catch (e: Exception) {
            append("Thông số không hợp lệ: " + e.message); return
        }
        val a = api
        if (!connected || a == null || a.symbol != cfg.symbol) {
            append("Hãy lưu và kiểm tra API lại sau khi chọn coin."); return
        }
        savePrefs(false)
        running = true
        status.text = "Đang khởi động Demo…"
        botJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { a.prepare(cfg.leverage) }
                val existing = withContext(Dispatchers.IO) { a.positions() }
                require(existing.length() == 0) {
                    "Tài khoản đang có vị thế " + cfg.symbol + ". Hãy đóng/kiểm tra thủ công trước khi chạy."
                }
                val e = GridEngine(a, cfg) { msg -> runOnUiThread { append(msg) } }
                engine = e
                withContext(Dispatchers.IO) { e.start() }
                status.text = "Bot Demo đang chạy: " + cfg.symbol
                while (isActive && running) {
                    withContext(Dispatchers.IO) { e.tick() }
                    delay(1200)
                }
            } catch (e: CancellationException) {
                append("Đã dừng vòng lặp bot.")
            } catch (e: Exception) {
                append("BOT DỪNG: " + (e.message ?: "lỗi"))
                running = false
                status.text = "Bot đã dừng — kiểm tra Demo"
            }
        }
    }

    private fun stopBot(close: Boolean) {
        if (!running) { append("Bot không chạy. Không tự ý đóng vị thế ngoài bot."); return }
        running = false
        botJob?.cancel()
        status.text = "Đã yêu cầu dừng bot"
        if (close) scope.launch {
            try {
                withContext(Dispatchers.IO) { engine?.closeCycle("người dùng yêu cầu dừng") }
                append("Đã gửi yêu cầu đóng các vị thế của chu kỳ bot.")
            } catch (e: Exception) {
                append("Không xác nhận được đóng vị thế: " + (e.message ?: "lỗi") + ". Kiểm tra Demo ngay.")
            }
        }
    }

    private fun append(s: String) {
        if (::log.isInitialized) log.text = (log.text.toString() + "\n• " + s).takeLast(6000)
    }

    override fun onDestroy() {
        running = false
        botJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private class DemoApi(val apiKey: String, secret: String, val symbol: String) {
        private val secretBytes = secret.toByteArray(Charsets.UTF_8)
        private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
        private val base = "https://demo-fapi.binance.com"
        private var qtyStep = BigDecimal("0.001")
        private var minQty = BigDecimal("0.001")
        private var minNotional = BigDecimal.ZERO
        private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

        fun signed(method: String, path: String, params: List<Pair<String, String>> = emptyList()): String {
            val p = params.toMutableList()
            p.add("timestamp" to System.currentTimeMillis().toString())
            p.add("recvWindow" to "10000")
            val q = p.joinToString("&") { enc(it.first) + "=" + enc(it.second) }
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secretBytes, "HmacSHA256"))
            val sig = mac.doFinal(q.toByteArray()).joinToString("") { "%02x".format(it) }
            val req = Request.Builder().url("$base$path?$q&signature=$sig")
                .header("X-MBX-APIKEY", apiKey)
                .method(method, if (method == "GET" || method == "DELETE") null else okhttp3.RequestBody.create(null, ByteArray(0)))
                .build()
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP " + res.code + ": " + body)
                return body
            }
        }

        private fun public(path: String): String {
            val req = Request.Builder().url(base + path).get().build()
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP " + res.code + ": " + body)
                return body
            }
        }

        fun checkSymbol() {
            val info = JSONObject(public("/fapi/v1/exchangeInfo"))
            val arr = info.getJSONArray("symbols")
            val found = (0 until arr.length()).map { arr.getJSONObject(it) }
                .firstOrNull { it.optString("symbol") == symbol }
                ?: error("Coin " + symbol + " không có trong Futures Demo.")
            check(found.optString("status") == "TRADING") { symbol + " hiện không ở trạng thái giao dịch." }
        }

        fun prepare(leverage: Int) {
            val info = JSONObject(public("/fapi/v1/exchangeInfo"))
            val arr = info.getJSONArray("symbols")
            val found = (0 until arr.length()).map { arr.getJSONObject(it) }
                .firstOrNull { it.optString("symbol") == symbol }
                ?: error("Không tìm thấy " + symbol)
            val filters = found.getJSONArray("filters")
            for (i in 0 until filters.length()) {
                val f = filters.getJSONObject(i)
                when (f.optString("filterType")) {
                    "MARKET_LOT_SIZE" -> {
                        qtyStep = BigDecimal(f.getString("stepSize"))
                        minQty = BigDecimal(f.getString("minQty"))
                    }
                    "LOT_SIZE" -> if (qtyStep == BigDecimal("0.001")) {
                        qtyStep = BigDecimal(f.getString("stepSize"))
                        minQty = BigDecimal(f.getString("minQty"))
                    }
                    "MIN_NOTIONAL" -> minNotional = BigDecimal(f.optString("notional", "0"))
                    "NOTIONAL" -> minNotional = minNotional.max(BigDecimal(f.optString("minNotional", "0")))
                }
            }
            val mode = JSONObject(signed("GET", "/fapi/v1/positionSide/dual"))
            check(mode.optBoolean("dualSidePosition")) {
                "Tài khoản chưa bật Hedge Mode trên Futures Demo."
            }
            signed("POST", "/fapi/v1/leverage", listOf("symbol" to symbol, "leverage" to leverage.toString()))
        }

        fun price(): BigDecimal =
            BigDecimal(JSONObject(public("/fapi/v1/ticker/price?symbol=" + symbol)).getString("price"))

        fun positions(): JSONArray {
            val all = JSONArray(signed("GET", "/fapi/v2/positionRisk", listOf("symbol" to symbol)))
            val active = JSONArray()
            for (i in 0 until all.length()) {
                val p = all.getJSONObject(i)
                if (p.optString("symbol") == symbol &&
                    BigDecimal(p.optString("positionAmt", "0")).compareTo(BigDecimal.ZERO) != 0
                ) active.put(p)
            }
            return active
        }

        fun pnl(): BigDecimal {
            val ps = positions()
            var total = BigDecimal.ZERO
            for (i in 0 until ps.length()) total = total.add(BigDecimal(ps.getJSONObject(i).optString("unRealizedProfit", "0")))
            return total
        }

        fun order(side: String, posSide: String, notional: BigDecimal, price: BigDecimal, tag: String) {
            check(notional >= minNotional) {
                "Lệnh " + notional + " USDT thấp hơn mức tối thiểu sàn " + minNotional + "; bot không tự tăng vốn."
            }
            val qty = notional.divide(price, 16, RoundingMode.DOWN)
                .divide(qtyStep, 0, RoundingMode.DOWN).multiply(qtyStep)
            check(qty >= minQty) { "Khối lượng tính ra thấp hơn minQty của sàn." }
            signed("POST", "/fapi/v1/order", listOf(
                "symbol" to symbol, "side" to side, "positionSide" to posSide,
                "type" to "MARKET", "quantity" to qty.stripTrailingZeros().toPlainString(),
                "newClientOrderId" to ("sg" + tag + UUID.randomUUID().toString().replace("-", "").take(18))
            ))
        }

        fun closeAll() {
            val ps = positions()
            for (i in 0 until ps.length()) {
                val p = ps.getJSONObject(i)
                val amt = BigDecimal(p.getString("positionAmt"))
                if (amt.compareTo(BigDecimal.ZERO) == 0) continue
                val side = if (amt > BigDecimal.ZERO) "SELL" else "BUY"
                signed("POST", "/fapi/v1/order", listOf(
                    "symbol" to symbol, "side" to side, "positionSide" to p.getString("positionSide"),
                    "type" to "MARKET", "quantity" to amt.abs().stripTrailingZeros().toPlainString(),
                    "newClientOrderId" to ("sgclose" + UUID.randomUUID().toString().replace("-", "").take(16))
                ))
            }
            check(positions().length() == 0) { "Vẫn còn vị thế sau lệnh đóng; kiểm tra Demo." }
        }
    }

    private class GridEngine(
        private val api: DemoApi, private val cfg: Config, private val say: (String) -> Unit
    ) {
        private var anchor = BigDecimal.ZERO
        private var direction = 0
        private var added = false
        private var closed = false

        fun start() {
            anchor = api.price()
            direction = 0
            added = false
            closed = false
            say("Chu kỳ mới " + cfg.symbol + ". Giá mốc: " + anchor + ". Mở LONG + SHORT.")
            api.order("BUY", "LONG", cfg.amount, anchor, "L0")
            try {
                api.order("SELL", "SHORT", cfg.amount, anchor, "S0")
            } catch (e: Exception) {
                api.closeAll()
                throw e
            }
        }

        private fun level(price: BigDecimal): Int {
            val pct = price.divide(anchor, 12, RoundingMode.HALF_UP)
                .subtract(BigDecimal.ONE).multiply(BigDecimal("100"))
            val rounding = if (pct.signum() < 0) RoundingMode.CEILING else RoundingMode.FLOOR
            return pct.divide(cfg.stepPct, 0, rounding).toInt()
        }

        fun closeCycle(reason: String) {
            if (closed) return
            closed = true
            say("Đóng chu kỳ: " + reason + ". Đang đóng tất cả vị thế " + cfg.symbol + ".")
            api.closeAll()
        }

        fun tick() {
            val p = api.price()
            val lv = level(p)
            val pnl = api.pnl()
            say(cfg.symbol + " " + p + " | cấp " + lv + " | PnL chưa thực hiện " + pnl + " USDT")

            if (lv >= 2) {
                closeCycle("chạm +2 cấp; chốt/thoát toàn bộ")
                start()
                return
            }
            if (lv <= -2) {
                closeCycle("chạm -2 cấp; chốt/thoát toàn bộ")
                start()
                return
            }

            if (direction == 0) {
                if (lv >= 1) {
                    direction = 1
                    api.order("BUY", "LONG", cfg.amount, p, "Lp1")
                    added = true
                    say("Giá tăng đến +1: đã thêm LONG.")
                } else if (lv <= -1) {
                    direction = -1
                    api.order("SELL", "SHORT", cfg.amount, p, "Sm1")
                    added = true
                    say("Giá giảm đến -1: đã thêm SHORT.")
                }
            } else if (direction == 1 && lv <= 0 && added) {
                closeCycle("đã lên +1 rồi quay về mốc 0")
                start()
            } else if (direction == -1 && lv >= 0 && added) {
                closeCycle("đã xuống -1 rồi quay về mốc 0")
                start()
            }
        }
    }
}

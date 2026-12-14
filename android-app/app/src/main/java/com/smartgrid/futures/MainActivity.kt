package com.smartgrid.futures

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import android.content.SharedPreferences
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
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val base = "https://demo-fapi.binance.com"
    private val symbol = "BTCUSDT"
    private lateinit var key: EditText
    private lateinit var secret: EditText
    private lateinit var size: EditText
    private lateinit var lev: EditText
    private lateinit var loss: EditText
    private lateinit var step: EditText
    private lateinit var status: TextView
    private lateinit var log: TextView
    private var connected = false
    private var running = false
    private var botJob: Job? = null
    private var api: DemoApi? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 23, 42)
        val prefs = try { securePrefs() } catch (e: Exception) {
            Toast.makeText(this, "Không thể khởi tạo lưu trữ mã hóa. Hãy cập nhật Android và thử lại.", Toast.LENGTH_LONG).show()
            null
        }
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(22,22,22,22); setBackgroundColor(Color.rgb(245,247,250)) }
        root.addView(TextView(this).apply { text="SMART GRID FUTURES"; textSize=23f; gravity=Gravity.CENTER; setTextColor(Color.rgb(15,23,42)); setPadding(0,8,0,8) })
        root.addView(TextView(this).apply { text="BINANCE USDⓈ-M FUTURES • DEMO ONLY • BTCUSDT"; textSize=11f; gravity=Gravity.CENTER; setTextColor(Color.rgb(180,45,45)) })
        key=field("Demo API Key").apply { setText(prefs?.getString("key","") ?: "") }
        secret=field("Demo API Secret (được che)").apply { inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setText(prefs?.getString("secret","") ?: "") }
        size=field("USDT mỗi lệnh (mặc định 50)").apply { setText(prefs?.getString("size","50") ?: "50") }
        lev=field("Đòn bẩy 1–5x (mặc định 1)").apply { setText(prefs?.getString("lev","1") ?: "1") }
        loss=field("Giới hạn lỗ chu kỳ USDT (mặc định 15)").apply { setText(prefs?.getString("loss","15") ?: "15") }
        step=field("Khoảng lưới % (mặc định 0.1)").apply { setText(prefs?.getString("step","0.1") ?: "0.1") }
        listOf(key,secret,size,lev,loss,step).forEach { root.addView(it) }
        status=TextView(this).apply { text="Trạng thái: Chưa kết nối"; textSize=14f; setTextColor(Color.DKGRAY); setPadding(0,12,0,8) }
        root.addView(status)
        root.addView(Button(this).apply { text="LƯU & KIỂM TRA API DEMO"; setOnClickListener {
            try { savePrefs(); scope.launch { connectDemo() } } catch(e:Exception) { append("Không lưu được cấu hình: ${e.message}") }
        }})
        root.addView(Button(this).apply { text="BẮT ĐẦU GIAO DỊCH DEMO"; setOnClickListener { startBot() } })
        root.addView(Button(this).apply { text="DỪNG BOT & ĐÓNG VỊ THẾ BOT"; setOnClickListener { stopBot(true) } })
        log=TextView(this).apply { text="Nhật ký bot:"; textSize=12f; setTextColor(Color.DKGRAY); setPadding(0,12,0,0) }
        root.addView(log)
        val scroll=ScrollView(this); scroll.addView(root); setContentView(scroll)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        append("Ứng dụng chỉ gọi máy chủ Binance Futures Demo: $base")
        append("Bot chạy khi ứng dụng đang mở; không đóng ứng dụng hoặc tắt mạng trong khi có vị thế.")
        if(prefs==null) append("LƯU Ý: không thể lưu API an toàn trên thiết bị này; không nhập API cho đến khi sửa được lưu trữ mã hóa.")
    }

    private fun field(h:String)=EditText(this).apply { hint=h; textSize=14f; isSingleLine=true; setPadding(12,8,12,8) }
    private fun securePrefs(): SharedPreferences {
        val mk=MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(this,"smartgrid_secure",mk,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    private fun savePrefs() {
        val p=securePrefs()
        p.edit().putString("key",key.text.toString().trim()).putString("secret",secret.text.toString()).putString("size",size.text.toString()).putString("lev",lev.text.toString()).putString("loss",loss.text.toString()).putString("step",step.text.toString()).apply()
        append("Đã lưu cấu hình bằng vùng lưu trữ mã hóa Android.")
    }
    private fun validate(): Config {
        val amount=BigDecimal(size.text.toString().trim())
        val leverage=lev.text.toString().trim().toInt()
        val maxLoss=BigDecimal(loss.text.toString().trim())
        val spacing=BigDecimal(step.text.toString().trim())
        require(amount>BigDecimal.ZERO) { "Khối lượng phải lớn hơn 0." }
        require(leverage in 1..5) { "Đòn bẩy chỉ cho phép từ 1 đến 5x." }
        require(maxLoss>BigDecimal.ZERO && spacing>BigDecimal.ZERO) { "Mức lỗ và khoảng lưới phải lớn hơn 0." }
        return Config(amount,leverage,maxLoss,spacing)
    }
    private suspend fun connectDemo() {
        val k=key.text.toString().trim(); val s=secret.text.toString()
        if(k.isBlank() || s.isBlank()) { append("Thiếu API Key/Secret."); return }
        status.text="Đang kiểm tra Binance Futures Demo…"
        try {
            val a=DemoApi(k,s)
            withContext(Dispatchers.IO) { a.signed("GET","/fapi/v2/account") }
            api=a; connected=true; status.text="Đã kết nối Binance Futures Demo"
            append("Xác thực API thành công. Chưa đặt lệnh.")
        } catch(e:Exception) { connected=false; api=null; status.text="Kết nối thất bại"; append("Lỗi API: ${e.message}") }
    }
    private fun startBot() {
        if(running) { append("Bot đang chạy."); return }
        val a=api
        if(!connected || a==null) { append("Hãy kiểm tra kết nối Demo trước."); return }
        val cfg=try { validate() } catch(e:Exception) { append("Thông số không hợp lệ: ${e.message}"); return }
        running=true; status.text="Đang khởi động bot Demo…"
        botJob=scope.launch {
            try {
                withContext(Dispatchers.IO) { a.prepare(cfg.leverage) }
                val existing=withContext(Dispatchers.IO) { a.positions() }
                require(existing.length()==0) { "Đang có vị thế BTCUSDT. Hãy đóng thủ công trước khi chạy bot." }
                val engine=GridEngine(a,cfg) { msg -> runOnUiThread { append(msg) } }
                withContext(Dispatchers.IO) { engine.start() }
                status.text="Bot Demo đang chạy"
                while(isActive && running) {
                    withContext(Dispatchers.IO) { engine.tick() }
                    delay(2000)
                }
            } catch(e:CancellationException) {
                append("Đã yêu cầu dừng bot.")
            } catch(e:Exception) {
                append("BOT DỪNG AN TOÀN: ${e.message}")
                running=false; status.text="Bot đã dừng — kiểm tra nhật ký"
                try { withContext(NonCancellable + Dispatchers.IO) { a.closeAll() }; append("Đã gửi lệnh đóng các vị thế BTCUSDT.") }
                catch(closeError:Exception) { append("CẢNH BÁO: không xác nhận được đóng vị thế: ${closeError.message}. Kiểm tra Binance Demo ngay.") }
            }
        }
    }
    private fun stopBot(close:Boolean) {
        if(!running) { append("Bot không chạy."); if(close) scope.launch(Dispatchers.IO) { try { api?.closeAll() } catch(e:Exception) { append("Lỗi đóng vị thế: ${e.message}") } }; return }
        running=false
        botJob?.cancel()
        status.text="Đã gửi yêu cầu dừng"
        if(close) scope.launch {
            try { withContext(Dispatchers.IO) { api?.closeAll() }; append("Đã gửi lệnh đóng tất cả vị thế BTCUSDT.") }
            catch(e:Exception) { append("Không xác nhận được đóng vị thế: ${e.message}. Kiểm tra tài khoản Demo ngay.") }
        }
    }
    private fun append(s:String) { if(::log.isInitialized) log.text=(log.text.toString()+"\n• "+s).takeLast(5000) }
    override fun onDestroy() { running=false; botJob?.cancel(); scope.cancel(); super.onDestroy() }

    data class Config(val amount:BigDecimal,val leverage:Int,val maxLoss:BigDecimal,val stepPct:BigDecimal)

    private class DemoApi(private val key:String,secret:String) {
        private val secretBytes=secret.toByteArray(Charsets.UTF_8)
        private val http=OkHttpClient.Builder().callTimeout(15,TimeUnit.SECONDS).build()
        private val base="https://demo-fapi.binance.com"
        private var qtyStep=BigDecimal("0.001")
        private var minQty=BigDecimal("0.001")
        private var minNotional=BigDecimal.ZERO
        private fun enc(v:String)=URLEncoder.encode(v,"UTF-8")
        fun signed(method:String,path:String,params:List<Pair<String,String>> = emptyList()):String {
            val p=params.toMutableList()
            p.add("timestamp" to System.currentTimeMillis().toString()); p.add("recvWindow" to "10000")
            val q=p.joinToString("&") { enc(it.first)+"="+enc(it.second) }
            val mac=Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(secretBytes,"HmacSHA256"))
            val sig=mac.doFinal(q.toByteArray()).joinToString("") { "%02x".format(it) }
            val req=Request.Builder().url("$base$path?$q&signature=$sig").header("X-MBX-APIKEY",key)
                .method(method,if(method=="GET" || method=="DELETE") null else okhttp3.RequestBody.create(null,ByteArray(0))).build()
            http.newCall(req).execute().use { res -> val body=res.body?.string().orEmpty(); if(!res.isSuccessful) error("HTTP ${res.code}: $body"); return body }
        }
        private fun public(path:String):String {
            val req=Request.Builder().url(base+path).get().build()
            http.newCall(req).execute().use { res -> val b=res.body?.string().orEmpty(); if(!res.isSuccessful) error("HTTP ${res.code}: $b"); return b }
        }
        fun prepare(leverage:Int) {
            val info=JSONObject(public("/fapi/v1/exchangeInfo"))
            val arr=info.getJSONArray("symbols")
            val s=(0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.optString("symbol")== "BTCUSDT" } ?: error("BTCUSDT không có trên Demo.")
            val filters=s.getJSONArray("filters")
            for(i in 0 until filters.length()) {
                val f=filters.getJSONObject(i)
                when(f.optString("filterType")) {
                    "MARKET_LOT_SIZE" -> { qtyStep=BigDecimal(f.getString("stepSize")); minQty=BigDecimal(f.getString("minQty")) }
                    "LOT_SIZE" -> if(qtyStep==BigDecimal("0.001")) { qtyStep=BigDecimal(f.getString("stepSize")); minQty=BigDecimal(f.getString("minQty")) }
                    "MIN_NOTIONAL" -> minNotional=BigDecimal(f.optString("notional","0"))
                    "NOTIONAL" -> minNotional=minNotional.max(BigDecimal(f.optString("minNotional","0")))
                }
            }
            val mode=JSONObject(signed("GET","/fapi/v1/positionSide/dual"))
            check(mode.optBoolean("dualSidePosition")) { "Tài khoản chưa bật Hedge Mode. Hãy bật Hedge Mode trên Binance Demo Futures rồi thử lại." }
            signed("POST","/fapi/v1/leverage",listOf("symbol" to "BTCUSDT","leverage" to leverage.toString()))
        }
        fun price():BigDecimal=BigDecimal(JSONObject(public("/fapi/v1/ticker/price?symbol=BTCUSDT")).getString("price"))
        fun positions():JSONArray=JSONArray(signed("GET","/fapi/v2/positionRisk",listOf("symbol" to "BTCUSDT"))).let { all ->
            val active=JSONArray(); for(i in 0 until all.length()) { val p=all.getJSONObject(i); if(p.optString("symbol")=="BTCUSDT" && BigDecimal(p.optString("positionAmt","0")).compareTo(BigDecimal.ZERO)!=0) active.put(p) }; active
        }
        fun pnl():BigDecimal { val ps=positions(); var total=BigDecimal.ZERO; for(i in 0 until ps.length()) total=total.add(BigDecimal(ps.getJSONObject(i).optString("unRealizedProfit","0"))); return total }
        fun order(side:String,posSide:String,notional:BigDecimal,price:BigDecimal,tag:String) {
            check(notional>=minNotional) { "Lệnh ${notional} USDT thấp hơn mức tối thiểu sàn ${minNotional}; bot không tự tăng vốn." }
            val qty=notional.divide(price,16,RoundingMode.DOWN).divide(qtyStep,0,RoundingMode.DOWN).multiply(qtyStep)
            check(qty>=minQty) { "Khối lượng tính ra thấp hơn minQty của sàn." }
            signed("POST","/fapi/v1/order",listOf("symbol" to "BTCUSDT","side" to side,"positionSide" to posSide,"type" to "MARKET","quantity" to qty.stripTrailingZeros().toPlainString(),"newClientOrderId" to ("sg"+tag+UUID.randomUUID().toString().replace("-","").take(18))))
        }
        fun closeAll() {
            val ps=positions()
            for(i in 0 until ps.length()) {
                val p=ps.getJSONObject(i); val amt=BigDecimal(p.getString("positionAmt"))
                if(amt.compareTo(BigDecimal.ZERO)==0) continue
                val side=if(amt>BigDecimal.ZERO) "SELL" else "BUY"
                signed("POST","/fapi/v1/order",listOf("symbol" to "BTCUSDT","side" to side,"positionSide" to p.getString("positionSide"),"type" to "MARKET","quantity" to amt.abs().stripTrailingZeros().toPlainString(),"newClientOrderId" to ("sgclose"+UUID.randomUUID().toString().replace("-","").take(16))))
            }
            check(positions().length()==0) { "Vẫn còn vị thế sau lệnh đóng. Kiểm tra Demo ngay." }
        }
    }

    private class GridEngine(private val api:DemoApi,private val cfg:Config,private val say:(String)->Unit) {
        private var anchor=BigDecimal.ZERO
        private var phase="INITIAL"
        private val visited=mutableSetOf<String>()
        private var orderCount=0
        fun start() {
            anchor=api.price(); phase="INITIAL"; visited.clear(); visited.add("0"); orderCount=0
            say("Chu kỳ mới. Giá mốc: $anchor. Mở LONG + SHORT ban đầu.")
            api.order("BUY","LONG",cfg.amount,anchor,"L0"); orderCount++
            try { api.order("SELL","SHORT",cfg.amount,anchor,"S0"); orderCount++ }
            catch(e:Exception) { api.closeAll(); throw e }
        }
        private fun level(price:BigDecimal):Int {
            val move=price.divide(anchor,12,RoundingMode.DOWN).subtract(BigDecimal.ONE)
            return move.divide(cfg.stepPct.divide(BigDecimal("100"),12,RoundingMode.DOWN),0,RoundingMode.DOWN).toInt()
        }
        private fun add(side:String,pos:String,price:BigDecimal,tag:String,label:String) {
            check(orderCount<10) { "Đã đạt giới hạn 10 lệnh trong chu kỳ." }
            api.order(side,pos,cfg.amount,price,tag); orderCount++; say(label)
        }
        private fun restart(reason:String) { say("Đóng chu kỳ: $reason"); api.closeAll(); start() }
        fun tick() {
            val p=api.price(); val lv=level(p); val pnl=api.pnl()
            say("BTCUSDT $p | mức $lv | PnL chưa thực hiện $pnl USDT")
            if(pnl<=cfg.maxLoss.negate()) { api.closeAll(); error("Chạm giới hạn lỗ ${cfg.maxLoss} USDT; đã đóng vị thế, bot dừng để kiểm tra.") }
            when(phase) {
                "INITIAL" -> {
                    if(lv>=1 && visited.add("+1")) add("BUY","LONG",p,"Lp1","Thêm LONG mức +1")
                    if(lv>=2 && visited.add("+2")) add("BUY","LONG",p,"Lp2","Thêm LONG mức +2")
                    if(lv<=-1 && visited.add("-1")) add("SELL","SHORT",p,"Sm1","Thêm SHORT mức -1")
                    if(lv<=-2 && visited.add("-2")) add("SELL","SHORT",p,"Sm2","Thêm SHORT mức -2")
                    if(lv>=3) restart("chạm biên +3")
                    else if(lv<=-3) restart("chạm biên -3")
                    else if(lv>=2) { phase="WAIT_UP"; say("Đã tới +2; chờ đảo chiều về 0.") }
                    else if(lv<=-2) { phase="WAIT_DOWN"; say("Đã tới -2; chờ đảo chiều về 0.") }
                }
                "WAIT_UP" -> if(lv<=0 && visited.add("revS0")) { add("SELL","SHORT",p,"revS0","Đảo chiều qua 0: mở SHORT"); phase="REV_DOWN" }
                "REV_DOWN" -> {
                    if(lv<=-1 && visited.add("revSm1")) add("SELL","SHORT",p,"revSm1","Đảo chiều tới -1: thêm SHORT")
                    if(lv>=2) restart("quay lại +2 sau nhịp đảo chiều")
                }
                "WAIT_DOWN" -> if(lv>=0 && visited.add("revL0")) { add("BUY","LONG",p,"revL0","Đảo chiều qua 0: mở LONG"); phase="REV_UP" }
                "REV_UP" -> {
                    if(lv>=1 && visited.add("revLp1")) add("BUY","LONG",p,"revLp1","Đảo chiều tới +1: thêm LONG")
                    if(lv<=-2) restart("quay lại -2 sau nhịp đảo chiều")
                }
            }
        }
    }
}

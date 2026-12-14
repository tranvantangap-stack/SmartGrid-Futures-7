package com.smartgrid.futures

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val client = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var key: EditText
    private lateinit var secret: EditText
    private lateinit var size: EditText
    private lateinit var lev: EditText
    private lateinit var loss: EditText
    private lateinit var status: TextView
    private lateinit var log: TextView
    private var running = false
    private var connected = false
    private val base = "https://demo-fapi.binance.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 23, 42)
        val prefs = securePrefs()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,24,24,24); setBackgroundColor(Color.rgb(245,247,250)) }
        val title = TextView(this).apply { text = "SMART GRID FUTURES"; textSize = 23f; setTextColor(Color.rgb(15,23,42)); gravity = Gravity.CENTER; setPadding(0,8,0,8) }
        root.addView(title)
        root.addView(TextView(this).apply { text="BINANCE USDⓈ-M FUTURES • DEMO ONLY"; textSize=12f; gravity=Gravity.CENTER; setTextColor(Color.rgb(180,50,50)) })
        key = field("Demo API Key").apply { setText(prefs.getString("key","") ?: "") }
        secret = field("Demo API Secret").apply { inputType= android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setText(prefs.getString("secret","") ?: "") }
        size = field("Khối lượng mỗi lệnh (USDT) • mặc định 50").apply { setText(prefs.getString("size","50")) }
        lev = field("Đòn bẩy (1–5x) • mặc định 1").apply { setText(prefs.getString("lev","1")) }
        loss = field("Dừng chu kỳ khi lỗ (USDT) • mặc định 15").apply { setText(prefs.getString("loss","15")) }
        listOf(key,secret,size,lev,loss).forEach { root.addView(it) }
        status = TextView(this).apply { text="Trạng thái: Chưa kết nối"; textSize=15f; setTextColor(Color.DKGRAY); setPadding(0,14,0,10) }
        root.addView(status)
        val connect = Button(this).apply { text="LƯU & KIỂM TRA KẾT NỐI DEMO"; setOnClickListener { savePrefs(); connectDemo() } }
        root.addView(connect)
        val start = Button(this).apply { text="BẮT ĐẦU BOT DEMO"; setOnClickListener { if(connected) { status.text="Đã kết nối. Chế độ đặt lệnh đang bị khóa trong bản dựng kiểm thử."; append("Chưa bật giao dịch tự động: cần hoàn tất kiểm thử chiến lược và xác nhận Hedge Mode.") } else append("Hãy kiểm tra kết nối Demo trước.") } }
        root.addView(start)
        root.addView(Button(this).apply { text="DỪNG BOT"; setOnClickListener { running=false; status.text="Đã dừng"; append("Bot đã dừng theo yêu cầu.") } })
        log = TextView(this).apply { text="Nhật ký hoạt động sẽ hiển thị tại đây."; textSize=13f; setTextColor(Color.DKGRAY); setPadding(0,12,0,0) }
        root.addView(log)
        val scroll = ScrollView(this); scroll.addView(root); setContentView(scroll)
        append("Ứng dụng được khóa endpoint Demo: $base")
        append("Bản APK này chưa tự động đặt lệnh. Không bật giao dịch thật.")
    }

    private fun field(hintText: String) = EditText(this).apply { hint=hintText; textSize=14f; singleLine=true; setPadding(12,10,12,10) }
    private fun securePrefs() = try {
        val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(this,"secure_demo_credentials",mk,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    } catch (e: Exception) { getSharedPreferences("demo_credentials", MODE_PRIVATE) }

    private fun savePrefs() {
        val p=securePrefs()
        p.edit().putString("key",key.text.toString().trim()).putString("secret",secret.text.toString()).putString("size",size.text.toString()).putString("lev",lev.text.toString()).putString("loss",loss.text.toString()).apply()
        append("Đã lưu cấu hình trên thiết bị.")
    }
    private fun connectDemo() {
        val k=key.text.toString().trim(); val s=secret.text.toString()
        if(k.isBlank() || s.isBlank()) { append("Thiếu API Key hoặc Secret."); return }
        status.text="Đang kiểm tra kết nối Demo…"
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO) { signedGet("/fapi/v2/account",k,s) }
                connected=true
                status.text="Kết nối Binance Futures Demo thành công"
                append("API xác thực thành công. Tài khoản Demo đã phản hồi.")
            } catch(e: Exception) {
                connected=false; status.text="Kết nối thất bại"
                append("Lỗi kết nối: ${e.message ?: "không xác định"}")
            }
        }
    }
    private fun signedGet(path:String,k:String,s:String): String {
        val ts=System.currentTimeMillis()
        val query="timestamp=$ts&recvWindow=10000"
        val mac=Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(s.toByteArray(Charsets.UTF_8),"HmacSHA256"))
        val sig=mac.doFinal(query.toByteArray()).joinToString("") { "%02x".format(it) }
        val req=Request.Builder().url("$base$path?$query&signature=$sig").header("X-MBX-APIKEY",k).get().build()
        client.newCall(req).execute().use { response ->
            val body=response.body?.string().orEmpty()
            if(!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}: $body")
            return body
        }
    }
    private fun append(s:String) { log.text=(log.text.toString()+"\n• "+s).takeLast(3500) }
    override fun onDestroy() { running=false; scope.cancel(); super.onDestroy() }
}

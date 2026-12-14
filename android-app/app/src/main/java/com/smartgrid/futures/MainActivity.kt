package com.smartgrid.futures

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.widget.*
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class MainActivity : Activity() {
 private lateinit var p: android.content.SharedPreferences
 private lateinit var key: EditText
 private lateinit var secret: EditText
 private lateinit var coins: EditText
 private lateinit var amount: EditText
 private lateinit var lev: EditText
 private lateinit var step: EditText
 private lateinit var status: TextView
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  window.statusBarColor=Color.rgb(13,25,48)
  val m=MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
  p=EncryptedSharedPreferences.create(this,"smartgrid_secure",m,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
  val root=LinearLayout(this).apply { orientation=1; setPadding(18,18,18,24); setBackgroundColor(0xfff1f5fb.toInt()) }
  root.addView(TextView(this).apply { text="SMART GRID FUTURES";textSize=25f;gravity=17;setTextColor(0xff10264a.toInt());setPadding(0,12,0,4);typeface=android.graphics.Typeface.DEFAULT_BOLD })
  root.addView(TextView(this).apply { text="BẢNG ĐIỀU KHIỂN • BINANCE FUTURES DEMO";textSize=12f;gravity=17;setTextColor(0xffb52d2d.toInt());setPadding(0,0,0,15) })
  val card=LinearLayout(this).apply { orientation=1;setPadding(14,14,14,14);setBackgroundColor(Color.WHITE) };root.addView(card)
  fun label(s:String){card.addView(TextView(this).apply{text=s;textSize=14f;setTextColor(0xff19406e.toInt());typeface=android.graphics.Typeface.DEFAULT_BOLD;setPadding(2,12,2,4)})}
  fun input(h:String,v:String,secretMode:Boolean=false):EditText { val e=EditText(this).apply{hint=h;textSize=14f;isSingleLine=true;setText(v);setPadding(10,7,10,7)};if(secretMode)e.inputType= android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;card.addView(e);return e }
  label("1. KẾT NỐI API DEMO")
  key=input("API Key Demo",p.getString("key","")?:"")
  secret=input("API Secret Demo (được che)",p.getString("secret","")?:"",true)
  label("2. CẤU HÌNH BA CẶP COIN")
  coins=input("BTCUSDT,ETHUSDT,BNBUSDT",p.getString("coins","BTCUSDT,ETHUSDT,BNBUSDT")?:"BTCUSDT,ETHUSDT,BNBUSDT")
  amount=input("USDT mỗi lệnh / mỗi cặp",p.getString("amount","10")?:"10")
  lev=input("Đòn bẩy 1–5x",p.getString("lev","1")?:"1")
  step=input("Bước giá mỗi cấp (%)",p.getString("step","0.2")?:"0.2")
  fun save(){p.edit().putString("key",key.text.toString().trim()).putString("secret",secret.text.toString()).putString("coins",coins.text.toString().uppercase().trim()).putString("amount",amount.text.toString().trim()).putString("lev",lev.text.toString().trim()).putString("step",step.text.toString().trim()).apply()}
  fun btn(t:String,c:Int,act:()->Unit){card.addView(Button(this).apply{text=t;setTextColor(Color.WHITE);setBackgroundColor(c);setOnClickListener{act()}})}
  btn("LƯU CẤU HÌNH",0xff315b96.toInt()){try{save();status.text="Đã lưu cấu hình mã hóa."}catch(e:Exception){status.text="Lỗi lưu: "+e.message}}
  btn("▶ BẮT ĐẦU BOT CHẠY NỀN",0xff16845b.toInt()){
   try {save();val s=coins.text.toString().split(",").map{it.trim().uppercase()}.filter{it.isNotEmpty()};require(s.size==3&&s.distinct().size==3){"Nhập đúng 3 cặp coin khác nhau."};require(key.text.isNotBlank()&&secret.text.isNotBlank()){"Thiếu API Demo."};require(amount.text.toString().toBigDecimal()>java.math.BigDecimal.ZERO){"USDT phải lớn hơn 0."};require(lev.text.toString().toInt() in 1..5){"Đòn bẩy chỉ 1–5."};require(step.text.toString().toBigDecimal()>java.math.BigDecimal.ZERO){"Bước giá phải lớn hơn 0."};val i=Intent(this,GridForegroundService::class.java).apply{action=GridForegroundService.START};if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(i) else startService(i);status.text="Đã gửi lệnh chạy nền. Theo dõi thông báo Android."}catch(e:Exception){status.text="Không chạy được: "+e.message}
  }
  btn("Ⅱ TẠM DỪNG",0xffb7791f.toInt()){startService(Intent(this,GridForegroundService::class.java).apply{action=GridForegroundService.PAUSE});status.text="Đã yêu cầu tạm dừng."}
  btn("■ DỪNG BOT",0xffb83232.toInt()){startService(Intent(this,GridForegroundService::class.java).apply{action=GridForegroundService.STOP});status.text="Đã yêu cầu dừng. Vị thế đang mở không tự đóng."}
  status=TextView(this).apply{text="Trạng thái: Chưa chạy";textSize=14f;setTextColor(0xff19375a.toInt());setPadding(4,16,4,8)};card.addView(status)
  card.addView(TextView(this).apply{text="QUY TẮC MỖI CẶP\n• Mốc 0: mở LONG + SHORT\n• +1: thêm LONG; -1: thêm SHORT\n• +2 hoặc -2: đóng chu kỳ\n• Từ +1/-1 quay về 0: đóng chu kỳ\n\nLƯU Ý\n• Chỉ dùng API Futures Demo, tắt quyền rút tiền.\n• Không giao dịch thủ công cùng 3 cặp khi bot chạy.\n• Dừng bot không tự đóng vị thế.\n• Chạy nền phụ thuộc giới hạn pin Android, không đảm bảo 24/7.";textSize=12f;setTextColor(Color.DKGRAY);setPadding(4,12,4,4)})
  val sc=ScrollView(this);sc.addView(root);setContentView(sc)
 }
}
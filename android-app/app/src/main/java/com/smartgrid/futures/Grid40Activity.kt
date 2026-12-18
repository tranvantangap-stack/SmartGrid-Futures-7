package com.smartgrid.futures

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.text.InputType
import android.widget.*
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.math.BigDecimal

class Grid40Activity:android.app.Activity(){
    private lateinit var prefs:android.content.SharedPreferences
    private lateinit var status:TextView
    private val inputs=linkedMapOf<Int,EditText>()
    private lateinit var key:EditText
    private lateinit var secret:EditText
    private lateinit var step:EditText
    private lateinit var profit:EditText
    private lateinit var loss:EditText
    private lateinit var lev:EditText
    private lateinit var mode:Spinner
    private lateinit var every:CheckBox
    private lateinit var autoRestart:CheckBox
    private lateinit var apiSaved:TextView
    private lateinit var panel:TextView
    private lateinit var logView:TextView
    private val priceLabels=linkedMapOf<Int,TextView>()
    private val handler=android.os.Handler(android.os.Looper.getMainLooper())
    private val refresh=object:Runnable{override fun run(){refreshStatus();handler.postDelayed(this,1000)}}
    private fun field(parent:LinearLayout,title:String,value:String,secretMode:Boolean=false):EditText{
        parent.addView(TextView(this).apply{text=title;setTextColor(Color.DKGRAY);textSize=13f})
        return EditText(this).apply{
            setSingleLine(true);setText(value);textSize=15f
            inputType=if(secretMode)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            parent.addView(this)
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.statusBarColor=0xff142642.toInt()
        prefs=Grid40Store.prefs(this)
        val st=getSharedPreferences("grid40_status",MODE_PRIVATE)
        if(st.getBoolean("running",false)&&!Grid40Service.alive)st.edit().putBoolean("running",false).putString("status",if(hasSession())"Có phiên đã lưu • đang chờ khôi phục" else "ĐÃ DỪNG • Kiểm tra vị thế Demo").apply()
        val root=LinearLayout(this).apply{orientation=1;setPadding(22,20,22,25);setBackgroundColor(0xfff4f7fb.toInt())}
        root.addView(TextView(this).apply{text="BTC GRID 40 • V2.2 M5";textSize=21f;setTextColor(0xff163967.toInt());gravity=17})
        root.addView(TextView(this).apply{text="LONG +1…+20  |  SHORT -1…-20\nBinance Futures Demo • Không giao dịch tiền thật";textSize=13f;gravity=17})
        status=TextView(this).apply{text="Trạng thái: chưa chạy";textSize=15f;setTextColor(0xff163967.toInt());setPadding(8,12,8,12)}
        root.addView(status)
        panel=TextView(this).apply{textSize=16f;setTextColor(0xff163967.toInt());setPadding(8,8,8,8)}
        root.addView(panel)
        key=field(root,"API Key Demo",prefs.getString("key","")?:"")
        secret=field(root,"API Secret Demo",prefs.getString("secret","")?:"",true)
        val reveal=CheckBox(this).apply{text="Hiện API Secret";setOnCheckedChangeListener{_,checked->
            secret.transformationMethod=if(checked)null else android.text.method.PasswordTransformationMethod.getInstance()
            secret.setSelection(secret.text.length)
        }}
        root.addView(reveal)
        apiSaved=TextView(this).apply{text=if(prefs.getString("key","").isNullOrBlank())"Chưa lưu API" else "API Demo đã lưu mã hóa";setTextColor(0xff168459.toInt())}
        root.addView(apiSaved)
        root.addView(Button(this).apply{text="LƯU API DEMO";setOnClickListener{
            try{saveApi();apiSaved.text="Đã lưu API Demo mã hóa"}catch(e:Exception){apiSaved.text="BỊ LỖI: "+e.message}
        }})
        root.addView(Button(this).apply{text="KIỂM TRA API DEMO";setOnClickListener{
            try{saveApi();startForegroundService(Intent(this@Grid40Activity,Grid40Service::class.java).setAction(Grid40Service.CHECK))}
            catch(e:Exception){apiSaved.text="BỊ LỖI: "+e.message}
        }})
        autoRestart=CheckBox(this).apply{text="Tự khôi phục bot sau gián đoạn";isChecked=prefs.getBoolean(Grid40Store.AUTORESTART,true)
            setOnCheckedChangeListener{_,checked->prefs.edit().putBoolean(Grid40Store.AUTORESTART,checked).commit()}}
        root.addView(autoRestart)
        root.addView(TextView(this).apply{text="Quét M5: nến đã đóng tăng → LONG; giảm → SHORT. Thông báo khi có tín hiệu và khi khớp lệnh.";textSize=13f})
        root.addView(Button(this).apply{text="CÀI ĐẶT PIN CHẠY NỀN";setOnClickListener{
            try{startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+packageName)))}
            catch(_:Exception){startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))}
        }})
        step=field(root,"Bước giá (%) từ 0.01 đến 100",prefs.getString("g40step","0.2")?:"0.2")
        lev=field(root,"Đòn bẩy (1 đến 5)",prefs.getString("g40lev","1")?:"1")
        profit=field(root,"Đóng tất cả khi P/L tổng đạt (+USDT) — 0 = tắt",prefs.getString("g40profit","0")?:"0")
        loss=field(root,"Đóng tất cả khi lỗ tổng đạt (-USDT) — bắt buộc > 0",prefs.getString("g40loss","15")?:"15")
        root.addView(TextView(this).apply{text="Chế độ giao dịch";textSize=14f})
        mode=Spinner(this)
        mode.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("KIỂM THỬ GIÁ (không cần API)","MÔ PHỎNG giá Binance Demo","DEMO API (đặt lệnh trên Demo)"))
        mode.setSelection(0)
        root.addView(mode)
        every=CheckBox(this).apply{text="Vào từng ô (bỏ chọn: 1 → 3 → 5; Short đối xứng)";isChecked=prefs.getBoolean("g40every",false)}
        root.addView(every)
        root.addView(TextView(this).apply{text="40 Ô LƯỚI — USDT giá trị vị thế, không phải tiền ký quỹ. Vuốt ngang để chỉnh.";setTextColor(0xff163967.toInt());textSize=15f})
        fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
        for(direction in listOf(1,-1)){
            root.addView(TextView(this).apply{text=if(direction>0)"LONG • 0 đến +20" else "SHORT • 0 đến -20";textSize=17f;setTextColor(if(direction>0)0xff168459.toInt() else 0xffba4935.toInt())})
            val bar=LinearLayout(this).apply{orientation=0}
            for(i in 0..20){
                val cell=direction*i
                val column=LinearLayout(this).apply{orientation=1;setPadding(4,4,4,4)}
                column.addView(TextView(this).apply{text=if(cell>0)"+$cell" else "$cell";gravity=17;textSize=15f;setTextColor(if(direction>0)0xff168459.toInt() else 0xffba4935.toInt())})
                if(i>0){
                    val priceLabel=TextView(this).apply{text="—";gravity=17;textSize=10f}
                    priceLabels[cell]=priceLabel;column.addView(priceLabel)
                    val edit=EditText(this).apply{setSingleLine(true);gravity=17;inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setText(prefs.getString("g40cell$cell","6")?:"6");textSize=14f}
                    inputs[cell]=edit;column.addView(edit)
                }else column.addView(TextView(this).apply{text="Neo giá";gravity=17;textSize=12f})
                bar.addView(column,LinearLayout.LayoutParams(dp(98),dp(100)))
            }
            root.addView(HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=true;addView(bar)})
        }
        fun button(title:String,cb:()->Unit){root.addView(Button(this).apply{text=title;setOnClickListener{try{cb()}catch(e:Exception){getSharedPreferences("grid40_status",MODE_PRIVATE).edit().putString("status","BỊ LỖI: "+e.message).putLong("seen",System.currentTimeMillis()).apply();refreshStatus()}}})}
        fun save(){
            require(!getSharedPreferences("grid40_status",MODE_PRIVATE).getBoolean("running",false)&&!hasSession()){"Khôi phục hoặc dừng phiên trước khi đổi cấu hình"}
            if(prefs.getBoolean("g40unresolved",false)||prefs.getBoolean(Grid40Store.PENDING,false)){
                require(key.text.toString().trim()==prefs.getString("key","") && secret.text.toString().trim()==prefs.getString("secret","")){"Phiên Demo còn vị thế; không đổi API cho đến khi đóng"}
            }
            val s=step.text.toString().toBigDecimal()
            require(s>=BigDecimal("0.01") && s<=BigDecimal("100")){"Bước giá ngoài phạm vi"}
            require(lev.text.toString().toInt() in 1..5){"Đòn bẩy ngoài phạm vi"}
            require(profit.text.toString().toBigDecimal()>=BigDecimal.ZERO){"Chốt lời tổng không hợp lệ"}
            require(loss.text.toString().toBigDecimal()>BigDecimal.ZERO){"Bắt buộc đặt giới hạn lỗ tổng"}
            for((_,entry) in inputs)require(entry.text.toString().toBigDecimal()>=BigDecimal("6")){"Mỗi ô phải >= 6 USDT"}
            prefs.edit().apply {
                putString("key",key.text.toString().trim());putString("secret",secret.text.toString().trim())
                putString("g40step",step.text.toString());putString("g40lev",lev.text.toString())
                putString("g40profit",profit.text.toString());putString("g40loss",loss.text.toString());putBoolean("g40every",every.isChecked)
                for((cell,e) in inputs)putString("g40cell$cell",e.text.toString())
                check(commit()){"Không lưu được cấu hình"}
            }
        }
        button("LƯU 40 Ô VÀ CẤU HÌNH"){save();getSharedPreferences("grid40_status",MODE_PRIVATE).edit().putString("status","Đã lưu mã hóa 40 ô").apply()}
        fun action(a:String){startService(Intent(this,Grid40Service::class.java).apply{action=a})}
        fun foreground(a:String){startForegroundService(Intent(this,Grid40Service::class.java).apply{action=a})}
        button("▶ KHÔI PHỤC PHIÊN ĐÃ LƯU"){require(hasSession()){"Không có phiên đang lưu"};foreground(Grid40Service.RECOVER)}
        button("▶ CHẠY BOT 2 CHIỀU"){
            if(hasSession()){foreground(Grid40Service.RECOVER);return@button}
            save()
            val a=when(mode.selectedItemPosition){0->Grid40Service.START_TEST;1->Grid40Service.START_SIM;else->Grid40Service.START_DEMO}
            if(a==Grid40Service.START_DEMO){
                require(key.text.isNotBlank()&&secret.text.isNotBlank()){"Thiếu API Demo"}
                android.app.AlertDialog.Builder(this).setTitle("Chạy trên tài khoản Demo").setMessage("Bot chỉ giao dịch BTCUSDT Demo. Dùng tài khoản Demo riêng, không mở lệnh bên ngoài khi bot đang chạy. Bạn có thể dùng kịch bản kiểm thử trước.").setNegativeButton("Hủy",null).setPositiveButton("Chạy Demo"){_,_->foreground(a)}.show()
            }else foreground(a)
        }
        button("Ⅱ TẠM DỪNG MỞ LỆNH"){action(Grid40Service.PAUSE)}
        button("▶ TIẾP TỤC"){action(Grid40Service.RESUME)}
        button("CHỐT LỜI / CẮT LỖ TỔNG • ĐÓNG HAI CHIỀU"){action(Grid40Service.CLOSE)}
        button("■ DỪNG BOT (không tự đóng vị thế)"){if(Grid40Service.alive)action(Grid40Service.STOP) else {Grid40Store.clear(prefs);getSharedPreferences("grid40_status",MODE_PRIVATE).edit().putBoolean("running",false).putString("status","ĐÃ DỪNG • Không tự khôi phục. Kiểm tra vị thế Demo.").apply()}}
        button("ĐÓNG KHẨN CẤP BTCUSDT DEMO (khi bot đã dừng)"){
            require(!getSharedPreferences("grid40_status",MODE_PRIVATE).getBoolean("running",false)){"Dùng nút đóng hai chiều khi bot đang chạy"}
            android.app.AlertDialog.Builder(this).setTitle("Đóng toàn bộ BTCUSDT Demo?").setMessage("Sẽ đóng cả vị thế LONG và SHORT BTCUSDT trong tài khoản Demo đã lưu API, kể cả vị thế do bạn tự mở. Không tác động tài khoản thật.").setNegativeButton("Hủy",null).setPositiveButton("Xác nhận"){_,_->foreground(Grid40Service.EMERGENCY)}.show()
        }
        logView=TextView(this).apply{textSize=12f;setTextColor(Color.DKGRAY)}
        root.addView(TextView(this).apply{text="NHẬT KÝ LỆNH";textSize=16f})
        root.addView(logView)
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),40)
        handler.post(refresh)
        root.addView(TextView(this).apply{text="LƯU Ý: 6 USDT có thể dưới mức lệnh tối thiểu của BTCUSDT. Đang kiểm thử phần mềm; không dùng tiền thật. Không bảo đảm chạy 24/7 trên Android.";textSize=12f})
        val scroll=ScrollView(this);scroll.addView(root);setContentView(scroll)
    }
    private fun hasSession()=!prefs.getString(Grid40Store.ACTIVE,"").isNullOrBlank()
    private fun saveApi(){
        require(!Grid40Service.alive&&!hasSession()){"Dừng phiên trước khi lưu hoặc kiểm tra API"}
        val k=key.text.toString().trim()
        val s=secret.text.toString().trim()
        require(k.isNotBlank()&&s.isNotBlank()){"Nhập đủ API Key và Secret Key Demo"}
        if(prefs.getBoolean("g40unresolved",false)||prefs.getBoolean(Grid40Store.PENDING,false))
            require(k==prefs.getString("key","")&&s==prefs.getString("secret","")){"Còn vị thế hoặc lệnh chưa xác nhận; không đổi API"}
        check(prefs.edit().putString("key",k).putString("secret",s).commit()){"Không lưu được API"}
    }
    override fun onResume(){
        super.onResume()
        if(::prefs.isInitialized&&hasSession()&&!Grid40Service.alive&&prefs.getBoolean(Grid40Store.AUTORESTART,true)){
            try{startForegroundService(Intent(this,Grid40Service::class.java).setAction(Grid40Service.RECOVER))}
            catch(e:Exception){getSharedPreferences("grid40_status",MODE_PRIVATE).edit().putString("status","Mở lại bot để khôi phục: "+e.message).apply()}
        }
    }
    private fun refreshStatus(){
        if(!::status.isInitialized||!::panel.isInitialized||!::logView.isInitialized)return
        val st=getSharedPreferences("grid40_status",MODE_PRIVATE)
        val current=st.getString("status","Chưa chạy")?:""
        val age=System.currentTimeMillis()-st.getLong("seen",0)
        status.text=if(st.getBoolean("running",false)&&age>90000) "Không có cập nhật quá 90 giây • kiểm tra kết nối\n"+current else current
        status.setTextColor(if(current.contains("LỖI")||current.contains("MẤT KẾT NỐI"))0xffb23a39.toInt() else 0xff163967.toInt())
        val pnl=st.getString("pnl","—")?:"—"
        panel.text="P/L TỔNG: $pnl USDT\nGiá: "+st.getString("price","—")+"  |  Ô: "+st.getString("cell","—")+"\nNeo 0: "+st.getString("anchor","—")+"\n"+st.getString("legs","LONG 0 | SHORT 0")
        panel.setTextColor(if(pnl.startsWith("-"))0xffb23a39.toInt() else 0xff168459.toInt())
        logView.text=st.getString("history","Chưa có lệnh")
        val prices=(st.getString("gridPrices","")?:"").split("|")
        if(prices.size==41)for((c,label) in priceLabels)label.text=prices[c+20]
    }
    override fun onDestroy(){handler.removeCallbacks(refresh);super.onDestroy()}
}

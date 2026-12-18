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
        val master=MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        prefs=EncryptedSharedPreferences.create(this,"smartgrid_secure",master,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        val root=LinearLayout(this).apply{orientation=1;setPadding(22,20,22,25);setBackgroundColor(0xfff4f7fb.toInt())}
        root.addView(TextView(this).apply{text="BTC GRID 40 • FUTURES DEMO";textSize=21f;setTextColor(0xff163967.toInt());gravity=17})
        root.addView(TextView(this).apply{text="LONG +1…+20  |  SHORT -1…-20\nMỗi mức tiền độc lập • Mặc định chỉ mô phỏng";textSize=13f;gravity=17})
        key=field(root,"API Key Demo",prefs.getString("key","")?:"")
        secret=field(root,"API Secret Demo",prefs.getString("secret","")?:"",true)
        step=field(root,"Bước giá (%) từ 0.01 đến 100",prefs.getString("g40step","0.2")?:"0.2")
        lev=field(root,"Đòn bẩy (1 đến 5)",prefs.getString("g40lev","1")?:"1")
        profit=field(root,"Đóng tất cả khi P/L tổng đạt (+USDT) — 0 = tắt",prefs.getString("g40profit","0")?:"0")
        loss=field(root,"Đóng tất cả khi lỗ tổng đạt (-USDT) — bắt buộc > 0",prefs.getString("g40loss","15")?:"15")
        root.addView(TextView(this).apply{text="Chế độ giao dịch";textSize=14f})
        mode=Spinner(this)
        mode.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("MÔ PHỎNG (không đặt lệnh)","DEMO API (đặt lệnh thật trên Demo)"))
        mode.setSelection(0)
        root.addView(mode)
        root.addView(TextView(this).apply{text="40 Ô LƯỚI — USDT mỗi lệnh (từ 6 USDT; sàn có thể yêu cầu lớn hơn)";setTextColor(0xff163967.toInt());textSize=15f})
        for(cell in (1..20).map{it} + (-1 downTo -20).toList()){
            val row=LinearLayout(this).apply{orientation=0}
            row.addView(TextView(this).apply{text=if(cell>0)"+$cell LONG" else "$cell SHORT";textSize=14f;setTextColor(if(cell>0)0xff168459.toInt() else 0xffba4935.toInt());width=170})
            val edit=EditText(this).apply{
                setSingleLine(true);inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(prefs.getString("g40cell$cell","6")?:"6");textSize=14f
            };inputs[cell]=edit;row.addView(edit,LinearLayout.LayoutParams(0,65,1f));root.addView(row)
        }
        status=TextView(this).apply{text="Trạng thái: chưa chạy";textSize=14f;setTextColor(0xff163967.toInt())}
        fun button(title:String,cb:()->Unit){root.addView(Button(this).apply{text=title;setOnClickListener{try{cb()}catch(e:Exception){status.text="BỊ LỖI: "+e.message}}})}
        fun save(){
            val s=step.text.toString().toBigDecimal()
            require(s>=BigDecimal("0.01") && s<=BigDecimal("100")){"Bước giá ngoài phạm vi"}
            require(lev.text.toString().toInt() in 1..5){"Đòn bẩy ngoài phạm vi"}
            require(profit.text.toString().toBigDecimal()>=BigDecimal.ZERO){"Chốt lời tổng không hợp lệ"}
            require(loss.text.toString().toBigDecimal()>BigDecimal.ZERO){"Bắt buộc đặt giới hạn lỗ tổng"}
            for((_,entry) in inputs)require(entry.text.toString().toBigDecimal()>=BigDecimal("6")){"Mỗi ô phải >= 6 USDT"}
            prefs.edit().apply {
                putString("key",key.text.toString().trim());putString("secret",secret.text.toString())
                putString("g40step",step.text.toString());putString("g40lev",lev.text.toString())
                putString("g40profit",profit.text.toString());putString("g40loss",loss.text.toString())
                for((cell,e) in inputs)putString("g40cell$cell",e.text.toString())
                apply()
            }
        }
        button("LƯU 40 Ô VÀ CẤU HÌNH"){save();status.text="Đã lưu mã hóa 40 ô"}
        button("▶ CHẠY BOT 2 CHIỀU"){save();val act=if(mode.selectedItemPosition==0) Grid40Service.START_SIM else Grid40Service.START_DEMO
            if(mode.selectedItemPosition==1)require(key.text.isNotBlank()&&secret.text.isNotBlank()){"Thiếu API Demo"}
            startForegroundService(Intent(this,Grid40Service::class.java).apply{action=act})
            status.text="Đã yêu cầu chạy "+if(mode.selectedItemPosition==0)"mô phỏng" else "Demo API"
        }
        button("Ⅱ TẠM DỪNG MỞ LỆNH"){startService(Intent(this,Grid40Service::class.java).apply{action=Grid40Service.PAUSE});status.text="Đã yêu cầu tạm dừng"}
        button("■ DỪNG BOT (không tự đóng vị thế)"){startService(Intent(this,Grid40Service::class.java).apply{action=Grid40Service.STOP});status.text="Đã yêu cầu dừng. Kiểm tra các vị thế đang mở"}
        button("ĐÓNG TẤT CẢ LONG + SHORT (DEMO)"){startService(Intent(this,Grid40Service::class.java).apply{action=Grid40Service.CLOSE});status.text="Đã yêu cầu đóng toàn bộ BTCUSDT Demo"}
        val holder=LinearLayout(this).apply{orientation=1}
        holder.addView(status)
        button("LÀM MỚI TRẠNG THÁI"){val st=getSharedPreferences("grid40_status",MODE_PRIVATE);status.text=st.getString("status","Chưa chạy")?:""}
        root.addView(TextView(this).apply{text="LƯU Ý: 6 USDT có thể dưới mức lệnh tối thiểu của BTCUSDT. Đang kiểm thử phần mềm; không dùng tiền thật. Không bảo đảm chạy 24/7 trên Android.";textSize=12f})
        val scroll=ScrollView(this);scroll.addView(root);setContentView(scroll)
    }
}

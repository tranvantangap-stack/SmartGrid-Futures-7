package com.smartgrid.futures

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

open class Grid40Activity:Activity(){
    protected open val slot=1
    private fun alive()=Grid40Service.isAlive(slot)
    private fun slotStatus()=GridSlots.status(this,slot)
    private lateinit var apiPrefs:android.content.SharedPreferences
    private lateinit var otherPrefs:android.content.SharedPreferences
    private lateinit var slotSummary1:TextView
    private lateinit var slotSummary2:TextView
    private lateinit var slot2Button:Button
    private lateinit var enableSecond:CheckBox
    private val bg=0xff0b1220.toInt()
    private val cardColor=0xff142035.toInt()
    private val fieldColor=0xff091526.toInt()
    private val textColor=0xffe9f1fc.toInt()
    private val muted=0xffa5b9ce.toInt()
    private val gold=0xfff0c46c.toInt()
    private val green=0xff18b981.toInt()
    private val red=0xffe65364.toInt()
    private lateinit var prefs:android.content.SharedPreferences
    private lateinit var status:TextView
    private lateinit var pairHeader:TextView
    private lateinit var quoteHeader:TextView
    private lateinit var pairIndicator:TextView
    private lateinit var scannerInfo:TextView
    private lateinit var moversList:LinearLayout
    private lateinit var scanButton:Button
    private lateinit var emergencyButton:Button
    private val pairButtons=mutableListOf<Button>()
    @Volatile private var selectedPair=DemoPairs.BTC
    private var scanner:java.util.concurrent.ExecutorService?=null
    private var scanning=false
    private var scanGeneration=0
    private var movers=emptyList<DemoMover>()
    private lateinit var quote:TextView
    private lateinit var delta:TextView
    private lateinit var quoteTime:TextView
    private lateinit var pnl:TextView
    private lateinit var exchangePositionText:TextView
    private lateinit var exchangePositionTime:TextView
    private lateinit var readPositionsButton:Button
    private lateinit var metrics:TextView
    private lateinit var protection:TextView
    private lateinit var log:TextView
    private lateinit var apiSaved:TextView
    private lateinit var authResult:TextView
    private lateinit var key:EditText
    private lateinit var secret:EditText
    private lateinit var step:EditText
    private lateinit var leverage:EditText
    private lateinit var profit:EditText
    private lateinit var loss:EditText
    private lateinit var trail:EditText
    private lateinit var activation:EditText
    private lateinit var giveback:EditText
    private lateinit var every:CheckBox
    private lateinit var autoRestart:CheckBox
    private lateinit var startButton:Button
    private lateinit var stopButton:Button
    private val inputs=linkedMapOf<Int,EditText>()
    private val priceLabels=linkedMapOf<Int,TextView>()
    private val handler=Handler(Looper.getMainLooper())
    private var feed:ScheduledExecutorService?=null
    private var priorQuote:BigDecimal?=null
    private var lastQuoteAt=0L
    private val refresh=object:Runnable{override fun run(){refreshStatus();handler.postDelayed(this,1000)}}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun rounded(color:Int,r:Int=14,stroke:Int?=null)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(r).toFloat();if(stroke!=null)setStroke(dp(1),stroke)
    }
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun label(value:String,size:Float=13f,color:Int=muted,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size;setTextColor(color);if(bold)setTypeface(null,Typeface.BOLD)
    }
    private fun add(parent:LinearLayout,child:View,top:Int=0,bottom:Int=0){
        parent.addView(child,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(top);bottomMargin=dp(bottom)})
    }
    private fun section(parent:LinearLayout,name:String):LinearLayout{
        val v=col().apply{background=rounded(cardColor);setPadding(dp(14),dp(12),dp(14),dp(12))}
        if(name.isNotBlank())add(v,label(name,15f,textColor,true),0,8)
        add(parent,v,10);return v
    }
    private fun field(parent:LinearLayout,name:String,value:String,input:Int=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL):EditText{
        add(parent,label(name),6,3)
        val f=EditText(this).apply{
            setSingleLine(true);inputType=input;setText(value);setTextColor(textColor);setHintTextColor(muted)
            textSize=15f;setPadding(dp(10),dp(8),dp(10),dp(8));background=rounded(fieldColor,8,0xff30425a.toInt())
            setSelectAllOnFocus(false);minHeight=dp(45)
        };add(parent,f);return f
    }
    private fun showError(e:Exception){
        val msg="BỊ LỖI: "+(e.message?:"Không rõ lỗi")
        status.text=msg
        slotStatus().edit().putString("status",msg).apply()
    }
    private fun button(textValue:String,color:Int=0xff293d55.toInt(),callback:()->Unit)=Button(this).apply{
        text=textValue;isAllCaps=false;textSize=14f;setTypeface(null,Typeface.BOLD);setTextColor(Color.WHITE)
        background=rounded(color,9);minHeight=dp(46);setPadding(dp(9),dp(7),dp(9),dp(7))
        setOnClickListener{try{callback()}catch(e:Exception){showError(e)}}
    }
    private fun two(parent:LinearLayout,a:View,b:View){
        val r=row();r.addView(a,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(5)})
        r.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(5)});add(parent,r,8)
    }
    private fun check(parent:LinearLayout,name:String,checked:Boolean):CheckBox{
        val c=CheckBox(this).apply{text=name;isChecked=checked;setTextColor(textColor);buttonTintList=android.content.res.ColorStateList.valueOf(gold)}
        add(parent,c,5);return c
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.statusBarColor=bg;window.navigationBarColor=bg
        prefs=Grid40Store.prefs(this,slot)
        apiPrefs=Grid40Store.prefs(this,1)
        otherPrefs=Grid40Store.prefs(this,GridSlots.other(slot))
        selectedPair=Grid40Store.tradeSymbol(prefs)
        val s=slotStatus()
        if(s.getBoolean("running",false)&&!alive())s.edit().putBoolean("running",false).putString("status",if(hasSession())"Phiên lưu đang chờ khôi phục" else "BOT ĐÃ DỪNG").apply()
        val root=col().apply{setPadding(dp(13),dp(10),dp(13),dp(24));setBackgroundColor(bg)}
        add(root,label("SUPPER MAN",32f,gold,true))
        val slotsCard=section(root,"HAI CẶP GIAO DỊCH")
        slotSummary1=label("Cặp 1",14f,textColor,true);add(slotsCard,slotSummary1,1)
        slotSummary2=label("Cặp 2",14f,textColor,true);add(slotsCard,slotSummary2,5)
        enableSecond=check(slotsCard,"Bật cặp 2 (tùy chọn)",GridSlots.secondEnabled(apiPrefs))
        val first=button(if(slot==1)"✓ CẶP 1" else "CẶP 1",if(slot==1)green else 0xff304e74.toInt()){openSlot(1)}
        slot2Button=button(if(slot==2)"✓ CẶP 2" else "CẶP 2",if(slot==2)green else 0xff304e74.toInt()){openSlot(2)}
        two(slotsCard,first,slot2Button)
        enableSecond.setOnCheckedChangeListener{_,checked->
            if(checked==GridSlots.secondEnabled(apiPrefs))return@setOnCheckedChangeListener
            try{
                if(!checked){val p2=Grid40Store.prefs(this,2);require(!Grid40Service.isAlive(2)&&!Grid40Store.locked(p2)){"Dừng cặp 2 và đối chiếu vị thế/lệnh trước khi tắt"} }
                check(apiPrefs.edit().putBoolean(GridSlots.SECOND_ENABLED,checked).commit()){"Không lưu được lựa chọn"}
                if(!checked&&slot==2)openSlot(1) else refreshSlots()
            }catch(e:Exception){enableSecond.isChecked=GridSlots.secondEnabled(apiPrefs);showError(e)}
        }
        add(slotsCard,label("Mỗi cặp có thông số riêng. Chọn Cặp 1 hoặc Cặp 2 để cấu hình và bật/tắt độc lập. Lưu thông số trước khi chuyển cặp.",12f,muted),4)
        pairHeader=label("CẶP $slot • $selectedPair  /  DEMO  •  V4.0",12f,muted,true);add(root,pairHeader,0,4)
        val market=section(root,"")
        quoteHeader=label("GIÁ $selectedPair • DEMO",15f,textColor,true);add(market,quoteHeader,0,8)
        quote=label("—",33f,textColor,true);add(market,quote)
        delta=label("Chờ báo giá trực tiếp",14f,muted);add(market,delta,3)
        quoteTime=label("Chưa có dữ liệu",12f,muted);add(market,quoteTime,3)
        val scanCard=section(root,"QUÉT THỊ TRƯỜNG • 24 GIỜ")
        pairIndicator=label("Đang chọn: $selectedPair",16f,gold,true);add(scanCard,pairIndicator)
        add(scanCard,label("Top 4 tăng + top 4 giảm theo % • Futures USDT vĩnh cửu đang giao dịch • Không tự đổi cặp",12f,muted),4)
        scanButton=button("↻ QUÉT 8 CẶP",0xff304e74.toInt()){scanMarket()}
        val btc=button("CHỌN BTCUSDT"){choosePair(DemoPairs.BTC)};btc.tag=DemoPairs.BTC;pairButtons.add(btc)
        two(scanCard,scanButton,btc)
        scannerInfo=label("Chưa quét",12f,muted);add(scanCard,scannerInfo,8)
        moversList=col();add(scanCard,moversList,4)
        val pCard=section(root,"TỔNG LỜI / LỖ")
        pnl=label("— USDT",28f,textColor,true);add(pCard,pnl)
        metrics=label("Lượt: —  |  Ô: —\nLONG —  |  SHORT —",14f,textColor);add(pCard,metrics,4)
        protection=label("Bảo vệ tổng: —\nSL di động: —\nSL dự phòng Binance: —",12f,muted);add(pCard,protection,7)
        val exchangeCard=section(root,"VỊ THẾ THỰC TẾ • BINANCE DEMO")
        exchangePositionText=label("Chưa đọc dữ liệu sàn",14f,textColor,true);add(exchangeCard,exchangePositionText)
        exchangePositionTime=label("Dữ liệu này tách riêng với lưới nội bộ",12f,muted);add(exchangeCard,exchangePositionTime,5)
        readPositionsButton=button("ĐỌC VỊ THẾ TRÊN SÀN"){saveApi();s.edit().putString("authDiag","Đang đọc vị thế Demo…").apply();foreground(Grid40Service.CHECK)}
        add(exchangeCard,readPositionsButton,8)
        val control=section(root,"BẢNG ĐIỀU KHIỂN")
        status=label("Chưa chạy",14f,textColor,true);add(control,status)
        startButton=button("▶ BẬT BOT",red){startBot()}
        stopButton=button("■ TẮT BOT",0xff069466.toInt()){stopBot()}
        two(control,startButton,stopButton)
        two(control,button("Ⅱ Tạm dừng"){command(Grid40Service.PAUSE)},button("▶ Tiếp tục"){command(Grid40Service.RESUME)})
        add(control,button("ĐÓNG TỔNG LONG + SHORT",0xff3d506b.toInt()){stopBot()},8)
        autoRestart=check(control,"Tự khôi phục sau gián đoạn",prefs.getBoolean(Grid40Store.AUTORESTART,true))
        autoRestart.setOnCheckedChangeListener{_,checked->prefs.edit().putBoolean(Grid40Store.AUTORESTART,checked).commit()}
        add(control,button("CÀI ĐẶT PIN CHẠY NỀN"){startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+packageName)))},4)
        val aps=section(root,"KẾT NỐI BINANCE DEMO")
        val password=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        key=field(aps,"API Key Demo (HMAC, dùng chung)",apiPrefs.getString("key","")?:"",password)
        secret=field(aps,"API Secret Demo (HMAC, dùng chung)",apiPrefs.getString("secret","")?:"",password)
        key.transformationMethod=android.text.method.PasswordTransformationMethod.getInstance()
        secret.transformationMethod=android.text.method.PasswordTransformationMethod.getInstance()
        check(aps,"Hiện API và Secret • chặn chụp màn hình",false).setOnCheckedChangeListener{_,checked->
            if(checked)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            for(f in listOf(key,secret)){
                f.transformationMethod=if(checked)null else android.text.method.PasswordTransformationMethod.getInstance()
                f.setSelection(f.text.length)
            }
            if(!checked)window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        apiSaved=label(if(apiPrefs.getString("key","").isNullOrBlank())"Chưa lưu API Demo" else "API Demo đã lưu mã hóa",13f,gold);add(aps,apiSaved,4)
        two(aps,button("LƯU API"){saveApi();status.text="Đã lưu API"},
            button("KIỂM TRA API"){
                try{
                    saveApi()
                    s.edit().putString("authDiag","Đang kiểm tra kết nối chỉ đọc…").apply()
                    foreground(Grid40Service.CHECK)
                }catch(e:Exception){
                    s.edit().putString("authDiag","✗ "+(e.message?:"Không rõ lỗi")).apply()
                    throw e
                }
            })
        authResult=label("Chưa kiểm tra API",13f,muted);add(aps,authResult,10)
        add(aps,label("Dùng bộ API Key + Secret HMAC tạo tại Binance Demo. Không gửi khóa qua ảnh hoặc tin nhắn.",12f,muted),7)
        add(aps,label("API chỉ gửi đến demo-fapi.binance.com. Không có chế độ tiền thật, không mô phỏng giá.",12f,muted),7)
        emergencyButton=button("ĐÓNG KHẨN CẤP $selectedPair DEMO",0xffa82f43.toInt()){emergency()};add(aps,emergencyButton,8)
        val showSettings=check(root,"Hiện thông số cặp $slot",prefs.getBoolean(GridSlots.SHOW_SETTINGS,false))
        val settingsGroup=col();add(root,settingsGroup)
        settingsGroup.visibility=if(showSettings.isChecked)View.VISIBLE else View.GONE
        showSettings.setOnCheckedChangeListener{_,checked->settingsGroup.visibility=if(checked)View.VISIBLE else View.GONE;prefs.edit().putBoolean(GridSlots.SHOW_SETTINGS,checked).apply()}
        val risk=section(settingsGroup,"CẤU HÌNH LƯỚI & BẢO VỆ • CẶP $slot")
        step=field(risk,"Bước giá (%) • 0.01 – 100",prefs.getString("g40step","0.2")?:"0.2")
        leverage=field(risk,"Đòn bẩy • 1 – 5",prefs.getString("g40lev","1")?:"1",InputType.TYPE_CLASS_NUMBER)
        add(risk,label("Chốt lời từng lệnh: 2 ô lưới",13f,gold,true),7)
        every=check(risk,"Vào từng ô (tắt: 1 → 3 → 5…)",prefs.getBoolean("g40every",false))
        trail=field(risk,"Cắt lỗ di động • 1 – 3 ô",prefs.getString("smTrail","1")?:"1",InputType.TYPE_CLASS_NUMBER)
        activation=field(risk,"Kích hoạt bảo vệ tổng khi lời (USDT) • 0 = tắt",prefs.getString("smActivation","5")?:"5")
        giveback=field(risk,"Cho phép giảm từ đỉnh P/L (USDT)",prefs.getString("smGiveback","1")?:"1")
        profit=field(risk,"TP tổng cố định (USDT) • 0 = tắt",prefs.getString("g40profit","0")?:"0")
        loss=field(risk,"SL tổng cố định (USDT, nhập số dương)",prefs.getString("g40loss","15")?:"15")
        add(risk,label("SL dự phòng được gửi tới Binance khi mở vị thế đầu tiên mỗi chiều; SL di động được theo dõi bởi bot.",12f,muted),8)
        val grids=section(settingsGroup,"30 Ô LƯỚI • TIỀN MỖI LỆNH")
        add(grids,label("Giá trị vị thế USDT từ 6; Binance có thể yêu cầu mức tối thiểu lớn hơn. Vuốt ngang để chỉnh toàn bộ.",12f,muted))
        val fillAll=field(grids,"Điền cùng giá trị cho cả 30 ô",prefs.getString("g40cell1","6")?:"6")
        add(grids,button("ÁP DỤNG CHO 30 Ô"){
            val n=fillAll.text.toString().toBigDecimal();require(n>=BigDecimal("6")){"Mỗi ô cần từ 6 USDT"}
            inputs.values.forEach{it.setText(n.toPlainString())}
        },5)
        for(direction in listOf(1,-1)){
            val c=if(direction>0)green else red
            add(grids,label(if(direction>0)"LONG  +1 … +15" else "SHORT  -1 … -15",16f,c,true),10,5)
            val bar=row()
            for(i in 0..15){
                val cell=i*direction
                val tile=col().apply{background=rounded(fieldColor,8,0xff30425a.toInt());setPadding(dp(6),dp(7),dp(6),dp(6))}
                add(tile,label(if(cell>0)"+$cell" else "$cell",15f,c,true).apply{gravity=Gravity.CENTER})
                val pl=label("—",12f,muted).apply{gravity=Gravity.CENTER};add(tile,pl,4)
                if(i!=0){
                    priceLabels[cell]=pl
                    val f=EditText(this).apply{setSingleLine(true);inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                        setText(prefs.getString("g40cell$cell","6")?:"6");setTextColor(textColor);textSize=15f;gravity=Gravity.CENTER
                        setPadding(dp(4),dp(6),dp(4),dp(6));background=rounded(0xff1c2f45.toInt(),6)}
                    inputs[cell]=f;add(tile,f,5)
                }else add(tile,label("Neo",12f,muted).apply{gravity=Gravity.CENTER},6)
                bar.addView(tile,LinearLayout.LayoutParams(dp(100),dp(104)).apply{marginEnd=dp(5)})
            }
            add(grids,HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=true;addView(bar)},3)
        }
        add(grids,button("LƯU CẤU HÌNH 30 Ô",0xff304e74.toInt()){saveConfig();status.text="Đã lưu cấu hình"},8)
        val histToggle=check(root,"Hiện nhật ký cặp $slot",false)
        val hist=section(root,"NHẬT KÝ GIAO DỊCH")
        hist.visibility=View.GONE;histToggle.setOnCheckedChangeListener{_,checked->hist.visibility=if(checked)View.VISIBLE else View.GONE}
        log=label("Chưa có lệnh",13f,muted);add(hist,log)
        val scroll=ScrollView(this).apply{isFillViewport=true;addView(root)}
        setContentView(scroll)
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),40)
        refreshSlots();handler.post(refresh)
    }
    private fun refreshSlots(){
        if(!::slotSummary1.isInitialized)return
        for(i in 1..2){
            val p=if(i==slot)prefs else otherPrefs
            val saved=GridSlots.status(this,i)
            val locked=Grid40Store.locked(p)
            val running=Grid40Service.isAlive(i)
            val enabled=i==1||GridSlots.secondEnabled(apiPrefs)||locked||running
            val text=if(!enabled)"Cặp 2 • Chưa bật" else "Cặp $i • "+Grid40Store.tradeSymbol(p)+" • "+when{
                running->"Đang hoạt động/kiểm tra"
                locked->"Còn phiên cần đối chiếu"
                else->"Đã dừng"
            }+(saved.getString("pnl",null)?.takeIf{running&&!p.getBoolean(Grid40Store.PENDING,false)}?.let{" | P/L $it USDT"}?:"")
            val target=if(i==1)slotSummary1 else slotSummary2
            target.text=text;target.setTextColor(if(running)green else if(locked)red else textColor)
        }
        slot2Button.isEnabled=GridSlots.secondEnabled(apiPrefs)||Grid40Service.isAlive(2)||Grid40Store.locked(if(slot==2)prefs else otherPrefs)
    }
    private fun openSlot(target:Int){
        if(target==slot)return
        if(target==2)require(GridSlots.secondEnabled(apiPrefs)||Grid40Service.isAlive(2)||Grid40Store.locked(otherPrefs)){"Tích Bật cặp 2 trước"}
        // Navigation does not interrupt the foreground service. Configuration saves remain explicit.
        startActivity(Intent(this,GridSlots.activityClass(target)));finish()
    }
    private fun pairAvailable(pair:String,emergency:Boolean=false):Boolean{
        val otherSlot=GridSlots.other(slot)
        val reserved=Grid40Store.locked(otherPrefs)||Grid40Service.isAlive(otherSlot)||(!emergency&&GridSlots.secondEnabled(apiPrefs))
        return GridSlots.compatible(pair,Grid40Store.tradeSymbol(otherPrefs),reserved)
    }
    private fun canChangePair()=!alive()&&!Grid40Store.locked(prefs)
    private fun choosePair(pair:String){
        DemoPairs.requireSymbol(pair)
        require(canChangePair()){"Dừng bot và xác nhận đã đóng vị thế/lệnh của phiên cũ trước khi đổi cặp"}
        if(pair==selectedPair)return
        require(pairAvailable(pair)){"Cặp $pair đã được cặp ${GridSlots.other(slot)} chọn. Hãy chọn cặp khác."}
        check(pair==DemoPairs.BTC||movers.any{it.symbol==pair}){"Hãy quét lại thị trường"}
        AlertDialog.Builder(this).setTitle("Chọn $pair?")
            .setMessage("Chỉ đổi cặp được chọn, chưa mở lệnh. Bot sẽ dùng cấu hình lưới hiện tại; kiểm tra lại giá trị lệnh và TP/SL trước khi bật.")
            .setNegativeButton("Hủy",null).setPositiveButton("Chọn"){_,_->
                try{
                    require(canChangePair()){"Phiên đã hoạt động hoặc còn vị thế chưa xác nhận"}
                    require(pairAvailable(pair)){"Cặp đã được bot khác chọn"}
                    check(prefs.edit().putString(Grid40Store.SELECTED_PAIR,pair).remove(Grid40Store.SESSION_PAIR).commit()){"Không lưu được cặp"}
                    selectedPair=pair;priorQuote=null;lastQuoteAt=0L
                    quote.text="—";delta.text="Chờ giá $pair";quoteTime.text="Đang cập nhật giá"
                    val ed=slotStatus().edit()
                    for(k in listOf("pnl","anchor","cell","legs","peak","floor","serverStop","localStops","gridPrices","history","price","quoteTime","authDiag","tradePair","exchangePair","exchangePositions","exchangePositionTime"))ed.remove(k)
                    ed.putString("status","ĐÃ CHỌN $pair • Chưa bật bot").apply()
                    priceLabels.values.forEach{it.text="—"}
                    refreshStatus();renderMovers()
                }catch(e:Exception){showError(e)}
            }.show()
    }
    private fun renderMovers(){
        moversList.removeAllViews()
        if(pairButtons.size>1)pairButtons.subList(1,pairButtons.size).clear()
        for(up in listOf(true,false)){
            val group=movers.filter{(it.percent.signum()>0)==up}
            val color=if(up)green else red
            add(moversList,label(if(up)"↑ TĂNG MẠNH" else "↓ GIẢM MẠNH",13f,color,true),8,2)
            if(group.isEmpty())add(moversList,label("Không có cặp phù hợp",12f,muted),3)
            for(m in group){
                val line=row().apply{background=rounded(fieldColor,8);setPadding(dp(8),dp(6),dp(6),dp(6))}
                val info=col()
                add(info,label(m.symbol+"  "+(if(up)"+" else "")+m.percent.setScale(2,RoundingMode.HALF_UP).toPlainString()+"%",15f,color,true))
                add(info,label("Giá "+DemoPairs.price(m.price)+" • KL "+m.volume.setScale(0,RoundingMode.HALF_UP).toPlainString()+" USDT",11f,muted),3)
                line.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                val pick=button(if(m.symbol==selectedPair)"ĐÃ CHỌN" else if(!pairAvailable(m.symbol))"CẶP KIA" else "CHỌN",if(m.symbol==selectedPair)0xff069466.toInt() else 0xff304e74.toInt()){choosePair(m.symbol)}
                pick.tag=m.symbol;pairButtons.add(pick);pick.isEnabled=canChangePair()&&m.symbol!=selectedPair&&pairAvailable(m.symbol)
                line.addView(pick,LinearLayout.LayoutParams(dp(92),-2).apply{marginStart=dp(5)})
                add(moversList,line,5)
            }
        }
    }
    private fun scanMarket(){
        val exec=scanner?:return
        if(scanning)return
        scanning=true;scanButton.isEnabled=false;scannerInfo.text="Đang lấy dữ liệu trực tiếp từ Binance Demo…"
        val ticket=++scanGeneration
        movers=emptyList();moversList.removeAllViews()
        if(pairButtons.size>1)pairButtons.subList(1,pairButtons.size).clear()
        exec.submit{
            val result=runCatching{GridDemoApi("","").movers24h()}
            handler.post{
                if(isDestroyed||ticket!=scanGeneration)return@post
                scanning=false;scanButton.isEnabled=true
                result.onSuccess{rows->
                    movers=rows;renderMovers()
                    scannerInfo.text="Cập nhật "+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date())+" • "+rows.size+" cặp"
                    scannerInfo.setTextColor(muted)
                }.onFailure{
                    scannerInfo.text="Không lấy được dữ liệu quét Demo • Bấm quét lại"
                    scannerInfo.setTextColor(red)
                }
            }
        }
    }
    private fun hasSession()=!prefs.getString(Grid40Store.ACTIVE,"").isNullOrBlank()
    private fun canEdit()= !alive()&&!hasSession()
    private fun saveApi(){
        require(canEdit()){"Dừng phiên hiện tại trước khi đổi API"}
        val k=key.text.toString().trim();val s=secret.text.toString().trim()
        GridDemoSigning.validate(k,s)
        val changed=k!=apiPrefs.getString("key","")||s!=apiPrefs.getString("secret","")
        if(changed){
            require(!Grid40Store.locked(prefs)&&!Grid40Store.locked(otherPrefs)&&!Grid40Service.isAlive(GridSlots.other(slot))){"Dừng và đối chiếu cả hai cặp trước khi thay API dùng chung"}
            check(apiPrefs.edit().putString("key",k).putString("secret",s).commit()){"Không lưu được API"}
            for(i in 1..2)GridSlots.status(this,i).edit().remove("authDiag").remove("exchangePositionTime").remove("exchangePositions").remove("exchangePair").apply()
        }
        apiSaved.text="Đã lưu mã hóa • Key ${k.length} ký tự • Secret ${s.length} ký tự"
    }
    private fun saveConfig(){
        require(canEdit()){"Dừng phiên trước khi đổi cấu hình"}
        require(step.text.toString().toBigDecimal() in BigDecimal("0.01")..BigDecimal("100")){"Bước giá ngoài phạm vi"}
        require(leverage.text.toString().toInt() in 1..5){"Đòn bẩy ngoài phạm vi"}
        require(trail.text.toString().toInt() in 1..3){"SL di động phải từ 1 đến 3 ô"}
        val a=activation.text.toString().toBigDecimal();val g=giveback.text.toString().toBigDecimal()
        require(a.signum()>=0&&g.signum()>0&&(a.signum()==0||a>g)){"Mức kích hoạt bảo vệ tổng phải lớn hơn mức giảm"}
        require(profit.text.toString().toBigDecimal().signum()>=0&&loss.text.toString().toBigDecimal().signum()>0){"TP/SL tổng không hợp lệ"}
        require(inputs.values.all{it.text.toString().toBigDecimal()>=BigDecimal("6")}){"Mỗi ô phải ít nhất 6 USDT"}
        val ed=prefs.edit().putString("g40step",step.text.toString()).putString("g40lev",leverage.text.toString())
            .putString("smTrail",trail.text.toString()).putString("smActivation",activation.text.toString()).putString("smGiveback",giveback.text.toString())
            .putString("g40profit",profit.text.toString()).putString("g40loss",loss.text.toString()).putBoolean("g40every",every.isChecked)
        for((cell,f) in inputs)ed.putString("g40cell$cell",f.text.toString())
        check(ed.commit()){"Không lưu được cấu hình"}
    }
    private fun foreground(a:String,confirmedPair:String?=null){startForegroundService(Intent(this,GridSlots.serviceClass(slot)).setAction(a).putExtra("confirmedPair",confirmedPair))}
    private fun command(a:String){require(alive()){"Bot chưa chạy"};startService(Intent(this,GridSlots.serviceClass(slot)).setAction(a))}
    private fun startBot(){
        if(hasSession()){foreground(Grid40Service.RECOVER);return}
        require(!alive()){"Bot đang hoạt động"}
        require(!Grid40Store.locked(prefs)){"Còn phiên chưa xác nhận đóng. Kiểm tra Binance trước."}
        if(slot==2)require(GridSlots.secondEnabled(apiPrefs)){"Tích Bật cặp 2 trước"}
        val pair=Grid40Store.tradeSymbol(prefs)
        require(pairAvailable(pair)){"Cặp đã được bot kia chọn; chọn coin khác"}
        saveConfig();saveApi()
        AlertDialog.Builder(this).setTitle("BẬT CẶP $slot • $pair")
            .setMessage("Bot sẽ giao dịch $pair trên Binance Futures Demo. Không mở vị thế cặp này ngoài bot và không dùng API thật.")
            .setNegativeButton("Hủy",null).setPositiveButton("Bật"){_,_->foreground(Grid40Service.START_DEMO,pair)}.show()
    }
    private fun stopBot(){
        if(!alive()&&!hasSession()){
            require(prefs.getBoolean("g40unresolved",false)||prefs.getBoolean(Grid40Store.PENDING,false)){"Bot đã dừng"};emergency();return
        }
        AlertDialog.Builder(this).setTitle("Tắt bot và đóng vị thế?")
            .setMessage("Đóng các vị thế do bot quản lý, hủy SL dự phòng khi vị thế đã hết, rồi dừng.")
            .setNegativeButton("Hủy",null).setPositiveButton("Đóng & tắt"){_,_->
                if(alive())command(Grid40Service.CLOSE) else{
                    prefs.edit().putBoolean(Grid40Store.CLOSING,true).commit();foreground(Grid40Service.RECOVER)
                }
            }.show()
    }
    private fun emergency(){
        require(!alive()){"Nếu bot đang chạy, dùng nút Tắt bot"}
        val pair=Grid40Store.tradeSymbol(prefs)
        require(pairAvailable(pair,true)){"Cặp này thuộc phiên bot kia. Không đóng nhầm vị thế."}
        AlertDialog.Builder(this).setTitle("Đóng khẩn cấp $pair Demo?")
            .setMessage("Đóng TOÀN BỘ vị thế $pair Demo bằng API đã lưu, kể cả vị thế tự mở; hủy SL do SUPPER MAN tạo cho cặp này.")
            .setNegativeButton("Hủy",null).setPositiveButton("Xác nhận"){_,_->foreground(Grid40Service.EMERGENCY,pair)}.show()
    }
    private fun refreshStatus(){
        if(!::status.isInitialized)return
        val st=slotStatus()
        val statusText=st.getString("status","Chưa chạy")?:""
        refreshSlots()
        pairHeader.text="CẶP $slot • $selectedPair  /  DEMO  •  V4.0"
        quoteHeader.text="GIÁ $selectedPair • DEMO"
        pairIndicator.text="Đang chọn: $selectedPair"+if(canChangePair())"" else " • Khóa đổi cặp khi còn phiên"
        emergencyButton.text="ĐÓNG KHẨN CẤP $selectedPair DEMO"
        for((i,b) in pairButtons.withIndex()){
            val pair=b.tag as? String?:continue
            val available=pairAvailable(pair)
            b.isEnabled=canChangePair()&&pair!=selectedPair&&available
            if(i>0)b.text=if(pair==selectedPair)"ĐÃ CHỌN" else if(!available)"CẶP KIA" else "CHỌN"
        }
        status.text=statusText
        val diag=st.getString("authDiag","Chưa kiểm tra API")?:""
        authResult.text=diag
        authResult.setTextColor(if(diag.contains("✗"))red else if(diag.contains("THÀNH CÔNG"))green else muted)
        status.setTextColor(if(statusText.contains("LỖI")||statusText.contains("MẤT KẾT NỐI"))red else if(st.getBoolean("running",false))green else muted)
        val n=st.getString("pnl","—")?:"—";pnl.text="$n USDT";pnl.setTextColor(if(n.startsWith("-"))red else if(n=="—")textColor else green)
        metrics.text="Neo 0: "+st.getString("anchor","—")+"  |  Ô: "+st.getString("cell","—")+"\n"+st.getString("legs","LONG — | SHORT —")
        protection.text="Đỉnh P/L: "+st.getString("peak","—")+"  |  Sàn bảo vệ: "+st.getString("floor","—")+
            "\nSL di động: "+st.getString("localStops","—")+"\nSL dự phòng Binance: "+st.getString("serverStop","—")
        log.text=st.getString("history","Chưa có lệnh")
        val prices=(st.getString("gridPrices","")?:"").split("|")
        if(prices.size==31)for((c,l) in priceLabels)l.text=prices[c+15]
        if(lastQuoteAt>0&&System.currentTimeMillis()-lastQuoteAt>12000){
            quoteTime.text="MẤT KẾT NỐI • Giá cũ";quoteTime.setTextColor(red)
        }
        val samePair=st.getString("exchangePair","")==selectedPair
        val readAt=if(samePair)st.getLong("exchangePositionTime",0) else 0L
        exchangePositionText.text=if(samePair)st.getString("exchangePositions","Chưa đọc dữ liệu sàn") else "Chưa đọc vị thế $selectedPair"
        exchangePositionTime.text=if(readAt>0) "Đọc lúc "+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(readAt))+
            if(System.currentTimeMillis()-readAt>15000)" • Dữ liệu cũ, hãy đọc lại" else " • $selectedPair" else "Chưa xác nhận — kiểm tra trực tiếp trên sàn"
        readPositionsButton.isEnabled=canEdit()
        val uncertain=prefs.getBoolean(Grid40Store.PENDING,false)||(!alive()&&!hasSession()&&prefs.getBoolean("g40unresolved",false))
        if(uncertain){
            pnl.text="CHƯA XÁC NHẬN";pnl.setTextColor(red)
            metrics.text="Có thể đã khớp lệnh • Kiểm tra vị thế $selectedPair trên Binance Demo\n"+(prefs.getString(Grid40Store.PENDING_ID,null)?.let{"Mã lệnh: $it"}?:"Không có mã lệnh lưu từ bản cũ")
            protection.text="SL dự phòng: CHƯA XÁC NHẬN • Kiểm tra trực tiếp trên sàn"
        }
        startButton.isEnabled=!alive()&&!uncertain&&(hasSession()||pairAvailable(selectedPair))&&(slot==1||GridSlots.secondEnabled(apiPrefs)||hasSession())
        startButton.alpha=if(startButton.isEnabled)1f else 0.65f
    }
    override fun onStart(){
        super.onStart()
        scanner=Executors.newSingleThreadExecutor();scanMarket()
        var activeMarket=GridDemoApi("","",selectedPair)
        var feedPair=selectedPair
        feed=Executors.newSingleThreadScheduledExecutor().also{executor->
            executor.scheduleAtFixedRate({
                try{
                    val pair=selectedPair
                    if(pair!=feedPair){feedPair=pair;activeMarket=GridDemoApi("","",pair)}
                    val current=activeMarket.price()
                    require(current.signum()>0)
                    handler.post{
                        if(isDestroyed||pair!=selectedPair)return@post
                        val old=priorQuote;priorQuote=current;lastQuoteAt=System.currentTimeMillis()
                        quote.text=DemoPairs.price(current)+" USDT"
                        if(old!=null&&old.signum()>0){
                            val change=current-old
                            val pct=change.multiply(BigDecimal("100")).divide(old,4,RoundingMode.HALF_UP)
                            delta.text=(if(change.signum()>=0)"▲ +" else "▼ ")+DemoPairs.price(change)+" USDT  ("+pct+"%)"
                            delta.setTextColor(if(change.signum()>=0)green else red)
                        }else{delta.text="Đã nhận giá từ Binance Demo";delta.setTextColor(muted)}
                        quoteTime.text="Cập nhật "+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(lastQuoteAt))+" • mỗi 3 giây"
                        quoteTime.setTextColor(muted)
                    }
                }catch(e:Exception){val failedPair=feedPair;handler.post{if(!isDestroyed&&failedPair==selectedPair){quoteTime.text="MẤT KẾT NỐI • Đang thử lại";quoteTime.setTextColor(red)}}}
            },0,3,TimeUnit.SECONDS)
        }
    }
    override fun onResume(){
        super.onResume()
        if(::prefs.isInitialized)for(i in 1..2){
            val p=if(i==slot)prefs else otherPrefs
            if(!p.getString(Grid40Store.ACTIVE,"").isNullOrBlank()&&!Grid40Service.isAlive(i)&&p.getBoolean(Grid40Store.AUTORESTART,true)){
                try{startForegroundService(Intent(this,GridSlots.serviceClass(i)).setAction(Grid40Service.RECOVER))}catch(e:Exception){showError(e)}
            }
        }
    }
    override fun onStop(){feed?.shutdownNow();feed=null;scanGeneration++;scanner?.shutdownNow();scanner=null;scanning=false;scanButton.isEnabled=true;super.onStop()}
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy()}
}

class Grid40SecondActivity:Grid40Activity(){ override val slot=2 }

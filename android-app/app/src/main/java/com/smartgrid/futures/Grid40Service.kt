package com.smartgrid.futures

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.util.concurrent.TimeUnit
import java.io.IOException

data class GridFill(val price:BigDecimal,val qty:BigDecimal)
open class Grid40Service:Service(){
 protected open val slot=1
 private val notificationId get()=ID+(slot-1)
 companion object{
    const val START_DEMO="grid40.start.demo"
    const val PAUSE="grid40.pause";const val RESUME="grid40.resume";const val STOP="grid40.stop";const val CLOSE="grid40.close"
    const val CHECK="grid40.check";const val EMERGENCY="grid40.emergency";const val RECOVER="grid40.recover"
    const val CHANNEL="grid40status";const val ID=4010;const val ALERTS="grid40_entry"
    @Volatile var alive=false;private set
    @Volatile private var secondAlive=false
    fun isAlive(slot:Int)=if(slot==1)alive else secondAlive
    private fun markAlive(slot:Int,running:Boolean){if(slot==1)alive=running else secondAlive=running}
 }
 private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var job:Job?=null
 @Volatile private var paused=false
 @Volatile private var stopRequested=false
 @Volatile private var closeRequested=false
 private var wake:PowerManager.WakeLock?=null
 private fun encrypted()=Grid40Store.prefs(this,slot)
 private fun apiPrefs()=Grid40Store.prefs(this,1)
 private fun holdWake(){
    if(wake?.isHeld==true)return
    wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Grid40:Trading:$slot").apply{
        setReferenceCounted(false);acquire()
    }
 }
 private fun releaseWake(){if(wake?.isHeld==true)wake?.release();wake=null}
 private fun alert(title:String,message:String){
    val n=NotificationCompat.Builder(this,ALERTS)
        .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle("Cặp $slot • $title")
        .setContentText(message).setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setContentIntent(PendingIntent.getActivity(this,10+slot,Intent(this,GridSlots.activityClass(slot)),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
    runCatching{getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis()%500000000).toInt()*2+slot+10000,n)}
 }
 private fun statusPrefs()=GridSlots.status(this,slot)
 private fun publishPositionSnapshot(symbol:String,rows:JSONArray){
    val lines=mutableListOf<String>()
    for(i in 0 until rows.length()){
        val pos=rows.getJSONObject(i)
        val qty=BigDecimal(pos.getString("positionAmt")).abs()
        val volume=pos.optString("notional","").toBigDecimalOrNull()?.abs()?.let{fmt(it)+" USDT"}?:"—"
        val entry=pos.optString("entryPrice","").toBigDecimalOrNull()?.takeIf{it.signum()>0}?.let{DemoPairs.price(it)}?:"—"
        val pnl=pos.optString("unRealizedProfit","").toBigDecimalOrNull()?.let{fmt(it)+" USDT"}?:"—"
        lines.add(pos.getString("positionSide")+" • "+DemoPairs.price(qty)+" coin • "+volume+"\nGiá vào: "+entry+" | P/L: "+pnl)
    }
    statusPrefs().edit().putString("exchangePair",symbol).putString("exchangePositions",if(lines.isEmpty())"Không có vị thế mở (sàn xác nhận)" else lines.joinToString("\n"))
        .putLong("exchangePositionTime",System.currentTimeMillis()).apply()
 }
 private fun accountApi(symbol:String,p:android.content.SharedPreferences)=GridDemoApi(
    apiPrefs().getString("key","")?:"",apiPrefs().getString("secret","")?:"",symbol,
    journal={id->check(p.edit().putString(Grid40Store.PENDING_ID,id).commit()){"Không lưu được mã lệnh đang gửi"}},
    onPositions={rows->publishPositionSnapshot(symbol,rows)}
 )
 private fun notification(message:String)=NotificationCompat.Builder(this,CHANNEL)
    .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("SUPPER MAN Demo • Cặp $slot")
    .setContentIntent(PendingIntent.getActivity(this,20+slot,Intent(this,GridSlots.activityClass(slot)),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    .setContentText(message.take(110)).setOngoing(true).build()
 private fun showStatus(message:String){
    statusPrefs().edit().putString("status",message).putLong("seen",System.currentTimeMillis()).apply()
    Log.i("Grid40",message)
    runCatching{getSystemService(NotificationManager::class.java).notify(notificationId,notification(message))}
 }
 override fun onCreate(){
    super.onCreate();markAlive(slot,true)
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"SUPPER MAN • chạy nền",NotificationManager.IMPORTANCE_LOW))
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ALERTS,"Tín hiệu và vào lệnh",NotificationManager.IMPORTANCE_HIGH))
 }
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
    val p=encrypted()
    val requested=intent?.action
    if(job?.isActive==true){
        when(requested){
            PAUSE->{paused=true;p.edit().putBoolean(Grid40Store.PAUSED,true).commit()}
            RESUME->{paused=false;p.edit().putBoolean(Grid40Store.PAUSED,false).commit()}
            STOP->{stopRequested=true;p.edit().remove(Grid40Store.ACTIVE).commit()}
            CLOSE->{closeRequested=true;p.edit().putBoolean(Grid40Store.CLOSING,true).commit()}
        }
        return if(p.getBoolean(Grid40Store.AUTORESTART,true)&&!p.getString(Grid40Store.ACTIVE,"").isNullOrBlank())START_STICKY else START_NOT_STICKY
    }
    val starts=listOf(START_DEMO)
    val saved=p.getString(Grid40Store.ACTIVE,"")?:""
    val recovering=(requested==RECOVER||requested==null||(requested in starts&&saved in starts))
    val action=if(recovering)saved else requested
    if(action !in starts+listOf(CHECK,EMERGENCY)||(requested==null&&!p.getBoolean(Grid40Store.AUTORESTART,true))){
        startForeground(notificationId,notification("Không có phiên hoạt động"));stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY
    }
    if(action==CHECK&&saved.isNotBlank()){startForeground(notificationId,notification("Có phiên cần khôi phục"));val msg="Có phiên cần khôi phục trước khi kiểm tra API";statusPrefs().edit().putString("authDiag",msg).apply();showStatus(msg);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY}
    paused=if(recovering)p.getBoolean(Grid40Store.PAUSED,false) else false
    closeRequested=if(recovering)p.getBoolean(Grid40Store.CLOSING,false) else false
    stopRequested=false
    startForeground(notificationId,notification(if(recovering)"Đang khôi phục phiên lưới" else "Đang khởi động"))
    statusPrefs().edit().putBoolean("running",true).apply()
    if(action in starts||action==EMERGENCY){
        val symbol=Grid40Store.tradeSymbol(p)
        if(!GridSlots.canUse(this,slot,symbol,action==EMERGENCY||recovering)||(!recovering&&action in starts&&slot==2&&!GridSlots.secondEnabled(apiPrefs()))){
            showStatus("DỪNG AN TOÀN • Cặp trùng với bot khác hoặc cặp 2 chưa được bật");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY
        }
    }
    if(action in starts&&!recovering&&Grid40Store.locked(p)){
        showStatus("CÒN PHIÊN CHƯA XÁC NHẬN • Kiểm tra vị thế và đóng an toàn trước khi bắt đầu")
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY
    }
    if(action in starts&&!recovering){
        val confirmed=intent?.getStringExtra("confirmedPair")
        if(confirmed!=null&&confirmed!=Grid40Store.tradeSymbol(p)){
            showStatus("Cặp đã thay đổi sau xác nhận • Bấm bật bot lại");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY
        }
        check(p.edit().putString(Grid40Store.SESSION_PAIR,Grid40Store.tradeSymbol(p)).putString(Grid40Store.ACTIVE,action).remove(Grid40Store.CHECKPOINT)
            .putBoolean(Grid40Store.PAUSED,false).putBoolean(Grid40Store.CLOSING,false).commit()){"Không lưu được phiên"}
    }
    job=worker.launch{
        try{
            holdWake()
            if(action==CHECK||action==EMERGENCY){
                val symbol=Grid40Store.tradeSymbol(p)
                if(action==EMERGENCY)check(intent?.getStringExtra("confirmedPair")==symbol){"Cặp đã thay đổi; xác nhận đóng lại"}
                val api=accountApi(symbol,p)
                if(action==CHECK){
                    val steps=mutableListOf<String>()
                    api.checkConnection { step ->
                        steps.add(step)
                        statusPrefs().edit().putString("authDiag",steps.joinToString("\n")).apply()
                        showStatus("KIỂM TRA API • $step")
                    }
                    statusPrefs().edit().putString("authDiag",steps.joinToString("\n")+"\n✓ KẾT NỐI DEMO THÀNH CÔNG").apply()
                    showStatus("API DEMO KẾT NỐI THÀNH CÔNG • Hedge Mode đã bật")
                }else{
                    api.checkConnection()
                    check(p.edit().putString(Grid40Store.SESSION_PAIR,symbol).putBoolean(Grid40Store.PENDING,true).putBoolean("g40unresolved",true).commit()){"Không lưu được yêu cầu đóng"}
                    check(api.openOrders().length()==0){"$symbol còn lệnh thường đang chờ. Hủy/xác nhận lệnh trên Binance Demo trước khi đóng khẩn cấp."}
                    api.closeAll();api.cancelOurBackups()
                    check(api.positions().length()==0&&api.openOrders().length()==0&&api.openAlgoOrders().length()==0){"$symbol vẫn còn vị thế hoặc lệnh chờ. Kiểm tra Binance Demo; chưa mở lại."}
                    check(p.edit().putBoolean("g40unresolved",false).putBoolean(Grid40Store.PENDING,false).remove(Grid40Store.PENDING_ID).commit()){"Không lưu được kết quả đóng"};Grid40Store.clear(p)
                    statusPrefs().edit().remove("pnl").remove("peak").remove("floor").putString("legs","LONG 0 | SHORT 0 (đã đối chiếu sàn)").putString("serverStop","Không có vị thế/lệnh chờ").putString("localStops","—").apply()
                    showStatus("ĐÃ XÁC NHẬN $symbol Demo • Không còn vị thế và lệnh chờ.")
                }
            }else{
                runGrid(recovering)
                Grid40Store.clear(p)
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            // A pending or externally modified position must never trigger a fresh session automatically.
            if(action in starts)p.edit().remove(Grid40Store.ACTIVE).commit()
            val unresolved=p.getBoolean(Grid40Store.PENDING,false)||p.getBoolean("g40unresolved",false)
            if(unresolved)statusPrefs().edit().remove("pnl").putString("legs","VỊ THẾ CHƯA XÁC NHẬN • Kiểm tra sàn").putString("serverStop","CHƯA XÁC NHẬN").apply()
            val message="BỊ LỖI — NGỪNG MỞ LỆNH: "+(e.message?:"Không rõ lỗi")+if(unresolved)" | CÓ THỂ ĐÃ KHỚP LỆNH. Kiểm tra vị thế và lệnh chờ Demo." else " | Kiểm tra vị thế Demo."
            if(action==CHECK){
                val diag=statusPrefs().getString("authDiag","").orEmpty()
                statusPrefs().edit().putString("authDiag",diag+"\n✗ "+(e.message?:"Không rõ lỗi")).apply()
            }
            showStatus(message);alert("SUPPER MAN • Lỗi an toàn",message)
            if(unresolved&&action!=CHECK){
                // Read only. The saved order is never resubmitted after an ambiguous fill.
                runCatching{accountApi(Grid40Store.tradeSymbol(p),p).positions()}.onFailure{
                    statusPrefs().edit().remove("exchangePositionTime").putString("exchangePositions","Không đọc được vị thế hiện tại; kiểm tra trực tiếp trên Binance Demo").apply()
                }
            }
        }finally{
            releaseWake()
            statusPrefs().edit().putBoolean("running",false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
        }
    }
    return if(action in starts&&p.getBoolean(Grid40Store.AUTORESTART,true))START_STICKY else START_NOT_STICKY
 }
 private suspend fun <T> retryRead(message:String,read:()->T):T{
    var wait=5L
    while(true){
        if(stopRequested)throw IllegalStateException("Đã yêu cầu dừng")
        try{return read()}catch(e:IOException){
            showStatus("MẤT KẾT NỐI • "+message+" • đang thử lại sau "+wait+" giây")
            delay(wait*1000);wait=(wait*2).coerceAtMost(60)
        }
    }
 }
 private fun fmt(x:BigDecimal)=x.setScale(3,RoundingMode.HALF_UP).toPlainString()
 private fun cellName(c:Int)=if(c>0)"+$c" else "$c"
 private suspend fun runGrid(recovering:Boolean){
    val p=encrypted()
    val step=BigDecimal(p.getString("g40step","0.2")?:"0.2")
    val loss=BigDecimal(p.getString("g40loss","15")?:"15")
    val profit=BigDecimal(p.getString("g40profit","0")?:"0")
    val lev=(p.getString("g40lev","1")?:"1").toInt()
    val trail=(p.getString("smTrail","1")?:"1").toInt()
    val activation=BigDecimal(p.getString("smActivation","5")?:"5")
    val giveback=BigDecimal(p.getString("smGiveback","1")?:"1")
    val sizes=((1..15).toList()+(-1 downTo -15).toList()).associateWith{BigDecimal(p.getString("g40cell$it","6")?:"6")}
    require(loss.signum()>0&&profit.signum()>=0&&lev in 1..5&&trail in 1..3&&sizes.values.all{it>=BigDecimal("6")})
    require(activation.signum()>=0&&giveback.signum()>0&&(activation.signum()==0||activation>giveback)){"Mức kích hoạt bảo vệ tổng phải lớn hơn mức giảm cho phép"}
    val key=apiPrefs().getString("key","")?:"";val secret=apiPrefs().getString("secret","")?:""
    require(key.isNotBlank()&&secret.isNotBlank()){"Chưa lưu API Demo"}
    val symbol=Grid40Store.tradeSymbol(p)
    val api=accountApi(symbol,p)
    val market=GridDemoApi("","",symbol)
    val config=Grid40Config(step,sizes,loss,profit,lev,p.getBoolean("g40every",false),DemoPairs.configMode(START_DEMO,symbol),
       Grid40Config.fingerprint(key,secret),trail,activation,giveback)
    statusPrefs().edit().putString("tradePair",symbol).apply()
    val checkpoint=if(recovering)p.getString(Grid40Store.CHECKPOINT,null)?.let{Grid40Checkpoint.decode(it)} else null
    checkpoint?.verifyConfig(config)
    check(!p.getBoolean(Grid40Store.PENDING,false)){"Có lệnh Demo chưa xác nhận. Không tự gửi lại; kiểm tra Binance."}
    if(checkpoint==null)check(!p.getBoolean("g40unresolved",false)){"Phiên trước chưa được xác nhận đóng. Kiểm tra Binance trước khi chạy mới."}
    retryRead("Xác thực Binance Demo"){api.syncTime();api.prepare(lev,checkpoint!=null)}
    val stops=checkpoint?.stops?.toMutableMap()?:mutableMapOf<String,BackupStop>()

    var trend=0
    if(checkpoint==null){
        while(trend==0&&!stopRequested&&!closeRequested){
            showStatus("ĐANG QUÉT NẾN M5 • $symbol Demo")
            trend=retryRead("Quét nến M5"){scanTrend(market)}
            if(trend==0){showStatus("M5 chưa có hướng • quét lại sau 15 giây");delay(15000)}
        }
    }
    if(stopRequested||(closeRequested&&checkpoint==null)){showStatus("ĐÃ DỪNG • Không mở lệnh");return}
    val anchor=checkpoint?.engine?.anchor ?: retryRead("Lấy giá $symbol"){market.price()}
    val engine=checkpoint?.engine ?: Grid40Engine(anchor,step,sizes,2,config.everyCell,trail).apply{directionAtStart(trend)}
    val sessionStart=checkpoint?.sessionStart ?: System.currentTimeMillis()
    var peak=checkpoint?.peak
    var net:BigDecimal?=null
    var price=anchor
    var nextPnlCheck=0L
    var lastEvent=if(checkpoint!=null)"Đã khôi phục phiên" else "Chờ giá đến ô đầu tiên"
    if(checkpoint==null){
        alert("TÍN HIỆU M5 • "+if(trend>0)"LONG" else "SHORT","$symbol Demo • Chờ giá đến ô "+if(trend>0)"+1" else "-1")
        statusPrefs().edit().remove("pnl").remove("peak").remove("floor").putString("history","").apply()
    }
    fun persist(pending:Boolean=false){
        val ed=p.edit().putString(Grid40Store.CHECKPOINT,Grid40Checkpoint(engine,config,sessionStart,stops.toMap(),peak).encode())
            .putBoolean(Grid40Store.PENDING,pending)
            .putBoolean("g40unresolved",pending||stops.isNotEmpty()||engine.expected("LONG").signum()!=0||engine.expected("SHORT").signum()!=0)
        if(!pending)ed.remove(Grid40Store.PENDING_ID)
        check(ed.commit()){"Không lưu được trạng thái an toàn"}
    }
    fun cancelFlatBackup(side:String){
        if(engine.expected(side).signum()==0)stops[side]?.let{api.cancelBackup(it.id);stops.remove(side)}
    }
    fun execute(sig:GridSignal){
        val opening=sig.action=="OPEN"
        val prior=engine.expected(sig.side)
        val qty=if(opening)api.quantityFor(sig.size,price) else engine.legs.first{it.cell==sig.cell&&it.state=="OPEN"}.quantity
        if(opening)check((prior.signum()==0)==(stops[sig.side]==null)){"SL dự phòng không khớp trước khi mở"}
        persist(true)
        val fill=if(opening)api.openQty(sig.side,qty) else api.closeLeg(sig.side,qty)
        engine.commit(sig,fill.price,fill.qty)
        if(opening&&prior.signum()==0){
            val leg=engine.legs.last()
            val id="sm_"+UUID.randomUUID().toString().replace("-","").take(26)
            // The market order is confirmed. Do not admit another position until Binance confirms the stop.
            try{stops[sig.side]=api.newBackup(sig.side,engine.backupPrice(leg),id)}
            catch(e:Exception){
                // Best-effort flatten only the just-opened side; never blindly resend an uncertain order.
                try{
                    api.verify(engine)
                    val f=api.closeLeg(sig.side,leg.quantity)
                    engine.commit(GridSignal("CLOSE",leg.cell,leg.side,leg.sizeUsdt),f.price,f.qty)
                    api.cancelBackup(id)
                    persist()
                }catch(_:Exception){ /* Keep pending journal so recovery fails closed. */ }
                error("Không xác nhận được SL dự phòng Binance; bot dừng. Kiểm tra vị thế và lệnh điều kiện. "+e.message)
            }
        }
        if(!opening)cancelFlatBackup(sig.side)
        persist()
        nextPnlCheck=0L
        lastEvent=(if(opening)"MỞ " else "ĐÓNG ")+sig.side+" "+cellName(sig.cell)+" @ "+DemoPairs.price(fill.price)
        if(opening)alert("VÀO LỆNH "+sig.side+" "+cellName(sig.cell),"Binance DEMO • $symbol @ "+DemoPairs.price(fill.price)+" • SL sàn "+DemoPairs.price(stops[sig.side]!!.trigger))
        val old=statusPrefs().getString("history","")?:""
        statusPrefs().edit().putString("history",(lastEvent+"\n"+old).take(3000)).apply()
    }
    fun reconcileServer(){
        val quantities=api.quantities()
        for(side in listOf("LONG","SHORT")){
            val expected=engine.expected(side)
            val actual=quantities[side]?:BigDecimal.ZERO
            if(expected.compareTo(actual)==0)continue
            check(actual.signum()==0&&expected.signum()>0&&stops[side]!=null){"Vị thế $side không khớp; dừng an toàn"}
            val backup=stops[side]!!
            val fill=api.confirmBackupFill(backup.id,side,expected)
            for(leg in engine.legs.filter{it.side==side&&it.state=="OPEN"})
                engine.commit(GridSignal("CLOSE",leg.cell,side,leg.sizeUsdt),fill.price,leg.quantity)
            stops.remove(side)
            lastEvent="SL BINANCE ĐÃ KHỚP "+side+" @ "+DemoPairs.price(fill.price)
            val old=statusPrefs().getString("history","")?:""
            statusPrefs().edit().putString("history",(lastEvent+"\n"+old).take(3000)).apply()
            nextPnlCheck=0L;persist()
            alert("SL DỰ PHÒNG ĐÃ KHỚP",lastEvent)
        }
        api.verify(engine,lev);api.verifyBackups(engine,stops)
    }
    fun closeOwned(){
        check(p.edit().putBoolean(Grid40Store.CLOSING,true).commit()){"Không lưu được yêu cầu đóng"}
        reconcileServer()
        for(leg in engine.legs.filter{it.state=="OPEN"})execute(GridSignal("CLOSE",leg.cell,leg.side,leg.sizeUsdt))
        api.verify(engine);api.verifyBackups(engine,stops);persist()
    }
    if(checkpoint!=null){retryRead("Đối chiếu cấu hình, vị thế và SL dự phòng"){reconcileServer()};alert("ĐÃ KHÔI PHỤC","Cấu hình, vị thế và SL dự phòng Binance đã đối chiếu.")}
    persist()
    while(currentCoroutineContext().isActive){
        if(stopRequested){showStatus("ĐÃ DỪNG • SL dự phòng trên sàn vẫn còn với vị thế mở");break}
        price=retryRead("Lấy giá $symbol"){market.price()}
        statusPrefs().edit().putString("price",DemoPairs.price(price)).putLong("quoteTime",System.currentTimeMillis()).apply()
        retryRead("Đối chiếu vị thế và lệnh SL"){reconcileServer()}
        if(System.currentTimeMillis()>=nextPnlCheck||closeRequested){
            net=retryRead("P/L từ Binance"){api.netPnl(sessionStart)}
            val n=net!!
            if(peak==null||n>peak!!)peak=n
            nextPnlCheck=System.currentTimeMillis()+6000
            persist()
        }
        val current=net
        val trailing=current!=null&&peak!=null&&Grid30ProfitGuard.tripped(current,peak!!,activation,giveback)
        val fixed=current!=null&&((profit.signum()>0&&current>=profit)||current<=loss.negate())
        if(closeRequested||fixed||trailing){
            closeOwned()
            val final=retryRead("P/L sau đóng"){api.netPnl(sessionStart)}
            statusPrefs().edit().putString("pnl",fmt(final)).putString("legs","LONG 0 | SHORT 0").putString("serverStop","Không có vị thế").apply()
            showStatus("ĐÃ ĐÓNG HAI CHIỀU • "+(if(closeRequested)"Thủ công" else if(trailing)"Bảo vệ lợi nhuận tổng" else "TP/SL tổng")+" | P/L "+fmt(final)+" USDT")
            break
        }
        val plan=engine.plan(price,!paused)
        for(sig in plan){
            if(stopRequested||closeRequested)break
            if(sig.action=="OPEN"&&paused)continue
            execute(sig)
        }
        engine.observed(price)
        persist()
        val localStops=engine.legs.filter{it.state=="OPEN"}.joinToString(" | "){it.side+" "+cellName(it.cell)+": "+DemoPairs.price(engine.trailingPrice(it))}
        val serverStops=stops.entries.joinToString(" | "){it.key+": "+DemoPairs.price(it.value.trigger)}
        statusPrefs().edit().putString("anchor",DemoPairs.price(anchor)).putString("cell",cellName(engine.level(price)))
            .putString("pnl",current?.let{fmt(it)}?:"—").putString("peak",peak?.let{fmt(it)}?:"—")
            .putString("floor",if(activation.signum()>0&&peak!=null&&peak!!>=activation)fmt(peak!!-giveback) else "Chưa kích hoạt")
            .putString("serverStop",serverStops.ifBlank{"Không có vị thế"}).putString("localStops",localStops.ifBlank{"—"})
            .putString("legs","LONG "+engine.legs.count{it.side=="LONG"&&it.state=="OPEN"}+" | SHORT "+engine.legs.count{it.side=="SHORT"&&it.state=="OPEN"})
            .putString("gridPrices",(-15..15).joinToString("|"){DemoPairs.price(engine.gridPrice(it))}).apply()
        val state=if(paused)"TẠM DỪNG MỞ LỆNH" else if(engine.exhausted)"HẾT 2 LƯỢT MỖI CHIỀU" else "ĐANG HOẠT ĐỘNG"
        showStatus("$state • $symbol DEMO • lượt ${engine.phase}/4 • ô ${cellName(engine.level(price))}\n$lastEvent")
        if(engine.exhausted&&engine.legs.none{it.state=="OPEN"}){showStatus("HOÀN THÀNH 2 LƯỢT MỖI CHIỀU");break}
        delay(3000)
    }
 }
 private fun scanTrend(api:GridDemoApi):Int{
    val a=api.klines("5m")
    val closed=(0 until a.length()).map{a.getJSONArray(it)}.filter{it.getLong(6)<System.currentTimeMillis()}
    require(closed.isNotEmpty()){"Chưa nhận được nến M5 đóng"}
    val candle=closed.last()
    return Grid40M5Signal.direction(BigDecimal(candle.getString(1)),BigDecimal(candle.getString(4)))
 }
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onDestroy(){markAlive(slot,false);releaseWake();statusPrefs().edit().putBoolean("running",false).apply();worker.cancel();super.onDestroy()}
 override fun onTimeout(startId:Int,fgsType:Int){showStatus("Android giới hạn thời gian chạy nền • Mở ứng dụng để khôi phục");alert("BOT cần khôi phục","Android đã giới hạn dịch vụ. Mở ứng dụng để tiếp tục.");stopSelf()}
}

class Grid40SecondService:Grid40Service(){ override val slot=2 }

internal class GridDemoApi(private val key:String,secret:String,private val symbol:String=DemoPairs.BTC,private val journal:((String)->Unit)?=null,private val onPositions:((JSONArray)->Unit)?=null){
 init { DemoPairs.requireSymbol(symbol) }
 private val base="https://demo-fapi.binance.com"
 private val http=OkHttpClient.Builder().retryOnConnectionFailure(false).callTimeout(12,TimeUnit.SECONDS).build()
 private val secretBytes=secret.toByteArray()
 private var offset=0L
 private var lastSync=0L
 private var qstep=BigDecimal("0.001")
 private var minQty=BigDecimal("0.001")
 private var minNot=BigDecimal.ZERO
 private var tickSize=BigDecimal.ZERO
 private fun request(path:String):String{
    http.newCall(Request.Builder().url(base+path).get().build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful){if(it.code>=500||it.code==429)throw IOException("HTTP "+it.code);error("HTTP ${it.code}: $body")}
        return body
    }
 }
 fun price():BigDecimal {
    val t=JSONObject(request("/fapi/v1/ticker/price?symbol=$symbol"))
    check(t.getString("symbol")==symbol){"Giá trả về không đúng cặp $symbol"}
    return BigDecimal(t.getString("price")).also{require(it.signum()>0)}
 }
 fun movers24h():List<DemoMover>{
    val symbols=JSONObject(request("/fapi/v1/exchangeInfo")).getJSONArray("symbols")
    val eligible=(0 until symbols.length()).map{symbols.getJSONObject(it)}.filter{
        it.optString("status")=="TRADING"&&it.optString("contractType")=="PERPETUAL"&&it.optString("quoteAsset")=="USDT"&&it.optString("marginAsset")=="USDT"
    }.map{it.getString("symbol")}.filter{DemoPairs.valid(it)}.toSet()
    val tickers=JSONArray(request("/fapi/v1/ticker/24hr"))
    val rows=(0 until tickers.length()).mapNotNull{i->
        val t=tickers.getJSONObject(i);val pair=t.optString("symbol")
        if(pair !in eligible)null else runCatching{DemoMover(pair,BigDecimal(t.getString("priceChangePercent")),BigDecimal(t.getString("lastPrice")),BigDecimal(t.getString("quoteVolume")))}.getOrNull()
    }
    return DemoPairs.rank(rows)
 }
 fun klines(interval:String)=JSONArray(request("/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=8"))
 fun syncTime(){val t0=System.currentTimeMillis();val server=JSONObject(request("/fapi/v1/time")).getLong("serverTime");val t1=System.currentTimeMillis();offset=server-(t0+(t1-t0)/2);lastSync=t1}
 private fun signed(method:String,path:String,params:List<Pair<String,String>> = emptyList()):String {
    GridDemoSigning.validate(key,secretBytes.toString(Charsets.UTF_8))
    if(kotlin.math.abs(System.currentTimeMillis()-lastSync)>60000)syncTime()
    val items=params+listOf("timestamp" to (System.currentTimeMillis()+offset).toString(),"recvWindow" to "10000")
    val unsigned=GridDemoSigning.unsigned(base,path,items)
    val query=checkNotNull(unsigned.encodedQuery)
    val sig=GridDemoSigning.sign(secretBytes,query)
    val req=Request.Builder().header("X-MBX-APIKEY",key)
    if(method=="POST"){
        req.url(base+path).post((query+"&signature="+sig).toRequestBody("application/x-www-form-urlencoded".toMediaType()))
    }else{
        req.url(unsigned.newBuilder().addQueryParameter("signature",sig).build())
        if(method=="GET")req.get() else req.delete()
    }
    http.newCall(req.build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful){
            val code=runCatching{JSONObject(body).optInt("code",0)}.getOrDefault(0)
            val hint=when(code){
                -2014->"API Key sai định dạng. Tạo bộ khóa HMAC Futures Demo mới, sao chép đầy đủ."
                -2015->"Kiểm tra API Key, quyền Futures Demo và giới hạn IP."
                -1022->"Chữ ký không hợp lệ. Kiểm tra Secret cùng bộ API Key HMAC Demo."
                -1021->"Lệch thời gian xác thực; kiểm tra kết nối và giờ điện thoại."
                else->"Binance từ chối yêu cầu."
            }
            val detail="Binance Demo $method $path • HTTP ${it.code} • mã $code • $hint"
            if(method=="GET"&&(it.code>=500||it.code==429))throw IOException(detail)
            error(detail)
        }
        return body
    }
 }
 fun prepare(lev:Int,recovering:Boolean=false){
    val all=JSONObject(request("/fapi/v1/exchangeInfo")).getJSONArray("symbols")
    val item=(0 until all.length()).map{all.getJSONObject(it)}.firstOrNull{it.optString("symbol")==symbol}?:error("Không có $symbol")
    check(item.optString("status")=="TRADING"&&item.optString("contractType")=="PERPETUAL"&&item.optString("quoteAsset")=="USDT"&&item.optString("marginAsset")=="USDT"){"$symbol không phải hợp đồng Futures USDT vĩnh cửu đang giao dịch"}
    val filters=item.getJSONArray("filters")
    for(i in 0 until filters.length()){
        val f=filters.getJSONObject(i)
        when(f.optString("filterType")){
            "MARKET_LOT_SIZE"->{qstep=BigDecimal(f.getString("stepSize"));minQty=BigDecimal(f.getString("minQty"))}
            "PRICE_FILTER"->tickSize=BigDecimal(f.getString("tickSize"))
            "MIN_NOTIONAL"->minNot=BigDecimal(f.optString("notional","0"))
            "NOTIONAL"->minNot=minNot.max(BigDecimal(f.optString("minNotional","0")))
        }
    }
    require(JSONObject(signed("GET","/fapi/v1/positionSide/dual")).optBoolean("dualSidePosition")){"Cần bật Hedge Mode trong Demo"}
    check(tickSize.signum()>0&&qstep.signum()>0){"Không xác định được bước giá hoặc khối lượng Binance"}
    check(openOrders().length()==0){"$symbol Demo còn lệnh chờ; kiểm tra trước khi tiếp tục"}
    if(!recovering){
        check(positions().length()==0&&openAlgoOrders().length()==0){"$symbol Demo phải không có vị thế hoặc lệnh điều kiện trước khi chạy"}
        signed("POST","/fapi/v1/leverage",listOf("symbol" to symbol,"leverage" to lev.toString()))
    }
 }
 fun positions():JSONArray{
    val all=JSONArray(signed("GET","/fapi/v2/positionRisk",listOf("symbol" to symbol)))
    val output=JSONArray()
    for(i in 0 until all.length()){
        val obj=all.getJSONObject(i)
        check(obj.getString("symbol")==symbol){"Binance trả về vị thế khác cặp $symbol"}
        if(BigDecimal(obj.optString("positionAmt","0")).signum()!=0)output.put(obj)
    }
    onPositions?.invoke(output)
    return output
 }
 private fun checkPairRows(rows:JSONArray):JSONArray {
    for(i in 0 until rows.length())check(rows.getJSONObject(i).getString("symbol")==symbol){"Binance trả về dữ liệu khác cặp $symbol"}
    return rows
 }
 fun openOrders()=checkPairRows(JSONArray(signed("GET","/fapi/v1/openOrders",listOf("symbol" to symbol))))
 fun openAlgoOrders()=checkPairRows(JSONArray(signed("GET","/fapi/v1/openAlgoOrders",listOf("symbol" to symbol))))
 fun quantities():Map<String,BigDecimal>{
    val out=mutableMapOf("LONG" to BigDecimal.ZERO,"SHORT" to BigDecimal.ZERO)
    val a=positions()
    for(i in 0 until a.length()){val p=a.getJSONObject(i);val side=p.getString("positionSide")
        out[side]=(out[side]?:BigDecimal.ZERO)+BigDecimal(p.getString("positionAmt")).abs()}
    return out
 }
 fun confirmBackupFill(id:String,side:String,expected:BigDecimal):GridFill{
    val a=JSONObject(signed("GET","/fapi/v1/algoOrder",listOf("clientAlgoId" to id)))
    check(a.optString("clientAlgoId")==id&&a.optString("symbol")==symbol&&a.optString("positionSide")==side){"SL điều kiện không khớp"}
    val orderId=a.optString("actualOrderId","")
    require(orderId.toLongOrNull()?.let{it>0}==true){"SL chưa có mã lệnh khớp; kiểm tra Binance"}
    val tradeSide=if(side=="LONG")"SELL" else "BUY"
    val query=listOf("symbol" to symbol,"orderId" to orderId)
    val o=awaitFilled(null,query,tradeSide,side,expected,null,orderId.toLong())
    return resolveFill(o,expected,tradeSide,side)
 }
 fun newBackup(side:String,raw:BigDecimal,id:String):BackupStop{
    require(tickSize.signum()>0)
    val trigger=raw.divide(tickSize,0,if(side=="LONG")RoundingMode.DOWN else RoundingMode.UP).multiply(tickSize)
    require(trigger.signum()>0){"Giá SL dự phòng không hợp lệ"}
    val params=listOf("algoType" to "CONDITIONAL","symbol" to symbol,"side" to if(side=="LONG")"SELL" else "BUY",
        "positionSide" to side,"type" to "STOP_MARKET","triggerPrice" to trigger.stripTrailingZeros().toPlainString(),
        "workingType" to "CONTRACT_PRICE","closePosition" to "true","clientAlgoId" to id)
    val result=try{JSONObject(signed("POST","/fapi/v1/algoOrder",params))}
        catch(e:Exception){
            // A timeout is not a rejection. Read the existing ID; never repeat a POST blindly.
            val a=openAlgoOrders()
            (0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.optString("clientAlgoId")==id}?:throw e
        }
    check(result.optString("symbol")==symbol&&result.optString("positionSide")==side&&result.optString("clientAlgoId")==id&&result.optString("algoStatus")=="NEW"){"SL dự phòng chưa được Binance xác nhận"}
    return BackupStop(id,trigger)
 }
 fun cancelBackup(id:String){
    require(id.startsWith("sm_")){"Không hủy lệnh ngoài SUPPER MAN"}
    try{signed("DELETE","/fapi/v1/algoOrder",listOf("clientAlgoId" to id))}
    catch(e:Exception){
        val a=openAlgoOrders()
        if((0 until a.length()).any{a.getJSONObject(it).optString("clientAlgoId")==id})throw e
    }
    val a=openAlgoOrders()
    check((0 until a.length()).none{a.getJSONObject(it).optString("clientAlgoId")==id}){"SL dự phòng còn tồn tại"}
 }
 fun cancelOurBackups(){
    val a=openAlgoOrders()
    for(i in 0 until a.length()){
        val id=a.getJSONObject(i).optString("clientAlgoId")
        if(id.startsWith("sm_"))cancelBackup(id)
    }
 }
 fun verifyBackups(engine:Grid40Engine,stops:Map<String,BackupStop>){
    val a=openAlgoOrders()
    val remote=(0 until a.length()).map{a.getJSONObject(it)}
    check(remote.size==stops.size){"Lệnh điều kiện thay đổi hoặc SL dự phòng đã kích hoạt; dừng để đối chiếu"}
    for(side in listOf("LONG","SHORT")){
        val active=engine.expected(side).signum()>0
        val stop=stops[side]
        check(active==(stop!=null)){"Vị thế $side không có SL dự phòng khớp"}
        if(stop!=null)check(remote.any{
            it.optString("clientAlgoId")==stop.id && it.optString("positionSide")==side &&
            it.optString("orderType")=="STOP_MARKET" && it.optBoolean("closePosition") &&
            BigDecimal(it.optString("triggerPrice","0")).compareTo(stop.trigger)==0
        }){"SL dự phòng $side không khớp Binance"}
    }
 }
 fun pnl():BigDecimal{
    val a=positions();var total=BigDecimal.ZERO
    for(i in 0 until a.length())total+=BigDecimal(a.getJSONObject(i).optString("unRealizedProfit","0"))
    return total
 }
 fun quantityFor(money:BigDecimal,price:BigDecimal):BigDecimal {
    require(money>=minNot){"${money} USDT dưới mức lệnh tối thiểu $symbol: ${minNot}"}
    val qty=money.divide(price,16,RoundingMode.DOWN).divide(qstep,0,RoundingMode.DOWN).multiply(qstep)
    require(qty>=minQty && qty*price>=minNot){"Khối lượng $symbol thấp hơn mức tối thiểu sau làm tròn. Tăng USDT ô này; bot không tự tăng."}
    return qty
 }
 private fun decimal(o:JSONObject,key:String)=o.optString(key,"").toBigDecimalOrNull()
 private fun matchesOrder(o:JSONObject,side:String,positionSide:String,clientId:String?,orderId:Long?):Boolean =
    o.optString("symbol")==symbol&&o.optString("side")==side&&o.optString("positionSide")==positionSide&&
        (clientId==null||o.optString("clientOrderId")==clientId)&&
        (orderId==null||o.optLong("orderId",-1)==orderId)&&o.optLong("orderId",-1)>0
 private fun awaitFilled(initial:JSONObject?,query:List<Pair<String,String>>,side:String,positionSide:String,expected:BigDecimal,clientId:String?,orderId:Long?=null):JSONObject {
    val label=clientId?:orderId?.toString()?:"?"
    var last=initial
    var lastError=""
    for(i in 0..3){
        if(i>0||last==null){
            if(i>0)Thread.sleep(300L*i)
            try{last=JSONObject(signed("GET","/fapi/v1/order",query))}
            catch(e:Exception){lastError=e.message.orEmpty();continue}
        }
        val o=last?:continue
        if(!matchesOrder(o,side,positionSide,clientId,orderId)){
            // An incomplete ACK may omit fields. Never accept a mismatched identity.
            val actual=o.optString("symbol")
            check(actual.isBlank()||actual==symbol){"Phản hồi sai cặp • $label"}
            if(clientId!=null)check(o.optString("clientOrderId").let{it.isBlank()||it==clientId}){"Phản hồi sai mã lệnh • $label"}
            if(orderId!=null)check(o.optLong("orderId",-1).let{it<=0||it==orderId}){"Phản hồi sai orderId • $label"}
            continue
        }
        val executed=decimal(o,"executedQty")
        val status=o.optString("status")
        if(status=="FILLED"&&executed!=null&&executed.compareTo(expected)==0)return o
        if(status in listOf("CANCELED","REJECTED","EXPIRED","EXPIRED_IN_MATCH"))break
    }
    error("$symbol mã $label • chưa xác nhận đủ khối lượng $expected; trạng thái "+(last?.optString("status")?:"không rõ")+". Không gửi lại. "+lastError)
 }
 private fun order(side:String,positionSide:String,q:BigDecimal):JSONObject{
    require(q.signum()>0)
    val id="sm_"+UUID.randomUUID().toString().replace("-","").take(26)
    journal?.invoke(id)
    val params=listOf("symbol" to symbol,"side" to side,
        "positionSide" to positionSide,"type" to "MARKET","quantity" to q.stripTrailingZeros().toPlainString(),
        "newOrderRespType" to "RESULT","newClientOrderId" to id)
    // Exactly one POST. Unknown outcomes are resolved only through read-only GET requests.
    var submitError=""
    val initial=try{JSONObject(signed("POST","/fapi/v1/order",params))}
        catch(e:Exception){submitError=e.message.orEmpty();null}
    return try{awaitFilled(initial,listOf("symbol" to symbol,"origClientOrderId" to id),side,positionSide,q,id)}
        catch(e:Exception){error((e.message?:"Không xác nhận được lệnh $id")+if(submitError.isNotBlank())" | "+submitError else "")}
 }
 private fun orderEvidence(o:JSONObject,expected:BigDecimal)=
    GridFillEvidence.fromOrder(expected,decimal(o,"executedQty"),decimal(o,"avgPrice"),decimal(o,"cumQuote"))
 private fun resolveFill(initial:JSONObject,expected:BigDecimal,side:String,positionSide:String):GridFill{
    val orderId=initial.optLong("orderId",-1)
    val clientId=initial.optString("clientOrderId")
    check(matchesOrder(initial,side,positionSide,clientId,orderId)&&initial.optString("status")=="FILLED"){"Mã lệnh khớp chưa hợp lệ"}
    orderEvidence(initial,expected)?.let{return it}
    var detail=""
    for(i in 0..3){
        if(i>0)Thread.sleep(300L*i)
        // Account executions have their own orderId, symbol, direction, quantity and exact fill price.
        try{
            val rows=JSONArray(signed("GET","/fapi/v1/userTrades",listOf("symbol" to symbol,"orderId" to orderId.toString(),"limit" to "1000")))
            val trades=(0 until rows.length()).map{j->
                val t=rows.getJSONObject(j)
                ExecutionTrade(t.getString("symbol"),t.getLong("orderId"),t.getLong("id"),t.getString("side"),t.getString("positionSide"),BigDecimal(t.getString("qty")),BigDecimal(t.getString("price")))
            }
            GridFillEvidence.fromTrades(expected,symbol,orderId,side,positionSide,trades)?.let{return it}
        }catch(e:Exception){detail=e.message.orEmpty()}
        try{
            val o=JSONObject(signed("GET","/fapi/v1/order",listOf("symbol" to symbol,"orderId" to orderId.toString())))
            check(matchesOrder(o,side,positionSide,clientId,orderId)){"Lệnh đọc lại không khớp"}
            if(o.optString("status")=="FILLED")orderEvidence(o,expected)?.let{return it}
        }catch(e:Exception){detail=e.message.orEmpty()}
    }
    error("$symbol • Lệnh #$orderId đã báo FILLED ($expected), nhưng chưa có giá khớp xác thực. Không gửi lại. Kiểm tra vị thế/SL trên sàn. "+detail)
 }
 fun openQty(side:String,quantity:BigDecimal):GridFill{
    val direction=if(side=="LONG")"BUY" else "SELL"
    return resolveFill(order(direction,side,quantity),quantity,direction,side)
 }
 fun closeLeg(side:String,q:BigDecimal):GridFill{
    val direction=if(side=="LONG")"SELL" else "BUY"
    return resolveFill(order(direction,side,q),q,direction,side)
 }
 fun verify(engine:Grid40Engine,leverage:Int?=null){
    val a=positions()
    if(leverage!=null)for(i in 0 until a.length()){
        val pos=a.getJSONObject(i)
        check(pos.optInt("leverage",leverage)==leverage){"Đòn bẩy trên Binance thay đổi; cần kiểm tra"}
    }
    for(side in listOf("LONG","SHORT")){
        var q=BigDecimal.ZERO
        for(i in 0 until a.length())if(a.getJSONObject(i).optString("positionSide")==side)
            q+=BigDecimal(a.getJSONObject(i).getString("positionAmt")).abs()
        check(q.compareTo(engine.expected(side))==0){"Vị thế $side thay đổi ngoài bot. Dừng để kiểm tra."}
    }
 }
 fun netPnl(start:Long):BigDecimal{
    val a=JSONArray(signed("GET","/fapi/v1/income",listOf("symbol" to symbol,"startTime" to start.toString(),"limit" to "1000")))
    check(a.length()<1000){"Lịch sử thu nhập vượt giới hạn; kiểm tra tổng P/L trên Binance"}
    var n=pnl()
    for(i in 0 until a.length()){
        val item=a.getJSONObject(i)
        check(item.optString("symbol")==symbol){"P/L trả về không đúng cặp $symbol"}
        if(item.optString("incomeType") in listOf("REALIZED_PNL","COMMISSION","FUNDING_FEE"))
            n+=BigDecimal(item.getString("income"))
    }
    return n
 }
 fun checkConnection(progress:(String)->Unit={}){
    GridDemoSigning.validate(key,secretBytes.toString(Charsets.UTF_8))
    progress("✓ API và Secret có định dạng nhập hợp lệ")
    syncTime();progress("✓ Máy chủ Demo • đồng bộ thời gian")
    val hedge=JSONObject(signed("GET","/fapi/v1/positionSide/dual")).getBoolean("dualSidePosition")
    progress("✓ Binance đã chấp nhận API Key và chữ ký HMAC • $symbol")
    val pos=positions();progress("✓ Đọc vị thế $symbol: ${pos.length()} vị thế")
    val orders=openOrders();progress("✓ Đọc lệnh thường: ${orders.length()}")
    val conditional=openAlgoOrders();progress("✓ Đọc lệnh điều kiện: ${conditional.length()}")
    check(hedge){"API đã xác thực nhưng Hedge Mode đang tắt. Hãy bật chế độ hai chiều trên Binance Demo."}
    progress("✓ Hedge Mode đang bật")
 }
 fun closeAll(){
    // This function closes all selected-symbol positions in this account, including manually opened ones.
    val a=positions()
    for(i in 0 until a.length()){
        val p=a.getJSONObject(i);val q=BigDecimal(p.getString("positionAmt"))
        if(q.compareTo(BigDecimal.ZERO)!=0){
            order(if(q.signum()>0)"SELL" else "BUY",p.getString("positionSide"),q.abs())
        }
    }
    check(positions().length()==0){"Còn vị thế $symbol sau đóng; kiểm tra Binance"}
 }
}

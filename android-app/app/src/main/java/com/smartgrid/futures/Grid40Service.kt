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
import java.net.URLEncoder
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.util.concurrent.TimeUnit
import java.io.IOException

data class GridFill(val price:BigDecimal,val qty:BigDecimal)
class Grid40Service:Service(){
 companion object{
    const val START_DEMO="grid40.start.demo";const val START_SIM="grid40.start.sim";const val START_TEST="grid40.start.test"
    const val PAUSE="grid40.pause";const val RESUME="grid40.resume";const val STOP="grid40.stop";const val CLOSE="grid40.close"
    const val CHECK="grid40.check";const val EMERGENCY="grid40.emergency";const val RECOVER="grid40.recover"
    const val CHANNEL="grid40status";const val ID=4010;const val ALERTS="grid40_entry"
    @Volatile var alive=false;private set
 }
 private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var job:Job?=null
 @Volatile private var paused=false
 @Volatile private var stopRequested=false
 @Volatile private var closeRequested=false
 private var wake:PowerManager.WakeLock?=null
 private fun encrypted()=Grid40Store.prefs(this)
 private fun holdWake(){
    if(wake?.isHeld==true)return
    wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Grid40:Trading").apply{
        setReferenceCounted(false);acquire()
    }
 }
 private fun releaseWake(){if(wake?.isHeld==true)wake?.release();wake=null}
 private fun alert(title:String,message:String){
    val n=NotificationCompat.Builder(this,ALERTS)
        .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(title)
        .setContentText(message).setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setContentIntent(PendingIntent.getActivity(this,1,Intent(this,Grid40Activity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
    runCatching{getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis()%1000000000).toInt()+10000,n)}
 }
 private fun statusPrefs()=getSharedPreferences("grid40_status",MODE_PRIVATE)
 private fun notification(message:String)=NotificationCompat.Builder(this,CHANNEL)
    .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("BTC Grid 40 Demo")
    .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,Grid40Activity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    .setContentText(message.take(110)).setOngoing(true).build()
 private fun showStatus(message:String){
    statusPrefs().edit().putString("status",message).putLong("seen",System.currentTimeMillis()).apply()
    Log.i("Grid40",message)
    runCatching{getSystemService(NotificationManager::class.java).notify(ID,notification(message))}
 }
 override fun onCreate(){
    super.onCreate();alive=true
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"BTC Grid 40 • chạy nền",NotificationManager.IMPORTANCE_LOW))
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
    val starts=listOf(START_DEMO,START_SIM,START_TEST)
    val saved=p.getString(Grid40Store.ACTIVE,"")?:""
    val recovering=(requested==RECOVER||requested==null||(requested in starts&&saved in starts))
    val action=if(recovering)saved else requested
    if(action !in starts+listOf(CHECK,EMERGENCY)||(requested==null&&!p.getBoolean(Grid40Store.AUTORESTART,true))){
        startForeground(ID,notification("Không có phiên hoạt động"));stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY
    }
    if(action==CHECK&&saved.isNotBlank()){startForeground(ID,notification("Có phiên cần khôi phục"));showStatus("Có phiên cần khôi phục trước khi kiểm tra API");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY}
    paused=if(recovering)p.getBoolean(Grid40Store.PAUSED,false) else false
    closeRequested=if(recovering)p.getBoolean(Grid40Store.CLOSING,false) else false
    stopRequested=false
    startForeground(ID,notification(if(recovering)"Đang khôi phục phiên lưới" else "Đang khởi động"))
    statusPrefs().edit().putBoolean("running",true).apply()
    if(action in starts&&!recovering){
        check(p.edit().putString(Grid40Store.ACTIVE,action).remove(Grid40Store.CHECKPOINT)
            .putBoolean(Grid40Store.PAUSED,false).putBoolean(Grid40Store.CLOSING,false).commit()){"Không lưu được phiên"}
    }
    job=worker.launch{
        try{
            holdWake()
            if(action==CHECK||action==EMERGENCY){
                val api=GridDemoApi(p.getString("key","")?:"",p.getString("secret","")?:"")
                api.checkConnection()
                if(action==EMERGENCY){
                    Grid40Store.clear(p)
                    api.closeAll();p.edit().putBoolean("g40unresolved",false).putBoolean(Grid40Store.PENDING,false).commit()
                    showStatus("ĐÃ ĐÓNG toàn bộ BTCUSDT Demo; kiểm tra lệnh chờ trên Binance.")
                }else showStatus("API DEMO KẾT NỐI THÀNH CÔNG • Hedge Mode đã bật")
            }else{
                runGrid(action==START_DEMO,action==START_TEST,recovering)
                Grid40Store.clear(p)
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            // A pending or externally modified position must never trigger a fresh session automatically.
            if(action in starts)Grid40Store.clear(p)
            val message="BỊ LỖI — NGỪNG MỞ LỆNH: "+(e.message?:"Không rõ lỗi")+" | Kiểm tra vị thế Demo."
            showStatus(message);alert("BTC Grid 40 • Lỗi an toàn",message)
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
 private suspend fun runGrid(ordersEnabled:Boolean,scripted:Boolean,recovering:Boolean){
    val p=encrypted()
    val step=BigDecimal(p.getString("g40step","0.2")?:"0.2")
    val loss=BigDecimal(p.getString("g40loss","15")?:"15")
    val profit=BigDecimal(p.getString("g40profit","0")?:"0")
    val lev=(p.getString("g40lev","1")?:"1").toInt()
    val sizes=((1..20).toList()+(-1 downTo -20).toList()).associateWith{BigDecimal(p.getString("g40cell$it","6")?:"6")}
    require(loss.signum()>0&&profit.signum()>=0&&lev in 1..5&&sizes.values.all{it>=BigDecimal("6")})
    val api=if(ordersEnabled)GridDemoApi(p.getString("key","")?:"",p.getString("secret","")?:"") else null
    val market=GridDemoApi("","")
    val config=Grid40Config(step,sizes,loss,profit,lev,p.getBoolean("g40every",false),
        if(ordersEnabled)START_DEMO else if(scripted)START_TEST else START_SIM,
        if(api!=null)Grid40Config.fingerprint(p.getString("key","")?:"",p.getString("secret","")?:"") else "")
    val checkpoint=if(recovering)p.getString(Grid40Store.CHECKPOINT,null)?.let{Grid40Checkpoint.decode(it)} else null
    checkpoint?.verifyConfig(config)
    check(!p.getBoolean(Grid40Store.PENDING,false)){"Có lệnh Demo chưa xác nhận sau gián đoạn. Không tự gửi lại. Kiểm tra Binance hoặc đóng khẩn cấp."}
    if(api!=null){
        if(checkpoint==null)check(!p.getBoolean("g40unresolved",false)){"Phiên Demo trước chưa được xác nhận đóng. Kiểm tra và đóng thủ công trước khi chạy mới."}
        retryRead("Kiểm tra Demo"){api.syncTime();api.prepare(lev,checkpoint!=null)}
        if(checkpoint!=null)retryRead("Đối chiếu vị thế đã lưu"){api.verify(checkpoint.engine,lev)}
    }
    var trend=if(scripted)1 else 0
    if(checkpoint==null&&!scripted){
        while(trend==0&&!stopRequested&&!closeRequested){
            showStatus("ĐANG QUÉT M5 • Chỉ nến đã đóng")
            trend=retryRead("Quét nến M5"){scanTrend(market)}
            if(trend==0){showStatus("M5 chưa có hướng • Quét lại sau 15 giây");delay(15000)}
        }
    }
    if(stopRequested||(closeRequested&&checkpoint==null)){showStatus("ĐÃ DỪNG • Không mở lệnh");return}
    val anchor=checkpoint?.engine?.anchor ?: if(scripted)BigDecimal("100000") else retryRead("Lấy giá"){market.price()}
    val engine=checkpoint?.engine ?: Grid40Engine(anchor,step,sizes,2,p.getBoolean("g40every",false)).apply{directionAtStart(trend)}
    val sessionStart=checkpoint?.sessionStart ?: System.currentTimeMillis()
    if(checkpoint!=null){
        showStatus("ĐÃ KHÔI PHỤC • cấu hình, phiên lưới và vị thế đã đối chiếu")
        alert("BTC Grid 40 • Khôi phục phiên","Tiếp tục từ ô "+cellName(engine.lastCell)+", không đặt lại lệnh cũ.")
    }else if(!scripted){
        val side=if(trend>0)"LONG" else "SHORT"
        alert("Tín hiệu M5 • "+side,"Nến M5 đã đóng. Chờ giá đến ô "+(if(trend>0)"+1" else "-1")+" để mở lệnh.")
    }
    val mode=if(scripted)"KIỂM THỬ" else if(ordersEnabled)"DEMO API" else "MÔ PHỎNG"
    val track=listOf(0,1,2,3,4,5,4,3,2,1,0,-1,-2,-3,-4,-5,-4,-3,-2,-1,0,1,2,3,4,5,4,3,2,1,0,-1,-2,-3,-4,-5,-4,-3,-2,-1,0,1)
    var trackIndex=checkpoint?.trackIndex ?: 0
    var price=anchor
    var lastEvent=if(checkpoint!=null)"Đã khôi phục phiên" else "Chưa có lệnh"
    var nextPnlCheck=0L
    var net=BigDecimal.ZERO
    fun persist(pending:Boolean=false){
        val edit=p.edit().putString(Grid40Store.CHECKPOINT,Grid40Checkpoint(engine,config,sessionStart,trackIndex).encode())
        if(api!=null)edit.putBoolean(Grid40Store.PENDING,pending)
            .putBoolean("g40unresolved",pending||engine.expected("LONG").signum()!=0||engine.expected("SHORT").signum()!=0)
        check(edit.commit()){"Không lưu được trạng thái phiên; dừng trước khi gửi lệnh tiếp theo"}
    }
    persist()
    fun execute(sig:GridSignal){
        // Journal before each potentially non-idempotent Demo POST. Recovery stops on an uncertain fill.
        val requestedQty=if(api==null)null else if(sig.action=="OPEN")api.quantityFor(sig.size,price) else engine.legs.first{it.cell==sig.cell&&it.state=="OPEN"}.quantity
        if(api!=null)persist(true)
        val fill=if(sig.action=="OPEN"){
            if(api!=null){
                api.openQty(sig.side,requestedQty!!)
            }else GridFill(price,sig.size.divide(price,16,RoundingMode.DOWN))
        }else{
            val leg=engine.legs.first{it.cell==sig.cell&&it.state=="OPEN"}
            if(api!=null)api.closeLeg(sig.side,leg.quantity) else GridFill(price,leg.quantity)
        }
        engine.commit(sig,fill.price,fill.qty,api==null)
        persist()
        lastEvent=(if(sig.action=="OPEN")"MỞ " else "ĐÓNG ")+sig.side+" "+cellName(sig.cell)+" @ "+fmt(fill.price)
        if(sig.action=="OPEN")alert("VÀO LỆNH "+sig.side+" "+cellName(sig.cell),"$mode | BTCUSDT @ "+fmt(fill.price)+" | "+sig.size+" USDT")
        val old=statusPrefs().getString("history","")?:""
        statusPrefs().edit().putString("history",(lastEvent+"\n"+old).take(3000)).apply()
    }
    fun closeOwned(){
        check(p.edit().putBoolean(Grid40Store.CLOSING,true).commit()){"Không lưu được yêu cầu đóng"}
        api?.verify(engine)
        for(leg in engine.legs.filter{it.state=="OPEN"})execute(GridSignal("CLOSE",leg.cell,leg.side,leg.sizeUsdt))
        api?.verify(engine)
        persist()
    }
    if(checkpoint==null)statusPrefs().edit().putString("history","").apply()
    while(currentCoroutineContext().isActive){
        if(stopRequested){showStatus("ĐÃ DỪNG • Vị thế còn mở cần theo dõi hoặc đóng thủ công");break}
        if(scripted) price=engine.gridPrice(track[trackIndex.coerceAtMost(track.lastIndex)])
        else price=retryRead("Lấy giá BTCUSDT"){market.price()}
        if(api!=null){
            retryRead("Đối chiếu vị thế"){api.verify(engine)}
            if(System.currentTimeMillis()>=nextPnlCheck||closeRequested){
                net=retryRead("Tính P/L"){api.netPnl(sessionStart)}
                nextPnlCheck=System.currentTimeMillis()+5000
            }
        }else net=engine.pnl(price)
        val guard=(profit.signum()>0&&net>=profit)||net<=loss.negate()
        if(closeRequested||guard){
            closeOwned()
            net=if(api!=null)retryRead("P/L sau đóng"){api.netPnl(sessionStart)} else engine.pnl(price)
            showStatus("ĐÃ ĐÓNG LONG + SHORT • "+(if(closeRequested)"Thủ công" else "TP/SL tổng")+" | P/L "+fmt(net)+" USDT")
            break
        }
        val plan=engine.plan(price,!paused)
        for(sig in plan){
            if(stopRequested||closeRequested)break
            if(sig.action=="OPEN"&&paused)continue
            execute(sig)
        }
        engine.observed(price)
        if(api==null)net=engine.pnl(price)
        persist()
        statusPrefs().edit().putString("price",fmt(price)).putString("anchor",fmt(anchor)).putString("pnl",fmt(net))
            .putString("cell",cellName(engine.level(price))).putString("legs","LONG "+engine.legs.count{it.side=="LONG"&&it.state=="OPEN"}+" | SHORT "+engine.legs.count{it.side=="SHORT"&&it.state=="OPEN"})
            .putString("gridPrices",(-20..20).joinToString("|"){fmt(engine.gridPrice(it))}).apply()
        val state=if(paused)"TẠM DỪNG MỞ LỆNH" else if(engine.exhausted)"HẾT 2 LƯỢT MỖI CHIỀU" else "ĐANG HOẠT ĐỘNG"
        showStatus("$state • $mode • lượt ${engine.phase}/4 • ô ${cellName(engine.level(price))}\nP/L tổng ${fmt(net)} USDT | $lastEvent")
        if(engine.exhausted&&engine.legs.none{it.state=="OPEN"}){showStatus("HOÀN THÀNH 2 LƯỢT MỖI CHIỀU • P/L tổng "+fmt(net)+" USDT");break}
        if(scripted&&!paused){
            if(trackIndex==track.lastIndex){closeOwned();showStatus("KIỂM THỬ HOÀN TẤT • P/L "+fmt(engine.pnl(price))+" USDT");break}
            trackIndex++
            persist()
        }
        delay(2000)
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
 override fun onDestroy(){alive=false;releaseWake();statusPrefs().edit().putBoolean("running",false).apply();worker.cancel();super.onDestroy()}
 override fun onTimeout(startId:Int,fgsType:Int){showStatus("Android giới hạn thời gian chạy nền • Mở ứng dụng để khôi phục");alert("BOT cần khôi phục","Android đã giới hạn dịch vụ. Mở ứng dụng để tiếp tục.");stopSelf()}
}

private class GridDemoApi(private val key:String,secret:String){
 private val base="https://demo-fapi.binance.com"
 private val http=OkHttpClient.Builder().retryOnConnectionFailure(false).callTimeout(12,TimeUnit.SECONDS).build()
 private val secretBytes=secret.toByteArray()
 private val symbol="BTCUSDT"
 private var offset=0L
 private var lastSync=0L
 private var qstep=BigDecimal("0.001")
 private var minQty=BigDecimal("0.001")
 private var minNot=BigDecimal.ZERO
 private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
 private fun request(path:String):String{
    http.newCall(Request.Builder().url(base+path).get().build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful){if(it.code>=500||it.code==429)throw IOException("HTTP "+it.code);error("HTTP ${it.code}: $body")}
        return body
    }
 }
 fun price()=BigDecimal(JSONObject(request("/fapi/v1/ticker/price?symbol=$symbol")).getString("price"))
 fun klines(interval:String)=JSONArray(request("/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=8"))
 fun syncTime(){offset=JSONObject(request("/fapi/v1/time")).getLong("serverTime")-System.currentTimeMillis();lastSync=System.currentTimeMillis()}
 private fun signed(method:String,path:String,params:List<Pair<String,String>> = emptyList()):String {
    require(key.isNotBlank()&&secretBytes.isNotEmpty()){"Thiếu API Demo"}
    if(kotlin.math.abs(System.currentTimeMillis()-lastSync)>60000)syncTime()
    val items=params+listOf("timestamp" to (System.currentTimeMillis()+offset).toString(),"recvWindow" to "10000")
    val query=items.joinToString("&"){enc(it.first)+"="+enc(it.second)}
    val m=Mac.getInstance("HmacSHA256");m.init(SecretKeySpec(secretBytes,"HmacSHA256"))
    val sig=m.doFinal(query.toByteArray()).joinToString(""){"%02x".format(it)}
    val req=Request.Builder().url(base+path+"?"+query+"&signature="+sig).header("X-MBX-APIKEY",key)
    if(method=="GET")req.get() else if(method=="DELETE")req.delete() else req.post(RequestBody.create(null,ByteArray(0)))
    http.newCall(req.build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful){if(method=="GET"&&(it.code>=500||it.code==429))throw IOException("Binance HTTP "+it.code);error("Binance API ${it.code}: $body")}
        return body
    }
 }
 fun prepare(lev:Int,recovering:Boolean=false){
    val all=JSONObject(request("/fapi/v1/exchangeInfo")).getJSONArray("symbols")
    val item=(0 until all.length()).map{all.getJSONObject(it)}.firstOrNull{it.optString("symbol")==symbol}?:error("Không có BTCUSDT")
    check(item.optString("status")=="TRADING"){"BTCUSDT không được giao dịch"}
    val filters=item.getJSONArray("filters")
    for(i in 0 until filters.length()){
        val f=filters.getJSONObject(i)
        when(f.optString("filterType")){
            "MARKET_LOT_SIZE"->{qstep=BigDecimal(f.getString("stepSize"));minQty=BigDecimal(f.getString("minQty"))}
            "MIN_NOTIONAL"->minNot=BigDecimal(f.optString("notional","0"))
            "NOTIONAL"->minNot=minNot.max(BigDecimal(f.optString("minNotional","0")))
        }
    }
    require(JSONObject(signed("GET","/fapi/v1/positionSide/dual")).optBoolean("dualSidePosition")){"Cần bật Hedge Mode trong Demo"}
    check(openOrders().length()==0){"BTCUSDT Demo còn lệnh chờ; kiểm tra trước khi tiếp tục"}
    if(!recovering){
        check(positions().length()==0){"BTCUSDT Demo phải không có vị thế trước khi chạy"}
        signed("POST","/fapi/v1/leverage",listOf("symbol" to symbol,"leverage" to lev.toString()))
    }
 }
 fun positions():JSONArray{
    val all=JSONArray(signed("GET","/fapi/v2/positionRisk",listOf("symbol" to symbol)))
    val output=JSONArray()
    for(i in 0 until all.length()){
        val obj=all.getJSONObject(i)
        if(BigDecimal(obj.optString("positionAmt","0")).signum()!=0)output.put(obj)
    }
    return output
 }
 fun openOrders()=JSONArray(signed("GET","/fapi/v1/openOrders",listOf("symbol" to symbol)))
 fun pnl():BigDecimal{
    val a=positions();var total=BigDecimal.ZERO
    for(i in 0 until a.length())total+=BigDecimal(a.getJSONObject(i).optString("unRealizedProfit","0"))
    return total
 }
 fun quantityFor(money:BigDecimal,price:BigDecimal):BigDecimal {
    require(money>=minNot){"${money} USDT dưới mức lệnh tối thiểu BTCUSDT: ${minNot}"}
    val qty=money.divide(price,16,RoundingMode.DOWN).divide(qstep,0,RoundingMode.DOWN).multiply(qstep)
    require(qty>=minQty && qty*price>=minNot){"Khối lượng BTCUSDT thấp hơn mức tối thiểu sau làm tròn. Tăng USDT ô này; bot không tự tăng."}
    return qty
 }
 private fun order(side:String,positionSide:String,q:BigDecimal):JSONObject{
    val id="g40"+UUID.randomUUID().toString().replace("-","").take(26)
    val params=listOf("symbol" to symbol,"side" to side,
        "positionSide" to positionSide,"type" to "MARKET","quantity" to q.stripTrailingZeros().toPlainString(),
        "newOrderRespType" to "RESULT","newClientOrderId" to id)
    val result=try{JSONObject(signed("POST","/fapi/v1/order",params))}
    catch(e:Exception){
        // The POST might have reached Binance. Query the same ID; NEVER blindly resend.
        try{JSONObject(signed("GET","/fapi/v1/order",listOf("symbol" to symbol,"origClientOrderId" to id)))}
        catch(_:Exception){error("Không xác nhận được lệnh $id: kiểm tra Binance Demo; không gửi lại. "+e.message)}
    }
    check(result.optString("status")=="FILLED"){"Lệnh $id chưa khớp hoàn toàn; kiểm tra Binance Demo"}
    val executed=BigDecimal(result.optString("executedQty","0"))
    check(executed.compareTo(q)==0){"Lệnh $id khớp khác khối lượng yêu cầu"}
    return result
 }
 private fun fill(o:JSONObject):GridFill{
    val q=BigDecimal(o.optString("executedQty","0"))
    val price=BigDecimal(o.optString("avgPrice","0"))
    require(q.signum()>0&&price.signum()>0){"Không xác nhận được giá/khối lượng khớp"}
    return GridFill(price,q)
 }
 fun openQty(side:String,quantity:BigDecimal)=fill(order(if(side=="LONG")"BUY" else "SELL",side,quantity))
 fun closeLeg(side:String,q:BigDecimal)=fill(order(if(side=="LONG")"SELL" else "BUY",side,q))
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
        if(item.optString("incomeType") in listOf("REALIZED_PNL","COMMISSION","FUNDING_FEE"))
            n+=BigDecimal(item.getString("income"))
    }
    return n
 }
 fun checkConnection(){
    syncTime()
    check(JSONObject(signed("GET","/fapi/v1/positionSide/dual")).optBoolean("dualSidePosition")){"API kết nối được nhưng chưa bật Hedge Mode"}
    positions()
 }
 fun closeAll(){
    // This function closes all BTCUSDT positions in this account, including manually opened ones.
    val a=positions()
    for(i in 0 until a.length()){
        val p=a.getJSONObject(i);val q=BigDecimal(p.getString("positionAmt"))
        if(q.compareTo(BigDecimal.ZERO)!=0){
            order(if(q.signum()>0)"SELL" else "BUY",p.getString("positionSide"),q.abs())
        }
    }
    check(positions().length()==0){"Còn vị thế BTCUSDT sau đóng; kiểm tra Binance"}
 }
}

package com.smartgrid.futures

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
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

class Grid40Service:Service(){
 companion object {
    const val START_DEMO="grid40.start.demo";const val START_SIM="grid40.start.sim"
    const val PAUSE="grid40.pause";const val STOP="grid40.stop";const val CLOSE="grid40.close"
    const val CHANNEL="grid40status";const val ID=4010
 }
 private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var job:Job?=null
 @Volatile private var paused=false
 @Volatile private var demo=false
 private fun encrypted():android.content.SharedPreferences {
    val m=MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    return EncryptedSharedPreferences.create(this,"smartgrid_secure",m,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
 }
 private fun showStatus(message:String){
    getSharedPreferences("grid40_status",MODE_PRIVATE).edit().putString("status",message).apply()
    Log.i("Grid40",message)
    getSystemService(NotificationManager::class.java).notify(ID,NotificationCompat.Builder(this,CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("BTC Grid 40 • Futures Demo")
        .setContentText(message.take(110)).setOngoing(true).build())
 }
 override fun onCreate(){
    super.onCreate()
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL,"BTC Grid 40",NotificationManager.IMPORTANCE_LOW))
 }
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
    when(intent?.action){
        START_DEMO,START_SIM->{
            if(job?.isActive==true)return START_NOT_STICKY
            demo=intent.action==START_DEMO;paused=false
            startForeground(ID,NotificationCompat.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("BTC Grid 40").setContentText("Đang kiểm tra điều kiện an toàn").build())
            job=worker.launch { runGrid(demo) }
        }
        PAUSE->{paused=true;showStatus("TẠM DỪNG — giữ nguyên vị thế; không mở lệnh mới")}
        STOP->{job?.cancel();job=null;showStatus("ĐÃ DỪNG — kiểm tra vị thế Demo");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
        CLOSE->{
            if(job?.isActive==true){paused=true;job?.cancel();job=null}
            startForeground(ID,NotificationCompat.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("BTC Grid 40")
                .setContentText("Đang đóng vị thế Demo").build())
            worker.launch{
                try{
                    val p=encrypted();val api=GridDemoApi(p.getString("key","")?:"",p.getString("secret","")?:"")
                    api.syncTime();api.closeAll();showStatus("ĐÃ ĐÓNG LONG + SHORT BTCUSDT Demo")
                }catch(e:Exception){showStatus("BỊ LỖI ĐÓNG LỆNH: "+e.message)}
                finally{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
            }
        }
    }
    return START_NOT_STICKY // Never silently re-enter after OS kills process.
 }
 private suspend fun runGrid(ordersEnabled:Boolean){
    var hasPlacedOrders=false
    try{
        val p=encrypted()
        val step=BigDecimal(p.getString("g40step","0.2")?:"0.2")
        val loss=BigDecimal(p.getString("g40loss","15")?:"15")
        val profit=BigDecimal(p.getString("g40profit","0")?:"0")
        val lev=(p.getString("g40lev","1")?:"1").toInt()
        val sizes=((1..20).toList()+(-1 downTo -20).toList()).associateWith {
            BigDecimal(p.getString("g40cell$it","6")?:"6")
        }
        require(loss>BigDecimal.ZERO && lev in 1..5)
        require(sizes.values.all { it>=BigDecimal("6") })
        val key=p.getString("key","")?:""
        val sec=p.getString("secret","")?:""
        val api=if(ordersEnabled) GridDemoApi(key,sec) else null
        val market=GridDemoApi("","")
        api?.syncTime()
        if(api!=null){
            api.prepare(lev)
            check(api.positions().length()==0){"Có vị thế BTCUSDT trước lúc chạy. Cần xử lý thủ công."}
            // Prevent unrelated outstanding orders being mistaken for this bot's orders.
            check(api.openOrders().length()==0){"Đang tồn tại lệnh chờ BTCUSDT. Cần kiểm tra trước."}
        }
        val p0=market.price()
        val engine=Grid40Engine(p0,step,sizes,2)
        val trend=scanTrend(market)
        if(trend==0)error("4h, 30m và 5m chưa cùng xu hướng: không vào lệnh.")
        engine.directionAtStart(trend)
        showStatus("ĐANG HOẠT ĐỘNG • "+if(ordersEnabled)"DEMO API" else "MÔ PHỎNG")
        var lastPrice=p0
        while(currentCoroutineContext().isActive){
            if(!paused){
                val price=market.price()
                if(api!=null) {
                    val prePnl=api.pnl()
                    if((profit>BigDecimal.ZERO && prePnl>=profit) || prePnl<=loss.negate()){
                        paused=true
                        api.closeAll()
                        showStatus(if(prePnl<=loss.negate()) "DỪNG: ĐẠT NGƯỠNG LỖ" else "ĐÃ ĐÓNG: ĐẠT NGƯỠNG LỜI")
                        break
                    }
                }
                // Fail closed on price gaps: do not initiate a market order at a
                // crossed intermediate level if price skipped the actual cell.
                if(kotlin.math.abs(engine.level(price)-engine.lastCell)>2){
                    paused=true
                    error("Giá nhảy hơn 2 bước; ngừng để kiểm tra vị thế.")
                }
                // Exchange-side positions must be reconciled; do not assume a missing order failed.
                if(api!=null && hasPlacedOrders && api.positions().length()==0 && engine.legs.any{it.state=="OPEN"})
                    error("Vị thế thay đổi ngoài bot. Dừng để kiểm tra.")
                for(sig in engine.plan(price)){
                    if(paused)break
                    val quantity:BigDecimal
                    if(sig.action=="OPEN"){
                        if(sig.cell>0 && trend<0 && engine.maxPositiveCell==0 && engine.minNegativeCell==0)continue
                        if(sig.cell<0 && trend>0 && engine.maxAbsCell==0)continue
                        quantity= if(api!=null) api.open(sig.side,sig.size,price) else sig.size.divide(price,8,RoundingMode.DOWN)
                        if(api!=null)hasPlacedOrders=true
                    }else{
                        val leg=engine.legs.firstOrNull{it.cell==sig.cell && it.side==sig.side && it.state=="OPEN"} ?:continue
                        quantity=leg.quantity
                        if(api!=null)api.closeLeg(sig.side,quantity)
                    }
                    engine.commit(sig,price,quantity)
                }
                engine.observed(price)
                if(api!=null){
                    val pnl=api.pnl()
                    if((profit>BigDecimal.ZERO && pnl>=profit) || pnl<=loss.negate()){
                        paused=true;api.closeAll()
                        showStatus(if(pnl<=loss.negate())"DỪNG: ĐẠT NGƯỠNG LỖ" else "ĐÃ ĐÓNG: ĐẠT NGƯỠNG LỜI")
                        break
                    }
                    showStatus("ĐANG HOẠT ĐỘNG • lưới ${engine.level(price)} • P/L chưa tính phí ${pnl} USDT")
                }else{
                    showStatus("MÔ PHỎNG • giá ${price} • lưới ${engine.level(price)} • ${engine.legs.count{it.state=="OPEN"}} lệnh")
                }
                lastPrice=price
            }
            delay(2000)
        }
    }catch(e:CancellationException){}catch(e:Exception){
        showStatus("BỊ LỖI — DỪNG MỞ LỆNH: "+(e.message?:"Không rõ lỗi"))
    }finally {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
 }
 private fun scanTrend(api:GridDemoApi):Int{
    // Last fully closed candles only; signed last-3-candle return, not an indicator.
    val directions=listOf("4h","30m","5m").map{interval->
        val a=api.klines(interval)
        val idx=a.length()-2 // last closed candle
        require(idx>=3)
        val now=BigDecimal(a.getJSONArray(idx).getString(4))
        val old=BigDecimal(a.getJSONArray(idx-3).getString(4))
        now.compareTo(old).coerceIn(-1,1)
    }
    return if(directions.all{it==1}) 1 else if(directions.all{it== -1}) -1 else 0
 }
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onDestroy(){job?.cancel();worker.cancel();super.onDestroy()}
}
private class GridDemoApi(private val key:String,secret:String){
 private val base="https://demo-fapi.binance.com"
 private val http=OkHttpClient.Builder().callTimeout(15,TimeUnit.SECONDS).build()
 private val secretBytes=secret.toByteArray()
 private val symbol="BTCUSDT"
 private var offset=0L
 private var qstep=BigDecimal("0.001")
 private var minQty=BigDecimal("0.001")
 private var minNot=BigDecimal.ZERO
 private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
 private fun request(path:String):String{
    http.newCall(Request.Builder().url(base+path).get().build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful)error("HTTP ${it.code}: $body")
        return body
    }
 }
 fun price()=BigDecimal(JSONObject(request("/fapi/v1/ticker/price?symbol=$symbol")).getString("price"))
 fun klines(interval:String)=JSONArray(request("/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=8"))
 fun syncTime(){offset=JSONObject(request("/fapi/v1/time")).getLong("serverTime")-System.currentTimeMillis()}
 private fun signed(method:String,path:String,params:List<Pair<String,String>> = emptyList()):String {
    require(key.isNotBlank()&&secretBytes.isNotEmpty()){"Thiếu API Demo"}
    val items=params+listOf("timestamp" to (System.currentTimeMillis()+offset).toString(),"recvWindow" to "10000")
    val query=items.joinToString("&"){enc(it.first)+"="+enc(it.second)}
    val m=Mac.getInstance("HmacSHA256");m.init(SecretKeySpec(secretBytes,"HmacSHA256"))
    val sig=m.doFinal(query.toByteArray()).joinToString(""){"%02x".format(it)}
    val req=Request.Builder().url(base+path+"?"+query+"&signature="+sig).header("X-MBX-APIKEY",key)
    if(method=="GET")req.get() else if(method=="DELETE")req.delete() else req.post(RequestBody.create(null,ByteArray(0)))
    http.newCall(req.build()).execute().use{
        val body=it.body?.string().orEmpty()
        if(!it.isSuccessful)error("Binance API ${it.code}: $body")
        return body
    }
 }
 fun prepare(lev:Int){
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
    signed("POST","/fapi/v1/leverage",listOf("symbol" to symbol,"leverage" to lev.toString()))
 }
 fun positions():JSONArray{
    val all=JSONArray(signed("GET","/fapi/v2/positionRisk",listOf("symbol" to symbol)))
    val output=JSONArray()
    for(i in 0 until all.length()){
        val obj=all.getJSONObject(i)
        if(BigDecimal(obj.optString("positionAmt","0"))!=BigDecimal.ZERO)output.put(obj)
    }
    return output
 }
 fun openOrders()=JSONArray(signed("GET","/fapi/v1/openOrders",listOf("symbol" to symbol)))
 fun pnl():BigDecimal{
    val a=positions();var total=BigDecimal.ZERO
    for(i in 0 until a.length())total+=BigDecimal(a.getJSONObject(i).optString("unRealizedProfit","0"))
    return total
 }
 private fun qty(money:BigDecimal,price:BigDecimal):BigDecimal {
    require(money>=minNot){"${money} USDT dưới mức lệnh tối thiểu BTCUSDT: ${minNot}"}
    val qty=money.divide(price,16,RoundingMode.DOWN).divide(qstep,0,RoundingMode.DOWN).multiply(qstep)
    require(qty>=minQty){"Khối lượng BTCUSDT thấp hơn mức tối thiểu"}
    return qty
 }
 private fun order(side:String,positionSide:String,q:BigDecimal):JSONObject{
    val id="g40"+UUID.randomUUID().toString().replace("-","").take(26)
    return JSONObject(signed("POST","/fapi/v1/order",listOf("symbol" to symbol,"side" to side,
        "positionSide" to positionSide,"type" to "MARKET","quantity" to q.stripTrailingZeros().toPlainString(),
        "newOrderRespType" to "RESULT","newClientOrderId" to id)))
 }
 fun open(side:String,money:BigDecimal,price:BigDecimal):BigDecimal{
    val q=qty(money,price)
    order(if(side=="LONG")"BUY" else "SELL",side,q)
    return q
 }
 fun closeLeg(side:String,q:BigDecimal){order(if(side=="LONG")"SELL" else "BUY",side,q)}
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

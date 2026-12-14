package com.smartgrid.futures
import android.app.*
import android.content.Intent
import android.os.IBinder
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class GridForegroundService:Service(){
 companion object{const val START="sg.START";const val PAUSE="sg.PAUSE";const val STOP="sg.STOP";const val CH="sgdemo";const val ID=7124}
 val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO);var job:Job?=null;@Volatile var paused=false
 override fun onCreate(){super.onCreate();if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CH,"Smart Grid Demo",NotificationManager.IMPORTANCE_LOW))}
 override fun onStartCommand(i:Intent?,f:Int,id:Int):Int{when(i?.action){
 START->{val n=NotificationCompat.Builder(this,CH).setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("Smart Grid Futures Demo").setContentText("Đang giám sát ba cặp coin").setOngoing(true).build();startForeground(ID,n);paused=false;if(job?.isActive!=true)job=scope.launch{runBot()}}
 PAUSE->paused=true
 STOP->{job?.cancel();job=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
 };return START_STICKY}
 fun prefs():android.content.SharedPreferences{val m=MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();return EncryptedSharedPreferences.create(this,"smartgrid_secure",m,EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)}
 suspend fun runBot(){try{val p=prefs();val key=p.getString("key","")?:"";val sec=p.getString("secret","")?:"";val syms=(p.getString("coins","BTCUSDT,ETHUSDT,BNBUSDT")?:"").split(",").map{it.trim()};val money=BigDecimal(p.getString("amount","10")?:"10");val lev=(p.getString("lev","1")?:"1").toInt();val step=BigDecimal(p.getString("step","0.2")?:"0.2");require(key.isNotBlank()&&sec.isNotBlank()){"Thiếu API Demo"};require(syms.size==3&&syms.distinct().size==3){"Phải nhập đúng ba cặp"};val bots=syms.map{PairBot(DemoApi(key,sec,it),it,money,lev,step)};bots.forEach{it.prepare()};bots.forEach{it.checkEmpty()};bots.forEach{it.begin()};while(currentCoroutineContext().isActive){if(!paused)bots.forEach{it.tick()};delay(1500)}}catch(e:CancellationException){}catch(e:Exception){val n=NotificationCompat.Builder(this,CH).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle("Smart Grid đã dừng").setContentText(e.message?:"Lỗi bot; kiểm tra Demo").build();getSystemService(NotificationManager::class.java).notify(ID+1,n);stopForeground(STOP_FOREGROUND_DETACH);stopSelf()}}
 override fun onBind(i:Intent?):IBinder?=null
 override fun onDestroy(){job?.cancel();scope.cancel();super.onDestroy()}
}
private class PairBot(val api:DemoApi,val symbol:String,val money:BigDecimal,val lev:Int,val step:BigDecimal){
 var anchor=BigDecimal.ZERO;var direction=0
 fun prepare()=api.prepare(lev)
 fun checkEmpty(){check(api.positions().length()==0){symbol+" đang có vị thế mở; xử lý trước khi chạy."}}
 fun begin(){anchor=api.price();direction=0;api.order("BUY","LONG",money,anchor);try{api.order("SELL","SHORT",money,anchor)}catch(e:Exception){api.closeAll();throw e}}
 fun level(p:BigDecimal):Int{val pct=p.divide(anchor,12,RoundingMode.HALF_UP).subtract(BigDecimal.ONE).multiply(BigDecimal("100"));return pct.divide(step,0,if(pct.signum()<0)RoundingMode.CEILING else RoundingMode.FLOOR).toInt()}
 fun tick(){val p=api.price();val l=level(p);android.util.Log.i("SmartGrid",symbol+" price="+p+" level="+l+" pnl="+api.pnl());if(l>=2||l<=-2){api.closeAll();begin();return};if(direction==0&&l>=1){direction=1;api.order("BUY","LONG",money,p)}else if(direction==0&&l<=-1){direction=-1;api.order("SELL","SHORT",money,p)}else if(direction==1&&l<=0){api.closeAll();begin()}else if(direction==-1&&l>=0){api.closeAll();begin()}}
}
private class DemoApi(val key:String,secret:String,val symbol:String){
 val secretBytes=secret.toByteArray();val base="https://demo-fapi.binance.com";val http=OkHttpClient.Builder().callTimeout(15,TimeUnit.SECONDS).build();var qstep=BigDecimal("0.001");var minqty=BigDecimal("0.001");var minnot=BigDecimal.ZERO
 fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
 fun public(path:String):String{val req=Request.Builder().url(base+path).get().build();http.newCall(req).execute().use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)error("HTTP "+r.code+" "+b);return b}}
 fun signed(method:String,path:String,params:List<Pair<String,String>> = emptyList()):String{val ps=params.toMutableList();ps.add("timestamp" to System.currentTimeMillis().toString());ps.add("recvWindow" to "10000");val q=ps.joinToString("&"){enc(it.first)+"="+enc(it.second)};val mac=Mac.getInstance("HmacSHA256");mac.init(SecretKeySpec(secretBytes,"HmacSHA256"));val sig=mac.doFinal(q.toByteArray()).joinToString(""){"%02x".format(it)};val b=Request.Builder().url(base+path+"?"+q+"&signature="+sig).header("X-MBX-APIKEY",key);if(method=="GET")b.get()else b.post(RequestBody.create(null,ByteArray(0)));http.newCall(b.build()).execute().use{r->val body=r.body?.string().orEmpty();if(!r.isSuccessful)error("HTTP "+r.code+" "+body);return body}}
 fun prepare(lev:Int){val arr=JSONObject(public("/fapi/v1/exchangeInfo")).getJSONArray("symbols");val x=(0 until arr.length()).map{arr.getJSONObject(it)}.firstOrNull{it.optString("symbol")==symbol}?:error("Không có cặp "+symbol);check(x.optString("status")=="TRADING");val fs=x.getJSONArray("filters");for(i in 0 until fs.length()){val f=fs.getJSONObject(i);when(f.optString("filterType")){"MARKET_LOT_SIZE"->{qstep=BigDecimal(f.getString("stepSize"));minqty=BigDecimal(f.getString("minQty"))};"LOT_SIZE"->if(qstep==BigDecimal("0.001")){qstep=BigDecimal(f.getString("stepSize"));minqty=BigDecimal(f.getString("minQty"))};"MIN_NOTIONAL"->minnot=BigDecimal(f.optString("notional","0")); "NOTIONAL"->minnot=minnot.max(BigDecimal(f.optString("minNotional","0")))}};check(JSONObject(signed("GET","/fapi/v1/positionSide/dual")).optBoolean("dualSidePosition")){"Bật Hedge Mode Demo trước"};signed("POST","/fapi/v1/leverage",listOf("symbol" to symbol,"leverage" to lev.toString()))}
 fun price()=BigDecimal(JSONObject(public("/fapi/v1/ticker/price?symbol="+symbol)).getString("price"))
 fun positions():JSONArray{val all=JSONArray(signed("GET","/fapi/v2/positionRisk",listOf("symbol" to symbol)));val out=JSONArray();for(i in 0 until all.length()){val x=all.getJSONObject(i);if(BigDecimal(x.optString("positionAmt","0")).compareTo(BigDecimal.ZERO)!=0)out.put(x)};return out}
 fun pnl():BigDecimal{val a=positions();var v=BigDecimal.ZERO;for(i in 0 until a.length())v=v.add(BigDecimal(a.getJSONObject(i).optString("unRealizedProfit","0")));return v}
 fun order(side:String,pos:String,money:BigDecimal,price:BigDecimal){check(money>=minnot){"Số tiền dưới mức lệnh tối thiểu "+minnot};val qty=money.divide(price,16,RoundingMode.DOWN).divide(qstep,0,RoundingMode.DOWN).multiply(qstep);check(qty>=minqty){"Khối lượng dưới mức tối thiểu"};signed("POST","/fapi/v1/order",listOf("symbol" to symbol,"side" to side,"positionSide" to pos,"type" to "MARKET","quantity" to qty.stripTrailingZeros().toPlainString(),"newClientOrderId" to ("sg"+UUID.randomUUID().toString().replace("-","").take(24))))}
 fun closeAll(){val a=positions();for(i in 0 until a.length()){val x=a.getJSONObject(i);val q=BigDecimal(x.getString("positionAmt"));if(q.compareTo(BigDecimal.ZERO)==0)continue;signed("POST","/fapi/v1/order",listOf("symbol" to symbol,"side" to if(q.signum()>0)"SELL" else "BUY","positionSide" to x.getString("positionSide"),"type" to "MARKET","quantity" to q.abs().stripTrailingZeros().toPlainString(),"newClientOrderId" to ("sgc"+UUID.randomUUID().toString().replace("-","").take(22))))};check(positions().length()==0){symbol+" còn vị thế sau đóng"}}
}
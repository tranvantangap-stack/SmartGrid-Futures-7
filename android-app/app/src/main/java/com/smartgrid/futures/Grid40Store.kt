package com.smartgrid.futures

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.util.Base64
import java.math.BigDecimal
import java.security.MessageDigest

// The checkpoint is app-private and authenticated by EncryptedSharedPreferences.
// No serialized data is imported from a network, file picker or external app.
data class Grid40Config(
    val step:BigDecimal,val sizes:Map<Int,BigDecimal>,val loss:BigDecimal,val profit:BigDecimal,
    val leverage:Int,val everyCell:Boolean,val mode:String,val apiFingerprint:String,
    val trailCells:Int,val activation:BigDecimal,val giveback:BigDecimal
):Serializable {
    companion object{
        fun fingerprint(key:String,secret:String):String=Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest((key+"\u0000"+secret).toByteArray(Charsets.UTF_8)))
    }
}
data class BackupStop(val id:String,val trigger:BigDecimal):Serializable
 data class Grid40Checkpoint(val engine:Grid40Engine,val config:Grid40Config,val sessionStart:Long,val stops:Map<String,BackupStop>,val peak:BigDecimal?):Serializable {
    fun verifyConfig(expected:Grid40Config){
        check(config==expected && engine.stepPct==expected.step && engine.sizes==expected.sizes &&
            engine.everyCell==expected.everyCell && engine.trailCells==expected.trailCells && engine.allowedRounds==2){"Cấu hình đã thay đổi so với phiên lưu. Không tự mở lệnh."}
    }
    fun encode():String {
        val bytes=ByteArrayOutputStream()
        ObjectOutputStream(bytes).use{it.writeObject(this)}
        return Base64.getEncoder().encodeToString(bytes.toByteArray())
    }
    companion object {
        fun decode(encoded:String):Grid40Checkpoint=
            ObjectInputStream(ByteArrayInputStream(Base64.getDecoder().decode(encoded))).use{
                it.readObject() as Grid40Checkpoint
            }
    }
}
object Grid40Store {
    const val ACTIVE="g40active30"
    const val CHECKPOINT="g40checkpoint30"
    const val PENDING="g40pending30"
    const val PAUSED="g40paused30"
    const val CLOSING="g40closing30"
    const val AUTORESTART="g40autorestart30"
    const val SELECTED_PAIR="smSelectedPair"
    const val SESSION_PAIR="smSessionPair"
    const val PENDING_ID="smPendingOrderId"
    fun locked(p:SharedPreferences)=!p.getString(ACTIVE,"").isNullOrBlank()||p.getBoolean(PENDING,false)||p.getBoolean("g40unresolved",false)
    fun tradeSymbol(p:SharedPreferences)=DemoPairs.selectedForSession(p.getString(SELECTED_PAIR,DemoPairs.BTC)?:DemoPairs.BTC,p.getString(SESSION_PAIR,null),locked(p))
    @Synchronized fun prefs(context:Context,slot:Int=1):SharedPreferences {
        val m=MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        val result=EncryptedSharedPreferences.create(context,GridSlots.secureName(slot),m,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        if(slot==2&&!result.contains(SELECTED_PAIR)){
            val primary=tradeSymbol(prefs(context,1))
            check(result.edit().putString(SELECTED_PAIR,if(primary=="ETHUSDT")DemoPairs.BTC else "ETHUSDT").commit()){"Không khởi tạo được cặp 2"}
        }
        return result
    }
    fun clear(p:SharedPreferences) {
        val ed=p.edit().remove(ACTIVE).remove(CHECKPOINT).remove(PAUSED).remove(CLOSING)
        if(!p.getBoolean(PENDING,false)&&!p.getBoolean("g40unresolved",false))ed.remove(SESSION_PAIR).remove(PENDING_ID)
        check(ed.commit()){"Không lưu được trạng thái dừng"}
    }
}

package com.smartgrid.futures

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

class Grid40BootReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent?){
        if(intent?.action!=Intent.ACTION_BOOT_COMPLETED)return
        for(slot in 1..2)try{
            val p=Grid40Store.prefs(context,slot)
            if(!p.getBoolean(Grid40Store.AUTORESTART,true)||p.getString(Grid40Store.ACTIVE,"").isNullOrBlank())continue
            // Apps targeting Android 15+ cannot start a dataSync FGS from BOOT_COMPLETED.
            if(Build.VERSION.SDK_INT<35){
                try{
                    context.startForegroundService(Intent(context,GridSlots.serviceClass(slot)).setAction(Grid40Service.RECOVER))
                    continue
                }catch(_:Exception){ }
            }
            val nm=context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("grid40_entry","Tín hiệu và giao dịch",NotificationManager.IMPORTANCE_HIGH))
            val open=PendingIntent.getActivity(context,30+slot,Intent(context,GridSlots.activityClass(slot)).putExtra("recover",true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(4022+slot,NotificationCompat.Builder(context,"grid40_entry")
                .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("SUPPER MAN • Cặp $slot cần khôi phục")
                .setContentText("Chạm để mở ứng dụng và đối chiếu vị thế trước khi chạy tiếp.")
                .setContentIntent(open).setAutoCancel(true).build())
        }catch(_:Exception){ /* Require manual opening if encrypted storage is unavailable. */ }
    }
}

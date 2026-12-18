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
        try{
            val p=Grid40Store.prefs(context)
            if(!p.getBoolean(Grid40Store.AUTORESTART,true)||p.getString(Grid40Store.ACTIVE,"").isNullOrBlank())return
            // Apps targeting Android 15+ cannot start a dataSync FGS from BOOT_COMPLETED.
            if(Build.VERSION.SDK_INT<35){
                try{
                    context.startForegroundService(Intent(context,Grid40Service::class.java).setAction(Grid40Service.RECOVER))
                    return
                }catch(_:Exception){ }
            }
            val nm=context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("grid40_entry","Tín hiệu và giao dịch",NotificationManager.IMPORTANCE_HIGH))
            val open=PendingIntent.getActivity(context,22,Intent(context,Grid40Activity::class.java).putExtra("recover",true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(4022,NotificationCompat.Builder(context,"grid40_entry")
                .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("BTC Grid 40 • Có phiên cần khôi phục")
                .setContentText("Chạm để mở ứng dụng và đối chiếu vị thế trước khi chạy tiếp.")
                .setContentIntent(open).setAutoCancel(true).build())
        }catch(_:Exception){ /* Require manual opening if encrypted storage is unavailable. */ }
    }
}

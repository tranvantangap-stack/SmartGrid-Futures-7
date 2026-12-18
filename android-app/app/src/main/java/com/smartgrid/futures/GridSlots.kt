package com.smartgrid.futures

import android.content.Context
import android.content.Intent

internal object GridSlots {
    const val SECOND_ENABLED="smSecondEnabled"
    const val SHOW_SETTINGS="smShowSettings"
    fun other(slot:Int)=if(slot==1)2 else 1
    fun statusName(slot:Int)=if(slot==1)"grid40_status" else "grid40_status_2"
    fun secureName(slot:Int)=if(slot==1)"smartgrid_secure" else "smartgrid_secure_2"
    fun serviceClass(slot:Int)=if(slot==1)Grid40Service::class.java else Grid40SecondService::class.java
    fun activityClass(slot:Int)=if(slot==1)Grid40Activity::class.java else Grid40SecondActivity::class.java
    fun secondEnabled(apiPrefs:android.content.SharedPreferences)=apiPrefs.getBoolean(SECOND_ENABLED,false)
    fun compatible(wanted:String,otherPair:String,otherReserved:Boolean)=!otherReserved||wanted!=otherPair
    fun canUse(context:Context,slot:Int,wanted:String,emergency:Boolean=false):Boolean {
        val otherSlot=other(slot)
        val otherPrefs=Grid40Store.prefs(context,otherSlot)
        val locked=Grid40Store.locked(otherPrefs)||Grid40Service.isAlive(otherSlot)
        val reserved=locked||(!emergency&&secondEnabled(Grid40Store.prefs(context,1)))
        return compatible(wanted,Grid40Store.tradeSymbol(otherPrefs),reserved)
    }
    fun status(context:Context,slot:Int)=context.getSharedPreferences(statusName(slot),Context.MODE_PRIVATE)
}

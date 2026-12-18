package com.smartgrid.futures

import java.math.BigDecimal
import java.math.MathContext

internal data class DemoMover(val symbol:String,val percent:BigDecimal,val price:BigDecimal,val volume:BigDecimal)
internal object DemoPairs {
    const val BTC="BTCUSDT"
    private val format=Regex("[A-Z0-9]{1,24}USDT")
    fun valid(symbol:String)=format.matches(symbol)
    fun requireSymbol(symbol:String):String {
        require(valid(symbol)){"Cặp USDT không hợp lệ"}
        return symbol
    }
    fun selectedForSession(selected:String,pinned:String?,locked:Boolean):String =
        requireSymbol(if(locked)pinned?:BTC else selected)
    // Keep the original BTC config identity compatible with existing checkpoint serialization.
    fun configMode(mode:String,symbol:String)=if(symbol==BTC)mode else "$mode:$symbol"
    fun rank(rows:List<DemoMover>):List<DemoMover> {
        val eligible=rows.filter{valid(it.symbol)&&it.symbol!=BTC&&it.price.signum()>0&&it.volume.signum()>0}.distinctBy{it.symbol}
        return eligible.filter{it.percent.signum()>0}.sortedWith(compareByDescending<DemoMover>{it.percent}.thenByDescending{it.volume}.thenBy{it.symbol}).take(4)+
            eligible.filter{it.percent.signum()<0}.sortedWith(compareBy<DemoMover>{it.percent}.thenByDescending{it.volume}.thenBy{it.symbol}).take(4)
    }
    fun price(value:BigDecimal):String=value.round(MathContext(10)).stripTrailingZeros().toPlainString()
}

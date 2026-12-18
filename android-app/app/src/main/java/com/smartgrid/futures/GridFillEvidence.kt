package com.smartgrid.futures

import java.math.BigDecimal
import java.math.MathContext

internal data class ExecutionTrade(val symbol:String,val orderId:Long,val id:Long,val side:String,val positionSide:String,val qty:BigDecimal,val price:BigDecimal)
internal object GridFillEvidence {
    fun fromOrder(expected:BigDecimal,executed:BigDecimal?,avgPrice:BigDecimal?,cumQuote:BigDecimal?):GridFill? {
        if(expected.signum()<=0||executed==null||executed.compareTo(expected)!=0)return null
        if(avgPrice!=null&&avgPrice.signum()>0)return GridFill(avgPrice,executed)
        if(cumQuote!=null&&cumQuote.signum()>0)return GridFill(cumQuote.divide(executed,MathContext.DECIMAL128),executed)
        return null
    }
    fun fromTrades(expected:BigDecimal,symbol:String,orderId:Long,side:String,positionSide:String,trades:List<ExecutionTrade>):GridFill? {
        if(expected.signum()<=0||orderId<=0||trades.isEmpty())return null
        val ids=mutableSetOf<Long>()
        var qty=BigDecimal.ZERO
        var quote=BigDecimal.ZERO
        for(t in trades){
            if(t.symbol!=symbol||t.orderId!=orderId||t.side!=side||t.positionSide!=positionSide||t.id<0||!ids.add(t.id)||t.qty.signum()<=0||t.price.signum()<=0)return null
            qty+=t.qty;quote+=t.qty*t.price
        }
        if(qty.compareTo(expected)!=0||quote.signum()<=0)return null
        return GridFill(quote.divide(qty,MathContext.DECIMAL128),qty)
    }
}

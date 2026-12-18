package com.smartgrid.futures
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class GridFillEvidenceTest {
    private fun n(s:String)=BigDecimal(s)
    @Test fun returnsActualAverageWhenPresent(){
        val f=GridFillEvidence.fromOrder(n("100"),n("100"),n("0.0124"),n("1.24"))!!
        assertEquals(0,f.price.compareTo(n("0.0124")))
        assertEquals(0,f.qty.compareTo(n("100")))
    }
    @Test fun zeroAverageCanUseActualCumulativeQuote(){
        val f=GridFillEvidence.fromOrder(n("500"),n("500.00"),n("0"),n("6.2"))!!
        assertEquals(0,f.price.compareTo(n("0.0124")))
    }
    @Test fun rejectsMissingPriceOrIncompleteQuantity(){
        assertNull(GridFillEvidence.fromOrder(n("500"),n("500"),n("0"),n("0")))
        assertNull(GridFillEvidence.fromOrder(n("500"),n("499"),n("0.0124"),n("6.2")))
        assertNull(GridFillEvidence.fromOrder(n("500"),null,n("0.0124"),null))
    }
    private fun trade(id:Long,qty:String,price:String,order:Long=42,symbol:String="SOLUSDT",side:String="BUY",positionSide:String="LONG")=
        ExecutionTrade(symbol,order,id,side,positionSide,n(qty),n(price))
    private fun fills(trades:List<ExecutionTrade>)=GridFillEvidence.fromTrades(n("5"),"SOLUSDT",42,"BUY","LONG",trades)
    @Test fun weightedActualTrades(){
        val f=fills(listOf(trade(1,"2","100"),trade(2,"3","105")))!!
        assertEquals(0,f.price.compareTo(n("103")))
        assertEquals(0,f.qty.compareTo(n("5")))
    }
    @Test fun wrongOrIncompleteTradesNeverConfirm(){
        assertNull(fills(listOf(trade(1,"2","100"))))
        assertNull(fills(listOf(trade(1,"5","100",order=43))))
        assertNull(fills(listOf(trade(1,"5","100",symbol="ETHUSDT"))))
        assertNull(fills(listOf(trade(1,"5","100",positionSide="SHORT"))))
        assertNull(fills(listOf(trade(1,"5","100",side="SELL"))))
        assertNull(fills(listOf(trade(1,"2","100"),trade(1,"3","105"))))
        assertNull(fills(listOf(trade(1,"5","0"))))
    }
}

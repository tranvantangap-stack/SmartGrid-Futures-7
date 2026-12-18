package com.smartgrid.futures

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class DemoPairsTest {
    private fun row(s:String,p:String,v:String="100")=DemoMover(s,BigDecimal(p),BigDecimal("0.00000123"),BigDecimal(v))
    @Test fun selectsFourGainersFourLosersExcludesBtcAndZeroVolume(){
        val rows=listOf(row("BTCUSDT","50"),row("ZEROUSDT","100","0"),row("INVALIDBTC","40"),
            row("AAAUSDT","12"),row("BBBUSDT","15"),row("CCCUSDT","4"),row("DDDUSDT","9"),row("EEEUSDT","11"),
            row("FFFUSDT","-11"),row("GGGUSDT","-8"),row("HHHUSDT","-12"),row("IIIUSDT","-3"),row("JJJUSDT","-15"),row("FLATUSDT","0"))
        assertEquals(listOf("BBBUSDT","AAAUSDT","EEEUSDT","DDDUSDT","JJJUSDT","HHHUSDT","FFFUSDT","GGGUSDT"),DemoPairs.rank(rows).map{it.symbol})
    }
    @Test fun doesNotInventMissingMovers(){assertEquals(listOf("SOLUSDT"),DemoPairs.rank(listOf(row("SOLUSDT","2"),row("ETHUSDT","0"))).map{it.symbol})}
    @Test fun recoveryPinsPairAndLegacyBtc(){
        assertEquals("SOLUSDT",DemoPairs.selectedForSession("ETHUSDT","SOLUSDT",true))
        assertEquals("BTCUSDT",DemoPairs.selectedForSession("ETHUSDT",null,true))
        assertEquals("ETHUSDT",DemoPairs.selectedForSession("ETHUSDT","SOLUSDT",false))
        assertEquals("demo",DemoPairs.configMode("demo","BTCUSDT"))
        assertNotEquals(DemoPairs.configMode("demo","ETHUSDT"),DemoPairs.configMode("demo","SOLUSDT"))
    }
    @Test fun formatsSmallPricesWithoutRoundingToZero(){
        assertEquals("0.00000123",DemoPairs.price(BigDecimal("0.0000012300")))
        assertEquals("12345.12346",DemoPairs.price(BigDecimal("12345.123456789")))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnsafeSymbol(){DemoPairs.requireSymbol("BTCUSDT&side=BUY")}
}

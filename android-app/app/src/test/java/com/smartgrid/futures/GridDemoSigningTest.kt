package com.smartgrid.futures

import org.junit.Test
import org.junit.Assert.*

class GridDemoSigningTest {
    @Test fun officialHmacVector(){
        // Public example from Binance USD-M Futures General Info documentation, not a real account.
        val example="2b5eb11e18796d12d88f13dc27dbbd02c2cc51ff7059765ed9821957d82bb4d9"
        val params=listOf("symbol" to "BTCUSDT","side" to "BUY","type" to "LIMIT","quantity" to "1","price" to "9000","timeInForce" to "GTC","recvWindow" to "5000","timestamp" to "1591702613943")
        val query=GridDemoSigning.unsigned("https://demo-fapi.binance.com","/fapi/v1/order",params).encodedQuery!!
        assertEquals("symbol=BTCUSDT&side=BUY&type=LIMIT&quantity=1&price=9000&timeInForce=GTC&recvWindow=5000&timestamp=1591702613943",query)
        assertEquals("3c661234138461fcc7a7d8746c6558c9842d4e10870d2ecbedf7777cad694af9",GridDemoSigning.sign(example.toByteArray(),query))
    }
    @Test fun encodedQueryMatchesSignedPayload(){
        val url=GridDemoSigning.unsigned("https://demo-fapi.binance.com","/fapi/v1/order",listOf("a" to "A+B &"))
        assertEquals("a=A%2BB%20%26",url.encodedQuery)
        val hash=GridDemoSigning.sign("example".toByteArray(),url.encodedQuery!!)
        assertEquals(url.encodedQuery+"&signature="+hash,url.newBuilder().addQueryParameter("signature",hash).build().encodedQuery)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsHiddenWhitespace(){
        GridDemoSigning.validate("abc\u200bdef","test")
    }
}

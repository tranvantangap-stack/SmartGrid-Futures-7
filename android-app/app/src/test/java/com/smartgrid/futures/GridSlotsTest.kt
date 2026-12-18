package com.smartgrid.futures
import org.junit.Assert.*
import org.junit.Test

class GridSlotsTest {
 @Test fun independentlyNamesBothSlotStores(){
    assertEquals("smartgrid_secure",GridSlots.secureName(1))
    assertNotEquals(GridSlots.secureName(1),GridSlots.secureName(2))
    assertNotEquals(GridSlots.statusName(1),GridSlots.statusName(2))
    assertEquals(2,GridSlots.other(1))
    assertEquals(1,GridSlots.other(2))
 }
 @Test fun preventsDuplicateTradingSymbolsWhenSecondSlotReserved(){
    assertFalse(GridSlots.compatible("BTCUSDT","BTCUSDT",true))
    assertTrue(GridSlots.compatible("BTCUSDT","ETHUSDT",true))
    assertTrue(GridSlots.compatible("BTCUSDT","BTCUSDT",false))
    assertFalse(GridSlots.compatible("SOLUSDT","SOLUSDT",true))
 }
}

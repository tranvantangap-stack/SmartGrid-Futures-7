package com.smartgrid.futures
import java.math.BigDecimal
import org.junit.Test
import org.junit.Assert.*
class Grid40EngineTest {
 private fun engine(every:Boolean=false,pct:String="0.2")=Grid40Engine(BigDecimal("100000"),BigDecimal(pct),(-20..20).associateWith{BigDecimal("6")},2,every).apply{directionAtStart(1)}
 private fun tick(e:Grid40Engine,c:Int):List<String>{
    val price=e.gridPrice(c)
    val sig=e.plan(price)
    for(s in sig)e.commit(s,price,if(s.action=="OPEN")BigDecimal("0.001") else e.legs.first{it.cell==s.cell&&it.state=="OPEN"}.quantity)
    e.observed(price)
    return sig.map{it.action+":"+it.cell}
 }
 @Test fun chainAndRetrace(){
    val e=engine();assertTrue(tick(e,0).isEmpty());assertEquals(listOf("OPEN:1"),tick(e,1));assertTrue(tick(e,1).isEmpty())
    assertTrue(tick(e,2).isEmpty());assertEquals(listOf("CLOSE:1","OPEN:3"),tick(e,3))
    tick(e,4);assertEquals(listOf("CLOSE:3"),tick(e,3));assertTrue(tick(e,3).isEmpty())
 }
 @Test fun twoPasses(){
    val e=engine()
    for(c in listOf(1,0,-1,0,1,0,-1,0,1))tick(e,c)
    assertTrue(e.exhausted);assertEquals(2,e.openedCount[1]);assertEquals(2,e.openedCount[-1])
 }
 @Test fun allCellsAndExitBeyond20(){
    val e=engine(true);for(c in 1..22)tick(e,c)
    assertEquals(20,e.openedCount.size);assertTrue(e.legs.none{it.state=="OPEN"})
 }
 @Test fun directionAndPositiveGrid(){
    val e=engine(pct="100");assertTrue(e.gridPrice(-20).signum()>0);assertTrue(tick(e,-1).isEmpty())
    tick(e,0);assertEquals(listOf("OPEN:1"),tick(e,1))
 }
 @Test fun m5Only(){
    assertEquals(1,Grid40M5Signal.direction(BigDecimal("100"),BigDecimal("101")))
    assertEquals(-1,Grid40M5Signal.direction(BigDecimal("101"),BigDecimal("100")))
    assertEquals(0,Grid40M5Signal.direction(BigDecimal("100"),BigDecimal("100.00")))
 }
 @Test fun checkpointRestoresPositionsAndNoDuplicate(){
    val e=engine()
    tick(e,1);tick(e,2);tick(e,3)
    val cfg=Grid40Config(e.stepPct,e.sizes,BigDecimal("15"),BigDecimal("0"),1,false,"demo","test")
    val saved=Grid40Checkpoint.decode(Grid40Checkpoint(e,cfg,12345L,7).encode())
    saved.verifyConfig(cfg)
    assertEquals(12345L,saved.sessionStart);assertEquals(7,saved.trackIndex)
    assertEquals(e.phase,saved.engine.phase);assertEquals(e.expected("LONG"),saved.engine.expected("LONG"))
    assertEquals(e.openedCount,saved.engine.openedCount)
    assertTrue(tick(saved.engine,3).isEmpty())
    assertEquals(listOf("CLOSE:3","OPEN:5"),tick(saved.engine,5))
 }
 @Test fun checkpointRejectsChangedSettings(){
    val e=engine();val cfg=Grid40Config(e.stepPct,e.sizes,BigDecimal("15"),BigDecimal("0"),1,false,"demo","test")
    val saved=Grid40Checkpoint.decode(Grid40Checkpoint(e,cfg,123L).encode())
    try{saved.verifyConfig(cfg.copy(leverage=2));fail("changed settings accepted")}catch(_:IllegalStateException){}
    try{saved.verifyConfig(cfg.copy(apiFingerprint="different"));fail("changed API accepted")}catch(_:IllegalStateException){}
 }
}

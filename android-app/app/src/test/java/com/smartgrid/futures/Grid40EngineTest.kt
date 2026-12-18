package com.smartgrid.futures
import java.math.BigDecimal
import org.junit.Test
import org.junit.Assert.*
class Grid40EngineTest {
 private fun engine(every:Boolean=false,pct:String="0.2",trail:Int=1)=Grid40Engine(BigDecimal("100000"),BigDecimal(pct),(-15..15).associateWith{BigDecimal("100")},2,every,trail).apply{directionAtStart(1)}
 private fun tick(e:Grid40Engine,c:Int):List<String>{
    val price=e.gridPrice(c)
    val sig=e.plan(price)
    for(s in sig)e.commit(s,price,if(s.action=="OPEN")BigDecimal("0.001") else e.legs.first{it.cell==s.cell&&it.state=="OPEN"}.quantity)
    e.observed(price)
    return sig.map{it.action+":"+it.cell}
 }
 @Test fun tpAndMovingStop(){
    val e=engine();tick(e,0);assertEquals(listOf("OPEN:1"),tick(e,1));assertTrue(tick(e,2).isEmpty())
    assertEquals(e.gridPrice(1),e.trailingPrice(e.legs.last()))
    assertEquals(listOf("CLOSE:1","OPEN:3"),tick(e,3));tick(e,4)
    assertEquals(listOf("CLOSE:3"),tick(e,3));assertTrue(tick(e,3).isEmpty())
 }
 @Test fun shortTrailAndReversal(){
    val e=engine();tick(e,1);tick(e,0);assertEquals(listOf("OPEN:-1"),tick(e,-1));tick(e,-2)
    assertEquals(e.gridPrice(-1),e.trailingPrice(e.legs.last()))
    assertEquals(listOf("CLOSE:-1","OPEN:-3"),tick(e,-3));tick(e,-4)
    assertEquals(listOf("CLOSE:-3"),tick(e,-3));assertTrue(tick(e,-3).isEmpty())
 }
 @Test fun twoPasses(){
    val e=engine();for(c in listOf(1,0,-1,0,1,0,-1,0,1))tick(e,c)
    assertTrue(e.exhausted);assertEquals(2,e.openedCount[1]);assertEquals(2,e.openedCount[-1])
 }
 @Test fun only15AndExitBeyond(){
    val e=engine(true);for(c in 1..17)tick(e,c)
    assertEquals(15,e.openedCount.size);assertTrue(e.legs.none{it.state=="OPEN"})
    assertFalse(e.openedCount.containsKey(16))
 }
 @Test fun trailingDistanceAndOppositeClose(){
    val e=engine(trail=3);tick(e,1);tick(e,2);assertEquals(e.gridPrice(-1),e.trailingPrice(e.legs.last()))
    tick(e,1);tick(e,0);assertEquals(listOf("CLOSE:1","OPEN:-1"),tick(e,-1))
 }
 @Test fun totalProfitTrail(){
    fun n(x:String)=BigDecimal(x)
    assertFalse(Grid30ProfitGuard.tripped(n("3"),n("4"),n("5"),n("1")))
    assertFalse(Grid30ProfitGuard.tripped(n("5.5"),n("6"),n("5"),n("1")))
    assertTrue(Grid30ProfitGuard.tripped(n("5"),n("6"),n("5"),n("1")))
    assertFalse(Grid30ProfitGuard.tripped(n("5"),n("6"),n("0"),n("1")))
 }
 @Test fun checkpointRestoresGridConfigPeakAndBackup(){
    val e=engine();tick(e,1);tick(e,2);tick(e,3)
    val cfg=Grid40Config(e.stepPct,e.sizes,BigDecimal("15"),BigDecimal("0"),1,false,"demo","fingerprint",1,BigDecimal("5"),BigDecimal("1"))
    val backup=BackupStop("sm_test",e.gridPrice(2))
    val saved=Grid40Checkpoint.decode(Grid40Checkpoint(e,cfg,12345L,mapOf("LONG" to backup),BigDecimal("6")).encode())
    saved.verifyConfig(cfg);assertEquals(backup,saved.stops["LONG"]);assertEquals(BigDecimal("6"),saved.peak)
    assertEquals(e.expected("LONG"),saved.engine.expected("LONG"));assertTrue(tick(saved.engine,3).isEmpty())
    assertEquals(listOf("CLOSE:3","OPEN:5"),tick(saved.engine,5))
    try{saved.verifyConfig(cfg.copy(trailCells=2));fail("changed config accepted")}catch(_:IllegalStateException){}
 }
 @Test fun m5Only(){
    assertEquals(1,Grid40M5Signal.direction(BigDecimal("100"),BigDecimal("101")))
    assertEquals(-1,Grid40M5Signal.direction(BigDecimal("101"),BigDecimal("100")))
    assertEquals(0,Grid40M5Signal.direction(BigDecimal("100"),BigDecimal("100.00")))
 }
}

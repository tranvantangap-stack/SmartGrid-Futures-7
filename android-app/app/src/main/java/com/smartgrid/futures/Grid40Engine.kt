package com.smartgrid.futures

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

data class GridLeg(val cell:Int,val side:String,val entryPrice:BigDecimal,val sizeUsdt:BigDecimal,
                   val quantity:BigDecimal,var state:String="OPEN",var best:Int=0):java.io.Serializable
data class GridSignal(val action:String,val cell:Int,val side:String,val size:BigDecimal)

/** All prices are positive. Cells +/-21 and +/-22 are exit-only levels. */
class Grid40Engine(val anchor:BigDecimal,val stepPct:BigDecimal,val sizes:Map<Int,BigDecimal>,
                   val allowedRounds:Int=2,val everyCell:Boolean=false):java.io.Serializable {
    private val mc=MathContext.DECIMAL128
    private val ratio=BigDecimal.ONE+stepPct.movePointLeft(2)
    init { require(anchor.signum()>0 && stepPct>=BigDecimal("0.01") && stepPct<=BigDecimal("100"))
        require(allowedRounds in 1..2) }
    val legs=mutableListOf<GridLeg>()
    val openedCount=mutableMapOf<Int,Int>()
    var initialDirection=0; private set
    var phase=0; private set
    var direction=0; private set
    var lastCell=0; private set
    var exhausted=false; private set
    var realized=BigDecimal.ZERO; private set
    private var fees=BigDecimal.ZERO
    private var furthest=0
    private val used=mutableSetOf<Int>()
    private val passes=mutableMapOf<Int,Int>()
    fun gridPrice(cell:Int):BigDecimal {
        val a=ratio.pow(kotlin.math.abs(cell),mc)
        return if(cell>=0) anchor.multiply(a,mc) else anchor.divide(a,mc)
    }
    fun level(price:BigDecimal):Int {
        for(i in 22 downTo 1){
            if(price>=gridPrice(i))return i
            if(price<=gridPrice(-i))return -i
        }
        return 0
    }
    fun directionAtStart(d:Int){require(d==1||d==-1); initialDirection=d}
    fun plan(price:BigDecimal, allowOpen:Boolean=true):List<GridSignal>{
        val cell=level(price)
        val result=mutableListOf<GridSignal>()
        for(leg in legs.filter{it.state=="OPEN"}){
            val sign=if(leg.cell>0)1 else -1
            val target=gridPrice(leg.cell+2*sign)
            val entry=gridPrice(leg.cell)
            val hit=if(sign>0)price>=target else price<=target
            val ret=if(sign>0)price<entry || (leg.best>leg.cell && price<=entry)
                    else price>entry || (leg.best<leg.cell && price>=entry)
            if(hit||ret)result.add(GridSignal("CLOSE",leg.cell,leg.side,leg.sizeUsdt))
        }
        if(!allowOpen||exhausted)return result
        val sign=cell.compareTo(0)
        if(sign==0 || initialDirection==0)return result
        if(direction==0 && sign!=initialDirection)return result
        if(direction!=sign){
            if((passes[sign]?:0)>=allowedRounds){exhausted=true;return result}
            direction=sign;phase++;passes[sign]=(passes[sign]?:0)+1
            furthest=0;used.clear()
        }
        val distance=kotlin.math.abs(cell)
        val eligible=distance in 1..20 && (everyCell||distance%2==1)
        val newExtreme=distance>furthest
        // Never chase a quote that has jumped farther than two cells.
        if(eligible && newExtreme && cell!=lastCell && kotlin.math.abs(cell-lastCell)<=2 &&
            cell !in used && legs.none{it.cell==cell && it.state=="OPEN"}){
            val size=sizes[cell] ?: BigDecimal.ZERO
            if(size>=BigDecimal("6"))result.add(GridSignal("OPEN",cell,if(sign>0)"LONG" else "SHORT",size))
        }
        return result
    }
    fun commit(signal:GridSignal,price:BigDecimal,qty:BigDecimal,estimateFees:Boolean=true){
        if(signal.action=="OPEN"){
            legs.add(GridLeg(signal.cell,signal.side,price,signal.size,qty,best=signal.cell))
            used.add(signal.cell);openedCount[signal.cell]=(openedCount[signal.cell]?:0)+1
        }else{
            val leg=legs.firstOrNull{it.cell==signal.cell && it.state=="OPEN"}?:error("Không có vị thế")
            require(qty.compareTo(leg.quantity)==0)
            val delta=if(leg.side=="LONG")price-leg.entryPrice else leg.entryPrice-price
            realized+=delta*qty;leg.state="CLOSED"
        }
        if(estimateFees)fees+=price*qty*BigDecimal("0.0005")
    }
    fun observed(price:BigDecimal){
        val c=level(price)
        if(c.compareTo(0)==direction)furthest=maxOf(furthest,kotlin.math.abs(c))
        for(l in legs.filter{it.state=="OPEN"})l.best=if(l.cell>0)maxOf(l.best,c) else minOf(l.best,c)
        lastCell=c
    }
    fun unrealized(price:BigDecimal):BigDecimal=legs.filter{it.state=="OPEN"}.fold(BigDecimal.ZERO){a,l->
        a+(if(l.side=="LONG")price-l.entryPrice else l.entryPrice-price)*l.quantity
    }
    fun pnl(price:BigDecimal)=realized+unrealized(price)-fees
    fun expected(side:String)=legs.filter{it.side==side&&it.state=="OPEN"}.fold(BigDecimal.ZERO){a,l->a+l.quantity}
}

object Grid40M5Signal {
    fun direction(open:BigDecimal,close:BigDecimal):Int=close.compareTo(open)
}

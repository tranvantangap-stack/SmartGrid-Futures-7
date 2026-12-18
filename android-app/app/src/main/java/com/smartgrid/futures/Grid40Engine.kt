package com.smartgrid.futures

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure deterministic grid engine. No exchange orders are sent from this class.
 * Level 0 is an anchor. +/-1 through +/-20 are independently configured entries.
 * A filled order exits two grid levels later, or on retrace to its entry level.
 * Each cell may open at most twice per trading session; never re-open that
 * particular cell if its trade has returned and closed.
 */
data class GridLeg(
    val cell: Int,
    val side: String,
    val entryPrice: BigDecimal,
    val sizeUsdt: BigDecimal,
    val quantity: BigDecimal,
    var state: String = "OPEN"
)
data class GridSignal(val action: String, val cell: Int, val side: String, val size: BigDecimal)
class Grid40Engine(val anchor: BigDecimal, val stepPct: BigDecimal, val sizes: Map<Int, BigDecimal>,
                   val allowedRounds: Int = 2) {
    init {
        require(anchor > BigDecimal.ZERO && stepPct >= BigDecimal("0.01") && stepPct <= BigDecimal("100"))
        require(allowedRounds in 1..2)
    }
    val legs = mutableListOf<GridLeg>()
    val finishedCells = mutableSetOf<Int>()
    val openedCount = mutableMapOf<Int,Int>()
    var initialDirection = 0
    var maxPositiveCell = 0
    var minNegativeCell = 0
    var lastCell = 0
    fun level(price: BigDecimal): Int {
        val delta = price.subtract(anchor).multiply(BigDecimal("100")).divide(anchor.multiply(stepPct), 12, RoundingMode.HALF_UP)
        return delta.setScale(0, RoundingMode.DOWN).toInt().coerceIn(-20,20)
    }
    fun directionAtStart(direction: Int) { require(direction == -1 || direction == 1); initialDirection = direction }
    fun plan(price: BigDecimal): List<GridSignal> {
        val level = level(price)
        val signals = mutableListOf<GridSignal>()
        // Close in original entry direction at two-level profit or
        // retracement to the entry level after an excursion.
        for (leg in legs.filter { it.state == "OPEN" }) {
            val takeProfit = if (leg.cell > 0) level >= leg.cell + 2 else level <= leg.cell - 2
            val retrace = if (leg.cell > 0) level <= leg.cell && maxPositiveCell > leg.cell
                          else level >= leg.cell && minNegativeCell < leg.cell
            if (takeProfit || retrace) signals.add(GridSignal("CLOSE",leg.cell,leg.side,leg.sizeUsdt))
        }
        val sign = when {
            level > 0 -> 1
            level < 0 -> -1
            else -> 0
        }
        if (sign != 0 && (initialDirection == 0 || initialDirection == sign || maxPositiveCell > 0 || minNegativeCell < 0)) {
            val path = if (level > 0) (1..level).toList() else (-1 downTo level).toList()
            for (cell in path) {
                val money = sizes[cell] ?: BigDecimal.ZERO
                if (money >= BigDecimal("6") && (openedCount[cell] ?: 0) < allowedRounds
                    && cell !in finishedCells
                    && legs.none { it.cell == cell && it.state == "OPEN" }) {
                    signals.add(GridSignal("OPEN",cell,if(cell>0)"LONG" else "SHORT",money))
                }
            }
        }
        return signals
    }
    fun commit(signal: GridSignal, executedPrice: BigDecimal, qty: BigDecimal) {
        if (signal.action == "OPEN") {
            legs.add(GridLeg(signal.cell,signal.side,executedPrice,signal.size,qty))
            openedCount[signal.cell] = (openedCount[signal.cell] ?: 0)+1
        } else {
            legs.firstOrNull { it.cell == signal.cell && it.side == signal.side && it.state == "OPEN" }?.let { it.state = "CLOSED"; finishedCells.add(signal.cell) }
        }
    }
    fun observed(price: BigDecimal) {
        val l=level(price)
        if (l>maxPositiveCell) maxPositiveCell=l
        if (l<minNegativeCell) minNegativeCell=l
        lastCell=l
    }
}

package com.umedjon.weather

import org.junit.Assert.*
import org.junit.Test

class Budget106Test {
    @Test fun weightsAndFiftyUsersStayWithinLocalEnvelope() {
        val short=ApiBudget.forecastCost(31,7)
        val long=ApiBudget.forecastCost(21,16)
        assertEquals(310,short)
        assertEquals(240,long)
        assertEquals(150,ApiBudget.forecastCost(15,14))
        assertEquals(300,ApiBudget.forecastCost(15,28))
        assertEquals(4780,14*short+long+2*ApiBudget.GEO_COST)
        assertEquals(9340,26*short+2*long+8*ApiBudget.GEO_COST)
        assertEquals(15160,40*short+4*long+18*ApiBudget.GEO_COST)
        assertTrue(50*ApiBudget.MINUTE<600*100)
        assertTrue(50*ApiBudget.HOURLY<5_000*100)
        assertTrue(50*ApiBudget.TOTAL<10_000*100)
        assertTrue(50*31*ApiBudget.TOTAL<300_000*100)
    }

    @Test fun hourAndDayWindowsReleaseAtTheirExactBoundary() {
        val entries=(0..28).map { BudgetEntry(it*120_000L,RequestLane.WEATHER,310) }
        val time=58*60_000L
        assertEquals(Policy.HOUR,ApiBudget.next(time,entries,RequestLane.FIRST_FORECAST,310))
        assertNull(ApiBudget.next(Policy.HOUR,entries,RequestLane.FIRST_FORECAST,310))
        val geo=(0..23).map { BudgetEntry(it*Policy.HOUR/2,RequestLane.GEO,100) }
        assertEquals(Policy.DAY,ApiBudget.next(Policy.DAY-1,geo,RequestLane.GEO,100))
        assertNull(ApiBudget.next(Policy.DAY,geo,RequestLane.GEO,100))
    }
}

package com.umedjon.weather

import org.junit.Test
import org.junit.Assert.*
import java.time.*

class PolicyTest {
    @Test fun coordinatesRejectNonFiniteAndOutOfRange() {
        assertFalse(Policy.coordinates(Double.NaN,0.0));assertFalse(Policy.coordinates(0.0,Double.POSITIVE_INFINITY));assertFalse(Policy.coordinates(91.0,0.0));assertFalse(Policy.coordinates(0.0,-181.0));assertTrue(Policy.coordinates(-90.0,180.0))
    }
    @Test fun tajikSearchVariantsAndDiacriticsNormalize() {
        assertEquals(Policy.normalize("Кушониён"),Policy.normalize("Кӯшониен"));assertEquals("kulob",Policy.normalize("Kŭlob"));assertEquals("нохияи кушониен",Policy.normalize("Ноҳияи Кӯшониён"))
    }
    @Test fun quietHoursCrossMidnightAndDayBoundary() {
        assertTrue(Policy.quiet(23,22,7));assertTrue(Policy.quiet(6,22,7));assertFalse(Policy.quiet(7,22,7));assertFalse(Policy.quiet(12,22,7));assertTrue(Policy.quiet(14,13,16));assertFalse(Policy.quiet(16,13,16));assertTrue(Policy.quiet(5,5,5))
    }
    @Test fun clockRollbackDoesNotMakeCacheFreshForever() {
        assertFalse(Policy.fresh(2000,1000,10000));assertTrue(Policy.fresh(1000,2000,10000));assertFalse(Policy.fresh(1000,11000,10000))
    }
    @Test fun unitsAreConvertedFromCanonicalValues() {
        assertEquals(32.0,Policy.celsius(0.0,true),0.001);assertEquals(10.0,Policy.wind(36.0,"ms"),0.001);assertEquals(760.0,Policy.pressure(1013.25,true),0.1)
    }
    @Test fun retryAfterHonorsLongServerDeadlinesAndSupportsHttpDate() {
        assertEquals(2000,Policy.retryAfter("1",1000));assertEquals(100000000000,Policy.retryAfter("99999999",1000));assertEquals(3601000,Policy.retryAfter(null,1000))
        assertEquals(1483228800000,Policy.retryAfter("Sun, 01 Jan 2017 00:00:00 GMT",1483225200000))
    }
    @Test fun coordinateKeysRemainStableAcrossLocaleChanges() {
        val old=java.util.Locale.getDefault();try { java.util.Locale.setDefault(java.util.Locale.GERMAN);assertEquals("38.5000,68.7000",Policy.placeKey(38.5,68.7)) } finally { java.util.Locale.setDefault(old) }
    }
}

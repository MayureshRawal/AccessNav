package com.mayureshraval.accessnav.nav

import org.junit.Assert.*
import org.junit.Test

class MapAvailabilityTest {
    @Test fun startupLossAndRestoration() {
        fun auto(net:Boolean, maps:Boolean)=MapAvailability.automatic(net,true,false) { maps }
        assertTrue(auto(false,true))
        assertFalse(auto(false,false))
        assertFalse(auto(true,true))
        assertTrue(MapAvailability.showMap(false,false,auto(false,true),false,true))
        assertFalse(MapAvailability.showMap(false,true,auto(false,true),false,true))
        assertTrue(MapAvailability.showMap(true,true,false,true,true))
        assertFalse(MapAvailability.showMap(true,false,false,false,true))
    }

    @Test fun noScanWhenConnectedDisabledOrForced() {
        for ((connected,enabled,forced) in listOf(Triple(true,true,false),
            Triple(false,false,false),Triple(false,true,true))) {
            assertFalse(MapAvailability.automatic(connected,enabled,forced) { error("unexpected storage read") })
        }
    }
}

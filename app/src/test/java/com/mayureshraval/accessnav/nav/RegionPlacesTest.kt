package com.mayureshraval.accessnav.nav

import org.junit.Assert.*
import org.junit.Test

class RegionPlacesTest {
    @Test fun indexVectorPoint() {
        // Single POI at tile origin, with name and class tags.
        fun field(tag:Int,data:ByteArray)=byteArrayOf((tag*8+2).toByte(),data.size.toByte())+data
        val point=field(2,byteArrayOf(0,0,1,1))+byteArrayOf(24,1)+field(4,byteArrayOf(9,0,0))
        val layer=field(1,"poi".toByteArray())+field(2,point)+field(3,"name".toByteArray())+
            field(3,"class".toByteArray())+field(4,field(1,"Example".toByteArray()))+field(4,field(1,"fuel".toByteArray()))
        val results=mutableListOf<RegionPlaces.Place>()
        RegionPlaces.extract(field(3,layer),8192,8192) { results.add(it) }
        assertEquals(RegionPlaces.Place("Example","fuel",0.0,0.0),results.single())
    }

    @Test fun truncatedTileRejected() {
        assertTrue(runCatching { RegionPlaces.extract(byteArrayOf(26,21,10),0,0) {} }.isFailure)
    }
}

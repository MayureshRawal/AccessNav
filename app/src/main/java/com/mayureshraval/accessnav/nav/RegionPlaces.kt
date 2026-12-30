package com.mayureshraval.accessnav.nav

import java.io.*
import java.util.zip.GZIPInputStream
import kotlin.math.*

/** Small index of labelled point features in downloaded OpenMapTiles, independent of the viewport. */
internal object RegionPlaces {
    data class Place(val name:String,val kind:String,val lat:Double,val lng:Double)
    internal class Reader(val bytes:ByteArray,var at:Int=0,val end:Int=bytes.size) {
        fun number():Int {
            var value=0
            for (shift in 0..63 step 7) {
                require(at<end)
                val byte=bytes[at++].toInt()
                if (shift<32) value=value or ((byte and 127) shl shift)
                if (byte>=0) return value
            }
            error("Bad vector value")
        }
        fun signed():Int { val v=number(); return (v ushr 1) xor -(v and 1) }
        fun text()=String(bytes,at,end-at,Charsets.UTF_8)
        fun fields(visit:(Int,Reader?,Int)->Unit) {
            while(at<end) {
                val tag=number()
                when(tag and 7) {
                    0 -> visit(tag ushr 3,null,number())
                    1 -> at+=8
                    2 -> {
                        val size=number()
                        require(size in 0..(end-at))
                        visit(tag ushr 3,Reader(bytes,at,at+size),0)
                        at+=size
                    }
                    5 -> at+=4
                    else -> error("Bad vector field")
                }
                require(at<=end)
            }
        }
    }
    fun extract(bytes:ByteArray,x:Int,y:Int,emit:(Place)->Unit) {
        Reader(bytes).fields tile@{ tag,layer,_ ->
            if (tag!=3 || layer==null) return@tile
            var name=""
            var extent=4096
            val keys=mutableListOf<String>()
            val values=mutableListOf<String>()
            val features=mutableListOf<Reader>()
            layer.fields { t,v,num ->
                when(t) {
                    1 -> name=v!!.text()
                    2 -> features.add(v!!)
                    3 -> keys.add(v!!.text())
                    4 -> {
                        var value=""
                        v!!.fields { k,str,_ -> if(k==1) value=str!!.text() }
                        values.add(value)
                    }
                    5 -> extent=num
                }
            }
            if (name!="poi" && name!="place" || extent<=0) return@tile
            for (feature in features) {
                var geom:Reader?=null
                var point=false
                val attrs=mutableMapOf<String,String>()
                feature.fields { k,v,n ->
                    if (k==3) point=n==1
                    if (k==4) geom=v
                    if (k==2 && v!=null) while(v.at<v.end) {
                        val key=keys[v.number()]
                        val text=values[v.number()]
                        if (key=="name" || key=="name:en" || key=="class" || key=="subclass") attrs[key]=text
                    }
                }
                val g=geom ?: continue
                if(!point || g.number() and 7 != 1) continue
                val dx=g.signed().toDouble()/extent
                val dy=g.signed().toDouble()/extent
                val lng=(x+dx)/16384*360-180
                val lat=Math.toDegrees(atan(sinh(PI*(1-2*(y+dy)/16384))))
                val kind=attrs["subclass"]?.takeIf { it.isNotBlank() } ?: attrs["class"].orEmpty()
                val title=attrs["name:en"] ?: attrs["name"] ?: kind.replace('_',' ')
                if (title.isNotBlank()) emit(Place(title,kind,lat,lng))
            }
        }
    }

    fun index(dir:File,region:MapRegion) {
        DataOutputStream(File(dir,"places.idx").outputStream().buffered()).use { out ->
            for (file in dir.listFiles().orEmpty()) {
                if (!file.name.startsWith("tile_14_") || file.extension=="tmp") continue
                val parts=file.name.split('_')
                val bytes=GZIPInputStream(file.inputStream().buffered()).use { it.readBytes() }
                extract(bytes,parts[2].toInt(),parts[3].toInt()) {
                    if (region.contains(it.lat,it.lng)) {
                        out.writeUTF(it.name.take(160)); out.writeUTF(it.kind.take(64))
                        out.writeDouble(it.lat); out.writeDouble(it.lng)
                    }
                }
            }
        }
    }
    fun search(dirs:List<File>, query:String, category:HelpPlace?=null):List<Place> {
        val match=when(category) {
            HelpPlace.GARAGE -> setOf("car_repair","motorcycle_repair","motorcycle","tyres")
            HelpPlace.HOSPITAL -> setOf("hospital","clinic")
            HelpPlace.TOILET -> setOf("toilets")
            HelpPlace.FOOD -> setOf("restaurant","fast_food","cafe")
            HelpPlace.PHARMACY -> setOf("pharmacy")
            HelpPlace.PETROL -> setOf("fuel")
            null -> emptySet()
        }
        val results=linkedSetOf<Place>()
        for (dir in dirs) runCatching {
            DataInputStream(File(dir,"places.idx").inputStream().buffered()).use { input ->
                while(input.available()>0) {
                    val p=Place(input.readUTF(),input.readUTF(),input.readDouble(),input.readDouble())
                    if (if(category==null) p.name.contains(query,true) else p.kind in match) results+=p
                }
            }
        }
        return results.toList()
    }
}

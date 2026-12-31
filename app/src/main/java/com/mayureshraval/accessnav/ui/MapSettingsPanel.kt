package com.mayureshraval.accessnav.ui

import android.graphics.*
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.mayureshraval.accessnav.nav.OfflineImagery
import com.mayureshraval.accessnav.nav.OfflineMapTiles
import com.mayureshraval.accessnav.nav.OfflineRouteCache
import com.mayureshraval.accessnav.nav.VectorRegions
import com.mayureshraval.accessnav.util.MapProvider
import com.mayureshraval.accessnav.util.Prefs
import java.util.Locale

/** One set of controls shared by Layers and the Settings tab. */
internal class MapSettingsPanel(
    private val ui: Ui,
    private val prefs: Prefs,
    private val changed: (String) -> Unit,
    manage: () -> Unit,
    minimal: () -> Unit,
    close: (() -> Unit)? = null,
    private val coverageVisible: () -> Boolean = { false },
) {
    private fun satelliteNeedsImport() = (coverageVisible() || prefs.mapProvider == MapProvider.OFFLINE ||
        !OfflineRouteCache.isNetworkAvailable(ui.ctx)) && !OfflineImagery.file(ui.ctx).isFile

    private val status = label("",14f)
    private val storage = label("",12f)
    private val refreshers = mutableListOf<() -> Unit>()
    private val choices = listOf(MapProvider.GOOGLE,MapProvider.MAPLIBRE)
    private val styles = listOf("light","grey","satellite")
    private val buttons = choices.map { provider ->
        label(provider.label,16f).apply {
            StudioNodes.mark(this, "provider-${provider.name}")
            clickable {
                prefs.mapProvider = provider
                prefs.mapsView3d = true
                prefs.minimalExplicit=false
                applyChange("provider")
            }
            refreshers += { text = (if (prefs.onlineProvider==provider) "◉   " else "○   ") + provider.label }
        }
    }
    private val swatches = styles.mapIndexed { i,key ->
        val title = listOf("Light","Dark","Satellite")[i]
        val text = label(title,13f).apply { gravity = Gravity.CENTER }
        val sample = object : View(ui.ctx) {
            val pen = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                c.drawColor(listOf(0xffe4e7e4,0xff1f2b37,0xff334934)[i].toInt())
                pen.color = 0x1fffffff
                for (x in 0..3) for (y in 0..1) c.drawRoundRect((x+.12f)*w/4,(y+.15f)*h/2,
                    (x+.75f)*w/4,(y+.82f)*h/2,5f,5f,pen)
                pen.color = listOf(0xffffffff,0xff576677,0xffa5a698)[i].toInt()
                pen.strokeWidth = h*.09f
                c.drawLine(w*.28f,0f,w*.6f,h,pen)
                c.drawLine(0f,h*.62f,w,h*.24f,pen)
                pen.color = 0xffa0aff1.toInt()
                pen.strokeWidth = h*.036f
                c.drawLine(0f,h*.62f,w,h*.24f,pen)
            }
        }.apply {
            minimumHeight = ui.dp(58)
            background = ui.rounded(Palette.INSET,9)
            clipToOutline = true
        }
        ui.vstack(5,sample,text).apply {
            StudioNodes.mark(this, "appearance-$key")
            setPadding(ui.dp(4),ui.dp(4),ui.dp(4),ui.dp(6))
            clickable {
                if (key == "satellite" && satelliteNeedsImport()) manage()
                else {
                    prefs.mapAppearance = key
                    applyChange("style")
                }
            }
            refreshers += {
                val needsImport = satelliteNeedsImport()
                val appearance = appearance(prefs)
                val active = if (appearance == "satellite" && needsImport) prefs.lastVectorAppearance else appearance
                val selected = active == key
                isSelected = selected
                text.text = if (key == "satellite" && needsImport) "Import imagery"
                    else title + if (selected) " ✓" else ""
                background = ui.pressable(Palette.INSET,12,if (selected) Palette.ACCENT else Palette.BORDER)
            }
        }
    }
    private val manual = label("",14f).apply {
        StudioNodes.mark(this, "manual-online-offline", StudioIdentity.Policy.PROTECTED)
        clickable {
            prefs.mapProvider = if (prefs.mapProvider==MapProvider.OFFLINE || coverageVisible()) prefs.onlineProvider else MapProvider.OFFLINE
            prefs.mapsView3d=true
            prefs.minimalExplicit=false
            applyChange("provider")
        }
        gravity = Gravity.CENTER
        background = ui.pressable(Palette.INSET, 12, Palette.BORDER)
        refreshers += {
            val forced = prefs.mapProvider == MapProvider.OFFLINE
            text = if (forced || coverageVisible()) "Use online map" else "Use downloaded map"
            isSelected = forced
        }
    }
    private val manager = ui.vstack(3,label("⇩   Manage offline maps    ›",15f),storage).apply {
        StudioNodes.mark(this, "offline-manager", StudioIdentity.Policy.PROTECTED)
        background=ui.pressable(Palette.INSET,14,Palette.BORDER)
        setPadding(ui.dp(12),ui.dp(12),ui.dp(12),ui.dp(12))
        clickable(manage)
    }
    private fun label(s: String, size: Float) = ui.text(s,size,Palette.TEXT,Ui.Weight.MEDIUM)
    private fun View.clickable(action: () -> Unit) {
        minimumHeight=ui.dp(46)
        isFocusable=true
        setOnClickListener { action() }
    }
    private fun toggle(name: String,key: String,read: () -> Boolean,write:(Boolean)->Unit) = label("",14.5f).apply {
        StudioNodes.mark(this, "feature-$key")
        clickable { write(!read()); applyChange(key) }
        refreshers += {
            isSelected=read()
            text=(if(isSelected) "☑   " else "☐   ")+name
        }
    }
    private fun section(s:String)=ui.text(s,13f,Palette.MUTED).apply { setPadding(0,ui.dp(12),0,ui.dp(4)) }
    private fun divider()=View(ui.ctx).apply { minimumHeight=ui.dp(1); setBackgroundColor(Palette.BORDER) }
    val view = ui.vstack(3).apply {
        StudioNodes.mark(this, "map-settings-panel", if (close != null) StudioIdentity.Policy.APPEARANCE_ONLY else null)
        if(close!=null) addView(LinearLayout(ui.ctx).apply {
            gravity=Gravity.CENTER_VERTICAL
            addView(label("Map settings",21f),LinearLayout.LayoutParams(0,-2,1f))
            addView(label("  ×  ",23f).apply {
                StudioNodes.mark(this, "close-map-settings", StudioIdentity.Policy.PROTECTED)
                contentDescription="Close settings"; clickable(close)
            })
        })
        addView(status.apply {
            StudioNodes.mark(this, "offline-status", StudioIdentity.Policy.PROTECTED)
            background=ui.themedSurface(Palette.INSET,12,PanelRole.HEADER)
            setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(10))
        })
        addView(manual)
        addView(section("Preferred online provider"))
        buttons.forEach { addView(it) }
        addView(divider())
        addView(section("Map appearance"))
        addView(ui.hstack(7,*swatches.toTypedArray(),weighted=true))
        addView(section("Map features"))
        addView(toggle("3D buildings & elevated roads","3d",{prefs.elevatedMap}) { prefs.elevatedMap=it })
        addView(toggle("3D tilt","tilt",{prefs.mapTilt}) { prefs.mapTilt=it })
        addView(toggle("Map vehicles · Google Maps","vehicles",{prefs.showMapVehicles}) { prefs.showMapVehicles=it })
        addView(toggle("Live traffic · online only","traffic",{prefs.liveTraffic}) { prefs.liveTraffic=it })
        addView(divider())
        addView(section("Offline behaviour"))
        addView(toggle("Automatically switch to offline maps","auto",{prefs.autoOffline}) { prefs.autoOffline=it })
        addView(manager)
        addView(label("", 14f).apply {
            refreshers += { text = if (coverageVisible()) "Hide downloaded coverage" else "Show downloaded coverage" }
            clickable {
                prefs.coverageRequested=true
                prefs.mapsView3d=true
                prefs.minimalExplicit=false
                applyChange("coverage")
            }
        })
        addView(ui.button("⚡  Minimal HUD mode",Ui.Btn.SECONDARY,46, minimal))
    }
    private fun applyChange(key: String) {
        changed(key)
        if(key=="provider" || key=="auto") refresh() else sync()
    }
    fun sync() = refreshers.forEach { it() }
    fun refresh() {
        sync()
        val ctx = ui.ctx.applicationContext
        val online=OfflineRouteCache.isNetworkAvailable(ctx)
        status.text=if(online) "◉  Online" else "○  Offline"
        status.setTextColor(if(online) 0xff36be99.toInt() else Palette.TEXT_SOFT)
        storage.text="Checking device storage…"
        kotlin.concurrent.thread {
            val count=VectorRegions.list(ctx).size
            val ready=VectorRegions.hasMaps(ctx)
            val bytes=OfflineMapTiles.totalCacheBytes(ctx)
            view.post {
                status.text=(if(online) "◉  Online" else "○  Offline") + when {
                    prefs.mapProvider==MapProvider.OFFLINE && ready -> " · Viewing downloads"
                    ready -> " · Offline maps ready"
                    else -> " · No saved maps"
                }
                storage.text=String.format(Locale.US,"%d regions · %.2f MB stored",count,bytes/1048576.0)
            }
        }
    }
    companion object {
        fun appearance(prefs: Prefs) = prefs.mapAppearance.takeUnless { it=="system" }
            ?: "grey"
    }
}

package com.mayureshraval.accessnav.ui

import android.app.Activity
import android.content.Intent
import android.net.*
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import com.mayureshraval.accessnav.nav.*
import com.mayureshraval.accessnav.util.Prefs
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.*

class OfflineMapsActivity : Activity() {

    private val foregroundUpdates by lazy {
        com.mayureshraval.accessnav.update.ForegroundUpdateMonitor(
            this, { com.mayureshraval.accessnav.BuildConfig.VERSION_NAME },
            { com.mayureshraval.accessnav.util.Prefs(this).checkUpdatesOnLaunch },
        )
    }

    override fun onResume() {
        super.onResume()
        if (!com.mayureshraval.accessnav.util.SimHooks.isSim &&
            com.mayureshraval.accessnav.util.Prefs(this).checkUpdatesOnLaunch) foregroundUpdates.start()
    }

    override fun onPause() {
        foregroundUpdates.stop()
        super.onPause()
    }

    companion object {
        private const val IMAGERY_REQUEST = 5021
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
        const val EXTRA_LABEL = "label"
        const val EXTRA_OPEN_MAP = "show_downloaded_map"
        const val EXTRA_ROUTE = "route_mode"
        const val EXTRA_SEARCH_ANCHOR = "settings_search_anchor"
    }

    private val ui by lazy { Ui(this) }
    private val prefs by lazy { Prefs(this) }
    private val route by lazy { OfflineRouteCache.loadRoute(this)?.takeIf { it.points.size > 1 } }
    private val netBadge by lazy { title("", 14f) }
    private val storageSummary by lazy { caption("") }
    private val savedList by lazy { ui.vstack(8) }
    private val preview by lazy { RegionMap(this) }
    private val hint by lazy { caption("") }
    private val rangeLabel by lazy { title("", 14f) }
    private val estimate by lazy { caption("") }
    private val slider by lazy { SeekBar(this).also(ui::styleSlider) }
    private val modes = mutableListOf<TextView>()
    private val presets = mutableListOf<TextView>()
    private val distances = listOf(2,5,10,25,50)
    private val progressLabel by lazy { caption("") }
    private val progressBar by lazy { ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal) }
    private val progressWrap by lazy { ui.vstack(6, progressLabel, progressBar).apply { visibility = View.GONE } }
    private val wifi by lazy { CheckBox(this).apply {
        text="Wi-Fi only"
        setTextColor(Palette.TEXT)
        isChecked=getPreferences(MODE_PRIVATE).getBoolean("wifi",false)
        setOnCheckedChangeListener { _,v -> getPreferences(MODE_PRIVATE).edit().putBoolean("wifi",v).apply() }
    } }
    private val download by lazy { ui.button("Calculate download size", Ui.Btn.PRIMARY, 52) { measure(selection,null) } }
    private val jobs by lazy { ui.vstack(6) }
    private var jobText = ""
    private val poll = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val text=RegionDownload.progress
            if (!downloading && text!=jobText) {
                jobText=text
                progressLabel.text=text
                progressBar.progress=RegionDownload.percent
                progressWrap.visibility=if(text.isBlank()) View.GONE else View.VISIBLE
                if (RegionDownload.percent==100) refreshStorageUi()
                showJobs()
            }
            jobs.postDelayed(this,800)
        }
    }
    private lateinit var controls: LinearLayout
    private lateinit var selection: MapRegion
    private lateinit var anchor: Pair<Double,Double>
    private var anchorLabel = ""
    private var radius = 2
    private var buffer = 5
    private var downloading = false
    @Volatile private var cancelled = false
    private var revision = 0
    private var scan = 0
    private val planner = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var previewOnline: Boolean? = null
    private val network = object : ConnectivityManager.NetworkCallback() {
        private fun refresh() = runOnUiThread { if (!isDestroyed) { updateStatus(); loadPreview() } }
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
    }

    private fun title(s: String, size: Float = 17f) = ui.text(s, size, Palette.TEXT, Ui.Weight.BOLD)
    private fun caption(s: String) = ui.text(s, 13f, Palette.TEXT_SOFT)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun mb(bytes: Long) = String.format(Locale.US, "%.2f MB", bytes / 1048576.0)
    private fun chip(s: String, click: () -> Unit) = title(s, 12f).apply {
        gravity = Gravity.CENTER
        minimumHeight = ui.dp(42)
        isFocusable = true
        setOnClickListener { click() }
    }
    private fun mark(v: TextView, active: Boolean) {
        v.isSelected = active
        v.background = ui.pressable(if (active) Palette.ACCENT else Palette.INSET, 13, Palette.BORDER)
        v.setTextColor(if (active) Palette.ON_ACCENT else Palette.TEXT_SOFT)
    }
    private fun row(left: View, right: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(left, LinearLayout.LayoutParams(0,-2,1f))
        addView(right)
    }

    override fun onCreate(state: Bundle?) {
        Palette.apply(this, Palette.modeFor(this, prefs.theme), prefs.accent)
        super.onCreate(state)
        val parked = com.mayureshraval.accessnav.trips.Parking.get(this)
        val fix = OfflineRouteCache.loadReliableFix(this)
        val lat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN)
        val lng = intent.getDoubleExtra(EXTRA_LNG, Double.NaN)
        val gps=runCatching {
            val locations=getSystemService(android.location.LocationManager::class.java)
            locations?.getProviders(true)?.mapNotNull { name ->
                runCatching { locations.getLastKnownLocation(name) }.getOrNull()
            }?.maxByOrNull { it.time }
        }.getOrNull()
        anchor = when {
            lat in -84.0..84.0 && lng in -179.0..179.0 -> lat to lng
            gps!=null && gps.time>(fix?.atMs ?: 0) -> gps.latitude to gps.longitude
            fix != null -> fix.lat to fix.lng
            parked != null -> parked.lat to parked.lng
            route != null -> route!!.points.first()
            else -> 19.076 to 72.8777
        }
        anchorLabel = intent.getStringExtra(EXTRA_LABEL) ?: "Map area"
        selection = MapRegion(MapRegion.Mode.RADIUS,listOf(anchor))
        val back = chip("←   Offline Maps") { finish() }.apply { textSize = 21f; gravity = Gravity.CENTER_VERTICAL }
        val gear = chip("  ⚙  ") {
            ThemeDialogBuilder(this).setTitle("Offline behaviour")
                .setMultiChoiceItems(arrayOf("Automatically switch to saved maps"), booleanArrayOf(prefs.autoOffline)) { _,_,on ->
                    prefs.autoOffline = on
                }.setPositiveButton("Done",null).show()
        }.apply { textSize = 20f; contentDescription = "Offline settings" }

        modes += listOf("Radius","Custom area","Route").mapIndexed { i,s ->
            chip(s) { changeMode(MapRegion.Mode.entries[i]) }
        }
        presets += distances.map { km -> chip("$km km") { setDistance(km) } }
        slider.max = 49
        slider.progressTintList = android.content.res.ColorStateList.valueOf(Palette.ACCENT)
        slider.thumbTintList = slider.progressTintList
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(v: SeekBar, value: Int, user: Boolean) { if (user) setDistance(value+1) }
            override fun onStartTrackingTouch(v: SeekBar) {}
            override fun onStopTrackingTouch(v: SeekBar) {}
        })
        controls = ui.vstack(6, rangeLabel, slider, ui.hstack(5,*presets.toTypedArray(),weighted=true))
        val frame = FrameLayout(this).apply {
            background = ui.rounded(Palette.INSET,14)
            clipToOutline = true
            addView(preview, FrameLayout.LayoutParams(-1,ui.dp(202)))
        }
        fun layer(s: String) = caption(s).apply {
            background = ui.rounded(Palette.INSET,10)
            setPadding(ui.dp(9),ui.dp(10),ui.dp(5),ui.dp(10))
        }
        val picker = ui.card(
            title("Download new region",19f), frame,
            ui.hstack(5,*modes.toTypedArray(),weighted=true), hint, controls,
            title("Included map layers",15f),
            ui.hstack(6,layer("☼   Light map   ✓"),layer("☾   Dark map   ✓"),weighted=true),
            ui.hstack(6,layer("▥   3D buildings   ✓"),layer("⌖   Places & labels   ✓"),weighted=true),
            ui.hstack(6,layer("↗   Roads & bridges   ✓"),layer("Satellite · import MBTiles"),weighted=true),
            caption("Street detail · zoom 0–14, scalable to 20. Satellite imagery is imported separately. 3D flyovers include the Mumbai–Thane regional pack. Saved routes only, no offline rerouting."),
            estimate, wifi, download, progressWrap, jobs,
            gapDp=10,padDp=12,radiusDp=18)
        val content = ui.vstack(14,
            row(netBadge,storageSummary),
            ui.card(title("▱  MapLibre Offline",16f),
                caption("Download detailed maps for use without internet. Google Maps offline downloads are managed separately in the Google Maps app and cannot be imported."),
                gapDp=6,padDp=13),
            picker,
            ui.button("Import satellite imagery", Ui.Btn.SECONDARY, 46) {
                ThemeDialogBuilder(this).setTitle("Import satellite MBTiles")
                    .setMessage("Choose a raster MBTiles file you have permission to use offline. Importing replaces the previous imagery file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Choose file") { _, _ ->
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            type = "*/*"
                            addCategory(Intent.CATEGORY_OPENABLE)
                        }, IMAGERY_REQUEST)
                    }.show()
            },
            title("Downloaded regions",19f),savedList,
            ui.button("Show downloaded coverage",Ui.Btn.SECONDARY,46) { showCoverage() },
            ui.button("Open Google Maps offline areas",Ui.Btn.SECONDARY,46) { openGoogleMapsOffline() },
            ui.button("Clear all offline maps",Ui.Btn.SECONDARY,46) {
                if (downloading || VectorRegions.busy || RegionDownload.scheduled(this)) return@button toast("Wait for the download to finish")
                ThemeDialogBuilder(this).setTitle("Clear all offline maps?")
                    .setMessage("Deletes saved regions, imagery and partial downloads. Your route guidance stays saved.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Clear") { _,_ ->
                        if (!downloading && !VectorRegions.busy) {
                            OfflineMapTiles.clearAll(this)
                            refreshStorageUi()
                        }
                    }.show()
            }).apply { setPadding(ui.dp(14),ui.dp(6),ui.dp(14),ui.dp(32)) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            background = ui.screenBackground()
            addView(row(back,gear).apply { setPadding(ui.dp(16),ui.dp(8),ui.dp(12),ui.dp(8)) })
            addView(ScrollView(this@OfflineMapsActivity).apply { addView(content) },LinearLayout.LayoutParams(-1,0,1f))
        }
        setContentView(root)
        SettingsSearchFocus.reveal(root, intent.getStringExtra(EXTRA_SEARCH_ANCHOR))
        preview.onPosition = { mode, y,x,s,w,n,e ->
            if (!downloading && mode == selection.mode.name && y in -84.0..84.0 && x in -179.0..179.0) {
                anchor = y to x
                if (selection.mode == MapRegion.Mode.CUSTOM) {
                    if (s in -85.0..85.0 && n in -85.0..85.0 && w < e && w >= -180 && e <= 180) {
                        selection = MapRegion(MapRegion.Mode.CUSTOM,listOf(s to w,n to e))
                        refresh(false)
                    }
                } else if (selection.mode == MapRegion.Mode.RADIUS && selection.points.first() != anchor) {
                    selection = selection.copy(points=listOf(anchor))
                    refresh(false)
                }
            }
        }
        showJobs()
        jobs.post(poll)
        updateStatus()
        runCatching { getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(network) }
        refreshStorageUi()
        refresh(true)
        if (intent.getBooleanExtra(EXTRA_ROUTE,false)) changeMode(MapRegion.Mode.ROUTE)
        loadPreview()
    }

    private fun loadPreview() {
        val online = OfflineRouteCache.isNetworkAvailable(this)
        if (previewOnline == online) return
        previewOnline = online
        thread {
            val saved = VectorRegions.list(applicationContext)
            runOnUiThread {
                if (isDestroyed || previewOnline != online) return@runOnUiThread
                preview.start(anchor.first, anchor.second, online, saved)
                preview.select(selection, fit = true)
            }
        }
    }

    private fun changeMode(mode: MapRegion.Mode) {
        if (downloading) return
        selection = when (mode) {
            MapRegion.Mode.RADIUS -> MapRegion(mode,listOf(anchor),radius)
            MapRegion.Mode.CUSTOM -> MapRegion(mode,listOf(anchor,anchor))
            MapRegion.Mode.ROUTE -> MapRegion(mode,route?.points ?: return toast("Plan a route in Maps first"),buffer)
        }
        refresh(true)
    }

    private fun setDistance(km: Int) {
        if (downloading) return
        if (selection.mode == MapRegion.Mode.ROUTE) buffer=km else radius=km
        selection = selection.copy(km=km)
        refresh(true)
    }

    private fun refresh(fit: Boolean) {
        val area = selection
        modes.forEachIndexed { i,v -> mark(v,i==area.mode.ordinal) }
        presets.forEachIndexed { i,v -> mark(v,distances[i]==area.km) }
        controls.visibility = if (area.mode==MapRegion.Mode.CUSTOM) View.GONE else View.VISIBLE
        slider.progress = area.km-1
        rangeLabel.text = (if (area.mode==MapRegion.Mode.ROUTE) "Buffer on each side" else "Download radius") + "    ${area.km} km"
        hint.text = when (area.mode) {
            MapRegion.Mode.RADIUS -> "Tap or pan to choose the centre · " + coordinates()
            MapRegion.Mode.ROUTE -> "Along the saved route to ${route?.destinationName}"
            MapRegion.Mode.CUSTOM -> "Pan or pinch the map. Drag the corner to resize."
        }
        preview.select(area,fit)
        download.isEnabled = false
        val id = ++revision
        estimate.text = "Checking area…"
        if (area.areaKm2 <= 0) return
        planner.execute {
            val result = runCatching { area.tiles().size }
            runOnUiThread {
                if (!isDestroyed && revision==id && !downloading) {
                    estimate.text = result.fold({ count ->
                        download.isEnabled = true
                        "Selected area ≈ ${ceil(area.areaKm2).toLong()} km² · $count tiles\n${mb(filesDir.usableSpace)} free · 50 MB per region\nSize check downloads a sample over your connection."
                    }, { it.message ?: "Choose a smaller area" })
                }
            }
        }
    }

    private fun coordinates() = String.format(Locale.US,"%.4f, %.4f",anchor.first,anchor.second)
    private fun updateStatus() {
        val online = OfflineRouteCache.isNetworkAvailable(this)
        netBadge.text = if (online) "◉  Connected" else "○  Offline"
        netBadge.setTextColor(if (online) 0xff45d6ad.toInt() else Palette.MUTED)
    }

    private fun showCoverage() {
        startActivity(Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_OPEN_MAP,true))
        finish()
    }

    private fun refreshStorageUi() {
        val id = ++scan
        thread {
            val saved = VectorRegions.list(applicationContext).onEach { it.checkResources() }
            val sat = OfflineMapTiles.listSavedRegions(applicationContext).filter { "_sat_" in it.id }
            val streets = OfflineStreetMaps.load(applicationContext)
            val imagery = OfflineImagery.load(applicationContext)
            val bytes = OfflineMapTiles.totalCacheBytes(applicationContext)
            runOnUiThread {
                if (isDestroyed || scan!=id) return@runOnUiThread
                storageSummary.text = "${mb(bytes)} stored"
                savedList.removeAllViews()
                for (r in saved) {
                    val info = r.info
                    val summary = when(info.optString("mode")) {
                        "ROUTE" -> "${info.optInt("km")} km corridor"
                        "CUSTOM" -> "Custom area"
                        else -> "${info.optInt("km")} km radius"
                    }
                    savedList.addView(ui.card(row(ui.vstack(4,title(r.name,15f),
                        caption("$summary · ${mb(info.optLong("bytes"))}"),
                        if (r.incomplete) ui.text("Partial map · Update to repair",12f,Palette.WARN) else ui.text("Available offline",12f,0xff38be9d.toInt())),
                        chip("  ⋮  ") {
                            ThemeDialogBuilder(this).setTitle(r.name)
                                .setItems(arrayOf("View coverage", "Rename", "Update map", "Delete download")) { _,i ->
                                    when(i) {
                                        0 -> showCoverage()
                                        1 -> rename(r)
                                        2 -> measure(r.shape,r.name)
                                        else -> confirmDelete(r)
                                    }
                                }.show()
                        }.apply { textSize=22f; contentDescription="Manage ${r.name}" }),padDp=12))
                }
                streets.forEach { savedList.addView(ui.card(title(it.name,14f),caption("Street map · ${mb(it.bytes)}"))) }
                imagery?.let { pack ->
                    savedList.addView(ui.card(row(ui.vstack(4,title("Imported satellite imagery",15f),
                        caption("Zoom ${pack.minZoom}–${pack.maxZoom} · ${mb(pack.file.length())}")),
                        chip("Delete") {
                            ThemeDialogBuilder(this).setTitle("Delete imported imagery?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Delete") { _, _ ->
                                    if (!pack.file.delete()) toast("Could not remove imagery")
                                    refreshStorageUi()
                                }.show()
                        }),padDp=12))
                }
                sat.forEach { savedList.addView(ui.card(title(it.name,14f),caption("Satellite · ${mb(it.sizeBytes)}"))) }
                if (savedList.childCount==0) savedList.addView(caption("No downloaded regions yet."))
                route?.let { r -> savedList.addView(ui.button("↗  ${r.destinationName} · Download corridor",Ui.Btn.SECONDARY,50) {
                    changeMode(MapRegion.Mode.ROUTE)
                    (savedList.parent.parent as? ScrollView)?.smoothScrollTo(0,0)
                }) }
            }
        }
    }

    private fun confirmDelete(r: VectorRegions.Saved) {
        ThemeDialogBuilder(this).setTitle("Delete ${r.name}?").setNegativeButton("Cancel",null)
            .setPositiveButton("Delete") { _,_ ->
                if (VectorRegions.busy) toast("Wait for the download to finish")
                else thread {
                    r.dir.deleteRecursively()
                    runOnUiThread { if (!isDestroyed) refreshStorageUi() }
                }
            }.show()
    }

    private fun rename(r:VectorRegions.Saved) {
        val field=EditText(this).apply { setSingleLine(); setText(r.name) }
        ThemeDialogBuilder(this).setTitle("Rename region").setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton("Save") { _,_ ->
                val name=field.text.toString().trim()
                if(name.isNotBlank()) runCatching {
                    val file=android.util.AtomicFile(java.io.File(r.dir,"region.json"))
                    val out=file.startWrite()
                    try {
                        out.write(r.info.put("name",name).toString().toByteArray())
                        file.finishWrite(out)
                    } catch(e:Exception) { file.failWrite(out); throw e }
                    refreshStorageUi()
                }.onFailure { toast("Could not rename region") }
            }.show()
    }

    private fun showJobs() {
        jobs.removeAllViews()
        val data=RegionDownload.current(this) ?: return
        jobs.addView(title(data.optString("name")+" · Incomplete",14f))
        if (RegionDownload.scheduled(this)) {
            jobs.addView(ui.button("Pause download",Ui.Btn.SECONDARY,44) { RegionDownload.pause(this); showJobs() })
        } else {
            jobs.addView(ui.hstack(6,
                ui.button("Resume / retry",Ui.Btn.SECONDARY,44) {
                    enqueue(VectorRegions.decode(data),data.getString("name"),data.optLong("estimate"))
                },
                ui.button("Cancel",Ui.Btn.SECONDARY,44) {
                    if (VectorRegions.busy) toast("Pausing…") else {
                        RegionDownload.discard(this)
                        showJobs()
                        refreshStorageUi()
                    }
                },weighted=true))
        }
    }

    private fun enqueue(area:MapRegion,name:String,size:Long) {
        runCatching {
            RegionDownload.enqueue(this,area,name,size,wifi.isChecked)
            showJobs()
            toast("Download queued · You can leave this screen")
        }.onFailure { toast(it.message ?: "Could not queue download") }
    }

    private fun measure(area:MapRegion,existing:String?) {
        if (!canDownload()) return
        if (RegionDownload.current(this)!=null) return toast("Resume or cancel your incomplete download first")
        if (wifi.isChecked && !RegionDownload.wifi(this)) return toast("Connect to Wi-Fi to check size")
        val onlyWifi=wifi.isChecked
        val label=existing ?: if (area.mode==MapRegion.Mode.ROUTE) route?.destinationName ?: "Ride" else "$anchorLabel · ${coordinates()}"
        downloading=true
        slider.isEnabled=false
        download.isEnabled=false
        progressWrap.visibility=View.VISIBLE
        progressBar.isIndeterminate=true
        progressLabel.text="Checking download size…"
        thread {
            val result=runCatching {
                VectorRegions.save(applicationContext,area,label,true,
                    { cancelled || (onlyWifi && !RegionDownload.wifi(applicationContext)) }) { layer,_,_,bytes ->
                    runOnUiThread { if (!isDestroyed) progressLabel.text="$layer · ${mb(bytes)}" }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                downloading=false
                slider.isEnabled=true
                download.isEnabled=true
                progressBar.isIndeterminate=false
                progressWrap.visibility=View.GONE
                val size=result.getOrElse { toast(it.message ?: "Estimate failed"); return@runOnUiThread }
                val free=filesDir.usableSpace
                val field=EditText(this).apply { setSingleLine(); setText(label); selectAll() }
                val reason=when {
                    size>VectorRegions.MAX_BYTES -> "Above OpenFreeMap’s 50 MB limit. Choose a smaller area."
                    size+10_000_000>free -> "Free up storage and try again."
                    else -> null
                }
                val dialog=ThemeDialogBuilder(this).setTitle("MapLibre region").setView(field)
                    .setMessage("Estimated ${mb(size)} · ${mb(free)} available\nZoom 0–14 · vector map\n"+(reason ?: "Based on sampled tiles. Downloads stop at 50 MB."))
                    .setNegativeButton("Cancel") { _,_ -> VectorRegions.partial(this,area).deleteRecursively() }
                    .setOnCancelListener { VectorRegions.partial(this,area).deleteRecursively() }
                if (reason==null) dialog.setPositiveButton("Download") { _,_ ->
                    enqueue(area,field.text.toString().trim().ifBlank { label },size)
                }
                dialog.show()
            }
        }
    }

    @Deprecated("Uses the system document picker on supported Android versions")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != IMAGERY_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        toast("Importing satellite imagery…")
        thread {
            val result = runCatching { OfflineImagery.importPackage(applicationContext, uri) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                toast(if (result.isSuccess) "Satellite imagery ready offline" else
                    result.exceptionOrNull()?.message ?: "Imagery import failed")
                refreshStorageUi()
            }
        }
    }

    override fun onDestroy() {
        cancelled = true
        jobs.removeCallbacks(poll)
        planner.shutdownNow()
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(network) }
        (preview.parent as? FrameLayout)?.removeView(preview)
        preview.destroy()
        super.onDestroy()
    }

    private fun canDownload(): Boolean {
        if (downloading) {
            Toast.makeText(this, "A download is already running", Toast.LENGTH_SHORT).show()
            return false
        }
        if (!OfflineRouteCache.isNetworkAvailable(this)) {
            Toast.makeText(this, "Connect to the internet to download maps", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun openGoogleMapsOffline() {
        val opened = runCatching {
            val target = if (anchor.first.isFinite() && anchor.second.isFinite()) "geo:$anchor.first,$anchor.second?z=13" else "geo:0,0"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                setPackage("com.google.android.apps.maps")
            }
            startActivity(intent)
        }.isSuccess
        if (!opened) {
            Toast.makeText(this, "Google Maps app not available", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "In Google Maps: tap Profile → Offline maps", Toast.LENGTH_LONG).show()
        }
    }

}

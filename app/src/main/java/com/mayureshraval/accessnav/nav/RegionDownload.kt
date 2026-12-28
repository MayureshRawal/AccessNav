package com.mayureshraval.accessnav.nav

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.ConnectivityManager
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** One persisted download at a time. Only a user action starts a new region. */
class RegionDownload : JobService() {
    companion object {
        private const val ID = 7361
        @Volatile var progress = ""
        @Volatile var percent = 0
        private fun request(ctx:Context)=AtomicFile(File(ctx.filesDir,"offline_tiles/request.json"))
        internal fun current(ctx:Context):JSONObject? = runCatching {
            JSONObject(String(request(ctx).readFully(),Charsets.UTF_8))
        }.getOrNull()
        fun wifi(ctx:Context):Boolean {
            val cm=ctx.getSystemService(ConnectivityManager::class.java) ?: return false
            return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
        }
        private fun scheduler(ctx:Context)=ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        fun scheduled(ctx:Context)=scheduler(ctx).getPendingJob(ID)!=null
        internal fun enqueue(ctx:Context,region:MapRegion,name:String,estimate:Long,wifi:Boolean) {
            val data=VectorRegions.metadata(region).put("name",name).put("estimate",estimate).put("wifi",wifi)
            val req=request(ctx)
            val out=req.startWrite()
            try {
                out.write(data.toString().toByteArray())
                req.finishWrite(out)
            } catch(e:Exception) { req.failWrite(out); throw e }
            val network=NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (wifi) network.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            val job=JobInfo.Builder(ID,ComponentName(ctx,RegionDownload::class.java))
                .setRequiredNetwork(network.build()).setPersisted(true)
                .setRequiresStorageNotLow(true).build()
            progress="Queued · Waiting for " + if(wifi) "Wi-Fi" else "network"
            percent=0
            check(scheduler(ctx).schedule(job)==JobScheduler.RESULT_SUCCESS) { "Unable to schedule map download" }
        }
        fun pause(ctx:Context) {
            scheduler(ctx).cancel(ID)
            progress="Paused"
        }
        fun discard(ctx:Context) {
            if (VectorRegions.busy) return
            current(ctx)?.let { VectorRegions.partial(ctx,VectorRegions.decode(it)).deleteRecursively() }
            request(ctx).delete()
            progress=""
        }
    }

    private var worker: java.util.concurrent.atomic.AtomicBoolean? = null
    override fun onStartJob(params:JobParameters):Boolean {
        val data=current(this) ?: return false
        val stop=java.util.concurrent.atomic.AtomicBoolean(false)
        worker=stop
        thread {
            val size=data.optLong("estimate")
            val onlyWifi=data.optBoolean("wifi")
            val result=runCatching {
                VectorRegions.save(this,VectorRegions.decode(data),data.getString("name"),false,
                    { stop.get() || (onlyWifi && !wifi(this)) }) { layer,n,total,bytes ->
                    percent=(n*100/total).coerceAtMost(99)
                    progress=String.format(java.util.Locale.US,"%s · %d%% · %d/%d\n%.2f MB saved · ≈%.2f MB left",
                        layer,percent,n,total,bytes/1048576.0,(size-bytes).coerceAtLeast(0)/1048576.0)
                }
            }
            mainExecutor.execute {
                if (!stop.get()) {
                    if (result.isSuccess) {
                        request(this).delete()
                        percent=100
                        progress="Saved ${data.optString("name")}"
                    } else progress=result.exceptionOrNull()?.message ?: "Download interrupted"
                    jobFinished(params,false)
                }
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        worker?.set(true)
        return true
    }
}

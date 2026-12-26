package com.mayureshraval.accessnav.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.util.AppLog
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Observable state for the integrated Share Ride MP4 screen recorder. */
object RideScreenRecorderState {
    data class Snapshot(
        val recording: Boolean = false,
        val elapsedSec: Int = 0,
        val lastFile: File? = null,
        val error: String? = null,
    )

    private val listeners = LinkedHashSet<(Snapshot) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile var current = Snapshot()
        private set

    fun addListener(listener: (Snapshot) -> Unit) {
        listeners += listener
        listener(current)
    }

    fun removeListener(listener: (Snapshot) -> Unit) {
        listeners -= listener
    }

    internal fun publish(snapshot: Snapshot) {
        current = snapshot
        main.post { listeners.toList().forEach { it(snapshot) } }
    }
}

/**
 * Integrated MediaProjection foreground service that records the live AccessNav
 * screen (camera motion, 3D flyovers, RoadSense, traffic overlays, immersive mode)
 * directly to an MP4 file inside `cacheDir/share/`.
 */
class RideScreenRecorderService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var stopped = false

    private val timerTick = object : Runnable {
        override fun run() {
            if (stopped) return
            val sec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            RideScreenRecorderState.publish(
                RideScreenRecorderState.current.copy(recording = true, elapsedSec = sec, error = null),
            )
            handler.postDelayed(this, 500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecordingAndFinish(saveResult = true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data == null) {
                    RideScreenRecorderState.publish(
                        RideScreenRecorderState.Snapshot(recording = false, error = "Screen capture permission missing"),
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification()
                startRecording(resultCode, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification() {
        ensureChannel()
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_turn_right)
            .setContentTitle("Recording Test Ride")
            .setContentText("Capturing live 3D ride video (MP4)")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startRecording(resultCode: Int, data: Intent) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("Could not create MediaProjection")
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!stopped) stopRecordingAndFinish(saveResult = true)
                }
            }, handler)
            mediaProjection = projection

            val (recW, recH, densityDpi) = computeCaptureSize()
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val file = File(dir, "AccessNav-Ride-$stamp.mp4")
            outputFile = file

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(file.absolutePath)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(recW, recH)
            recorder.setVideoFrameRate(30)
            recorder.setVideoEncodingBitRate(4_500_000)
            recorder.prepare()
            mediaRecorder = recorder

            virtualDisplay = projection.createVirtualDisplay(
                "AccessNavRideRecorder",
                recW,
                recH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                handler,
            )
            recorder.start()
            stopped = false
            startedAtMs = System.currentTimeMillis()
            RideScreenRecorderState.publish(
                RideScreenRecorderState.Snapshot(recording = true, elapsedSec = 0, lastFile = null, error = null),
            )
            handler.removeCallbacks(timerTick)
            handler.postDelayed(timerTick, 500L)
        } catch (e: Exception) {
            AppLog.d("RideRecorder", "Start failed: $e")
            RideScreenRecorderState.publish(
                RideScreenRecorderState.Snapshot(recording = false, error = e.message ?: "Recording failed"),
            )
            stopRecordingAndFinish(saveResult = false)
        }
    }

    private fun computeCaptureSize(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        val rawW = dm.widthPixels.coerceAtLeast(360)
        val rawH = dm.heightPixels.coerceAtLeast(640)
        val maxLong = 1280f
        val scale = (maxLong / maxOf(rawW, rawH)).coerceAtMost(1f)
        val w = ((rawW * scale).toInt() / 16) * 16
        val h = ((rawH * scale).toInt() / 16) * 16
        return Triple(w.coerceAtLeast(320), h.coerceAtLeast(320), dm.densityDpi.coerceAtLeast(160))
    }

    private fun stopRecordingAndFinish(saveResult: Boolean) {
        if (stopped) return
        stopped = true
        handler.removeCallbacks(timerTick)
        var savedFile: File? = null
        var errorMsg: String? = null
        try {
            mediaRecorder?.stop()
            savedFile = outputFile?.takeIf { it.exists() && it.length() > 1024L }
        } catch (e: Exception) {
            AppLog.d("RideRecorder", "Stop failed: $e")
            if (saveResult) errorMsg = "Recording was too short or interrupted"
        } finally {
            runCatching { mediaRecorder?.reset() }
            runCatching { mediaRecorder?.release() }
            mediaRecorder = null
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { mediaProjection?.stop() }
            mediaProjection = null
        }
        val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
        RideScreenRecorderState.publish(
            RideScreenRecorderState.Snapshot(
                recording = false,
                elapsedSec = elapsed,
                lastFile = if (saveResult) savedFile else null,
                error = errorMsg,
            ),
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ride Recording", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    override fun onDestroy() {
        if (!stopped) stopRecordingAndFinish(saveResult = false)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.mayureshraval.accessnav.recorder.START"
        const val ACTION_STOP = "com.mayureshraval.accessnav.recorder.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "ride_screen_recorder"
        private const val NOTIF_ID = 4401

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, RideScreenRecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, RideScreenRecorderService::class.java).apply { action = ACTION_STOP },
            )
        }

        /** Saves the recorded MP4 into `Movies/AccessNav/` via MediaStore (no storage permission on Android 10+). */
        fun saveToGallery(context: Context, mp4File: File): Uri? {
            return runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/AccessNav")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(mp4File).use { input -> input.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                uri
            }.getOrNull()
        }
    }
}

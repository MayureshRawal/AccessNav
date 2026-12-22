package com.mayureshraval.accessnav.ui

import android.view.View
import android.widget.Button
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mayureshraval.accessnav.roadsense.RoadSenseRecorder

/** Local-only RoadSense test page. Recording stops when this page is left. */
object RoadSensePage {
    fun create(host: MainActivity): SettingsPage {
        val ui = host.ui
        val status = ui.text("Ready · this prototype stores data only on this phone", 13f, Palette.MUTED)
        val result = ui.text("Waiting for movement", 18f, Palette.TEXT, Ui.Weight.BOLD)
        val confidence = ui.text("Confidence: Low", 12f, Palette.MUTED)
        val reportsCard = ui.listCard()
        lateinit var recorder: RoadSenseRecorder
        lateinit var startButton: Button
        lateinit var stopButton: Button
        var refreshReports: (() -> Unit)? = null

        startButton = ui.button("Start local recording") {
            if (recorder.start()) {
                startButton.isEnabled = false
                stopButton.isEnabled = true
            }
        }
        stopButton = ui.button("Stop recording", Ui.Btn.SECONDARY) {
            recorder.stop()
            startButton.isEnabled = true
            stopButton.isEnabled = false
        }.apply { isEnabled = false }

        recorder = RoadSenseRecorder(host) { state ->
            status.text = state.status
            result.text = if (state.relativeIndex == null) state.lastLabel
                else "${state.lastLabel} · relative index ${"%.2f".format(Locale.US, state.relativeIndex)}"
            confidence.text = "Confidence: ${state.confidence} · saved windows: ${state.savedWindows}"
            startButton.isEnabled = !state.recording
            stopButton.isEnabled = state.recording
            refreshReports?.invoke()
        }

        refreshReports = {
            reportsCard.removeAllViews()
            val reports = recorder.loadReports().takeLast(12).asReversed()
            if (reports.isEmpty()) {
                reportsCard.addView(ui.text("No road samples saved yet.", 13f, Palette.MUTED))
            } else {
                reports.forEach { report ->
                    val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(report.at))
                    reportsCard.addView(
                        ui.row(
                            "${report.label} · ${"%.2f".format(Locale.US, report.relativeIndex)}",
                            "$time · ${"%.0f".format(Locale.US, report.speedKmh)} km/h · ${report.confidence}",
                            trailing = ui.caption("%.5f, %.5f".format(Locale.US, report.latitude, report.longitude), 10f),
                        ),
                    )
                }
            }
        }

        val clearButton = ui.button("Clear local test data", Ui.Btn.DANGER) {
            android.app.AlertDialog.Builder(host, host.dialogTheme)
                .setTitle("Clear RoadSense data?")
                .setMessage("This permanently deletes the road samples saved on this phone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> recorder.clearSaved(); refreshReports?.invoke() }
                .show()
        }

        refreshReports?.invoke()
        return SettingsPage(
            host,
            "RoadSense",
            listOf(
                ui.card(
                    ui.text("Road surface and phone mount", 17f, Palette.TEXT, Ui.Weight.BOLD),
                    ui.text(
                        "The Ride tab shows RoadSense automatically during route recording. The surface test below compares vibration against a baseline for this phone and mount.",
                        13f, Palette.MUTED,
                    ),
                    ui.text(
                        "For a fair test, mount the phone firmly in the same position and orientation. Do not hold or handle it while moving. Keep this page open during recording.",
                        13f, Palette.TEXT,
                    ),
                ),
                ui.card(ui.text("Current reading", 14f, Palette.MUTED, Ui.Weight.MEDIUM), result, confidence, status),
                ui.hstack(8, startButton, stopButton, weighted = true),
                ui.text("Recent road samples", 16f, Palette.TEXT, Ui.Weight.BOLD),
                reportsCard,
                clearButton,
                ui.text(
                    "Trip history records smooth sections, jerks, possible potholes and speed bumps, and braking estimates. A handlebar mount sees fork compression, rebound and braking pitch together. Phone sensors lack direct ABS and suspension travel readings. The surface test ends when you leave this page.",
                    12f, Palette.MUTED,
                ),
            ),
            showHook = { refreshReports?.invoke() },
            hideHook = { recorder.stop() },
        )
    }
}

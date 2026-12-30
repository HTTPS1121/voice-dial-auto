package com.example.voicedialauto.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Earliest-possible crash capture (0.28): installed from Application.attachBaseContext,
 * before providers/onCreate run. On an uncaught exception the stack trace is written to
 * filesDir/crash.txt and [CrashActivity] (separate :crash process, plain Views, no
 * Compose/theme dependencies) is launched to show it with a share button, so a launch
 * crash produces a real trace from the device instead of a guess.
 */
object CrashCapture {
    private const val FILE_NAME = "crash.txt"
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                File(app.filesDir, FILE_NAME).writeText(
                    "VoiceDial crash $stamp thread=${thread.name}\n$sw"
                )
                app.startActivity(
                    Intent(app, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    fun read(context: Context): String =
        runCatching { File(context.filesDir, FILE_NAME).readText() }.getOrDefault("")
}

/** Plain-Views crash screen in its own process; deliberately zero app dependencies. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = CrashCapture.read(this).ifBlank { "לא נמצא דוח קריסה" }
        val text = TextView(this).apply {
            this.text = trace
            textSize = 12f
            setPadding(32, 32, 32, 32)
            setTextIsSelectable(true)
        }
        val share = Button(this).apply {
            this.text = "שתף דוח קריסה"
            setOnClickListener {
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, trace),
                        "שתף דוח קריסה",
                    )
                )
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(share)
            addView(ScrollView(this@CrashActivity).apply { addView(text) })
        }
        setContentView(root)
    }
}

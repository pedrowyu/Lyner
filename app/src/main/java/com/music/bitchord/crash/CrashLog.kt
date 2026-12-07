package com.music.bitchord.crash

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.music.bitchord.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Keeps the last crash on disk and shows it once at the next launch, so a
 * tester can photograph or copy it. Nothing leaves the device.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                File(app.filesDir, FILE).writeText(
                    "Lyner ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})\n" +
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n" +
                        "Thread: ${thread.name}\n\n" + trace.take(24_000),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Opens the report if the last run crashed; call from the launcher activity. */
    fun showIfPending(activity: Activity) {
        val file = File(activity.filesDir, FILE)
        if (!file.exists()) return
        activity.startActivity(Intent(activity, CrashReportActivity::class.java))
    }

    internal fun read(context: Context): String? = File(context.filesDir, FILE).takeIf { it.exists() }?.readText()

    internal fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }
}

/** The last crash, in plain views so it works on phones and TVs alike. */
class CrashReportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = CrashLog.read(this) ?: run { finish(); return }
        val pt = resources.configuration.locales[0].language == "pt"
        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 8, 25))
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = if (pt) "O Lyner fechou sozinho da última vez" else "Lyner closed unexpectedly last time"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = if (pt) "Tire uma foto desta tela ou copie o texto e mande para quem cuida do app."
            else "Take a photo of this screen or copy the text and send it to the developer."
            textSize = 15f
            setTextColor(Color.rgb(196, 181, 253))
            setPadding(0, pad / 3, 0, pad / 2)
        })
        val body = TextView(this).apply {
            text = report
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(230, 230, 235))
            setTextIsSelectable(true)
        }
        root.addView(
            ScrollView(this).apply {
                isFocusable = true
                addView(body)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        val buttons = LinearLayout(this).apply { gravity = Gravity.END }
        buttons.addView(Button(this).apply {
            text = if (pt) "Copiar" else "Copy"
            setOnClickListener {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Lyner crash", report))
            }
        })
        buttons.addView(Button(this).apply {
            text = if (pt) "Fechar" else "Close"
            setOnClickListener { CrashLog.clear(this@CrashReportActivity); finish() }
            requestFocus()
        })
        root.addView(buttons)
        setContentView(root)
    }

    override fun onDestroy() {
        if (isFinishing) CrashLog.clear(this)
        super.onDestroy()
    }
}

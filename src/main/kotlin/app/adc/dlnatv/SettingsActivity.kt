package app.adc.dlnatv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Settings, opened from the TV home screen or from the system's screensaver settings: where the photos come from,
 * the weather place, how long each photo shows, Preview, and a shortcut to pick the screensaver.
 */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var rows: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val places by lazy { PlacePicker(this) { render() } }

    private val fromDashboard get() = intent.getBooleanExtra(FROM_DASHBOARD, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.settings)
        rows = findViewById(R.id.rows)
        val info = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.version).text = "Version ${info.versionName}"
        findViewById<TextView>(R.id.hint).text =
            "To use it as the screensaver:\nSettings → Device Preferences → Screen saver → Lan Stream"
    }

    /** True when the TV's screensaver is this app (null if the TV doesn't let apps read that setting). */
    private fun isScreensaver(): Boolean? = runCatching {
        Settings.Secure.getString(contentResolver, "screensaver_components")
            ?.split(',')
            ?.any { it.startsWith("$packageName/") }
            ?: false
    }.getOrNull()

    override fun onDestroy() {
        work.shutdownNow()
        places.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        render()
        places.lookUp()
    }

    private fun render() {
        val focused = rows.findFocus()?.let { rows.indexOfChild(it) } ?: 0
        rows.removeAllViews()
        val photos = if (prefs.hasServer) {
            prefs.serverName + " › " + prefs.folderTitle.ifBlank { "All" }
        } else {
            "Not chosen"
        }
        row("Photos from", photos) { chooseServer() }
        val weather = when {
            !prefs.hasPlace && prefs.placeAuto -> "Finding your location…"
            !prefs.hasPlace -> "Not chosen"
            prefs.placeAuto -> prefs.place + " (automatic, from your internet connection)"
            else -> prefs.place
        }
        row("Weather for", weather) { places.ask() }
        row("Each photo shows for", slideLabel(prefs.slideSeconds)) { chooseSlide() }
        val screensaver = when (isScreensaver()) {
            true -> "Lan Stream is the screensaver"
            false -> "Not the screensaver yet: opens the TV settings"
            null -> "Opens the TV settings"
        }
        row("Screensaver", screensaver) { openScreensaverSettings() }
        row("Show", "Open the dashboard now") {
            if (fromDashboard) {
                finish() // the dashboard is underneath
            } else {
                startActivity(Intent(this, DashboardActivity::class.java))
            }
        }
        rows.getChildAt(focused.coerceIn(0, rows.childCount - 1))?.requestFocus()
    }

    private fun row(title: String, value: String, action: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.row_bg)
            isFocusable = true
            isClickable = true
            val dp = resources.displayMetrics.density
            setPadding((24 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            setOnClickListener { action() }
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(getColor(R.color.ink))
        })
        box.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(getColor(R.color.muted))
        })
        val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        params.bottomMargin = (resources.displayMetrics.density * 8).toInt()
        rows.addView(box, params)
    }

    // ------------------------------------------------------------ photos

    private fun chooseServer() {
        val wait = busy("Looking for DLNA servers on this network…")
        work.execute {
            val servers = Dlna.discover(this)
            main.post {
                wait.dismiss()
                if (servers.isEmpty()) {
                    message("No DLNA server found", "Check that a DLNA server (for example PriKosh) is on and on the same network, then try again.")
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("Photos from")
                    .setItems(servers.map { it.name }.toTypedArray()) { _, i -> browse(servers[i], listOf(Dlna.Folder("0", ""))) }
                    .show()
            }
        }
    }

    /** One folder level: "Use this folder" first, then its subfolders (and Back when not at the top). */
    private fun browse(server: Dlna.Server, path: List<Dlna.Folder>) {
        val here = path.last()
        val wait = busy("Opening ${here.title.ifBlank { server.name }}…")
        work.execute {
            val result = runCatching { Dlna.browse(server, here.id) }
            main.post {
                wait.dismiss()
                val (folders, photos) = result.getOrElse {
                    message("Can't open this folder", "${server.name} didn't answer. Try again.")
                    return@post
                }
                val items = ArrayList<String>()
                items += "✓  Use this folder" + if (photos.isNotEmpty()) " (${photos.size} photos here, plus subfolders)" else " (with its subfolders)"
                if (path.size > 1) {
                    items += "‹  Back"
                }
                items += folders.map { "📁  ${it.title}" }
                val offset = if (path.size > 1) 2 else 1
                AlertDialog.Builder(this)
                    .setTitle(server.name + path.drop(1).joinToString("") { " › " + it.title })
                    .setItems(items.toTypedArray()) { _, i ->
                        when {
                            i == 0 -> save(server, here, path)
                            path.size > 1 && i == 1 -> browse(server, path.dropLast(1))
                            else -> browse(server, path + folders[i - offset])
                        }
                    }
                    .show()
            }
        }
    }

    private fun save(server: Dlna.Server, folder: Dlna.Folder, path: List<Dlna.Folder>) {
        prefs.serverUdn = server.udn
        prefs.serverName = server.name
        prefs.serverLocation = server.location
        prefs.folderId = folder.id
        prefs.folderTitle = path.drop(1).joinToString(" › ") { it.title }
        render()
    }

    // ------------------------------------------------------------ slide time

    private fun chooseSlide() {
        val options = intArrayOf(15, 30, 60, 120, 300)
        AlertDialog.Builder(this)
            .setTitle("Each photo shows for")
            .setSingleChoiceItems(options.map { slideLabel(it) }.toTypedArray(), options.indexOf(prefs.slideSeconds)) { d, i ->
                prefs.slideSeconds = options[i]
                d.dismiss()
                render()
            }
            .show()
    }

    private fun slideLabel(seconds: Int) = if (seconds < 60) "$seconds seconds" else if (seconds == 60) "1 minute" else "${seconds / 60} minutes"

    // ------------------------------------------------------------ helpers

    private fun openScreensaverSettings() {
        // Phones and newer TVs have a screensaver page; Android TV 9 (Mi Box) doesn't, so its main Settings opens.
        for (action in listOf(Settings.ACTION_DREAM_SETTINGS, Settings.ACTION_SETTINGS)) {
            val intent = Intent(action)
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
                return
            }
        }
    }

    private fun busy(text: String): AlertDialog = AlertDialog.Builder(this)
        .setView(TextView(this).apply {
            this.text = text
            textSize = 18f
            gravity = Gravity.CENTER
            val pad = (resources.displayMetrics.density * 28).toInt()
            setPadding(pad, pad, pad, pad)
        })
        .setCancelable(false)
        .show()

    private fun message(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).show().normalCaseButtons()
    }

    companion object {
        /** Extra: opened from the dashboard's gear (Back and Preview return to it). */
        const val FROM_DASHBOARD = "from_dashboard"
    }
}

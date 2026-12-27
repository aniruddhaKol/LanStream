package app.adc.dlnatv

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.ImageView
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
        row(R.drawable.ic_photo, "Photos from", photos) { chooseServer() }
        val weather = when {
            !prefs.hasPlace && prefs.placeAuto -> "Finding your location…"
            !prefs.hasPlace -> "Not chosen"
            prefs.placeAuto -> prefs.place + " (automatic, from your internet connection)"
            else -> prefs.place
        }
        row(R.drawable.ic_weather, "Weather for", weather) { places.ask() }
        row(R.drawable.ic_timer, "Each photo shows for", slideLabel(prefs.slideSeconds)) { chooseSlide() }
        val screensaver = when (isScreensaver()) {
            true -> "Lan Stream is the screensaver"
            false -> "Not the screensaver yet · Opens the TV settings"
            null -> "Opens the TV settings"
        }
        row(R.drawable.ic_screensaver, "Screensaver", screensaver) { openScreensaverSettings() }
        row(R.drawable.ic_play_circle, "Show", "Open the dashboard now") {
            if (fromDashboard) {
                finish() // the dashboard is underneath
            } else {
                startActivity(Intent(this, DashboardActivity::class.java))
            }
        }
        rows.getChildAt(focused.coerceIn(0, rows.childCount - 1))?.requestFocus()
    }

    /** One card: icon, title, current value and a chevron. */
    private fun row(icon: Int, title: String, value: String, action: () -> Unit) {
        val card = LayoutInflater.from(this).inflate(R.layout.settings_row, rows, false)
        card.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        card.findViewById<TextView>(R.id.title).text = title
        card.findViewById<TextView>(R.id.value).text = value
        card.setOnClickListener { action() }
        rows.addView(card) // the gap between cards is the idle card's inset (settings_card)
    }

    // ------------------------------------------------------------ photos

    private fun chooseServer() {
        val wait = busy(R.drawable.ic_server, "Looking for DLNA servers on this network…")
        work.execute {
            val servers = Dlna.discover(this)
            main.post {
                wait.dismiss()
                if (servers.isEmpty()) {
                    TvDialog.message(
                        this,
                        R.drawable.ic_wifi_off,
                        "No DLNA server found",
                        "Check that a DLNA server such as PriKosh is turned on and connected to the same network as your TV, then try again."
                    )
                    return@post
                }
                val choices = servers.map { TvDialog.Choice(it.name, R.drawable.ic_server, chevron = true) }
                val current = servers.indexOfFirst { it.udn == prefs.serverUdn }.coerceAtLeast(0)
                TvDialog.choose(this, R.drawable.ic_photo, "Photos from", choices, focus = current) { i ->
                    browse(servers[i], listOf(Dlna.Folder("0", "")))
                }
            }
        }
    }

    /** One folder level: "Use this folder" first, then its subfolders (and Back when not at the top). */
    private fun browse(server: Dlna.Server, path: List<Dlna.Folder>) {
        val here = path.last()
        val wait = busy(R.drawable.ic_folder, "Opening ${here.title.ifBlank { server.name }}…")
        work.execute {
            val result = runCatching { Dlna.browse(server, here.id) }
            main.post {
                wait.dismiss()
                val (folders, photos) = result.getOrElse {
                    TvDialog.message(this, R.drawable.ic_wifi_off, "Can't open this folder", "${server.name} didn't answer. Try again.")
                    return@post
                }
                val choices = ArrayList<TvDialog.Choice>()
                val detail = if (photos.isNotEmpty()) "${photos.size} photos here, plus subfolders" else "With its subfolders"
                choices += TvDialog.Choice("Use this folder", R.drawable.ic_check, detail)
                if (path.size > 1) {
                    choices += TvDialog.Choice("Back", R.drawable.ic_back)
                }
                choices += folders.map { TvDialog.Choice(it.title, R.drawable.ic_folder, chevron = true) }
                val offset = if (path.size > 1) 2 else 1
                val title = server.name + path.drop(1).joinToString("") { " › " + it.title }
                TvDialog.choose(this, R.drawable.ic_server, title, choices) { i ->
                    when {
                        i == 0 -> save(server, here, path)
                        path.size > 1 && i == 1 -> browse(server, path.dropLast(1))
                        else -> browse(server, path + folders[i - offset])
                    }
                }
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
        val current = options.indexOf(prefs.slideSeconds)
        val choices = options.mapIndexed { i, seconds ->
            TvDialog.Choice(slideLabel(seconds), if (i == current) R.drawable.ic_radio_on else R.drawable.ic_radio_off)
        }
        TvDialog.choose(this, R.drawable.ic_timer, "Each photo shows for", choices, focus = current) { i ->
            prefs.slideSeconds = options[i]
            render()
        }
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

    private fun busy(icon: Int, text: String): Dialog = TvDialog.busy(this, icon, text)

    companion object {
        /** Extra: opened from the dashboard's gear (Back and Preview return to it). */
        const val FROM_DASHBOARD = "from_dashboard"
    }
}

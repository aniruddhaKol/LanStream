package app.adc.dlnatv

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Choosing the weather place: search for a city, or "Automatic" (from the internet connection). Used by Settings and
 * by the dashboard's weather panel. [changed] runs after the place has changed.
 */
class PlacePicker(private val activity: Activity, private val changed: () -> Unit) {
    private val prefs = Prefs(activity)
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()

    fun release() {
        work.shutdownNow()
    }

    /**
     * First choice: find the place from the internet connection again (also when it already is automatic);
     * second: search for a city.
     */
    fun ask() {
        val now = when {
            !prefs.hasPlace -> "Not chosen yet"
            prefs.placeAuto -> "Now: ${prefs.place} (automatic)"
            else -> "Now: ${prefs.place}"
        }
        AlertDialog.Builder(activity)
            .setTitle("Weather for · $now")
            .setItems(arrayOf("📍  Use my location (find it again from the internet connection)", "🔍  Search for a city…")) { _, i ->
                if (i == 0) {
                    prefs.placeAuto = true
                    lookUp(force = true)
                } else {
                    askCity()
                }
            }
            .show()
    }

    private fun askCity() {
        val field = EditText(activity).apply {
            hint = "City, e.g. Kolkata"
            setText(if (prefs.placeAuto) "" else prefs.place.substringBefore(','))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Search for a city")
            .setView(field)
            .setPositiveButton("Search") { _, _ -> search(field.text.toString()) }
            .setNegativeButton("Cancel", null)
            .create()
        field.setOnEditorActionListener { _, id, event ->
            val enter = id == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (enter) {
                dialog.dismiss()
                search(field.text.toString())
            }
            enter
        }
        dialog.show()
        dialog.normalCaseButtons()
        field.requestFocus()
    }

    /** Finds the place from the internet address while it is automatic (and due, unless [force]). */
    fun lookUp(force: Boolean = false) {
        if (!force && !prefs.placeNeedsLookup) {
            return
        }
        val wait = if (force) busy("Finding your location…") else null
        work.execute {
            val found = Weather.locate()
            main.post {
                wait?.dismiss()
                if (found != null) {
                    prefs.setAutoPlace(found)
                } else if (force) {
                    message("Location not found", "The place couldn't be worked out from this internet connection. Search for it instead.")
                }
                changed()
            }
        }
    }

    private fun search(name: String) {
        if (name.isBlank()) {
            return
        }
        val wait = busy("Searching…")
        work.execute {
            val places = runCatching { Weather.search(name) }
            main.post {
                wait.dismiss()
                val found = places.getOrElse {
                    message("No connection", "The place search needs the internet. Try again.")
                    return@post
                }
                if (found.isEmpty()) {
                    message("Nothing found", "No place called \"$name\". Try another spelling.")
                    return@post
                }
                AlertDialog.Builder(activity)
                    .setTitle("Choose the place")
                    .setItems(found.map { it.label }.toTypedArray()) { _, i ->
                        val p = found[i]
                        prefs.place = listOf(p.name, p.country).filter { it.isNotBlank() }.joinToString(", ")
                        prefs.latitude = p.latitude
                        prefs.longitude = p.longitude
                        prefs.placeAuto = false
                        changed()
                    }
                    .show()
            }
        }
    }

    private fun busy(text: String): AlertDialog = AlertDialog.Builder(activity)
        .setView(TextView(activity).apply {
            this.text = text
            textSize = 18f
            gravity = Gravity.CENTER
            val pad = (activity.resources.displayMetrics.density * 28).toInt()
            setPadding(pad, pad, pad, pad)
        })
        .setCancelable(false)
        .show()

    private fun message(title: String, text: String) {
        AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("OK", null).show().normalCaseButtons()
    }
}

/** Dialog buttons in normal case ("Search", not "SEARCH"). */
fun AlertDialog.normalCaseButtons() {
    for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(which)?.isAllCaps = false
    }
}

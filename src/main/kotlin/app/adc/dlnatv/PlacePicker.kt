package app.adc.dlnatv

import android.app.Activity
import android.os.Handler
import android.os.Looper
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
            prefs.placeAuto -> "Now · ${prefs.place} (automatic)"
            else -> "Now · ${prefs.place}"
        }
        val choices = listOf(
            TvDialog.Choice("Use my location", R.drawable.ic_location, "Detect again from my internet connection"),
            TvDialog.Choice("Search for a city…", R.drawable.ic_search)
        )
        TvDialog.choose(activity, R.drawable.ic_weather, "Weather for", choices, subtitle = now) { i ->
            if (i == 0) {
                prefs.placeAuto = true
                lookUp(force = true)
            } else {
                askCity()
            }
        }
    }

    private fun askCity() {
        val initial = if (prefs.placeAuto) "" else prefs.place.substringBefore(',')
        TvDialog.input(activity, R.drawable.ic_search, "Search for a city", "City, e.g. Kolkata", initial, "Search") { search(it) }
    }

    /** Finds the place from the internet address while it is automatic (and due, unless [force]). */
    fun lookUp(force: Boolean = false) {
        if (!force && !prefs.placeNeedsLookup) {
            return
        }
        val wait = if (force) TvDialog.busy(activity, R.drawable.ic_location, "Finding your location…") else null
        work.execute {
            val found = Weather.locate()
            main.post {
                wait?.dismiss()
                if (found != null) {
                    prefs.setAutoPlace(found)
                } else if (force) {
                    TvDialog.message(
                        activity,
                        R.drawable.ic_location,
                        "Location not found",
                        "The place couldn't be worked out from this internet connection. Search for it instead."
                    )
                }
                changed()
            }
        }
    }

    private fun search(name: String) {
        if (name.isBlank()) {
            return
        }
        val wait = TvDialog.busy(activity, R.drawable.ic_search, "Searching…")
        work.execute {
            val places = runCatching { Weather.search(name) }
            main.post {
                wait.dismiss()
                val found = places.getOrElse {
                    TvDialog.message(activity, R.drawable.ic_wifi_off, "No connection", "The place search needs the internet. Try again.")
                    return@post
                }
                if (found.isEmpty()) {
                    TvDialog.message(activity, R.drawable.ic_search, "Nothing found", "No place called \"$name\". Try another spelling.")
                    return@post
                }
                val choices = found.map { TvDialog.Choice(it.label, R.drawable.ic_location) }
                TvDialog.choose(activity, R.drawable.ic_weather, "Choose the place", choices) { i ->
                    val p = found[i]
                    prefs.place = listOf(p.name, p.country).filter { it.isNotBlank() }.joinToString(", ")
                    prefs.latitude = p.latitude
                    prefs.longitude = p.longitude
                    prefs.placeAuto = false
                    changed()
                }
            }
        }
    }
}

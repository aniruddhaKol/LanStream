package app.adc.dlnatv

import android.content.Context

/** The user's choices: which server and folder the photos come from, the weather place and the slide time. */
class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var serverUdn: String
        get() = p.getString("server_udn", "") ?: ""
        set(v) = p.edit().putString("server_udn", v).apply()

    var serverName: String
        get() = p.getString("server_name", "") ?: ""
        set(v) = p.edit().putString("server_name", v).apply()

    /** Last known description URL of the server (asked first; the server is searched for by its ID if it moved). */
    var serverLocation: String
        get() = p.getString("server_location", "") ?: ""
        set(v) = p.edit().putString("server_location", v).apply()

    var folderId: String
        get() = p.getString("folder_id", "0") ?: "0"
        set(v) = p.edit().putString("folder_id", v).apply()

    var folderTitle: String
        get() = p.getString("folder_title", "") ?: ""
        set(v) = p.edit().putString("folder_title", v).apply()

    var place: String
        get() = p.getString("place", "") ?: ""
        set(v) = p.edit().putString("place", v).apply()

    var latitude: Double
        get() = p.getFloat("latitude", Float.NaN).toDouble()
        set(v) = p.edit().putFloat("latitude", v.toFloat()).apply()

    var longitude: Double
        get() = p.getFloat("longitude", Float.NaN).toDouble()
        set(v) = p.edit().putFloat("longitude", v.toFloat()).apply()

    /** True when the weather place comes from the internet address (until the user picks one). */
    var placeAuto: Boolean
        get() = p.getBoolean("place_auto", true)
        set(v) = p.edit().putBoolean("place_auto", v).apply()

    var placeFoundAt: Long
        get() = p.getLong("place_found_at", 0)
        set(v) = p.edit().putLong("place_found_at", v).apply()

    /** Looks the place up again when it is automatic and not looked up in the last 12 hours (or never). */
    val placeNeedsLookup get() = placeAuto && (!hasPlace || System.currentTimeMillis() - placeFoundAt > 12 * 3600_000L)

    fun setAutoPlace(place: Weather.Place) {
        this.place = listOf(place.name, place.country).filter { it.isNotBlank() }.joinToString(", ")
        latitude = place.latitude
        longitude = place.longitude
        placeAuto = true
        placeFoundAt = System.currentTimeMillis()
    }

    var slideSeconds: Int
        get() = p.getInt("slide_seconds", 30)
        set(v) = p.edit().putInt("slide_seconds", v).apply()

    /** The app shows Internet Radio instead of the photos (the screensaver always shows the photos). */
    var radioMode: Boolean
        get() = p.getBoolean("radio_mode", false)
        set(v) = p.edit().putBoolean("radio_mode", v).apply()

    /** Internet Radio: only stations from India in Popular, languages, genres and search. */
    var radioIndiaOnly: Boolean
        get() = p.getBoolean("radio_india_only", true)
        set(v) = p.edit().putBoolean("radio_india_only", v).apply()

    /** Internet Radio: the last 15 searches, newest first. */
    var radioSearches: List<String>
        get() {
            val a = runCatching { org.json.JSONArray(p.getString("radio_searches", "[]")) }.getOrDefault(org.json.JSONArray())
            return List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }
        }
        set(v) = p.edit().putString("radio_searches", org.json.JSONArray(v.take(15)).toString()).apply()

    /** Puts the search first in the history (once, whatever its case), keeping the last 15. */
    fun rememberRadioSearch(query: String) {
        radioSearches = listOf(query) + radioSearches.filter { !it.equals(query, ignoreCase = true) }
    }

    val hasServer get() = serverUdn.isNotEmpty()
    val hasPlace get() = place.isNotEmpty() && !latitude.isNaN() && !longitude.isNaN()
}

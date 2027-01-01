package app.adc.dlnatv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Internet radio stations from radio-browser.info (free, open station directory). All calls block: use a work thread. */
object Radio {

    data class Station(
        val id: String,
        val name: String,
        val url: String,
        val favicon: String,
        val language: String,
        val country: String,
        val bitrate: Int
    ) {
        /** "Bengali · 128 kbps" */
        val details: String
            get() {
                val parts = ArrayList<String>()
                val firstLanguage = language.split(',').firstOrNull()?.trim().orEmpty()
                if (firstLanguage.isNotEmpty()) {
                    parts += firstLanguage.replaceFirstChar { it.titlecase() }
                } else if (country.isNotEmpty()) {
                    parts += country
                }
                if (bitrate > 0) {
                    parts += "$bitrate kbps"
                }
                return parts.joinToString(" · ")
            }

        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("url", url)
            .put("favicon", favicon)
            .put("language", language)
            .put("country", country)
            .put("bitrate", bitrate)

        companion object {
            fun fromJson(j: JSONObject) = Station(
                id = j.optString("id"),
                name = j.optString("name"),
                url = j.optString("url"),
                favicon = j.optString("favicon"),
                language = j.optString("language"),
                country = j.optString("country"),
                bitrate = j.optInt("bitrate")
            )
        }
    }

    /** A language or a genre, with how many stations it has. */
    data class Group(val name: String, val count: Int)

    private val SERVERS = listOf(
        "https://de1.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info"
    )

    private const val LIST = "hidebroken=true&limit=60"

    /** Indian languages first when the TV is in India (the directory lists them far down otherwise). */
    private val INDIA_FIRST = listOf(
        "bengali", "bangla", "hindi", "english", "tamil", "telugu", "marathi", "malayalam", "kannada", "punjabi", "gujarati",
        "urdu", "odia", "assamese"
    )

    /** Most listened stations in the country ([country] = two-letter code), or worldwide when it isn't known. */
    fun popular(country: String): List<Station> {
        return if (country.length == 2) {
            stations("/json/stations/search?countrycode=${country.uppercase()}&order=clickcount&reverse=true&$LIST")
        } else {
            stations("/json/stations/topclick?$LIST")
        }
    }

    /** Stations in the language; [country] (two letters) keeps only that country's, "" = all countries. */
    fun byLanguage(language: String, country: String): List<Station> {
        return stations("/json/stations/search?language=${path(language)}&languageExact=true${countryFilter(country)}&order=clickcount&reverse=true&$LIST")
    }

    /** Stations in the genre; [country] (two letters) keeps only that country's, "" = all countries. */
    fun byGenre(genre: String, country: String): List<Station> {
        return stations("/json/stations/search?tag=${path(genre)}&tagExact=true${countryFilter(country)}&order=clickcount&reverse=true&$LIST")
    }

    /** By station name, then genre, then language; each station once. [country] (two letters) keeps only that country's. */
    fun search(query: String, country: String): List<Station> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val seen = HashSet<String>()
        val found = ArrayList<Station>()
        for (field in listOf("name", "tag", "language")) {
            val list = runCatching {
                stations("/json/stations/search?$field=$q${countryFilter(country)}&order=clickcount&reverse=true&hidebroken=true&limit=40")
            }.getOrDefault(emptyList())
            for (station in list) {
                if (seen.add(station.id)) {
                    found += station
                }
            }
        }
        return found
    }

    fun languages(country: String): List<Group> {
        // All of them, so the Indian ones far down the list can be brought to the front
        val all = groups("/json/languages?order=stationcount&reverse=true&hidebroken=true")
        if (country.uppercase() != "IN") {
            return all.take(60)
        }
        val first = INDIA_FIRST.mapNotNull { name -> all.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        return (first + all.filter { it !in first }).take(60)
    }

    fun genres(): List<Group> {
        return groups("/json/tags?order=stationcount&reverse=true&hidebroken=true&limit=60")
    }

    /**
     * Tells the directory the station was played (its popularity count) and returns the stream address it gives
     * back; playlist links (.pls / .m3u) are opened to the first stream inside.
     */
    fun streamFor(station: Station): String {
        val counted = runCatching {
            val j = JSONObject(get("/json/url/${path(station.id)}"))
            if (j.optBoolean("ok")) j.optString("url") else ""
        }.getOrDefault("")
        return unwrap(counted.ifBlank { station.url })
    }

    private fun unwrap(url: String): String {
        val lower = url.lowercase().substringBefore('?')
        if (!(lower.endsWith(".pls") || lower.endsWith(".m3u"))) {
            return url
        }
        return runCatching {
            fetch(url)
                .lines()
                .map { it.trim() }
                .map { if (it.startsWith("File", ignoreCase = true) && it.contains('=')) it.substringAfter('=') else it }
                .firstOrNull { it.startsWith("http", ignoreCase = true) } ?: url
        }.getOrDefault(url)
    }

    private fun stations(query: String): List<Station> {
        val a = JSONArray(get(query))
        val list = ArrayList<Station>()
        val seen = HashSet<String>()
        for (i in 0 until a.length()) {
            val s = a.getJSONObject(i)
            val stream = s.optString("url_resolved").ifBlank { s.optString("url") }
            val name = s.optString("name").trim()
            if (stream.isBlank() || name.isBlank()) {
                continue
            }
            // The directory often lists the same station several times: keep the first of each name.
            if (!seen.add(name.lowercase())) {
                continue
            }
            list += Station(
                id = s.optString("stationuuid"),
                name = name,
                url = stream,
                favicon = s.optString("favicon"),
                language = s.optString("language"),
                country = s.optString("country"),
                bitrate = s.optInt("bitrate")
            )
        }
        return list
    }

    private fun groups(query: String): List<Group> {
        val a = JSONArray(get(query))
        val list = ArrayList<Group>()
        for (i in 0 until a.length()) {
            val g = a.getJSONObject(i)
            val name = g.optString("name").trim()
            if (name.isNotEmpty()) {
                list += Group(name, g.optInt("stationcount"))
            }
        }
        return list
    }

    private fun countryFilter(country: String) = if (country.length == 2) "&countrycode=${country.uppercase()}" else ""

    private fun path(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** A directory call, trying the next server when one doesn't answer. */
    private fun get(query: String): String {
        var last: Exception? = null
        for (server in SERVERS) {
            try {
                return fetch(server + query)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("No radio directory server")
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.setRequestProperty("User-Agent", "LanStream/0.1")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** The stations the user marked with the heart, newest first, kept on the TV. */
class Favourites(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("radio", Context.MODE_PRIVATE)

    fun list(): List<Radio.Station> {
        val a = runCatching { JSONArray(p.getString("favourites", "[]")) }.getOrDefault(JSONArray())
        return List(a.length()) { Radio.Station.fromJson(a.getJSONObject(it)) }
    }

    fun contains(station: Radio.Station) = list().any { it.id == station.id }

    /** Adds or removes the station; true when it is now a favourite. */
    fun toggle(station: Radio.Station): Boolean {
        val list = list().toMutableList()
        val had = list.removeAll { it.id == station.id }
        if (!had) {
            list.add(0, station)
        }
        save(list)
        return !had
    }

    private fun save(list: List<Radio.Station>) {
        p.edit().putString("favourites", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    /** The station shown in Now Playing when the radio opens. */
    var last: Radio.Station?
        get() = p.getString("last", null)?.let { runCatching { Radio.Station.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = p.edit().putString("last", v?.toJson()?.toString()).apply()
}

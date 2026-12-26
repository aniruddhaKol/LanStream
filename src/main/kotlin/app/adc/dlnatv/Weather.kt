package app.adc.dlnatv

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Weather, humidity and air quality from Open-Meteo (free, no account or key). Blocking calls: run off the main thread.
 */
object Weather {

    data class Place(val name: String, val region: String, val country: String, val latitude: Double, val longitude: Double) {
        val label get() = listOf(name, region, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
    }

    data class Hour(val label: String, val code: Int, val day: Boolean, val temperature: Int)

    data class Now(
        val temperature: Int,
        val feelsLike: Int,
        val humidity: Int,
        val code: Int,
        val day: Boolean,
        val aqi: Int?,
        val hours: List<Hour>,
    )

    /**
     * Roughly where this TV is, from its internet address (city level; can be the provider's nearest big city).
     * Two free services, the second as a fallback. Null when neither answers.
     */
    fun locate(): Place? {
        val first = runCatching {
            val j = JSONObject(get("https://ipapi.co/json/"))
            if (j.optBoolean("error")) {
                null
            } else {
                Place(j.optString("city"), j.optString("region"), j.optString("country_code"), j.getDouble("latitude"), j.getDouble("longitude"))
            }
        }.getOrNull()
        if (first != null && first.name.isNotBlank()) {
            return first
        }
        return runCatching {
            val j = JSONObject(get("http://ip-api.com/json/?fields=status,city,regionName,countryCode,lat,lon"))
            if (j.optString("status") != "success") {
                null
            } else {
                Place(j.optString("city"), j.optString("regionName"), j.optString("countryCode"), j.getDouble("lat"), j.getDouble("lon"))
            }
        }.getOrNull()?.takeIf { it.name.isNotBlank() }
    }

    /** Places matching a name, for the settings search. */
    fun search(name: String): List<Place> {
        val query = URLEncoder.encode(name.trim(), "UTF-8")
        val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$query&count=8&language=en&format=json"))
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            Place(
                r.optString("name"),
                r.optString("admin1"),
                r.optString("country_code"),
                r.getDouble("latitude"),
                r.getDouble("longitude"),
            )
        }
    }

    /** Current weather, the next 6 hours, humidity and the US AQI (null if the air-quality service didn't answer). */
    fun now(latitude: Double, longitude: Double, twentyFourHour: Boolean): Now {
        val forecast = JSONObject(get(
            "https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,is_day" +
                "&hourly=temperature_2m,weather_code,is_day&forecast_days=2&timezone=auto",
        ))
        val current = forecast.getJSONObject("current")
        val hourly = forecast.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val nowHour = current.getString("time").take(13) // "2026-12-25T16"
        var first = (0 until times.length()).indexOfFirst { times.getString(it).take(13) > nowHour }
        if (first < 0) {
            first = times.length()
        }
        val parse = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
        val show = SimpleDateFormat(if (twentyFourHour) "HH:mm" else "h a", Locale.getDefault())
        val hours = (first until minOf(first + 6, times.length())).map { i ->
            Hour(
                show.format(parse.parse(times.getString(i))!!),
                hourly.getJSONArray("weather_code").getInt(i),
                hourly.getJSONArray("is_day").getInt(i) == 1,
                Math.round(hourly.getJSONArray("temperature_2m").getDouble(i)).toInt(),
            )
        }
        val aqi = runCatching {
            JSONObject(get(
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$latitude&longitude=$longitude" +
                    "&current=us_aqi&timezone=auto",
            )).getJSONObject("current").getInt("us_aqi")
        }.getOrNull()
        return Now(
            Math.round(current.getDouble("temperature_2m")).toInt(),
            Math.round(current.getDouble("apparent_temperature")).toInt(),
            current.getInt("relative_humidity_2m"),
            current.getInt("weather_code"),
            current.getInt("is_day") == 1,
            aqi,
            hours,
        )
    }

    /** WMO weather code -> picture (emoji) for day or night. */
    fun icon(code: Int, day: Boolean): String = when (code) {
        0 -> if (day) "☀️" else "🌙"
        1 -> if (day) "🌤️" else "🌙"
        2 -> if (day) "⛅" else "☁️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57 -> "🌦️"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "🌨️"
        95, 96, 99 -> "⛈️"
        else -> "☁️"
    }

    /** WMO weather code -> words. */
    fun words(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm, hail"
        else -> "Cloudy"
    }

    /** US AQI -> (label, colour). */
    fun aqiLevel(aqi: Int): Pair<String, Int> = when {
        aqi <= 50 -> "Good" to 0xFF2E7D32.toInt()
        aqi <= 100 -> "Moderate" to 0xFFB08500.toInt()
        aqi <= 150 -> "Unhealthy for some" to 0xFFE65100.toInt()
        aqi <= 200 -> "Unhealthy" to 0xFFC62828.toInt()
        aqi <= 300 -> "Very unhealthy" to 0xFF6A1B9A.toInt()
        else -> "Hazardous" to 0xFF4E1A1A.toInt()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 12000
        c.setRequestProperty("User-Agent", "DlnaTV/0.1")
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }
}

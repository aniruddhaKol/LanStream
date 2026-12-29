package app.adc.dlnatv

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The dashboard screen: clock and date, a photo slideshow from the chosen DLNA folder, and the weather with humidity
 * and air quality. Used by the screensaver and by Preview. Call [start] when shown and [stop] when hidden.
 * The app (not the screensaver) also gets the DLNA / Internet Radio switch: see [enableModes].
 */
class Dashboard(private val context: Context) {
    val view: View = LayoutInflater.from(context).inflate(R.layout.dashboard, null)

    private val prefs = Prefs(context)
    private val cache = PhotoCache(context)
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private var running = false

    private val clock: TextView = view.findViewById(R.id.clock)
    private val ampm: TextView = view.findViewById(R.id.ampm)
    private val date: TextView = view.findViewById(R.id.date)
    private val status: TextView = view.findViewById(R.id.status)
    private val backdrop: ImageView = view.findViewById(R.id.backdrop)
    private val photo: ImageView = view.findViewById(R.id.photo)
    private val photoBack: ImageView = view.findViewById(R.id.photoBack)
    private val photoFill: ImageView = view.findViewById(R.id.photoFill)
    private val settingsButton: View = view.findViewById(R.id.settingsButton)
    private val noPhotos: TextView = view.findViewById(R.id.noPhotos)
    private val weatherIcon: TextView = view.findViewById(R.id.weatherIcon)
    private val temperature: TextView = view.findViewById(R.id.temperature)
    private val place: TextView = view.findViewById(R.id.place)
    private val feels: TextView = view.findViewById(R.id.feels)
    private val air: TextView = view.findViewById(R.id.air)
    private val hours: LinearLayout = view.findViewById(R.id.hours)

    /** A shown photo: from the server ([photo]) or one of the kept copies ([kept]). */
    private data class Slide(val photo: Dlna.Photo?, val kept: File?, val number: Int)

    // Slideshow state (used on the work thread only)
    private var server: Dlna.Server? = null
    private var queue = ArrayDeque<Dlna.Photo>()
    private var total = 0
    private var listedAt = 0L
    private var listedFor = ""
    private var failures = 0
    private var offlineIndex = 0
    private val history = ArrayList<Slide>()   // photos shown so far (left goes back through them)
    private var position = -1                  // the one on screen

    // On screen (main thread)
    private var current: Slide? = null
    private var currentDimensions = ""
    private var currentCount = ""
    private val info: android.widget.TableLayout = view.findViewById(R.id.photoInfo)
    private val frame: ZigzagFrame = view.findViewById(R.id.frame)
    private val weatherPanel: View = view.findViewById(R.id.weatherPanel)
    private val modeSwitch: View = view.findViewById(R.id.modeSwitch)
    private val modeDlna: View = view.findViewById(R.id.modeDlna)
    private val modeRadio: View = view.findViewById(R.id.modeRadio)
    private val radioView: View = view.findViewById(R.id.radioPanel)

    /** Internet Radio, made when the app first switches to it (never in the screensaver). */
    var radio: RadioPanel? = null
        private set
    private var activity: Activity? = null

    /** True while Internet Radio is shown instead of the photos (app only). */
    var radioMode = false
        private set

    private val screenWidth = context.resources.displayMetrics.widthPixels
    private val screenHeight = context.resources.displayMetrics.heightPixels

    fun start() {
        if (running) {
            return
        }
        running = true
        tickClock()
        refreshWeather()
        step(1)
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
    }

    fun release() {
        stop()
        work.shutdownNow()
        radio?.release()
        radio = null
    }

    // ------------------------------------------------------------ clock

    private fun tickClock() {
        if (!running) {
            return
        }
        val now = Calendar.getInstance()
        val twentyFour = DateFormat.is24HourFormat(context)
        clock.text = DateFormat.format(if (twentyFour) "HH:mm" else "h:mm", now)
        ampm.text = if (twentyFour) "" else DateFormat.format("a", now).toString().uppercase(Locale.getDefault())
        date.text = DateFormat.format("EEE, MMM d, yyyy", now)
        // Next tick on the next whole minute
        val wait = 60_000L - (now.get(Calendar.SECOND) * 1000L + now.get(Calendar.MILLISECOND))
        main.postDelayed({ tickClock() }, wait)
    }

    // ------------------------------------------------------------ weather

    /** Weather again now (after the place was changed). */
    fun reloadWeather() {
        main.removeCallbacks(weatherTick)
        refreshWeather()
    }

    private val weatherTick = Runnable { refreshWeather() }

    private fun refreshWeather() {
        if (!running) {
            return
        }
        val twentyFour = DateFormat.is24HourFormat(context)
        work.execute {
            // Automatic place: found from the internet address, looked up again twice a day.
            if (prefs.placeNeedsLookup) {
                Weather.locate()?.let { prefs.setAutoPlace(it) }
            }
            if (!prefs.hasPlace) {
                main.post {
                    if (running) {
                        place.text = "Choose the weather place in Settings"
                    }
                }
                return@execute
            }
            val name = prefs.place
            val now = runCatching { Weather.now(prefs.latitude, prefs.longitude, twentyFour) }.getOrNull()
            main.post {
                if (running && now != null) {
                    showWeather(name, now)
                }
            }
        }
        main.postDelayed(weatherTick, WEATHER_EVERY_MS)
    }

    private fun showWeather(name: String, now: Weather.Now) {
        weatherIcon.text = Weather.icon(now.code, now.day)
        temperature.text = "${now.temperature}°C"
        place.text = name
        feels.text = "Feels like ${now.feelsLike}°C  •  ${Weather.words(now.code)}"
        val line = SpannableStringBuilder("Humidity ${now.humidity}%")
        if (now.aqi != null) {
            val (label, colour) = Weather.aqiLevel(now.aqi)
            line.append("  •  AQI ")
            val from = line.length
            line.append("${now.aqi} $label")
            line.setSpan(ForegroundColorSpan(colour), from, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        air.text = line
        hours.removeAllViews()
        for (hour in now.hours) {
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            column.addView(label(hour.label, 15f, R.color.ink))
            column.addView(label(Weather.icon(hour.code, hour.day), 22f, R.color.ink))
            column.addView(label("${hour.temperature}°C", 16f, R.color.ink, bold = true))
            hours.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun label(text: String, size: Float, colour: Int, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(context.getColor(colour))
        if (bold) {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
    }

    // ------------------------------------------------------------ photos

    private val nextPhoto = object : Runnable {
        override fun run() {
            step(1)
        }
    }

    /** Next (+1) or previous (-1) photo; the timer starts again from now. */
    fun step(direction: Int) {
        if (!running) {
            return
        }
        main.removeCallbacks(nextPhoto)
        if (radioMode) {
            return // no slideshow behind the radio; it goes on when the photos come back
        }
        main.postDelayed(nextPhoto, prefs.slideSeconds * 1000L)
        work.execute {
            val slide = pick(direction)
            if (slide == null) {
                main.post {
                    if (running) {
                        showNothing()
                    }
                }
                return@execute
            }
            val loaded = load(slide)
            val note = if (slide.kept != null) "Kept photos · ${prefs.serverName} not reachable" else ""
            val count = if (slide.photo != null && total > 0) "${slide.number} of $total" else ""
            main.post {
                if (running && loaded != null) {
                    show(slide, loaded.first, loaded.second, note, count)
                }
            }
        }
    }

    /** Chooses the slide: back or forward through the photos already shown, otherwise a new one. */
    private fun pick(direction: Int): Slide? {
        if (direction < 0) {
            if (position > 0) {
                position--
            }
            return history.getOrNull(position)
        }
        if (position < history.lastIndex) {
            position++
            return history[position]
        }
        val slide = fresh() ?: return null
        history += slide
        if (history.size > HISTORY) {
            history.removeAt(0)
        }
        position = history.lastIndex
        return slide
    }

    /** A new photo from the server, or a kept copy when the server can't be reached. */
    private fun fresh(): Slide? {
        if (!prefs.hasServer) {
            return null
        }
        nextFromServer()?.let {
            failures = 0
            return Slide(it, null, total - queue.size)
        }
        val kept = cache.recent()
        if (kept.isEmpty()) {
            return null
        }
        return Slide(null, kept[offlineIndex++ % kept.size], 0)
    }

    private fun nextFromServer(): Dlna.Photo? {
        val wanted = prefs.serverUdn + "|" + prefs.folderId
        val stale = System.currentTimeMillis() - listedAt > LIST_EVERY_MS
        if (server == null || queue.isEmpty() || wanted != listedFor || stale) {
            server = runCatching { Dlna.find(context, prefs.serverUdn, prefs.serverLocation) }
                .onFailure { Log.w(TAG, "Server lookup failed", it) }
                .getOrNull()
            val found = server ?: return null
            if (found.location != prefs.serverLocation) {
                prefs.serverLocation = found.location
            }
            val photos = runCatching { Dlna.photosUnder(found, prefs.folderId) }
                .onFailure { Log.w(TAG, "Listing photos failed", it) }
                .getOrNull() ?: return null
            Log.i(TAG, "${photos.size} photos in ${prefs.folderTitle.ifBlank { "the server" }}")
            if (wanted != listedFor) {
                // Another folder was chosen: start over with it.
                history.clear()
                position = -1
            }
            queue = ArrayDeque(photos.shuffled())
            total = photos.size
            listedAt = System.currentTimeMillis()
            listedFor = wanted
        }
        return queue.removeFirstOrNull()
    }

    /** The picture for a slide and its original size ("4000 × 3000"), or null if it won't load. */
    private fun load(slide: Slide): Pair<Bitmap, String>? {
        val file = slide.kept
        if (file != null) {
            val bitmap = cache.loadRecent(file, screenWidth, screenHeight) ?: return null
            return bitmap to ""
        }
        val photo = slide.photo ?: return null
        val loaded = cache.load(photo.url, screenWidth, screenHeight)
        if (loaded == null) {
            Log.w(TAG, "Couldn't load ${photo.url}")
            failures++
            if (failures >= 3) {
                server = null // look for the server again next time
            }
        }
        return loaded
    }

    private fun showNothing() {
        if (photo.drawable == null) {
            noPhotos.visibility = View.VISIBLE
            noPhotos.text = if (!prefs.hasServer) {
                "Choose a photo folder in Lan Stream settings"
            } else {
                "No photos yet from ${prefs.serverName}"
            }
        }
    }

    private fun show(slide: Slide, bitmap: Bitmap, size: String, note: String, count: String) {
        status.text = note
        noPhotos.visibility = View.GONE
        current = slide
        currentDimensions = size
        currentCount = count
        if (info.visibility == View.VISIBLE) {
            fillInfo()
        }
        // Cross-fade: the old photo stays underneath while the new one fades in, then it is removed (photos of
        // another shape would otherwise show its edges beside the new one).
        photoBack.setImageDrawable(photo.drawable)
        photo.animate().cancel()
        photo.alpha = 0f
        photo.setImageBitmap(bitmap)
        photo.animate().alpha(1f).setDuration(900).withEndAction { photoBack.setImageDrawable(null) }.start()
        // The photo's zig-zag cut edges slide to the new photo's shape while it fades in.
        frame.setPhotoSize(bitmap.width, bitmap.height)
        // Tiny copies stretched out give the soft, blurred background and the fill beside the photo.
        // (shrunk to 24×14, then grown back to 384×224 with smoothing, so it stays soft without blocks when stretched)
        val blur = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(bitmap, 24, 14, true), 384, 224, true)
        backdrop.setImageBitmap(blur)
        photoFill.setImageBitmap(blur)
    }

    // ------------------------------------------------------------ app controls (the screensaver doesn't use these)

    /** OK on the photo: shows or hides its details; they hide by themselves after 10 seconds. */
    fun toggleInfo() {
        main.removeCallbacks(hideInfo)
        if (info.visibility == View.VISIBLE) {
            info.visibility = View.GONE
            return
        }
        if (current == null) {
            return
        }
        fillInfo()
        info.visibility = View.VISIBLE
        main.postDelayed(hideInfo, 10_000)
    }

    private val hideInfo = Runnable { info.visibility = View.GONE }

    /** The details table: label and value per row, every other row lightly shaded. */
    private fun fillInfo() {
        val slide = current ?: return
        val rows = ArrayList<Pair<String, String>>()
        val p = slide.photo
        if (p != null) {
            rows += "Name" to p.title.ifBlank { "Photo" }
            if (p.date.isNotBlank()) {
                rows += "Date" to p.date.replace('T', ' ').take(16)
            }
            rows += "Server" to prefs.serverName
            runCatching { java.net.URL(p.url) }.getOrNull()?.let { rows += "Host" to it.host + if (it.port > 0) ":${it.port}" else "" }
            if (prefs.folderTitle.isNotBlank()) {
                rows += "Folder" to prefs.folderTitle
            }
            if (p.bytes > 0) {
                rows += "File size" to fileSize(p.bytes)
            }
            if (currentDimensions.isNotEmpty()) {
                rows += "Dimensions" to currentDimensions
            }
            if (p.mime.isNotBlank()) {
                rows += "Type" to p.mime.substringAfter('/').uppercase(Locale.ROOT).replace("SVG+XML", "SVG")
            }
            if (currentCount.isNotEmpty()) {
                rows += "Photo" to currentCount
            }
        } else {
            rows += "Photo" to "Kept copy (one of the last ${PhotoCache.KEEP} shown)"
            rows += "Server" to "${prefs.serverName} isn't reachable right now"
        }
        info.removeAllViews()
        val dp = context.resources.displayMetrics.density
        rows.forEachIndexed { i, (label, value) ->
            val row = android.widget.TableRow(context)
            if (i % 2 == 1) {
                row.setBackgroundColor(context.getColor(R.color.info_row_alt))
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 12f
                setTextColor(context.getColor(R.color.info_label))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setPadding((10 * dp).toInt(), (3 * dp).toInt(), (16 * dp).toInt(), (3 * dp).toInt())
            })
            row.addView(TextView(context).apply {
                text = value
                textSize = 14f
                setTextColor(context.getColor(R.color.info_value))
                maxWidth = (420 * dp).toInt()
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, (3 * dp).toInt(), (10 * dp).toInt(), (3 * dp).toInt())
            })
            info.addView(row)
        }
        info.addView(TextView(context).apply {
            text = "◀ ▶  previous / next     OK  close"
            textSize = 12f
            setTextColor(context.getColor(R.color.info_hint))
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), 0)
        })
    }

    private fun fileSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.getDefault(), "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format(Locale.getDefault(), "%.0f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes bytes"
    }

    /** The settings button at the top right (the app shows it; the screensaver doesn't). */
    fun showSettingsButton(open: () -> Unit) {
        settingsButton.visibility = View.VISIBLE
        settingsButton.setOnClickListener { open() }
        frame.requestFocus()
    }

    // ------------------------------------------------------------ DLNA / Internet Radio switch (app only)

    /** Shows the top bar's switch and opens the mode used last time. */
    fun enableModes(activity: Activity) {
        this.activity = activity
        modeSwitch.visibility = View.VISIBLE
        modeDlna.setOnClickListener { setRadioMode(false) }
        modeRadio.setOnClickListener { setRadioMode(true) }
        setRadioMode(prefs.radioMode, focus = false)
    }

    private fun setRadioMode(on: Boolean, focus: Boolean = true) {
        val host = activity ?: return
        if (on && radio == null) {
            radio = RadioPanel(host, radioView)
        }
        val changed = on != radioMode
        radioMode = on
        prefs.radioMode = on
        modeDlna.isSelected = !on
        modeRadio.isSelected = on
        frame.visibility = if (on) View.GONE else View.VISIBLE
        radioView.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            info.visibility = View.GONE
            status.text = ""
            main.removeCallbacks(nextPhoto)
        } else {
            radio?.stop()
            if (changed) {
                step(1)
            }
        }
        if (focus) {
            focusMain()
        }
    }

    /** The remote's focus is on the top bar (switch or gear): ◀ ▶ move along it. */
    val topBarFocused get() = modeDlna.hasFocus() || modeRadio.hasFocus() || settingsButton.hasFocus()

    /** ▲ from the photo: the chosen half of the switch (or the gear when there is no switch). */
    fun focusTopBar() {
        when {
            modeSwitch.visibility != View.VISIBLE -> settingsButton.requestFocus()
            radioMode -> modeRadio.requestFocus()
            else -> modeDlna.requestFocus()
        }
    }

    /** The photo, or the radio's first card. */
    fun focusMain() {
        if (radioMode) {
            radio?.focusDefault()
        } else {
            frame.requestFocus()
        }
    }

    val settingsFocused get() = settingsButton.hasFocus()

    val weatherFocused get() = weatherPanel.hasFocus()

    val photoFocused get() = frame.hasFocus()

    fun focusWeather() {
        weatherPanel.requestFocus()
    }

    fun focusSettings() {
        settingsButton.requestFocus()
    }

    fun focusPhoto() {
        frame.requestFocus()
    }

    companion object {
        private const val TAG = "DlnaTV"
        private const val WEATHER_EVERY_MS = 30 * 60_000L
        private const val LIST_EVERY_MS = 60 * 60_000L
        private const val HISTORY = 50
    }
}

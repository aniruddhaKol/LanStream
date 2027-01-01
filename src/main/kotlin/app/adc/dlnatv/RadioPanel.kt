package app.adc.dlnatv

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.Executors

/**
 * Internet Radio (app only): Now Playing with previous / play-pause / next / favourite on the left, and the station
 * browser on the right (Favourites, Popular, Languages, Genres and search, from radio-browser.info). The radio plays
 * while the app is open and stops when it is left.
 */
class RadioPanel(private val activity: Activity, private val root: View) {
    private enum class Tab {
        FAVOURITES,
        POPULAR,
        LANGUAGES,
        GENRES
    }

    private val prefs = Prefs(activity)
    private val favourites = Favourites(activity)
    private val art = StationArt()
    private val main = Handler(Looper.getMainLooper())
    private val lists = Executors.newSingleThreadExecutor()
    private val streams = Executors.newSingleThreadExecutor()
    private val inflater = LayoutInflater.from(activity)
    private val dp = activity.resources.displayMetrics.density

    private val player: ExoPlayer = ExoPlayer.Builder(activity).build().apply {
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        setAudioAttributes(audio, true)
    }

    // Now Playing
    private val liveDot: View = root.findViewById(R.id.liveDot)
    private val liveText: TextView = root.findViewById(R.id.liveText)
    private val nowArtTile: FrameLayout = root.findViewById(R.id.nowArtTile)
    private val nowArtLetter: TextView = root.findViewById(R.id.nowArtLetter)
    private val nowArt: ImageView = root.findViewById(R.id.nowArt)
    private val nowName: TextView = root.findViewById(R.id.nowName)
    private val nowDetails: TextView = root.findViewById(R.id.nowDetails)
    private val levelBars: LevelBars = root.findViewById(R.id.levelBars)
    private val previousButton: ImageButton = root.findViewById(R.id.previousButton)
    private val playButton: ImageButton = root.findViewById(R.id.playButton)
    private val nextButton: ImageButton = root.findViewById(R.id.nextButton)
    private val favouriteButton: ImageButton = root.findViewById(R.id.favouriteButton)

    // Station browser
    private val tabs: Map<Tab, TextView> = mapOf(
        Tab.FAVOURITES to root.findViewById(R.id.tabFavourites),
        Tab.POPULAR to root.findViewById(R.id.tabPopular),
        Tab.LANGUAGES to root.findViewById(R.id.tabLanguages),
        Tab.GENRES to root.findViewById(R.id.tabGenres)
    )
    private val searchButton: ImageButton = root.findViewById(R.id.searchButton)
    private val indiaOnly: TextView = root.findViewById(R.id.indiaOnly)
    private val gridTitle: TextView = root.findViewById(R.id.gridTitle)
    private val gridScroll: ScrollView = root.findViewById(R.id.gridScroll)
    private val grid: LinearLayout = root.findViewById(R.id.grid)
    private val gridMessage: TextView = root.findViewById(R.id.gridMessage)

    /** The chosen tab; null while search results are shown. */
    private var tab: Tab? = null

    /** The language or genre opened from its tab (Back returns to the tab's list). */
    private var openedGroup: Radio.Group? = null
    private var query = ""

    /** The stations in the grid now, and the list the playing station was started from (next / previous). */
    private var shown: List<Radio.Station> = emptyList()
    private var queue: List<Radio.Station> = emptyList()
    private var playing: Radio.Station? = favourites.last
    private var failed = false
    private var listRequest = 0
    private var playRequest = 0
    private var focusGridWhenLoaded = false

    /** OK is being held on a card and its menu was opened: the key's release must not also play the station. */
    private var longPressed = false
    private var released = false

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                showState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                showState()
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
                showState()
            }
        })
        for ((t, view) in tabs) {
            view.setOnClickListener { open(t) }
        }
        searchButton.setOnClickListener { askSearch() }
        indiaOnly.setOnClickListener { toggleIndiaOnly() }
        showIndiaOnly()
        playButton.setOnClickListener { togglePlay() }
        nextButton.setOnClickListener { step(1) }
        previousButton.setOnClickListener { step(-1) }
        favouriteButton.setOnClickListener { toggleFavourite() }
        showNow()
        open(if (favourites.list().isEmpty()) Tab.POPULAR else Tab.FAVOURITES)
    }

    // ------------------------------------------------------------ playing

    private fun play(station: Radio.Station, from: List<Radio.Station>) {
        playing = station
        queue = from
        failed = false
        favourites.last = station
        showNow()
        markPlayingCards()
        val request = ++playRequest
        player.stop()
        showState(connecting = true)
        streams.execute {
            val url = Radio.streamFor(station)
            main.post {
                if (released || request != playRequest) {
                    return@post
                }
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                player.play()
            }
        }
    }

    /** Play / pause (the remote's play-pause key too). A live station starts again from now, not from where it was paused. */
    fun togglePlay() {
        val station = playing
        if (station == null) {
            shown.firstOrNull()?.let { play(it, shown) }
            return
        }
        if (player.isPlaying || player.playbackState == Player.STATE_BUFFERING) {
            player.stop()
            playRequest++
            showState()
        } else {
            play(station, queue.ifEmpty { shown })
        }
    }

    /** Next (+1) or previous (-1) station in the list the playing one came from. */
    fun step(direction: Int) {
        val list = queue.ifEmpty { shown }
        if (list.isEmpty()) {
            return
        }
        val at = list.indexOfFirst { it.id == playing?.id }
        val next = if (at < 0) 0 else (at + direction + list.size) % list.size
        play(list[next], list)
    }

    private fun toggleFavourite() {
        val station = playing ?: return
        toggleFavourite(station, -1)
    }

    /** Adds or removes the station; in Favourites the grid is redrawn and the focus stays at [focusAt] (-1 = leave it). */
    private fun toggleFavourite(station: Radio.Station, focusAt: Int) {
        favourites.toggle(station)
        showNow()
        if (tab == Tab.FAVOURITES && openedGroup == null) {
            showStations(favourites.list(), FAVOURITES_EMPTY)
            if (focusAt >= 0) {
                (cards().getOrNull(focusAt) ?: cards().lastOrNull() ?: tabs[Tab.FAVOURITES])?.requestFocus()
            }
        }
    }

    /** Long press on a station card: add to or remove from favourites. */
    private fun askFavourite(station: Radio.Station, index: Int) {
        val favourite = favourites.contains(station)
        val choice = if (favourite) {
            TvDialog.Choice("Remove from favourites", R.drawable.ic_heart_outline)
        } else {
            TvDialog.Choice("Add to favourites", R.drawable.ic_heart)
        }
        TvDialog.choose(activity, R.drawable.ic_heart, station.name, listOf(choice)) {
            toggleFavourite(station, index)
        }
    }

    /** The station in Now Playing: logo (or letter tile), name, language and bit rate, heart. */
    private fun showNow() {
        val station = playing
        if (station == null) {
            nowName.text = "Choose a station"
            nowDetails.text = ""
            nowArtLetter.text = "♪"
            tint(nowArtTile, "")
            art.into(nowArt, "")
            favouriteButton.setImageResource(R.drawable.ic_heart_outline)
            showState()
            return
        }
        nowName.text = station.name
        nowDetails.text = station.details
        nowArtLetter.text = initial(station.name)
        tint(nowArtTile, station.name)
        art.into(nowArt, station.favicon)
        val favourite = favourites.contains(station)
        favouriteButton.setImageResource(if (favourite) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        favouriteButton.contentDescription = if (favourite) "Remove from favourites" else "Add to favourites"
        showState()
    }

    /** Live (green), Connecting (amber), Stopped (grey) or Can't play (red); the bars dance only while it plays. */
    private fun showState(connecting: Boolean = false) {
        val buffering = connecting || player.playbackState == Player.STATE_BUFFERING
        val (label, colour) = when {
            playing == null -> "Off" to GREY
            failed -> "Can't play this station" to RED
            player.isPlaying -> "Live" to GREEN
            buffering && player.playWhenReady || connecting -> "Connecting…" to AMBER
            else -> "Stopped" to GREY
        }
        liveText.text = label
        liveDot.backgroundTintList = ColorStateList.valueOf(colour)
        val active = player.isPlaying || connecting || (buffering && player.playWhenReady)
        playButton.setImageResource(if (active) R.drawable.ic_pause else R.drawable.ic_play)
        playButton.contentDescription = if (active) "Pause" else "Play"
        levelBars.playing = player.isPlaying
    }

    // ------------------------------------------------------------ browsing

    private fun open(chosen: Tab) {
        tab = chosen
        openedGroup = null
        selectTab()
        when (chosen) {
            Tab.FAVOURITES -> {
                listRequest++
                gridTitle.visibility = View.GONE
                showStations(favourites.list(), FAVOURITES_EMPTY)
            }
            Tab.POPULAR -> {
                val country = listCountry().ifEmpty { country() }
                val title = if (country.isNotEmpty()) "Most listened in ${java.util.Locale("", country).displayCountry}" else "Most listened worldwide"
                loadStations(title, "No stations found") { Radio.popular(country) }
            }
            Tab.LANGUAGES -> loadGroups { Radio.languages(country()) }
            Tab.GENRES -> loadGroups { Radio.genres() }
        }
    }

    private fun openGroup(group: Radio.Group) {
        openedGroup = group
        focusGridWhenLoaded = true
        val title = "${group.name.replaceFirstChar { it.titlecase() }}  ·  Back for all ${if (tab == Tab.LANGUAGES) "languages" else "genres"}"
        val country = listCountry()
        val where = if (country.isNotEmpty()) " from India" else ""
        if (tab == Tab.LANGUAGES) {
            loadStations(title, "No stations$where in this language") { Radio.byLanguage(group.name, country) }
        } else {
            loadStations(title, "No stations$where in this genre") { Radio.byGenre(group.name, country) }
        }
    }

    /** The country the station lists keep to: India when "India only" is ticked, else "" (all countries). */
    private fun listCountry() = if (prefs.radioIndiaOnly) "IN" else ""

    private fun showIndiaOnly() {
        val on = prefs.radioIndiaOnly
        indiaOnly.setCompoundDrawablesRelativeWithIntrinsicBounds(if (on) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off, 0, 0, 0)
        indiaOnly.contentDescription = if (on) "India only, on" else "India only, off"
    }

    /** Ticks / unticks "India only" and reloads the station list shown now (Favourites and the group lists stay). */
    private fun toggleIndiaOnly() {
        prefs.radioIndiaOnly = !prefs.radioIndiaOnly
        showIndiaOnly()
        val group = openedGroup
        when {
            tab == null && query.isNotEmpty() -> runSearch()
            group != null -> {
                openGroup(group)
                focusGridWhenLoaded = false
            }
            tab == Tab.POPULAR -> open(Tab.POPULAR)
        }
    }

    private fun askSearch() {
        RadioSearch(activity, prefs) { words ->
            query = words
            tab = null
            openedGroup = null
            selectTab()
            focusGridWhenLoaded = true
            runSearch()
        }.show()
    }

    private fun runSearch() {
        val q = query
        val country = listCountry()
        val where = if (country.isNotEmpty()) " in India" else ""
        loadStations("Search · “$q”$where  ·  Back for Favourites", "No stations found for “$q”$where") { Radio.search(q, country) }
    }

    /** Back on the remote: out of a language / genre or the search results. False when there is nothing to go back from. */
    fun back(): Boolean {
        val current = tab
        if (openedGroup != null && current != null) {
            focusGridWhenLoaded = true
            open(current)
            return true
        }
        if (current == null) {
            open(Tab.FAVOURITES)
            tabs[Tab.FAVOURITES]?.requestFocus()
            return true
        }
        return false
    }

    private fun selectTab() {
        for ((t, view) in tabs) {
            val chosen = t == tab
            view.isSelected = chosen
            view.typeface = android.graphics.Typeface.create(if (chosen) "sans-serif-medium" else "sans-serif", android.graphics.Typeface.NORMAL)
        }
    }

    private fun loadStations(title: String?, empty: String, fetch: () -> List<Radio.Station>) {
        val request = beginLoading(title)
        lists.execute {
            val result = runCatching(fetch)
            main.post {
                if (released || request != listRequest) {
                    return@post
                }
                result
                    .onSuccess { showStations(it, empty) }
                    .onFailure { message(OFFLINE) }
            }
        }
    }

    private fun loadGroups(fetch: () -> List<Radio.Group>) {
        val request = beginLoading(null)
        lists.execute {
            val result = runCatching(fetch)
            main.post {
                if (released || request != listRequest) {
                    return@post
                }
                result
                    .onSuccess { showGroups(it) }
                    .onFailure { message(OFFLINE) }
            }
        }
    }

    private fun beginLoading(title: String?): Int {
        gridTitle.text = title.orEmpty()
        gridTitle.visibility = if (title.isNullOrEmpty()) View.GONE else View.VISIBLE
        clearGrid()
        message("Loading…")
        return ++listRequest
    }

    private fun showStations(list: List<Radio.Station>, empty: String) {
        shown = list
        clearGrid()
        if (list.isEmpty()) {
            message(empty)
            return
        }
        gridMessage.visibility = View.GONE
        fill(list.size, longPress = { i -> askFavourite(list[i], i) }) { card, i ->
            val station = list[i]
            card.tag = station.id
            card.findViewById<TextView>(R.id.cardName).text = station.name
            val letter = card.findViewById<TextView>(R.id.cardLetter)
            letter.text = initial(station.name)
            letter.textSize = 28f
            tint(card.findViewById(R.id.cardTile), station.name)
            art.into(card.findViewById(R.id.cardArt), station.favicon)
            card.findViewById<View>(R.id.cardPlaying).visibility = if (station.id == playing?.id) View.VISIBLE else View.GONE
            card.contentDescription = station.name
            card.setOnClickListener { play(station, list) }
        }
        afterFill()
    }

    private fun showGroups(groups: List<Radio.Group>) {
        clearGrid()
        if (groups.isEmpty()) {
            message("Nothing here")
            return
        }
        gridMessage.visibility = View.GONE
        fill(groups.size) { card, i ->
            val group = groups[i]
            val name = group.name.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase() } }
            val letter = card.findViewById<TextView>(R.id.cardLetter)
            letter.text = name
            letter.textSize = 19f
            tint(card.findViewById(R.id.cardTile), group.name)
            card.findViewById<View>(R.id.cardArt).visibility = View.GONE
            card.findViewById<TextView>(R.id.cardName).text = "${group.count} stations"
            card.contentDescription = name
            card.setOnClickListener { openGroup(group) }
        }
        afterFill()
    }

    /**
     * The grid's cards, three to a row; a short last row keeps the same card width. Right on the last card of a row
     * goes to the first card of the next row, and from the very last card back to the first.
     */
    private fun fill(count: Int, longPress: ((Int) -> Unit)? = null, bind: (View, Int) -> Unit) {
        var row: LinearLayout? = null
        val gap = (5 * dp).toInt()
        val made = ArrayList<View>(count)
        for (i in 0 until count) {
            if (i % COLUMNS == 0) {
                row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                params.bottomMargin = (6 * dp).toInt()
                grid.addView(row, params)
            }
            val target = row ?: continue
            val card = inflater.inflate(R.layout.station_card, target, false)
            (card.layoutParams as LinearLayout.LayoutParams).setMargins(gap, 0, gap, 0)
            bind(card, i)
            target.addView(card)
            made += card
            val rowEnd = i % COLUMNS == COLUMNS - 1 || i == count - 1
            if (longPress != null) {
                // OK held: the view's own long-click timer or the remote's long-press key, whichever comes first
                card.setOnLongClickListener {
                    if (!longPressed) {
                        longPressed = true
                        longPress(i)
                    }
                    true
                }
            }
            card.setOnKeyListener { _, keyCode, event ->
                val ok = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                when {
                    rowEnd && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN -> {
                        made[(i + 1) % made.size].requestFocus()
                        true
                    }
                    longPress != null && ok && event.action == KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            longPressed = false
                            false
                        } else {
                            if (event.isLongPress && !longPressed) {
                                longPressed = true
                                longPress(i)
                            }
                            true
                        }
                    }
                    longPress != null && ok && event.action == KeyEvent.ACTION_UP && longPressed -> true
                    else -> false
                }
            }
        }
        val missing = (COLUMNS - count % COLUMNS) % COLUMNS
        repeat(missing) {
            val params = LinearLayout.LayoutParams(0, 1, 1f)
            params.setMargins(gap, 0, gap, 0)
            row?.addView(Space(activity), params)
        }
    }

    private fun afterFill() {
        gridScroll.scrollTo(0, 0)
        if (focusGridWhenLoaded) {
            focusGridWhenLoaded = false
            firstCard()?.requestFocus()
        }
    }

    /** Empties the grid; if the remote's focus was on a card it moves to the chosen tab (or search) first. */
    private fun clearGrid() {
        if (grid.hasFocus()) {
            focusGridWhenLoaded = true
            (tab?.let { tabs[it] } ?: searchButton).requestFocus()
        }
        grid.removeAllViews()
    }

    private fun message(text: String) {
        gridMessage.text = text
        gridMessage.visibility = View.VISIBLE
        if (focusGridWhenLoaded && text != "Loading…") {
            focusGridWhenLoaded = false
        }
    }

    private fun markPlayingCards() {
        for (r in 0 until grid.childCount) {
            val row = grid.getChildAt(r) as? LinearLayout ?: continue
            for (c in 0 until row.childCount) {
                val card = row.getChildAt(c)
                val badge = card.findViewById<View>(R.id.cardPlaying) ?: continue
                badge.visibility = if (card.tag != null && card.tag == playing?.id) View.VISIBLE else View.GONE
            }
        }
    }

    private fun firstCard(): View? = (grid.getChildAt(0) as? LinearLayout)?.getChildAt(0)

    /** The cards in the grid now, in order (the spacers of a short last row left out). */
    private fun cards(): List<View> {
        val list = ArrayList<View>()
        for (r in 0 until grid.childCount) {
            val row = grid.getChildAt(r) as? LinearLayout ?: continue
            for (c in 0 until row.childCount) {
                val card = row.getChildAt(c)
                if (card !is Space) {
                    list += card
                }
            }
        }
        return list
    }

    /** Where the remote's focus goes when the radio opens: the first card, or the chosen tab. */
    fun focusDefault() {
        (firstCard() ?: tab?.let { tabs[it] } ?: searchButton).requestFocus()
    }

    // ------------------------------------------------------------ helpers

    /** The TV's country (two letters) from the automatic weather place, e.g. "Kolkata, IN" → "IN"; "" if not known. */
    private fun country(): String {
        val last = prefs.place.substringAfterLast(',', "").trim()
        return if (last.length == 2 && last.all { it.isLetter() }) last.uppercase() else ""
    }

    private fun initial(name: String): String {
        val first = name.firstOrNull { it.isLetterOrDigit() } ?: return "♪"
        return first.uppercaseChar().toString()
    }

    /** A colour per name, so a station or language always gets the same tile. */
    private fun tint(tile: View, name: String) {
        val colour = if (name.isEmpty()) TILES[0] else TILES[Math.floorMod(name.lowercase().hashCode(), TILES.size)]
        tile.background = tile.background.mutate().apply { setTint(colour) }
    }

    /** The app is left (not just Settings opened): the radio stops. */
    fun stop() {
        playRequest++
        player.stop()
        showState()
    }

    fun release() {
        released = true
        player.release()
        art.release()
        lists.shutdownNow()
        streams.shutdownNow()
    }

    companion object {
        private const val COLUMNS = 3
        private const val FAVOURITES_EMPTY = "No favourites yet.\nPlay a station and press ♥, or hold OK on a station, to keep it here."
        private const val OFFLINE = "Can't reach the radio directory (radio-browser.info).\nCheck the internet connection."
        private const val GREEN = 0xFF22B55E.toInt()
        private const val AMBER = 0xFFF2A93B.toInt()
        private const val RED = 0xFFE0524D.toInt()
        private const val GREY = 0xFF9AA1B5.toInt()

        /** Letter tiles: warm and cool mid tones that keep white letters readable. */
        private val TILES = intArrayOf(
            0xFFE07B39.toInt(),
            0xFF3D7DD8.toInt(),
            0xFF1F9C8F.toInt(),
            0xFF8A5CC7.toInt(),
            0xFFD2577A.toInt(),
            0xFF4C9A55.toInt(),
            0xFFC48A2C.toInt(),
            0xFF5468B8.toInt()
        )
    }
}

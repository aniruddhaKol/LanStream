package app.adc.dlnatv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager

/**
 * The app's main screen, opened from the TV home screen: the dashboard full screen, with the DLNA / Internet Radio
 * switch in the top bar.
 * Photos: ◀ ▶ previous / next photo, OK shows the photo's details; ▲ ▼ move between the top bar, the photo and the
 * weather panel (OK there changes the weather place); ◀ ▶ move along the top bar (switch halves, gear).
 * Radio: the remote moves between the cards, tabs and buttons; play-pause / next / previous keys work anywhere;
 * Back leaves a language, genre or the search results first.
 * Back leaves the app (the radio stops). Before a photo folder is chosen, Settings opens on top first.
 */
class DashboardActivity : Activity() {
    private lateinit var dashboard: Dashboard
    private val places by lazy { PlacePicker(this) { dashboard.reloadWeather() } }

    /** Settings was opened from here: the radio keeps playing while it is on top. */
    private var inSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dashboard = Dashboard(this)
        setContentView(dashboard.view)
        dashboard.showSettingsButton { openSettings() }
        dashboard.enableModes(this)
        if (savedInstanceState == null && !Prefs(this).hasServer && !dashboard.radioMode) {
            openSettings()
        }
    }

    private fun openSettings() {
        inSettings = true
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.FROM_DASHBOARD, true))
    }

    override fun onStart() {
        super.onStart()
        val back = inSettings
        inSettings = false
        dashboard.start()
        if (!back) {
            dashboard.focusMain()
        }
    }

    override fun onStop() {
        dashboard.stop()
        if (!inSettings) {
            dashboard.radio?.stop()
        }
        super.onStop()
    }

    override fun onDestroy() {
        places.release()
        dashboard.release()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val radio = dashboard.radio
        if (dashboard.radioMode && radio != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    radio.togglePlay()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    radio.step(1)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    radio.step(-1)
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (radio.back()) {
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (dashboard.weatherFocused) {
                        places.ask()
                        return true
                    }
                }
            }
            // Arrows: the normal move between cards, tabs and buttons
            return super.onKeyDown(keyCode, event)
        }
        if (dashboard.topBarFocused) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    dashboard.focusPhoto()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    return true
                }
            }
            // ◀ ▶ along the top bar; OK is taken by the focused switch half or the gear itself
            return super.onKeyDown(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                dashboard.step(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                dashboard.step(1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (dashboard.weatherFocused) {
                    dashboard.focusPhoto()
                } else {
                    dashboard.focusTopBar()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                dashboard.focusWeather()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (dashboard.weatherFocused) {
                    places.ask()
                } else {
                    dashboard.toggleInfo()
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

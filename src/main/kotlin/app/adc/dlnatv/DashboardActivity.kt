package app.adc.dlnatv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager

/**
 * The app's main screen, opened from the TV home screen: the dashboard full screen. Remote: ◀ ▶ previous / next
 * photo, OK shows the photo's details; ▲ ▼ move between the gear (Settings), the photo and the weather panel
 * (OK there changes the weather place). Back leaves the app.
 * Before a photo folder is chosen, Settings opens on top first.
 */
class DashboardActivity : Activity() {
    private lateinit var dashboard: Dashboard
    private val places by lazy { PlacePicker(this) { dashboard.reloadWeather() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dashboard = Dashboard(this)
        setContentView(dashboard.view)
        dashboard.showSettingsButton { openSettings() }
        if (savedInstanceState == null && !Prefs(this).hasServer) {
            openSettings()
        }
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.FROM_DASHBOARD, true))
    }

    override fun onStart() {
        super.onStart()
        dashboard.start()
        dashboard.focusPhoto()
    }

    override fun onStop() {
        dashboard.stop()
        super.onStop()
    }

    override fun onDestroy() {
        places.release()
        dashboard.release()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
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
                    dashboard.focusSettings()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (dashboard.settingsFocused) {
                    dashboard.focusPhoto()
                } else {
                    dashboard.focusWeather()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                when {
                    dashboard.settingsFocused -> openSettings()
                    dashboard.weatherFocused -> places.ask()
                    else -> dashboard.toggleInfo()
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

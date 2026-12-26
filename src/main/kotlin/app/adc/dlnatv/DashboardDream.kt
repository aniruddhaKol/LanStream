package app.adc.dlnatv

import android.service.dreams.DreamService

/** The screensaver: the dashboard, full screen. Any key press ends it (the system's normal screensaver behaviour). */
class DashboardDream : DreamService() {
    private var dashboard: Dashboard? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val board = Dashboard(this)
        dashboard = board
        setContentView(board.view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        dashboard?.start()
    }

    override fun onDreamingStopped() {
        dashboard?.stop()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        dashboard?.release()
        dashboard = null
        super.onDetachedFromWindow()
    }
}

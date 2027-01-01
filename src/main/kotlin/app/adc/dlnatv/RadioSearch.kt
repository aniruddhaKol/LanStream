package app.adc.dlnatv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The radio search popup: the search box on the left (the TV's own keyboard opens whenever the box gets the focus),
 * the last searches on the right in alternating rows, with Clear all.
 */
class RadioSearch(
    private val activity: Activity,
    private val prefs: Prefs,
    private val search: (String) -> Unit
) {
    private val dialog = Dialog(activity)
    private val root: View = LayoutInflater.from(ContextThemeWrapper(activity, R.style.LatoText)).inflate(R.layout.radio_search, null)
    private val field: EditText = root.findViewById(R.id.searchField)
    private val recent: LinearLayout = root.findViewById(R.id.searchRecent)
    private val recentScroll: ScrollView = root.findViewById(R.id.searchRecentScroll)
    private val recentEmpty: TextView = root.findViewById(R.id.searchRecentEmpty)
    private val clear: TextView = root.findViewById(R.id.searchClear)

    fun show() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        root.findViewById<TextView>(R.id.searchScope).text = if (prefs.radioIndiaOnly) {
            "India only is ticked: only stations from India are found."
        } else {
            "Stations from all countries are found."
        }
        field.setOnFocusChangeListener { _, focused ->
            if (focused) {
                showKeyboard()
            }
        }
        field.setOnClickListener { showKeyboard() }
        field.setOnEditorActionListener { _, id, event ->
            val enter = id == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (enter) {
                submit(field.text.toString())
            }
            enter
        }
        // The remote: Right from the end of the words to the recent searches (Left comes back), Down to Search
        field.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) {
                return@setOnKeyListener false
            }
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (field.selectionEnd < field.length()) {
                        return@setOnKeyListener false
                    }
                    (firstRecent() ?: clear).requestFocus()
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> root.findViewById<View>(R.id.searchGo).requestFocus()
                else -> false
            }
        }
        root.findViewById<View>(R.id.searchGo).setOnClickListener { submit(field.text.toString()) }
        root.findViewById<View>(R.id.searchCancel).setOnClickListener { dialog.dismiss() }
        clear.setOnClickListener {
            prefs.radioSearches = emptyList()
            showRecent()
            field.requestFocus()
        }
        showRecent()
        dialog.show()
        val metrics = activity.resources.displayMetrics
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // Upper part of the screen, so the TV keyboard (at the bottom) doesn't cover it
            setLayout((metrics.widthPixels * 0.86f).toInt(), (metrics.heightPixels * 0.5f).toInt())
            setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            attributes = attributes.apply { y = (metrics.heightPixels * 0.05f).toInt() }
            setDimAmount(0.55f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
        field.requestFocus()
    }

    private fun showKeyboard() {
        field.post {
            val keyboard = activity.getSystemService(InputMethodManager::class.java)
            keyboard?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** The recent searches, newest first, in alternating white / lavender rows. */
    private fun showRecent() {
        recent.removeAllViews()
        val list = prefs.radioSearches
        recentEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        clear.visibility = if (list.isEmpty()) View.INVISIBLE else View.VISIBLE
        val inflater = LayoutInflater.from(ContextThemeWrapper(activity, R.style.LatoText))
        list.forEachIndexed { i, text ->
            val row = inflater.inflate(R.layout.radio_search_row, recent, false)
            row.setBackgroundResource(if (i % 2 == 0) R.drawable.search_row_alt else R.drawable.search_row)
            row.findViewById<TextView>(R.id.searchRowText).text = text
            row.contentDescription = "Search $text again"
            row.setOnClickListener { submit(text) }
            row.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN) {
                    field.requestFocus()
                } else {
                    false
                }
            }
            recent.addView(row)
        }
        recentScroll.scrollTo(0, 0)
    }

    private fun firstRecent(): View? = recent.getChildAt(0)

    private fun submit(text: String) {
        val words = text.trim()
        if (words.isEmpty()) {
            field.requestFocus()
            return
        }
        prefs.rememberRadioSearch(words)
        dialog.dismiss()
        search(words)
    }
}

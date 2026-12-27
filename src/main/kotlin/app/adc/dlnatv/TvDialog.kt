package app.adc.dlnatv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The app's dialogs in the Settings style: a white rounded panel with a line icon and a bold title, choices as pills
 * that get a royal-blue ring under the remote's focus, and outlined pill buttons.
 */
object TvDialog {
    /** One choice: a line icon (or a radio button), its title, an optional detail beside it, and a chevron when it opens more. */
    class Choice(
        val title: String,
        val icon: Int? = null,
        val detail: String = "",
        val chevron: Boolean = false
    )

    private const val VISIBLE_CHOICES = 6 // more than this and the list scrolls

    /** A list of choices; [picked] gets the index. [focus] is the choice the remote starts on. */
    fun choose(
        activity: Activity,
        icon: Int,
        title: String,
        choices: List<Choice>,
        subtitle: String? = null,
        focus: Int = 0,
        picked: (Int) -> Unit
    ): Dialog {
        val (dialog, root) = build(activity, icon, title)
        if (subtitle != null) {
            root.findViewById<TextView>(R.id.dialogSubtitle).apply {
                text = subtitle
                visibility = View.VISIBLE
            }
        }
        val scroll = root.findViewById<ScrollView>(R.id.dialogScroll)
        val list = root.findViewById<LinearLayout>(R.id.dialogOptions)
        scroll.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(lato(activity))
        choices.forEachIndexed { i, choice ->
            val row = inflater.inflate(R.layout.tv_dialog_option, list, false)
            val iconView = row.findViewById<ImageView>(R.id.optionIcon)
            if (choice.icon != null) {
                iconView.setImageResource(choice.icon)
            } else {
                iconView.visibility = View.GONE
            }
            row.findViewById<TextView>(R.id.optionTitle).text = choice.title
            row.findViewById<TextView>(R.id.optionDetail).text = choice.detail
            if (choice.chevron) {
                row.findViewById<View>(R.id.optionChevron).visibility = View.VISIBLE
            }
            row.setOnClickListener {
                dialog.dismiss()
                picked(i)
            }
            list.addView(row)
        }
        if (choices.size > VISIBLE_CHOICES) {
            val rowHeight = activity.resources.displayMetrics.density * 54
            scroll.layoutParams.height = (rowHeight * VISIBLE_CHOICES).toInt()
        }
        show(dialog)
        list.getChildAt(focus.coerceIn(0, maxOf(0, choices.size - 1)))?.requestFocus()
        return dialog
    }

    /** A message with an OK button. */
    fun message(activity: Activity, icon: Int, title: String, text: String) {
        val (dialog, root) = build(activity, icon, title)
        root.findViewById<TextView>(R.id.dialogMessage).apply {
            this.text = text
            visibility = View.VISIBLE
        }
        val ok = button(activity, root, "OK") { dialog.dismiss() }
        show(dialog)
        ok.requestFocus()
    }

    /** "Please wait": just the icon and the text; it can't be closed with Back. The caller dismisses it. */
    fun busy(activity: Activity, icon: Int, text: String): Dialog {
        val (dialog, root) = build(activity, icon, text)
        root.findViewById<TextView>(R.id.dialogTitle).textSize = 20f
        dialog.setCancelable(false)
        show(dialog)
        return dialog
    }

    /** A text box with [action] and Cancel buttons; [done] gets the text (also on the remote keyboard's search key). */
    fun input(
        activity: Activity,
        icon: Int,
        title: String,
        hint: String,
        initial: String,
        action: String,
        done: (String) -> Unit
    ) {
        val (dialog, root) = build(activity, icon, title)
        val field = root.findViewById<EditText>(R.id.dialogInput)
        field.visibility = View.VISIBLE
        field.hint = hint
        field.setText(initial)
        field.setSelection(initial.length)
        val submit = {
            dialog.dismiss()
            done(field.text.toString())
        }
        field.setOnEditorActionListener { _, id, event ->
            val enter = id == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (enter) {
                submit()
            }
            enter
        }
        button(activity, root, "Cancel") { dialog.dismiss() }
        button(activity, root, action) { submit() }
        show(dialog)
        field.requestFocus()
    }

    // ------------------------------------------------------------ building blocks

    /** The dialog's views get Lato text, whichever screen opened it. */
    private fun lato(activity: Activity) = ContextThemeWrapper(activity, R.style.LatoText)

    private fun build(activity: Activity, icon: Int, title: String): Pair<Dialog, View> {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LayoutInflater.from(lato(activity)).inflate(R.layout.tv_dialog, null)
        root.findViewById<ImageView>(R.id.dialogIcon).setImageResource(icon)
        root.findViewById<TextView>(R.id.dialogTitle).text = title
        val width = (activity.resources.displayMetrics.density * 592).toInt()
        dialog.setContentView(root, ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        return dialog to root
    }

    private fun button(activity: Activity, root: View, label: String, click: () -> Unit): TextView {
        val row = root.findViewById<LinearLayout>(R.id.dialogButtons)
        row.visibility = View.VISIBLE
        val dp = activity.resources.displayMetrics.density
        val button = TextView(lato(activity)).apply {
            text = label
            textSize = 18f
            typeface = activity.resources.getFont(R.font.lato_bold)
            setTextColor(activity.getColor(R.color.ink_deep))
            gravity = android.view.Gravity.CENTER
            minWidth = (dp * 96).toInt()
            setPadding((dp * 28).toInt(), 0, (dp * 28).toInt(), (dp * 2).toInt())
            setBackgroundResource(R.drawable.dialog_button)
            isFocusable = true
            isClickable = true
            setOnClickListener { click() }
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (dp * 42).toInt())
        params.marginStart = (dp * 12).toInt()
        row.addView(button, params)
        return button
    }

    private fun show(dialog: Dialog) {
        dialog.show()
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setDimAmount(0.55f)
        }
    }
}

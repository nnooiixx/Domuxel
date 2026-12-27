package app.domuxel

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

val INK = Color.rgb(11, 30, 35)
val CARD = Color.rgb(24, 52, 59)
val PANEL = Color.argb(225, 11, 30, 35)
val ACCENT = Color.rgb(242, 178, 99)
val GOOD = Color.rgb(120, 220, 150)
val PALE = Color.rgb(170, 192, 196)

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun metres(v: Double): String = String.format(Locale.FRANCE, "%.2f m", v)
fun squareMetres(v: Double): String = String.format(Locale.FRANCE, "%.1f m²", v)

private fun Context.pill(color: Int) = RippleDrawable(
    ColorStateList.valueOf(Color.argb(70, 255, 255, 255)),
    GradientDrawable().apply { setColor(color); cornerRadius = dp(16).toFloat() },
    null,
)

fun Context.label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

fun Context.button(text: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = if (primary) 18f else 15f
    setTextColor(if (primary) INK else Color.WHITE)
    background = pill(if (primary) ACCENT else CARD)
    stateListAnimator = null
    minWidth = 0
    minimumWidth = 0
    minHeight = dp(48)
    setPadding(dp(16), 0, dp(16), 0)
    setOnClickListener { action() }
}

/** A disabled button must look disabled. */
fun View.enable(on: Boolean) {
    if (isEnabled == on) return
    isEnabled = on
    alpha = if (on) 1f else 0.4f
}

fun Context.column(vararg views: View) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    for (v in views) addView(v)
}

/** Views side by side, with equal widths. */
fun Context.row(vararg views: View) = LinearLayout(this).apply {
    for (v in views) addView(v, LinearLayout.LayoutParams(0, dp(50), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
}

/** Small buttons that scroll sideways. */
fun Context.chips(views: List<View>) = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(LinearLayout(this@chips).apply {
        for (v in views) addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
    })
}

fun fill() = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
fun edge(gravity: Int) = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, gravity)

fun Context.dialog(title: String): AlertDialog.Builder = AlertDialog.Builder(this).setTitle(title)

fun Context.choose(title: String, options: List<String>, action: (Int) -> Unit) {
    dialog(title).setItems(options.toTypedArray()) { _, i -> action(i) }.show()
}

fun Context.confirm(title: String, yes: String, action: () -> Unit) {
    dialog(title).setPositiveButton(yes) { _, _ -> action() }.setNegativeButton("Annuler", null).show()
}

fun Context.ask(title: String, initial: String, number: Boolean = false, action: (String) -> Unit) {
    val field = EditText(this).apply {
        setText(initial)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        selectAll()
    }
    val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
    dialog(title).setView(box).setPositiveButton("OK") { _, _ -> action(field.text.toString().trim()) }
        .setNegativeButton("Annuler", null).show()
}

/** Accepts both decimal comma and point. */
fun parseNumber(text: String): Double? = text.replace(',', '.').toDoubleOrNull()

fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

fun View.feel(ok: Boolean) {
    performHapticFeedback(if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
}

/** Sets the content and keeps it clear of the system bars. */
fun Activity.show(root: FrameLayout, onInsets: (top: Int, bottom: Int) -> Unit) {
    root.setBackgroundColor(INK)
    window.setDecorFitsSystemWindows(false) // same layout on every Android version
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    onInsets(0, 0)
    root.setOnApplyWindowInsetsListener { _, insets ->
        val bars = insets.getInsets(
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
        )
        onInsets(bars.top, bars.bottom)
        insets
    }
    setContentView(root)
}

fun Context.centred(text: String, size: Float) = label(text, size).apply { gravity = Gravity.CENTER }

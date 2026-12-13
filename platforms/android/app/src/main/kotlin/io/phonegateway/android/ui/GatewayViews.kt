package io.phonegateway.android.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Native controls shared by setup, status and diagnostics. */
internal class GatewayViews(private val activity: Activity) {
    private val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private fun color(day: String, night: String) = Color.parseColor(if (dark) night else day)
    private val background = color("#F2F5F5", "#101918")
    private val surface = color("#FFFFFF", "#1B2726")
    private val ink = color("#172E2D", "#F2F8F7")
    val muted = color("#536967", "#AFC5C2")
    val accent = color("#006D61", "#71DECA")
    val warning = color("#A4431A", "#FFB794")
    val hero = Color.rgb(14, 66, 62)
    val mint = Color.rgb(166, 241, 218)
    fun dp(value: Int) = (activity.resources.displayMetrics.density * value + .5f).toInt()
    private fun rounded(fill: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
    }

    val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(32))
    }
    val scroll = ScrollView(activity).apply {
        setBackgroundColor(this@GatewayViews.background)
        isFillViewport = true
        fitsSystemWindows = true
        addView(content)
    }

    fun card(fill: Int = surface): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(fill, 22)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }

    fun text(parent: LinearLayout, value: String, size: Int = 15, tint: Int = ink,
             bold: Boolean = false): TextView = TextView(activity).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(tint)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(6), 0, dp(6))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    fun title(name: String) = text(content, name, 26, bold = true).apply {
        setPadding(0, dp(6), 0, dp(20))
    }

    fun action(parent: LinearLayout, name: String, primary: Boolean = false,
               tint: Int = accent, block: () -> Unit): TextView {
        val button = text(parent, name, 16, if (primary) Color.WHITE else tint, true)
        return button.apply {
            gravity = if (primary) Gravity.CENTER else Gravity.CENTER_VERTICAL
            minHeight = dp(50)
            isFocusable = true
            if (primary) {
                (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(8); bottomMargin = dp(10) }
            }
            background = RippleDrawable(ColorStateList.valueOf(0x2500AC92),
                rounded(if (primary) Color.rgb(0, 112, 97) else Color.TRANSPARENT, 16), null)
            setOnClickListener { block() }
        }
    }

    fun toggle(parent: LinearLayout, label: String, enabled: Boolean, change: (Boolean) -> Unit) {
        parent.addView(Switch(activity).apply {
            text = label
            textSize = 16f
            setTextColor(ink)
            minHeight = dp(54)
            isChecked = enabled
            setOnClickListener { change(isChecked) }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    fun field(parent: LinearLayout, label: String, value: String = "", secret: Boolean = false): EditText {
        text(parent, label, 14, muted)
        return EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setText(value)
            setTextColor(ink)
            if (secret) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            parent.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }
}

package com.autotype.keyboard

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121216"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(30))
        }

        val title = TextView(this).apply {
            text = "AutoType Keyboard"
            textSize = 26f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        }

        val subtitle = TextView(this).apply {
            text = "Step 1 aur Step 2 complete karein, phir kisi bhi app me keyboard use karein."
            textSize = 14f
            setTextColor(Color.parseColor("#B0B3B8"))
            setPadding(0, 0, 0, dp(24))
        }

        val enableBtn = makeButton("1. Enable AutoType Keyboard", "#1A73E8") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        val selectBtn = makeButton("2. Select as Active Keyboard", "#1E8E3E") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        val tipBox = TextView(this).apply {
            text = "WhatsApp Auto-Send Tip:\nWhatsApp me Settings → Chats → 'Enter is send' ko ON kar dein, tabhi auto-type ke baad message apne aap send hoga."
            textSize = 13f
            setTextColor(Color.parseColor("#FFE082"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2A2416"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(16), 0, dp(20)) }
        }

        val testInput = EditText(this).apply {
            hint = "Yahan tap karke apna keyboard test karein..."
            setHintTextColor(Color.parseColor("#888888"))
            setTextColor(Color.WHITE)
            textSize = 15f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#222228"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(enableBtn)
        root.addView(selectBtn)
        root.addView(tipBox)
        root.addView(testInput)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeButton(label: String, colorHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(colorHex))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            ).apply { setMargins(0, 0, 0, dp(12)) }
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()
}

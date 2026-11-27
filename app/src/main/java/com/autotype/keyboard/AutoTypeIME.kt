package com.autotype.keyboard

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class AutoTypeIME : InputMethodService() {

    private enum class Mode { ALPHA, SYMBOLS, EMOJI }
    private enum class ShiftState { OFF, SINGLE, CAPS }
    private enum class ActiveField { NONE, MESSAGE, COUNT, START_DELAY, INTERVAL }

    private var currentMode = Mode.ALPHA
    private var shiftState = ShiftState.OFF
    private var lastShiftTap = 0L
    private var activeField = ActiveField.NONE
    private var isPanelOpen = false

    // Auto-Send configuration values
    private var autoMessage = ""
    private var countStr = "5"
    private var delayStr = "3"
    private var intervalStr = "1.5"

    // Runner state
    private var isRunning = false
    private var sentSoFar = 0
    private var totalToSend = 0
    private var intervalMs = 1500L
    private val handler = Handler(Looper.getMainLooper())

    // Safe nullable views (prevents crash if service stops before view is created)
    private var statusText: TextView? = null
    private var stopBtn: TextView? = null
    private var togglePanelBtn: TextView? = null
    private var panelContainer: LinearLayout? = null
    private var keysContainer: LinearLayout? = null

    private var msgFieldView: TextView? = null
    private var countFieldView: TextView? = null
    private var delayFieldView: TextView? = null
    private var intervalFieldView: TextView? = null

    // Backspace hold-to-delete
    private val repeatDeleteRunnable = object : Runnable {
        override fun run() {
            handleBackspace()
            handler.postDelayed(this, 60L)
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(Color.parseColor("#18181C"))
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }

        // 1. Top Toolbar
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(6))
        }

        val status = TextView(this).apply {
            text = "AutoType Ready"
            textSize = 13f
            setTextColor(Color.parseColor("#B0B3B8"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusText = status

        val stop = makeToolbarChip("■ STOP", "#D93025") {
            stopAutoSend("Stopped ($sentSoFar/$totalToSend)")
        }.apply {
            visibility = View.GONE
        }
        stopBtn = stop

        val toggle = makeToolbarChip("⏱ Auto-Send", "#1A73E8") {
            toggleAutoPanel(!isPanelOpen)
        }
        togglePanelBtn = toggle

        toolbar.addView(status)
        toolbar.addView(stop)
        toolbar.addView(toggle)

        // 2. Collapsible Auto-Send Panel
        val panel = buildAutoSendPanel().apply {
            visibility = View.GONE
        }
        panelContainer = panel

        // 3. Keyboard Keys Grid
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        keysContainer = keys

        root.addView(toolbar)
        root.addView(panel)
        root.addView(keys)

        renderKeys()
        refreshPanelFields()
        return root
    }

    private fun buildAutoSendPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeBg("#23232A", 10)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), 0, dp(2), dp(6)) }
        }

        // Message row + Paste button
        val msgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val msgView = makeInputBox("Tap here & type message...", 1f) {
            selectField(ActiveField.MESSAGE)
        }
        msgFieldView = msgView

        val pasteBtn = makeToolbarChip("Paste", "#3C4043") {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
                if (!clip.isNullOrEmpty()) {
                    autoMessage = clip
                    refreshPanelFields()
                } else {
                    Toast.makeText(this, "Clipboard empty hai", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Clipboard access blocked", Toast.LENGTH_SHORT).show()
            }
        }

        msgRow.addView(msgView)
        msgRow.addView(pasteBtn)

        // Numbers row: Count | Start Delay | Interval
        val numRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(6)) }
        }

        val countView = makeInputBox("Count", 1f) { selectField(ActiveField.COUNT) }
        val delayView = makeInputBox("Delay(s)", 1f) { selectField(ActiveField.START_DELAY) }
        val intervalView = makeInputBox("Gap(s)", 1f) { selectField(ActiveField.INTERVAL) }

        countFieldView = countView
        delayFieldView = delayView
        intervalFieldView = intervalView

        numRow.addView(countView)
        numRow.addView(delayView)
        numRow.addView(intervalView)

        // Action buttons row
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val clearBtn = makeToolbarChip("Clear", "#44474E") {
            when (activeField) {
                ActiveField.MESSAGE -> autoMessage = ""
                ActiveField.COUNT -> countStr = ""
                ActiveField.START_DELAY -> delayStr = ""
                ActiveField.INTERVAL -> intervalStr = ""
                ActiveField.NONE -> autoMessage = ""
            }
            refreshPanelFields()
        }

        val closeBtn = makeToolbarChip("Close", "#44474E") {
            toggleAutoPanel(false)
        }

        val startBtn = makeToolbarChip("▶ Start Auto-Send", "#1E8E3E") {
            startAutoSend()
        }

        btnRow.addView(clearBtn)
        btnRow.addView(closeBtn)
        btnRow.addView(startBtn)

        panel.addView(msgRow)
        panel.addView(numRow)
        panel.addView(btnRow)
        return panel
    }

    private fun toggleAutoPanel(open: Boolean) {
        isPanelOpen = open
        panelContainer?.visibility = if (open) View.VISIBLE else View.GONE
        activeField = if (open) ActiveField.MESSAGE else ActiveField.NONE
        refreshPanelFields()
    }

    private fun selectField(field: ActiveField) {
        activeField = field
        refreshPanelFields()
    }

    private fun refreshPanelFields() {
        val msgDisplay = if (autoMessage.isEmpty()) "Message: (tap & type)" else "Msg: $autoMessage"
        msgFieldView?.text = msgDisplay
        msgFieldView?.background = makeBg(
            "#18181C", 8,
            if (activeField == ActiveField.MESSAGE) "#4DA3FF" else "#3A3A44"
        )

        countFieldView?.text = "Count: ${countStr.ifEmpty { "0" }}"
        countFieldView?.background = makeBg(
            "#18181C", 8,
            if (activeField == ActiveField.COUNT) "#4DA3FF" else "#3A3A44"
        )

        delayFieldView?.text = "Delay: ${delayStr.ifEmpty { "0" }}s"
        delayFieldView?.background = makeBg(
            "#18181C", 8,
            if (activeField == ActiveField.START_DELAY) "#4DA3FF" else "#3A3A44"
        )

        intervalFieldView?.text = "Gap: ${intervalStr.ifEmpty { "0" }}s"
        intervalFieldView?.background = makeBg(
            "#18181C", 8,
            if (activeField == ActiveField.INTERVAL) "#4DA3FF" else "#3A3A44"
        )
    }

    private fun startAutoSend() {
        if (isRunning) return

        val msg = autoMessage
        val count = countStr.toIntOrNull() ?: 0
        val startDelaySec = delayStr.toDoubleOrNull() ?: 0.0
        val gapSec = intervalStr.toDoubleOrNull() ?: 1.0

        if (msg.isBlank()) {
            Toast.makeText(this, "Pehle message type ya paste karein", Toast.LENGTH_SHORT).show()
            return
        }
        if (count <= 0) {
            Toast.makeText(this, "Count kam se kam 1 hona chahiye", Toast.LENGTH_SHORT).show()
            return
        }

        totalToSend = count
        sentSoFar = 0
        intervalMs = (gapSec * 1000).toLong().coerceAtLeast(250L)
        isRunning = true

        toggleAutoPanel(false)
        stopBtn?.visibility = View.VISIBLE

        val initialDelayMs = (startDelaySec * 1000).toLong().coerceAtLeast(0L)
        if (initialDelayMs >= 1000L) {
            runStartCountdown(initialDelayMs, msg)
        } else {
            statusText?.text = "Starting..."
            handler.postDelayed({ runSendLoop(msg) }, initialDelayMs)
        }
    }

    private fun runStartCountdown(remainingMs: Long, msg: String) {
        if (!isRunning) return
        if (remainingMs <= 0L) {
            runSendLoop(msg)
            return
        }
        val secs = (remainingMs + 999L) / 1000L
        statusText?.text = "⏳ Starting in ${secs}s..."
        val step = minOf(1000L, remainingMs)
        handler.postDelayed({
            runStartCountdown(remainingMs - step, msg)
        }, step)
    }

    private fun runSendLoop(msg: String) {
        if (!isRunning) return
        if (sentSoFar >= totalToSend) {
            stopAutoSend("Done ($sentSoFar/$totalToSend sent)")
            return
        }

        val ic = currentInputConnection
        if (ic == null) {
            stopAutoSend("Stopped: No active text box")
            return
        }

        ic.commitText(msg, 1)
        sentSoFar++
        statusText?.text = "🚀 Sent $sentSoFar / $totalToSend"

        handler.postDelayed({
            if (!isRunning) return@postDelayed
            triggerSendAction()

            if (sentSoFar < totalToSend) {
                handler.postDelayed({ runSendLoop(msg) }, intervalMs)
            } else {
                stopAutoSend("Done ($sentSoFar/$totalToSend sent)")
            }
        }, 120L)
    }

    private fun triggerSendAction() {
        val ic = currentInputConnection ?: return
        val imeOptions = currentInputEditorInfo?.imeOptions ?: 0
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val action = imeOptions and EditorInfo.IME_MASK_ACTION

        val handledByAction = if (!noEnterAction && (
                action == EditorInfo.IME_ACTION_SEND ||
                action == EditorInfo.IME_ACTION_GO ||
                action == EditorInfo.IME_ACTION_SEARCH ||
                action == EditorInfo.IME_ACTION_DONE
            )
        ) {
            ic.performEditorAction(action)
        } else {
            false
        }

        if (!handledByAction) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private fun stopAutoSend(reason: String) {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        stopBtn?.visibility = View.GONE
        statusText?.text = reason
    }

    // ---------------- KEYBOARD RENDERING ----------------

    private fun renderKeys() {
        val container = keysContainer ?: return
        container.removeAllViews()
        when (currentMode) {
            Mode.ALPHA -> renderAlphaKeyboard(container)
            Mode.SYMBOLS -> renderSymbolsKeyboard(container)
            Mode.EMOJI -> renderEmojiKeyboard(container)
        }
    }

    private fun renderAlphaKeyboard(container: LinearLayout) {
        val upper = shiftState != ShiftState.OFF
        val numRow = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val row1 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map { if (upper) it.uppercase() else it }
        val row2 = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map { if (upper) it.uppercase() else it }
        val row3Letters = listOf("z", "x", "c", "v", "b", "n", "m").map { if (upper) it.uppercase() else it }

        container.addView(buildCharRow(numRow, heightDp = 38))
        container.addView(buildCharRow(row1))
        container.addView(buildCharRow(row2, sidePaddingDp = 16))

        val r3 = makeRowLayout()
        val shiftLabel = when (shiftState) {
            ShiftState.OFF -> "⇧"
            ShiftState.SINGLE -> "⬆"
            ShiftState.CAPS -> "⇪"
        }
        val shiftBg = if (shiftState == ShiftState.OFF) "#363640" else "#1A73E8"
        r3.addView(makeKey(shiftLabel, 1.4f, shiftBg) {
            val now = System.currentTimeMillis()
            shiftState = when {
                now - lastShiftTap < 350L -> ShiftState.CAPS
                shiftState == ShiftState.OFF -> ShiftState.SINGLE
                else -> ShiftState.OFF
            }
            lastShiftTap = now
            renderKeys()
        })
        for (ch in row3Letters) {
            r3.addView(makeKey(ch, 1f) { handleTextInput(ch) })
        }
        r3.addView(makeBackspaceKey(1.4f))
        container.addView(r3)

        container.addView(buildBottomRow("?123") {
            currentMode = Mode.SYMBOLS
            renderKeys()
        })
    }

    private fun renderSymbolsKeyboard(container: LinearLayout) {
        val row0 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val row1 = listOf("@", "#", "₹", "_", "&", "-", "+", "(", ")", "/")
        val row2 = listOf("*", "\"", "'", ":", ";", "!", "?", "%", "=")
        val row3Syms = listOf("~", "`", "|", "•", "÷", "×", "\\")

        container.addView(buildCharRow(row0, heightDp = 38))
        container.addView(buildCharRow(row1))
        container.addView(buildCharRow(row2, sidePaddingDp = 12))

        val r3 = makeRowLayout()
        r3.addView(makeKey("ABC", 1.4f, "#363640") {
            currentMode = Mode.ALPHA
            renderKeys()
        })
        for (s in row3Syms) {
            r3.addView(makeKey(s, 1f) { handleTextInput(s) })
        }
        r3.addView(makeBackspaceKey(1.4f))
        container.addView(r3)

        container.addView(buildBottomRow("ABC") {
            currentMode = Mode.ALPHA
            renderKeys()
        })
    }

    private fun renderEmojiKeyboard(container: LinearLayout) {
        val emojiRows = listOf(
            listOf("😀", "😂", "🤣", "😊", "😍", "🥰", "😘", "😎"),
            listOf("😭", "😡", "🤔", "🤯", "😴", "🙏", "👍", "👎"),
            listOf("❤️", "🔥", "💯", "✨", "🎉", "👏", "🤝", "💪"),
            listOf("🥳", "🤩", "😇", "😅", "👀", "💀", "✅", "❌")
        )
        for (row in emojiRows) {
            container.addView(buildCharRow(row, heightDp = 44))
        }
        val bottom = makeRowLayout()
        bottom.addView(makeKey("ABC", 1.5f, "#363640") {
            currentMode = Mode.ALPHA
            renderKeys()
        })
        bottom.addView(makeKey("Space", 3.5f, "#2B2B33") { handleTextInput(" ") })
        bottom.addView(makeBackspaceKey(1.5f))
        container.addView(bottom)
    }

    private fun buildBottomRow(leftLabel: String, onLeftClick: () -> Unit): LinearLayout {
        val r = makeRowLayout()
        r.addView(makeKey(leftLabel, 1.4f, "#363640", onClick = onLeftClick))
        r.addView(makeKey("😊", 1f, "#363640") {
            currentMode = if (currentMode == Mode.EMOJI) Mode.ALPHA else Mode.EMOJI
            renderKeys()
        })
        r.addView(makeKey(",", 0.9f, "#2B2B33") { handleTextInput(",") })
        r.addView(makeKey("Space", 3.6f, "#2B2B33") { handleTextInput(" ") })
        r.addView(makeKey(".", 0.9f, "#2B2B33") { handleTextInput(".") })
        r.addView(makeKey("⏎", 1.5f, "#1A73E8") { handleEnterKey() })
        return r
    }

    private fun buildCharRow(chars: List<String>, heightDp: Int = 46, sidePaddingDp: Int = 0): LinearLayout {
        val row = makeRowLayout()
        if (sidePaddingDp > 0) row.setPadding(dp(sidePaddingDp), 0, dp(sidePaddingDp), 0)
        for (ch in chars) {
            row.addView(makeKey(ch, 1f, heightDp = heightDp) { handleTextInput(ch) })
        }
        return row
    }

    // ---------------- INPUT ROUTING ----------------

    private fun handleTextInput(text: String) {
        when (activeField) {
            ActiveField.MESSAGE -> {
                autoMessage += text
                refreshPanelFields()
            }
            ActiveField.COUNT -> {
                if (text.all { it.isDigit() } && countStr.length < 4) {
                    countStr += text
                    refreshPanelFields()
                }
            }
            ActiveField.START_DELAY -> {
                if ((text.all { it.isDigit() } || (text == "." && !delayStr.contains("."))) && delayStr.length < 6) {
                    delayStr += text
                    refreshPanelFields()
                }
            }
            ActiveField.INTERVAL -> {
                if ((text.all { it.isDigit() } || (text == "." && !intervalStr.contains("."))) && intervalStr.length < 6) {
                    intervalStr += text
                    refreshPanelFields()
                }
            }
            ActiveField.NONE -> {
                currentInputConnection?.commitText(text, 1)
            }
        }

        if (shiftState == ShiftState.SINGLE && text.length == 1 && text[0].isLetter()) {
            shiftState = ShiftState.OFF
            renderKeys()
        }
    }

    private fun handleBackspace() {
        when (activeField) {
            ActiveField.MESSAGE -> {
                if (autoMessage.isNotEmpty()) {
                    autoMessage = autoMessage.dropLast(1)
                    refreshPanelFields()
                }
            }
            ActiveField.COUNT -> {
                if (countStr.isNotEmpty()) {
                    countStr = countStr.dropLast(1)
                    refreshPanelFields()
                }
            }
            ActiveField.START_DELAY -> {
                if (delayStr.isNotEmpty()) {
                    delayStr = delayStr.dropLast(1)
                    refreshPanelFields()
                }
            }
            ActiveField.INTERVAL -> {
                if (intervalStr.isNotEmpty()) {
                    intervalStr = intervalStr.dropLast(1)
                    refreshPanelFields()
                }
            }
            ActiveField.NONE -> {
                val ic = currentInputConnection ?: return
                val selected = ic.getSelectedText(0)
                if (!selected.isNullOrEmpty()) {
                    ic.commitText("", 1)
                } else {
                    ic.deleteSurroundingText(1, 0)
                }
            }
        }
    }

    private fun handleEnterKey() {
        if (activeField != ActiveField.NONE) {
            activeField = when (activeField) {
                ActiveField.MESSAGE -> ActiveField.COUNT
                ActiveField.COUNT -> ActiveField.START_DELAY
                ActiveField.START_DELAY -> ActiveField.INTERVAL
                ActiveField.INTERVAL -> ActiveField.NONE
                ActiveField.NONE -> ActiveField.NONE
            }
            refreshPanelFields()
            return
        }
        triggerSendAction()
    }

    // ---------------- UI HELPERS ----------------

    private fun makeRowLayout(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(2)) }
        }
    }

    private fun makeKey(
        label: String,
        weight: Float,
        bgHex: String = "#2B2B33",
        heightDp: Int = 46,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = if (label.length > 2) 13f else 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = makeBg(bgHex, 7)
            layoutParams = LinearLayout.LayoutParams(0, dp(heightDp), weight).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
        }
    }

    private fun makeBackspaceKey(weight: Float): TextView {
        return TextView(this).apply {
            text = "⌫"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = makeBg("#363640", 7)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), weight).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        handleBackspace()
                        handler.postDelayed(repeatDeleteRunnable, 400L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(repeatDeleteRunnable)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun makeToolbarChip(label: String, bgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            background = makeBg(bgHex, 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), 0, 0, 0) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
        }
    }

    private fun makeInputBox(initialText: String, weight: Float, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = initialText
            textSize = 12f
            maxLines = 1
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeBg(colorHex: String, radiusDp: Int, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(2), Color.parseColor(strokeHex))
            }
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    override fun onFinishInputView(finishingInput: Boolean) {
        handler.removeCallbacks(repeatDeleteRunnable)
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

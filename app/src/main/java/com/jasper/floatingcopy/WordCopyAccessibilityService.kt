package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class ClipboardIconView(context: Context) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6141926")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9")
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - 4f

        canvas.drawCircle(cx, cy, radius, bgPaint)
        canvas.drawCircle(cx, cy, radius - 2f, ringPaint)

        val bw = radius * 0.85f
        val bh = radius * 1.02f
        val body = RectF(cx - bw / 2f, cy - bh / 2f + 4f, cx + bw / 2f, cy + bh / 2f + 4f)
        canvas.drawRoundRect(body, 8f, 8f, boardPaint)

        val cw = bw * 0.48f
        val clip = RectF(cx - cw / 2f, body.top - 9f, cx + cw / 2f, body.top + 8f)
        canvas.drawRoundRect(clip, 5f, 5f, bgPaint)
        canvas.drawRoundRect(clip, 5f, 5f, boardPaint)

        val left = body.left + 10f
        val right = body.right - 10f
        canvas.drawLine(left, body.top + bh * 0.38f, right, body.top + bh * 0.38f, linePaint)
        canvas.drawLine(left, body.top + bh * 0.58f, right, body.top + bh * 0.58f, linePaint)
        canvas.drawLine(left, body.top + bh * 0.78f, right - 10f, body.top + bh * 0.78f, linePaint)
    }
}

class BlueWordSelectorOverlay(context: Context) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4D38BDF8")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB")
        style = Paint.Style.FILL
    }

    private var highlightRect: RectF? = null

    fun setHighlightBounds(rect: Rect?) {
        highlightRect = if (rect != null && rect.width() > 0 && rect.height() > 0) {
            RectF(rect)
        } else {
            null
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = highlightRect ?: return
        canvas.drawRoundRect(r, 6f, 6f, fillPaint)
        canvas.drawRoundRect(r, 6f, 6f, borderPaint)
        canvas.drawCircle(r.left, r.top, 9f, handlePaint)
        canvas.drawCircle(r.right, r.bottom, 9f, handlePaint)
    }
}

class WordCopyAccessibilityService : AccessibilityService() {

    companion object {
        const val ACTION_SHOW_BAR = "com.jasper.floatingcopy.ACTION_SHOW_BAR"

        @Volatile var isRunning: Boolean = false
            private set

        @Volatile private var instance: WordCopyAccessibilityService? = null

        fun requestShowBar() {
            instance?.showFloatingBar()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var clipboardManager: ClipboardManager? = null

    private var floatingBarView: View? = null
    private var floatingBarParams: WindowManager.LayoutParams? = null
    private var barTextBox: EditText? = null
    private var countLabel: TextView? = null
    private var cachedText: String = ""

    private var miniIconView: View? = null
    private var selectionGuiView: View? = null
    private var blueSelectorView: BlueWordSelectorOverlay? = null

    private var pendingSelectionText: String = ""
    private var pendingFullNodeText: String = ""
    private var lastSeenSelectionHash: Int = 0
    private var lastSyncedClipHash: Int = 0
    private var suppressNextClipSync: Boolean = false
    private var isBarFocusable: Boolean = false
    private var isSelectionGuiVisible: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW_BAR) {
            removeMiniIcon()
            showFloatingBar()
        }
        return START_STICKY
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            val extracted = extractSelectionData(rootInActiveWindow)
            val selected = extracted.text
            val full = extracted.fullText
            if (selected.isNotEmpty()) {
                val h = selected.hashCode()
                val isFreshSelection = h != lastSeenSelectionHash || !isSelectionGuiVisible
                if (isFreshSelection) {
                    lastSeenSelectionHash = h
                    pendingSelectionText = selected
                    pendingFullNodeText = if (full.isNotEmpty()) full else selected
                    showBlueSelectorOverlay(extracted.bounds)
                    showSelectionCopyGui()
                }
            }
        }
    }

    override fun onInterrupt() {
        setBarFocusable(false)
        removeBlueSelectorOverlay()
        removeSelectionCopyGui()
    }

    override fun onDestroy() {
        isRunning = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        removeBlueSelectorOverlay()
        removeSelectionCopyGui()
        removeMiniIcon()
        removeFloatingBar()
        super.onDestroy()
    }

    private data class SelectionData(
        val text: String,
        val fullText: String,
        val bounds: Rect?
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeRoundedCard(fillHex: String, strokeHex: String, radiusDp: Int, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun makeStyledButton(label: String, bgHex: String, textHex: String = "#FFFFFF"): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(34)
            minimumHeight = dp(34)
        }
    }

    private fun extractSelectionData(node: AccessibilityNodeInfo?): SelectionData {
        node ?: return SelectionData("", "", null)
        val start = node.textSelectionStart
        val end = node.textSelectionEnd
        val text = node.text?.toString()
        if (!text.isNullOrEmpty() && start >= 0 && end > start && end <= text.length) {
            val slice = text.substring(start, end)
            val rect = Rect()
            node.getBoundsInScreen(rect)
            node.recycle()
            return SelectionData(slice, text, rect)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = extractSelectionData(child)
            if (found.text.isNotEmpty()) {
                child.recycle()
                return found
            }
            child.recycle()
        }
        return SelectionData("", "", null)
    }

    private fun showBlueSelectorOverlay(bounds: Rect?) {
        val rect = bounds ?: return
        if (rect.width() <= 0 || rect.height() <= 0) return
        handler.post {
            val wm = windowManager ?: return@post
            try {
                if (blueSelectorView == null) {
                    val params = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                    }
                    val overlay = BlueWordSelectorOverlay(this)
                    wm.addView(overlay, params)
                    blueSelectorView = overlay
                }
                blueSelectorView?.setHighlightBounds(rect)
            } catch (_: Exception) {
            }
        }
    }

    private fun removeBlueSelectorOverlay() {
        val view = blueSelectorView ?: return
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { blueSelectorView = null }
    }

    private fun showSelectionCopyGui() {
        handler.post {
            val wm = windowManager ?: return@post
            removeSelectionCopyGui()

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(12)
                y = dp(90)
            }

            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedCard("#F20F172A", "#38BDF8", 14, 1)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                elevation = dp(8).toFloat()
            }

            val btnCopy = makeStyledButton("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    val live = extractSelectionData(rootInActiveWindow)
                    val picked = if (live.text.isNotEmpty()) live.text else pendingSelectionText
                    resetSelectionState()
                    if (picked.isNotEmpty()) {
                        cachedText = picked
                        lastSyncedClipHash = picked.hashCode()
                        removeMiniIcon()
                        showFloatingBar()
                        barTextBox?.setText(picked)
                        Toast.makeText(this@WordCopyAccessibilityService, "Copied (${picked.length} chars)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@WordCopyAccessibilityService, "No selected text found", Toast.LENGTH_SHORT).show()
                    }
                    removeBlueSelectorOverlay()
                    removeSelectionCopyGui()
                }
            }

            val btnSelectAll = makeStyledButton("SELECT ALL", "#0F766E").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    val live = extractSelectionData(rootInActiveWindow)
                    val allText = when {
                        live.fullText.isNotEmpty() -> live.fullText
                        pendingFullNodeText.isNotEmpty() -> pendingFullNodeText
                        else -> pendingSelectionText
                    }
                    resetSelectionState()
                    if (allText.isNotEmpty()) {
                        cachedText = allText
                        lastSyncedClipHash = allText.hashCode()
                        removeMiniIcon()
                        showFloatingBar()
                        barTextBox?.setText(allText)
                        barTextBox?.selectAll()
                        Toast.makeText(this@WordCopyAccessibilityService, "Selected all (${allText.length} chars)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@WordCopyAccessibilityService, "Nothing to select", Toast.LENGTH_SHORT).show()
                    }
                    removeBlueSelectorOverlay()
                    removeSelectionCopyGui()
                }
            }

            val btnClose = makeStyledButton("X", "#DC2626").apply {
                setOnClickListener {
                    resetSelectionState()
                    removeBlueSelectorOverlay()
                    removeSelectionCopyGui()
                }
            }

            box.addView(btnCopy)
            box.addView(btnSelectAll)
            box.addView(btnClose)

            try {
                wm.addView(box, params)
                selectionGuiView = box
                isSelectionGuiVisible = true
                handler.removeCallbacks(hideSelectionRunnable)
                handler.postDelayed(hideSelectionRunnable, 6000L)
            } catch (_: Exception) {
                isSelectionGuiVisible = false
            }
        }
    }

    private fun resetSelectionState() {
        pendingSelectionText = ""
        pendingFullNodeText = ""
        lastSeenSelectionHash = 0
    }

    private val hideSelectionRunnable = Runnable {
        removeBlueSelectorOverlay()
        removeSelectionCopyGui()
    }

    private fun removeSelectionCopyGui() {
        val view = selectionGuiView ?: run {
            isSelectionGuiVisible = false
            return
        }
        handler.removeCallbacks(hideSelectionRunnable)
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally {
            selectionGuiView = null
            isSelectionGuiVisible = false
        }
    }

    private fun setBarFocusable(focusable: Boolean) {
        val view = floatingBarView ?: return
        val params = floatingBarParams ?: return
        if (isBarFocusable == focusable) return
        isBarFocusable = focusable
        params.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    fun showFloatingBar() {
        handler.post {
            removeMiniIcon()
            if (floatingBarView != null) {
                barTextBox?.setText(cachedText)
                return@post
            }

            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }

            isBarFocusable = false
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = dp(120)
            }
            floatingBarParams = params

            val outer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
                setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_OUTSIDE) {
                        setBarFocusable(false)
                    }
                    false
                }
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedCard("#F00F172A", "#334155", 16, 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                elevation = dp(10).toFloat()
            }

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }

            val title = TextView(this).apply {
                text = "FloatingCopy"
                setTextColor(Color.parseColor("#38BDF8"))
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val counter = TextView(this).apply {
                text = "${cachedText.length} chars"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, 0, dp(10), 0)
            }
            countLabel = counter

            header.addView(title)
            header.addView(counter)

            val input = EditText(this).apply {
                hint = "Copied text appears here — tap to type..."
                setText(cachedText)
                setTextColor(Color.parseColor("#F8FAFC"))
                setHintTextColor(Color.parseColor("#64748B"))
                textSize = 12.5f
                minLines = 2
                maxLines = 5
                background = makeRoundedCard("#1E293B", "#475569", 10, 1)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                isFocusableInTouchMode = true
                setOnTouchListener { v, event ->
                    if (event.action == MotionEvent.ACTION_DOWN) {
                        setBarFocusable(true)
                        v.post {
                            v.requestFocus()
                            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                            imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                    false
                }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val content = s?.toString().orEmpty()
                        cachedText = content
                        countLabel?.text = "${content.length} chars"
                    }
                })
            }
            barTextBox = input

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }

            val btnPaste = makeStyledButton("PASTE", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(5)
                }
                setOnClickListener {
                    setBarFocusable(false)
                    val textToPaste = input.text?.toString().orEmpty()
                    if (textToPaste.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Box is empty", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    handler.postDelayed({ pasteFromBox(textToPaste) }, 80L)
                }
            }

            val btnClear = makeStyledButton("CLR", "#334155").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    input.setText("")
                    cachedText = ""
                    resetSelectionState()
                    lastSyncedClipHash = 0
                    Toast.makeText(this@WordCopyAccessibilityService, "Cleared", Toast.LENGTH_SHORT).show()
                }
            }

            val btnSearch = makeStyledButton("Search in website", "#0F766E").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val query = input.text?.toString()?.trim().orEmpty()
                    if (query.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Box is empty", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    setBarFocusable(false)
                    val url = "https://www.google.com/search?q=" + Uri.encode(query)
                    val searchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        startActivity(searchIntent)
                    } catch (_: Exception) {
                        Toast.makeText(this@WordCopyAccessibilityService, "No browser found", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            val btnMinimize = makeStyledButton("—", "#475569").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    setBarFocusable(false)
                    cachedText = input.text?.toString().orEmpty()
                    removeFloatingBar()
                    showMiniIcon()
                }
            }

            val btnHide = makeStyledButton("X", "#DC2626").apply {
                setOnClickListener {
                    resetSelectionState()
                    removeBlueSelectorOverlay()
                    removeSelectionCopyGui()
                    removeFloatingBar()
                    removeMiniIcon()
                }
            }

            row.addView(btnPaste)
            row.addView(btnClear)
            row.addView(btnSearch)
            row.addView(btnMinimize)
            row.addView(btnHide)

            card.addView(header)
            card.addView(input)
            card.addView(row)
            outer.addView(card)

            var initialY = 0
            var touchY = 0f
            header.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        setBarFocusable(false)
                        initialY = params.y
                        touchY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.y = (initialY + (event.rawY - touchY).toInt()).coerceAtLeast(0)
                        wm.updateViewLayout(outer, params)
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(outer, params)
                floatingBarView = outer
            } catch (e: Exception) {
                Toast.makeText(this, "Overlay failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showMiniIcon() {
        handler.post {
            if (miniIconView != null) return@post
            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }

            val size = dp(54)
            val params = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(16)
                y = dp(240)
            }

            val icon = ClipboardIconView(this).apply {
                elevation = dp(10).toFloat()
            }

            var initialX = 0
            var initialY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            icon.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchX
                        val dy = event.rawY - touchY
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        params.x = (initialX - dx.toInt()).coerceAtLeast(0)
                        params.y = (initialY + dy.toInt()).coerceAtLeast(0)
                        wm.updateViewLayout(icon, params)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            removeMiniIcon()
                            showFloatingBar()
                        }
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(icon, params)
                miniIconView = icon
            } catch (_: Exception) {
            }
        }
    }

    private fun removeMiniIcon() {
        val view = miniIconView ?: return
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { miniIconView = null }
    }

    private fun pasteFromBox(textToPaste: String) {
        val target = findFocusedEditableNode(rootInActiveWindow)
        if (target == null) {
            Toast.makeText(this, "Tap inside a text box first", Toast.LENGTH_SHORT).show()
            return
        }

        val existing = target.text?.toString().orEmpty()
        val combined = if (existing.isEmpty() || existing == target.hintText?.toString()) {
            textToPaste
        } else {
            val start = target.textSelectionStart.coerceIn(0, existing.length)
            val end = target.textSelectionEnd.coerceIn(start, existing.length)
            existing.substring(0, start) + textToPaste + existing.substring(end)
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        val setOk = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        if (setOk) {
            target.recycle()
            Toast.makeText(this, "Pasted", Toast.LENGTH_SHORT).show()
            return
        }

        val cm = clipboardManager ?: (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).also { clipboardManager = it }
        suppressNextClipSync = true
        lastSyncedClipHash = textToPaste.hashCode()
        cm.setPrimaryClip(ClipData.newPlainText("box_paste", textToPaste))
        val pasteOk = target.performAction(AccessibilityNodeInfo.ACTION_PASTE, Bundle())
        target.recycle()

        Toast.makeText(this, if (pasteOk) "Pasted" else "Target blocked paste", Toast.LENGTH_SHORT).show()
    }

    private fun findFocusedEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        root ?: return null
        if (root.isFocused && root.isEditable) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val found = findFocusedEditableNode(child)
            if (found != null) {
                if (child != found) child.recycle()
                return found
            }
            child.recycle()
        }
        return null
    }

    private fun removeFloatingBar() {
        val view = floatingBarView ?: return
        setBarFocusable(false)
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally {
            floatingBarView = null
            floatingBarParams = null
            barTextBox = null
            countLabel = null
            isBarFocusable = false
        }
    }
}

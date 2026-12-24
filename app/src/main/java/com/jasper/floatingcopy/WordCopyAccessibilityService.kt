package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.ActivityNotFoundException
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
import android.text.InputType
import android.text.TextWatcher
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot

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

class CustomBlueSelectorOverlay(
    context: Context,
    private val onCopySelectedText: (String) -> Unit,
    private val onClose: () -> Unit
) : View(context) {

    private data class TextSpan(val text: String, val rect: Rect)

    private val spans = mutableListOf<TextSpan>()
    private var activeIndex: Int = -1
    private var selectionRect: RectF? = null
    private var dragMode: Int = 0 // 0 = none, 1 = left handle, 2 = right handle, 3 = move
    private val handleRadiusPx: Float = 26f * resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 56, 189, 248)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0284C7")
        style = Paint.Style.FILL
    }

    fun setTextSpans(root: AccessibilityNodeInfo?) {
        spans.clear()
        collectSpans(root)
        activeIndex = -1
        selectionRect = null
        invalidate()
    }

    private fun collectSpans(node: AccessibilityNodeInfo?) {
        node ?: return
        if (node.packageName?.toString() == context.packageName) return
        val txt = node.text?.toString().orEmpty()
        if (txt.isNotBlank()) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                spans.add(TextSpan(txt, r))
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectSpans(child)
            child.recycle()
        }
    }

    fun selectWordAt(x: Float, y: Float): Boolean {
        val ix = x.toInt()
        val iy = y.toInt()
        val hit = spans.indexOfFirst { it.rect.contains(ix, iy) }
        if (hit < 0) {
            activeIndex = -1
            selectionRect = null
            invalidate()
            return false
        }
        activeIndex = hit
        val r = spans[hit].rect
        val approxWidth = (r.width() * 0.35f).coerceIn(80f, r.width().toFloat())
        val startLeft = (x - approxWidth / 2f).coerceIn(
            r.left.toFloat(),
            (r.right - approxWidth).coerceAtLeast(r.left.toFloat())
        )
        selectionRect = RectF(
            startLeft,
            r.top.toFloat(),
            (startLeft + approxWidth).coerceAtMost(r.right.toFloat()),
            r.bottom.toFloat()
        )
        invalidate()
        return true
    }

    fun getSelectedText(): String {
        val idx = activeIndex
        val sel = selectionRect ?: return ""
        if (idx !in spans.indices) return ""
        val span = spans[idx]
        val full = span.text
        val r = span.rect
        if (r.width() <= 0 || full.isEmpty()) return full
        val startRatio = ((sel.left - r.left) / r.width().toFloat()).coerceIn(0f, 1f)
        val endRatio = ((sel.right - r.left) / r.width().toFloat()).coerceIn(startRatio, 1f)
        val startIdx = (startRatio * full.length).toInt().coerceIn(0, full.length)
        val endIdx = (endRatio * full.length).toInt().coerceIn(startIdx, full.length)
        return if (endIdx > startIdx) full.substring(startIdx, endIdx) else full
    }

    fun copyCurrentSelection() {
        val txt = getSelectedText()
        if (txt.isNotBlank()) onCopySelectedText(txt)
    }

    fun closeOverlay() {
        activeIndex = -1
        selectionRect = null
        invalidate()
        onClose()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val sel = selectionRect
        val bounds = activeIndex.takeIf { it in spans.indices }?.let { spans[it].rect }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (sel != null && bounds != null) {
                    val leftDist = hypot(event.x - sel.left, event.y - sel.centerY())
                    val rightDist = hypot(event.x - sel.right, event.y - sel.centerY())
                    dragMode = when {
                        leftDist <= handleRadiusPx -> 1
                        rightDist <= handleRadiusPx -> 2
                        sel.contains(event.x, event.y) -> 3
                        else -> 0
                    }
                    if (dragMode != 0) return true
                }
                return selectWordAt(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (sel == null || bounds == null || dragMode == 0) return false
                when (dragMode) {
                    1 -> sel.left = event.x.coerceIn(bounds.left.toFloat(), sel.right - 24f)
                    2 -> sel.right = event.x.coerceIn(sel.left + 24f, bounds.right.toFloat())
                    3 -> {
                        val w = sel.width()
                        val nl = (event.x - w / 2f).coerceIn(
                            bounds.left.toFloat(),
                            (bounds.right - w).coerceAtLeast(bounds.left.toFloat())
                        )
                        sel.left = nl
                        sel.right = nl + w
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = 0
                return sel != null
            }
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sel = selectionRect ?: return
        canvas.drawRect(sel, fillPaint)
        canvas.drawRect(sel, borderPaint)
        canvas.drawCircle(sel.left, sel.centerY(), handleRadiusPx * 0.45f, handlePaint)
        canvas.drawCircle(sel.right, sel.centerY(), handleRadiusPx * 0.45f, handlePaint)
    }
}

class WordCopyAccessibilityService : AccessibilityService() {

    companion object {
        const val ACTION_SHOW_BAR = "com.jasper.floatingcopy.ACTION_SHOW_BAR"
        const val EXTRA_PASTE_TEXT = "com.jasper.floatingcopy.EXTRA_PASTE_TEXT"
        const val ACTION_HISTORY_ITEM_ADDED = "com.jasper.floatingcopy.ACTION_HISTORY_ITEM_ADDED"
        const val EXTRA_HISTORY_TEXT = "com.jasper.floatingcopy.EXTRA_HISTORY_TEXT"

        @Volatile var isRunning: Boolean = false
            private set

        @Volatile private var instance: WordCopyAccessibilityService? = null

        fun requestShowBar() {
            instance?.showFloatingBar()
        }

        fun requestShowBarWithText(text: String) {
            instance?.setBoxTextUncut(text, showToast = false)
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
    private var isExpandedBox: Boolean = false

    private var selectionGuiView: View? = null
    private var blueSelectorOverlay: CustomBlueSelectorOverlay? = null
    private var selectorActionBarView: View? = null
    private var lastSelectedText: String = ""
    private var pendingSelectionText: String = ""

    private var miniIconView: View? = null
    private var lastSyncedClipHash: Int = 0
    private var lastObservedClipText: String = ""
    private var suppressNextClipSync: Boolean = false
    private var isBarFocusable: Boolean = false
    private var isUpdatingBoxProgrammatically: Boolean = false

    private val pinnedItems = mutableListOf<String>()

    // Memory-only copied history (does not survive Clear Data or Factory Reset)
    private val sessionHistory = mutableListOf<String>()
    private var historySectionView: LinearLayout? = null
    private var historyListContainer: LinearLayout? = null
    private var historyUndoRow: LinearLayout? = null
    private var historyUndoLabel: TextView? = null
    private var historyUndoLine: View? = null
    private var pendingRemovedHistory: String? = null
    private var pendingRemovedHistoryIndex: Int = 0
    private var historyUndoDeadlineMs: Long = 0L
    private val historyUndoDurationMs: Long = 10_000L

    private val hideSelectionRunnable = Runnable { removeSelectionGui() }
    private val selectionDebounceRunnable = Runnable {
        if (blueSelectorOverlay != null) return@Runnable
        val candidate = pendingSelectionText
        if (candidate.isNotEmpty()) {
            lastSelectedText = candidate
            showSelectionGui()
        } else {
            removeSelectionGui()
        }
    }
    private val clipPollRunnable = Runnable {
        pollClipboardForNewText(attempt = 0, maxAttempts = 6, preferClipboard = true)
    }

    private val historyUndoRunnable = object : Runnable {
        override fun run() {
            val removed = pendingRemovedHistory ?: return
            val remaining = historyUndoDeadlineMs - System.currentTimeMillis()
            if (remaining <= 0L) {
                clearHistoryUndo()
                return
            }
            val ratio = (remaining.toFloat() / historyUndoDurationMs.toFloat()).coerceIn(0f, 1f)
            val secs = (remaining / 1000L) + 1L
            historyUndoLabel?.text = "Undo (${secs}s): ${removed.take(18)}"
            historyUndoLine?.layoutParams = LinearLayout.LayoutParams(
                ((historySectionView?.width ?: dp(240)) * ratio).toInt().coerceAtLeast(0),
                dp(2)
            ).apply { topMargin = dp(4) }
            handler.postDelayed(this, 100L)
        }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (suppressNextClipSync) {
            suppressNextClipSync = false
            return@OnPrimaryClipChangedListener
        }
        handler.removeCallbacks(clipPollRunnable)
        handler.post(clipPollRunnable)
    }

    private fun restorePinsFromCloud() {
        val syncKey = PinStorage.getSyncKey(this)
        Thread {
            try {
                val remotePins = PinCloudSync.fetchPins(syncKey)
                if (remotePins.isNotEmpty()) {
                    val merged = PinStorage.loadPins(this)
                    val combined = LinkedHashSet<String>()
                    combined.addAll(remotePins)
                    combined.addAll(merged)
                    val finalList = combined.toList()
                    PinStorage.savePins(this, finalList, syncCloud = false)
                    handler.post {
                        pinnedItems.clear()
                        pinnedItems.addAll(finalList)
                        if (cachedText.isEmpty()) {
                            cachedText = finalList.first()
                            lastSyncedClipHash = cachedText.hashCode()
                            barTextBox?.let { box ->
                                isUpdatingBoxProgrammatically = true
                                box.text?.replace(0, box.text.length, cachedText)
                                isUpdatingBoxProgrammatically = false
                            }
                            countLabel?.text = "${cachedText.length} chars"
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        clipboardManager = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).also { cm ->
            try {
                cm.addPrimaryClipChangedListener(clipListener)
            } catch (_: Exception) {
            }
        }
        lastObservedClipText = readFullClipboardText()
        val localPins = PinStorage.loadPins(this)
        pinnedItems.clear()
        pinnedItems.addAll(localPins)
        restorePinsFromCloud()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isRunning = true
        instance = this
        val incomingText = intent?.getStringExtra(EXTRA_PASTE_TEXT)
        if (!incomingText.isNullOrEmpty()) {
            suppressNextClipSync = true
            lastSyncedClipHash = incomingText.hashCode()
            lastObservedClipText = incomingText
            cachedText = incomingText
        }
        if (intent?.action == ACTION_SHOW_BAR) {
            removeMiniIcon()
            showFloatingBar()
            if (!incomingText.isNullOrEmpty()) {
                setBoxTextUncut(incomingText, showToast = false)
            }
        }
        return START_STICKY
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                blueSelectorOverlay?.setTextSpans(rootInActiveWindow)
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                if (blueSelectorOverlay != null) return
                val selected = extractActiveSelectionText()
                if (selected.isNotEmpty()) {
                    pendingSelectionText = selected
                    handler.removeCallbacks(selectionDebounceRunnable)
                    handler.postDelayed(selectionDebounceRunnable, 180L)
                } else {
                    pendingSelectionText = ""
                    lastSelectedText = ""
                    handler.removeCallbacks(selectionDebounceRunnable)
                    removeSelectionGui()
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val label = (
                    event.text?.joinToString(" ").orEmpty() + " " +
                        (event.source?.contentDescription?.toString().orEmpty())
                    ).trim().lowercase()
                if (label.contains("copy")) {
                    handler.removeCallbacks(clipPollRunnable)
                    handler.post(clipPollRunnable)
                }
            }
        }
    }

    override fun onInterrupt() {
        setBarFocusable(false)
        removeSelectionGui()
        removeBlueSelectorOverlay()
    }

    override fun onDestroy() {
        isRunning = false
        instance = null
        try {
            clipboardManager?.removePrimaryClipChangedListener(clipListener)
        } catch (_: Exception) {
        }
        handler.removeCallbacks(clipPollRunnable)
        handler.removeCallbacks(selectionDebounceRunnable)
        handler.removeCallbacks(hideSelectionRunnable)
        handler.removeCallbacks(historyUndoRunnable)
        handler.removeCallbacksAndMessages(null)
        removeBlueSelectorOverlay()
        removeSelectionGui()
        removeMiniIcon()
        removeFloatingBar()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeRoundedCard(fillHex: String, strokeHex: String, radiusDp: Int, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }

    private fun makeStyledButton(label: String, bgHex: String): Button = Button(this).apply {
        text = label
        textSize = 10.5f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor(bgHex))
        }
        setPadding(dp(9), dp(4), dp(9), dp(4))
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(34)
        minimumHeight = dp(34)
    }

    private fun extractActiveSelectionText(): String {
        val root = rootInActiveWindow ?: return ""
        return findSelectedSlice(root)
    }

    private fun findSelectedSlice(node: AccessibilityNodeInfo?): String {
        node ?: return ""
        val pkg = node.packageName?.toString().orEmpty()
        if (pkg == packageName) return ""
        val start = node.textSelectionStart
        val end = node.textSelectionEnd
        val text = node.text?.toString()
        if (!text.isNullOrEmpty() && start >= 0 && end > start && end <= text.length) {
            val slice = text.substring(start, end)
            if (slice.isNotBlank()) return slice
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val slice = findSelectedSlice(child)
            child.recycle()
            if (slice.isNotEmpty()) return slice
        }
        return ""
    }

    private fun findSelectableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        node ?: return null
        val pkg = node.packageName?.toString().orEmpty()
        if (pkg == packageName) return null
        if (node.isFocused && (node.isEditable || !node.text.isNullOrEmpty())) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSelectableNode(child)
            if (found != null) {
                if (child != found) child.recycle()
                return found
            }
            child.recycle()
        }
        return null
    }

    private fun deleteSelectedNodeText(): String {
        val target = findSelectableNode(rootInActiveWindow) ?: return ""
        val raw = target.text?.toString().orEmpty()
        val start = target.textSelectionStart
        val end = target.textSelectionEnd
        if (!target.isEditable || start < 0 || end <= start || end > raw.length) {
            target.recycle()
            return ""
        }
        val removed = raw.substring(start, end)
        val remaining = raw.substring(0, start) + raw.substring(end)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, remaining)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        target.recycle()
        return if (ok) removed else ""
    }

    private fun openInOfficialGoogleApp(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        val appIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            setPackage("com.google.android.googlequicksearchhub")
            putExtra(SearchManager.QUERY, clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(appIntent)
            return
        } catch (_: ActivityNotFoundException) {
        }
        val fallbackApp = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=" + Uri.encode(clean))
        ).apply {
            setPackage("com.google.android.googlequicksearchhub")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(fallbackApp)
            return
        } catch (_: ActivityNotFoundException) {
        }
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(clean)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun notifyHistoryItemAdded(text: String) {
        if (text.isBlank()) return
        val broadcast = Intent(ACTION_HISTORY_ITEM_ADDED).apply {
            setPackage(packageName)
            putExtra(EXTRA_HISTORY_TEXT, text)
        }
        try {
            sendBroadcast(broadcast)
        } catch (_: Exception) {
        }
    }

    private fun recordSessionHistory(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        sessionHistory.remove(clean)
        sessionHistory.add(0, clean)
        if (sessionHistory.size > 30) sessionHistory.subList(30, sessionHistory.size).clear()
        notifyHistoryItemAdded(clean)
        handler.post { renderFloatingHistorySection() }
    }

    private fun clearHistoryUndo() {
        handler.removeCallbacks(historyUndoRunnable)
        pendingRemovedHistory = null
        historyUndoDeadlineMs = 0L
        historyUndoRow?.visibility = View.GONE
    }

    private fun writeSelectedToOwnClipboardAndBox(selected: String, addToHistory: Boolean = true) {
        if (selected.isEmpty()) return
        val cm = clipboardManager
            ?: (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).also { clipboardManager = it }
        suppressNextClipSync = true
        lastSyncedClipHash = selected.hashCode()
        lastObservedClipText = selected
        lastSelectedText = ""
        pendingSelectionText = ""
        try {
            cm.setPrimaryClip(ClipData.newPlainText("floatingcopy_selected", selected))
        } catch (_: Exception) {
        }
        setBoxTextUncut(selected, showToast = true)
        if (addToHistory) {
            recordSessionHistory(selected)
        }
    }

    private fun showBlueSelectorOverlay() {
        handler.post {
            if (blueSelectorOverlay != null) return@post
            removeSelectionGui()
            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }

            val overlay = CustomBlueSelectorOverlay(
                context = this,
                onCopySelectedText = { selected ->
                    writeSelectedToOwnClipboardAndBox(selected, addToHistory = true)
                    removeBlueSelectorOverlay()
                },
                onClose = {
                    removeBlueSelectorOverlay()
                }
            )
            overlay.setTextSpans(rootInActiveWindow)

            val overlayParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )

            val barParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(56)
            }

            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedCard("#F20F172A", "#38BDF8", 16, 1)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                elevation = dp(16).toFloat()
            }

            val btnCopy = makeStyledButton("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    overlay.copyCurrentSelection()
                }
            }

            val btnDone = makeStyledButton("X", "#DC2626").apply {
                setOnClickListener {
                    overlay.closeOverlay()
                }
            }

            bar.addView(btnCopy)
            bar.addView(btnDone)

            try {
                wm.addView(overlay, overlayParams)
                wm.addView(bar, barParams)
                blueSelectorOverlay = overlay
                selectorActionBarView = bar
                Toast.makeText(this, "Hold any word to highlight with blue block", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                removeBlueSelectorOverlay()
            }
        }
    }

    private fun removeBlueSelectorOverlay() {
        val bar = selectorActionBarView
        selectorActionBarView = null
        if (bar != null) {
            try { windowManager?.removeView(bar) } catch (_: Exception) {}
        }
        val overlay = blueSelectorOverlay
        blueSelectorOverlay = null
        if (overlay != null) {
            try { windowManager?.removeView(overlay) } catch (_: Exception) {}
        }
    }

    private fun showSelectionGui() {
        if (blueSelectorOverlay != null) return
        val currentSelection = extractActiveSelectionText().ifEmpty { pendingSelectionText }
        if (currentSelection.isEmpty()) {
            removeSelectionGui()
            return
        }
        lastSelectedText = currentSelection
        handler.removeCallbacks(hideSelectionRunnable)
        handler.postDelayed(hideSelectionRunnable, 4500L)
        handler.post {
            if (selectionGuiView != null) return@post
            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(56)
            }

            val pillScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }

            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedCard("#F20F172A", "#38BDF8", 16, 1)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                elevation = dp(14).toFloat()
            }

            val btnCopy = makeStyledButton("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val freshSelection = extractActiveSelectionText().ifEmpty { lastSelectedText }
                    if (freshSelection.isNotEmpty()) {
                        writeSelectedToOwnClipboardAndBox(freshSelection, addToHistory = true)
                        removeSelectionGui()
                    } else {
                        val target = findSelectableNode(rootInActiveWindow)
                        target?.performAction(AccessibilityNodeInfo.ACTION_COPY)
                        target?.recycle()
                        handler.removeCallbacks(clipPollRunnable)
                        handler.post(clipPollRunnable)
                        removeSelectionGui()
                    }
                }
            }

            val btnSelectAll = makeStyledButton("SELECT ALL", "#0F766E").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val root = rootInActiveWindow
                    val target = findSelectableNode(root)
                    if (target != null) {
                        val len = target.text?.length ?: 0
                        if (len > 0) {
                            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                            val args = Bundle().apply {
                                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                            }
                            target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                            lastSelectedText = target.text?.toString().orEmpty()
                            pendingSelectionText = lastSelectedText
                        }
                        target.recycle()
                    }
                }
            }

            val btnDelete = makeStyledButton("DEL", "#991B1B").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val removed = deleteSelectedNodeText()
                    pendingSelectionText = ""
                    lastSelectedText = ""
                    removeSelectionGui()
                    if (removed.isNotEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Deleted selection", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            val btnCut = makeStyledButton("CUT", "#B45309").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val removed = deleteSelectedNodeText()
                    val textToMove = removed.ifEmpty { extractActiveSelectionText().ifEmpty { lastSelectedText } }
                    if (textToMove.isNotEmpty()) {
                        writeSelectedToOwnClipboardAndBox(textToMove, addToHistory = true)
                    }
                    removeSelectionGui()
                }
            }

            val btnWeb = makeStyledButton("WEB", "#0369A1").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
                setOnClickListener {
                    val query = extractActiveSelectionText().ifEmpty { lastSelectedText }
                    removeSelectionGui()
                    if (query.isNotEmpty()) {
                        openInOfficialGoogleApp(query)
                    }
                }
            }

            val btnClose = makeStyledButton("X", "#DC2626").apply {
                setOnClickListener {
                    pendingSelectionText = ""
                    lastSelectedText = ""
                    removeSelectionGui()
                }
            }

            pill.addView(btnCopy)
            pill.addView(btnSelectAll)
            pill.addView(btnDelete)
            pill.addView(btnCut)
            pill.addView(btnWeb)
            pill.addView(btnClose)
            pillScroll.addView(pill)

            try {
                wm.addView(pillScroll, params)
                selectionGuiView = pillScroll
            } catch (_: Exception) {
            }
        }
    }

    private fun removeSelectionGui() {
        handler.removeCallbacks(hideSelectionRunnable)
        val view = selectionGuiView ?: return
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { selectionGuiView = null }
    }

    private fun setBoxTextUncut(text: String, showToast: Boolean) {
        cachedText = text
        lastSyncedClipHash = text.hashCode()
        handler.post {
            removeMiniIcon()
            if (floatingBarView == null) {
                showFloatingBar()
            }
            val box = barTextBox
            if (box != null) {
                isUpdatingBoxProgrammatically = true
                val editable = box.text
                if (editable != null) {
                    editable.replace(0, editable.length, text)
                } else {
                    box.setText(text, TextView.BufferType.EDITABLE)
                }
                isUpdatingBoxProgrammatically = false
                countLabel?.text = "${text.length} chars"
            }
            if (showToast) {
                Toast.makeText(this, "Copied ${text.length} chars", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readFullClipboardText(): String {
        val cm = clipboardManager
            ?: (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).also { clipboardManager = it }
        return try {
            val clip = cm.primaryClip ?: return ""
            val sb = StringBuilder()
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i) ?: continue
                val raw = item.text?.toString() ?: item.coerceToText(this)?.toString().orEmpty()
                if (raw.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(raw)
                }
            }
            sb.toString()
        } catch (_: Exception) {
            ""
        }
    }

    private fun pollClipboardForNewText(attempt: Int, maxAttempts: Int, preferClipboard: Boolean) {
        val clipText = readFullClipboardText()
        val hasChangedClip = clipText.isNotEmpty() &&
            (clipText != lastObservedClipText || clipText.hashCode() != lastSyncedClipHash)

        if (hasChangedClip) {
            lastObservedClipText = clipText
            lastSelectedText = ""
            pendingSelectionText = ""
            setBoxTextUncut(clipText, showToast = attempt > 0)
            recordSessionHistory(clipText)
            return
        }

        if (attempt < maxAttempts) {
            val delayMs = 150L + (attempt * 120L)
            handler.postDelayed({
                pollClipboardForNewText(attempt + 1, maxAttempts, preferClipboard)
            }, delayMs)
            return
        }

        if (!preferClipboard) {
            val selected = extractActiveSelectionText()
            if (selected.isNotEmpty()) {
                writeSelectedToOwnClipboardAndBox(selected, addToHistory = true)
                return
            }
        }

        if (clipText.isNotEmpty()) {
            setBoxTextUncut(clipText, showToast = true)
            recordSessionHistory(clipText)
        } else {
            Toast.makeText(this, "Nothing selected or on clipboard", Toast.LENGTH_SHORT).show()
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

    private fun buildFloatingHistorySection(): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedCard("#0F172A", "#334155", 12, 1)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val header = TextView(this).apply {
            text = "Copied History (Session Only)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(4))
        }
        section.addView(header)

        val undoRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedCard("#172554", "#38BDF8", 8, 1)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val undoTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val undoLbl = TextView(this).apply {
            text = "Undo (10s)"
            textSize = 11f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnUndo = makeStyledButton("UNDO", "#2563EB").apply {
            setOnClickListener {
                val restored = pendingRemovedHistory ?: return@setOnClickListener
                val idx = pendingRemovedHistoryIndex.coerceIn(0, sessionHistory.size)
                sessionHistory.add(idx, restored)
                clearHistoryUndo()
                renderFloatingHistorySection()
            }
        }
        val undoLine = View(this).apply {
            setBackgroundColor(Color.parseColor("#38BDF8"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)).apply {
                topMargin = dp(4)
            }
        }
        undoTop.addView(undoLbl)
        undoTop.addView(btnUndo)
        undoRow.addView(undoTop)
        undoRow.addView(undoLine)
        historyUndoRow = undoRow
        historyUndoLabel = undoLbl
        historyUndoLine = undoLine
        section.addView(undoRow)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(150)
            )
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        historyListContainer = listContainer
        scroll.addView(listContainer)
        section.addView(scroll)

        historySectionView = section
        renderFloatingHistorySection()
        return section
    }

    private fun renderFloatingHistorySection() {
        val container = historyListContainer ?: return
        container.removeAllViews()
        if (sessionHistory.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Copied items appear here..."
                textSize = 11.5f
                setTextColor(Color.parseColor("#64748B"))
            }
            container.addView(empty)
            return
        }

        sessionHistory.forEachIndexed { idx, original ->
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedCard("#1E293B", "#475569", 10, 1)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }

            val editor = EditText(this).apply {
                setText(original)
                textSize = 12f
                setTextColor(Color.parseColor("#F8FAFC"))
                background = null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = dp(6) }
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
            }

            val btnCopyChange = makeStyledButton("COPY CHANGE", "#0F766E").apply {
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                setOnClickListener {
                    val updated = editor.text?.toString()?.trim().orEmpty()
                    if (updated.isEmpty()) return@setOnClickListener
                    val pos = sessionHistory.indexOf(original).let { if (it >= 0) it else idx }
                    if (pos in sessionHistory.indices) sessionHistory[pos] = updated
                    writeSelectedToOwnClipboardAndBox(updated, addToHistory = false)
                    renderFloatingHistorySection()
                }
            }

            editor.setOnFocusChangeListener { _, hasFocus ->
                btnCopyChange.visibility = if (hasFocus) View.VISIBLE else View.GONE
                if (!hasFocus && editor.text?.toString() != original) {
                    editor.setText(original)
                }
            }

            val btnCopy = makeStyledButton("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4) }
                setOnClickListener {
                    writeSelectedToOwnClipboardAndBox(original, addToHistory = false)
                }
            }

            val shrinkLine = View(this).apply {
                setBackgroundColor(Color.parseColor("#38BDF8"))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)).apply {
                    topMargin = dp(4)
                }
            }

            var deleting = false
            val btnDelete = makeStyledButton("DELETE", "#DC2626").apply {
                setOnClickListener {
                    if (deleting) return@setOnClickListener
                    deleting = true
                    val start = System.currentTimeMillis()
                    val duration = 500L
                    val anim = object : Runnable {
                        override fun run() {
                            val ratio = (1f - ((System.currentTimeMillis() - start).toFloat() / duration)).coerceIn(0f, 1f)
                            shrinkLine.layoutParams = LinearLayout.LayoutParams(
                                (itemBox.width * ratio).toInt().coerceAtLeast(0),
                                dp(2)
                            ).apply { topMargin = dp(4) }
                            if (ratio > 0f) {
                                handler.postDelayed(this, 16L)
                            } else {
                                val actualIdx = sessionHistory.indexOf(original)
                                    .let { if (it >= 0) it else idx.coerceIn(0, sessionHistory.size - 1) }
                                val removed = if (sessionHistory.isNotEmpty() && actualIdx in sessionHistory.indices) {
                                    sessionHistory.removeAt(actualIdx)
                                } else original
                                pendingRemovedHistory = removed
                                pendingRemovedHistoryIndex = actualIdx
                                historyUndoDeadlineMs = System.currentTimeMillis() + historyUndoDurationMs
                                historyUndoRow?.visibility = View.VISIBLE
                                handler.removeCallbacks(historyUndoRunnable)
                                handler.post(historyUndoRunnable)
                                renderFloatingHistorySection()
                            }
                        }
                    }
                    handler.post(anim)
                }
            }

            top.addView(editor)
            top.addView(btnCopy)
            top.addView(btnDelete)
            itemBox.addView(top)
            itemBox.addView(btnCopyChange)
            itemBox.addView(shrinkLine)
            container.addView(itemBox)
        }
    }

    fun showFloatingBar() {
        handler.post {
            removeMiniIcon()
            if (floatingBarView != null) {
                val box = barTextBox
                if (box != null && box.text?.toString() != cachedText) {
                    isUpdatingBoxProgrammatically = true
                    box.text?.replace(0, box.text.length, cachedText)
                    isUpdatingBoxProgrammatically = false
                }
                renderFloatingHistorySection()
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
                y = dp(110)
            }
            floatingBarParams = params

            val outer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
                setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_OUTSIDE) setBarFocusable(false)
                    false
                }
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = makeRoundedCard("#F20A1020", "#38BDF8", 18, 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                elevation = dp(12).toFloat()
            }

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            val title = TextView(this).apply {
                text = "FloatingCopy"
                setTextColor(Color.parseColor("#38BDF8"))
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val counter = TextView(this).apply {
                text = "${cachedText.length} chars"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, 0, dp(8), 0)
            }
            countLabel = counter

            val btnExpand = makeStyledButton("↕", "#1E293B")
            header.addView(title)
            header.addView(counter)
            header.addView(btnExpand)

            val input = EditText(this).apply {
                hint = "Selected text appears here with zero cuts..."
                setText(cachedText, TextView.BufferType.EDITABLE)
                setTextColor(Color.parseColor("#F8FAFC"))
                setHintTextColor(Color.parseColor("#64748B"))
                textSize = 12.5f
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setHorizontallyScrolling(false)
                isVerticalScrollBarEnabled = true
                movementMethod = ScrollingMovementMethod.getInstance()
                minLines = 3
                maxLines = 6
                background = makeRoundedCard("#131C31", "#334155", 12, 1)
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
                        if (!isUpdatingBoxProgrammatically) {
                            lastSyncedClipHash = content.hashCode()
                        }
                        countLabel?.text = "${content.length} chars"
                    }
                })
            }
            barTextBox = input

            btnExpand.setOnClickListener {
                isExpandedBox = !isExpandedBox
                input.maxLines = if (isExpandedBox) 14 else 6
                input.minLines = if (isExpandedBox) 7 else 3
                wm.updateViewLayout(outer, params)
            }

            val rowScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val btnSelect = makeStyledButton("SELECT", "#0284C7").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    setBarFocusable(false)
                    showBlueSelectorOverlay()
                }
            }

            val btnCopy = makeStyledButton("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    val selected = extractActiveSelectionText().ifEmpty { lastSelectedText }
                    if (selected.isNotEmpty()) {
                        writeSelectedToOwnClipboardAndBox(selected, addToHistory = true)
                    } else {
                        val boxText = input.text?.toString().orEmpty()
                        if (boxText.isNotEmpty()) {
                            writeSelectedToOwnClipboardAndBox(boxText, addToHistory = true)
                        } else {
                            pollClipboardForNewText(attempt = 0, maxAttempts = 6, preferClipboard = false)
                        }
                    }
                }
            }

            val btnPin = makeStyledButton("PIN", "#0F766E").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    val txt = (input.text?.toString() ?: cachedText).trim()
                    if (txt.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Box is empty", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val updated = PinStorage.addPin(this@WordCopyAccessibilityService, txt)
                    pinnedItems.clear()
                    pinnedItems.addAll(updated)
                    val syncKey = PinStorage.getSyncKey(this@WordCopyAccessibilityService)
                    Thread {
                        val ok = PinCloudSync.savePins(syncKey, updated.toList())
                        handler.post {
                            if (ok) {
                                Toast.makeText(this@WordCopyAccessibilityService, "Pinned & synced", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(
                                    this@WordCopyAccessibilityService,
                                    "Saved local, cloud failed: ${PinCloudSync.lastError}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }.start()
                }
            }

            val btnPaste = makeStyledButton("PASTE", "#1D4ED8").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    setBarFocusable(false)
                    val textToPaste = input.text?.toString().orEmpty()
                    if (textToPaste.isEmpty()) return@setOnClickListener
                    handler.postDelayed({ pasteFromBox(textToPaste) }, 80L)
                }
            }

            val btnClear = makeStyledButton("CLR", "#334155").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    isUpdatingBoxProgrammatically = true
                    input.text?.clear()
                    isUpdatingBoxProgrammatically = false
                    cachedText = ""
                    lastSelectedText = ""
                    pendingSelectionText = ""
                    lastSyncedClipHash = 0
                }
            }

            val btnSearch = makeStyledButton("Web", "#0F766E").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    val query = input.text?.toString()?.trim().orEmpty()
                    if (query.isEmpty()) return@setOnClickListener
                    setBarFocusable(false)
                    openInOfficialGoogleApp(query)
                }
            }

            val btnMinimize = makeStyledButton("—", "#475569").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(5) }
                setOnClickListener {
                    setBarFocusable(false)
                    cachedText = input.text?.toString().orEmpty()
                    removeFloatingBar()
                    showMiniIcon()
                }
            }

            val btnHide = makeStyledButton("X", "#DC2626").apply {
                setOnClickListener {
                    removeBlueSelectorOverlay()
                    removeFloatingBar()
                    removeSelectionGui()
                    removeMiniIcon()
                }
            }

            row.addView(btnSelect)
            row.addView(btnCopy)
            row.addView(btnPin)
            row.addView(btnPaste)
            row.addView(btnClear)
            row.addView(btnSearch)
            row.addView(btnMinimize)
            row.addView(btnHide)
            rowScroll.addView(row)

            card.addView(header)
            card.addView(input)
            card.addView(rowScroll)
            card.addView(buildFloatingHistorySection())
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
                size, size,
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
            val icon = ClipboardIconView(this).apply { elevation = dp(10).toFloat() }
            var initialX = 0; var initialY = 0; var touchX = 0f; var touchY = 0f; var moved = false
            icon.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x; initialY = params.y
                        touchX = event.rawX; touchY = event.rawY
                        moved = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchX; val dy = event.rawY - touchY
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        params.x = (initialX - dx.toInt()).coerceAtLeast(0)
                        params.y = (initialY + dy.toInt()).coerceAtLeast(0)
                        wm.updateViewLayout(icon, params); true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) { removeMiniIcon(); showFloatingBar() }
                        true
                    }
                    else -> false
                }
            }
            try { wm.addView(icon, params); miniIconView = icon } catch (_: Exception) {}
        }
    }

    private fun removeMiniIcon() {
        val view = miniIconView ?: return
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { miniIconView = null }
    }

    private fun pasteFromBox(textToPaste: String) {
        val target = findSelectableNode(rootInActiveWindow) ?: return
        if (!target.isEditable) {
            target.recycle()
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
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            target.recycle()
            return
        }
        val cm = clipboardManager
            ?: (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).also { clipboardManager = it }
        suppressNextClipSync = true
        lastSyncedClipHash = textToPaste.hashCode()
        lastObservedClipText = textToPaste
        cm.setPrimaryClip(ClipData.newPlainText("box_paste", textToPaste))
        target.performAction(AccessibilityNodeInfo.ACTION_PASTE, Bundle())
        target.recycle()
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
            historySectionView = null
            historyListContainer = null
            historyUndoRow = null
            historyUndoLabel = null
            historyUndoLine = null
            isBarFocusable = false
            isExpandedBox = false
        }
    }
}

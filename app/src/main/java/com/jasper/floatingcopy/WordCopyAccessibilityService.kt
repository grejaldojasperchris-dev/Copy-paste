package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class WordCopyAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null

    private var selectorOverlay: CustomBlueSelectorOverlay? = null
    private var floatingBarView: View? = null
    private var miniIconView: View? = null

    private var isSelectorActive = true
    private var isMinimized = false
    private var internalBuffer = ""
    private var selectedWord = ""
    private var lastFocusedEditable: AccessibilityNodeInfo? = null
    private var lastTouchX = 0
    private var lastTouchY = 0
    private var lastActivePackage = ""

    private var barParams: WindowManager.LayoutParams? = null
    private var miniParams: WindowManager.LayoutParams? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        attachSelectorOverlay()
        attachFloatingBar()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        event.packageName?.toString()?.let { pkg ->
            if (pkg.isNotBlank() && pkg != packageName && pkg != lastActivePackage) {
                lastActivePackage = pkg
                clearSelectionHighlight()
            }
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val source = event.source ?: return
                val rect = Rect()
                source.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    lastTouchX = rect.centerX()
                    lastTouchY = rect.centerY()
                }
                if (source.isEditable) {
                    recycleNode(lastFocusedEditable)
                    lastFocusedEditable = AccessibilityNodeInfo.obtain(source)
                }
                if (isSelectorActive && event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    selectWordFromNode(source, lastTouchX, lastTouchY)
                }
                recycleNode(source)
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                clearSelectionHighlight()
            }
        }
    }

    override fun onInterrupt() {
        clearSelectionHighlight()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        teardownAllViews()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownAllViews()
        super.onDestroy()
    }

    private fun attachSelectorOverlay() {
        val wm = windowManager ?: return
        if (selectorOverlay != null) return

        val overlay = CustomBlueSelectorOverlay(this) { newStart, newEnd ->
            adjustSelectionRange(newStart, newEnd)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        safeAddView(wm, overlay, params)
        selectorOverlay = overlay
        overlayParams = params
    }

    private fun setOverlayHandleDragging(dragging: Boolean) {
        val wm = windowManager ?: return
        val overlay = selectorOverlay ?: return
        val params = overlayParams ?: return

        params.flags = if (dragging) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        safeUpdateView(wm, overlay, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachFloatingBar() {
        val wm = windowManager ?: return
        if (floatingBarView != null) return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E612151C"))
                cornerRadius = 36f
                setStroke(2, Color.parseColor("#332196F3"))
            }
        }

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusLabel = TextView(this).apply {
            text = "BLUE:ON"
            setTextColor(Color.parseColor("#64B5F6"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(10, 0, 12, 0)
        }

        val btnMode = makePillButton("Mode") {
            isSelectorActive = !isSelectorActive
            statusLabel.text = if (isSelectorActive) "BLUE:ON" else "BLUE:OFF"
            if (!isSelectorActive) clearSelectionHighlight()
            toast(if (isSelectorActive) "Custom blue selector ON" else "Custom blue selector OFF")
        }

        val btnGrab = makePillButton("Grab") {
            val root = rootInActiveWindow
            if (root != null) {
                selectWordFromNode(root, lastTouchX, lastTouchY)
                recycleNode(root)
            }
            if (selectedWord.isNotBlank()) {
                internalBuffer = selectedWord
                toast("Buffered: $selectedWord")
            } else {
                toast("No word under selector")
            }
        }

        val btnPaste = makePillButton("Paste") {
            pasteInternalBuffer()
        }

        val btnClear = makePillButton("Clear") {
            internalBuffer = ""
            selectedWord = ""
            clearSelectionHighlight()
            toast("Buffer cleared")
        }

        val btnSearch = makePillButton("Find") {
            val target = if (selectedWord.isNotBlank()) selectedWord else internalBuffer
            if (target.isNotBlank()) {
                internalBuffer = target
                toast("Selected for search: $target")
            } else {
                toast("Nothing selected")
            }
        }

        val btnMin = makePillButton("_") {
            toggleMinimize(true)
        }

        val btnClose = makePillButton("X") {
            clearSelectionHighlight()
            toggleMinimize(true)
        }

        row.addView(statusLabel)
        row.addView(btnMode)
        row.addView(btnGrab)
        row.addView(btnPaste)
        row.addView(btnClear)
        row.addView(btnSearch)
        row.addView(btnMin)
        row.addView(btnClose)
        scroll.addView(row)
        container.addView(scroll)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        attachDragListener(container, params)
        safeAddView(wm, container, params)
        floatingBarView = container
        barParams = params
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun toggleMinimize(minimize: Boolean) {
        val wm = windowManager ?: return
        isMinimized = minimize

        if (minimize) {
            floatingBarView?.visibility = View.GONE
            if (miniIconView == null) {
                val pill = Button(this).apply {
                    text = "AI"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#D92196F3"))
                    }
                }
                val params = WindowManager.LayoutParams(
                    128,
                    128,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 24
                    y = 220
                }
                attachDragListener(pill, params) {
                    toggleMinimize(false)
                }
                safeAddView(wm, pill, params)
                miniIconView = pill
                miniParams = params
            } else {
                miniIconView?.visibility = View.VISIBLE
            }
        } else {
            miniIconView?.visibility = View.GONE
            floatingBarView?.visibility = View.VISIBLE
        }
    }

    private fun makePillButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(18, 10, 18, 10)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#26FFFFFF"))
                cornerRadius = 24f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = 8
            }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(
        view: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null
    ) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { _, event ->
            val wm = windowManager ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).toInt()
                    val dy = (event.rawY - startRawY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                    }
                    params.x = max(0, startX + dx)
                    params.y = max(0, startY + dy)
                    safeUpdateView(wm, view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && onTap != null) {
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun selectWordFromNode(node: AccessibilityNodeInfo, x: Int, y: Int) {
        val hitBounds = mutableListOf<Rect>()
        val rawText = findNodeTextAt(node, x, y, hitBounds)
        if (rawText.isBlank() || hitBounds.isEmpty()) return

        val tokens = rawText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return

        val chosen = tokens.first()
        selectedWord = chosen
        internalBuffer = chosen
        selectorOverlay?.setSelection(
            text = chosen,
            boxes = hitBounds,
            onDragStateChange = { dragging -> mainHandler.post { setOverlayHandleDragging(dragging) } }
        )
    }

    private fun adjustSelectionRange(startDelta: Int, endDelta: Int) {
        val root = rootInActiveWindow ?: return
        val hitBounds = mutableListOf<Rect>()
        val rawText = findNodeTextAt(root, lastTouchX, lastTouchY, hitBounds)
        recycleNode(root)
        if (rawText.isBlank() || hitBounds.isEmpty()) return

        val tokens = rawText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return

        val currentIdx = max(0, tokens.indexOf(selectedWord))
        val newStart = max(0, min(tokens.lastIndex, currentIdx + startDelta))
        val newEnd = max(newStart, min(tokens.lastIndex, currentIdx + endDelta))
        val combined = tokens.subList(newStart, newEnd + 1).joinToString(" ")

        selectedWord = combined
        internalBuffer = combined
        selectorOverlay?.updateLabel(combined)
    }

    private fun findNodeTextAt(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        outBounds: MutableList<Rect>
    ): String {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.contains(x, y)) return ""

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeTextAt(child, x, y, outBounds)
            recycleNode(child)
            if (match.isNotBlank()) return match
        }

        val text = node.text?.toString().orEmpty()
        if (text.isNotBlank()) {
            outBounds.add(Rect(rect))
            return text
        }
        return ""
    }

    private fun pasteInternalBuffer() {
        if (internalBuffer.isBlank()) {
            toast("Buffer is empty")
            return
        }
        val target = findEditableNode(lastFocusedEditable) ?: findEditableNode(rootInActiveWindow)
        if (target == null) {
            toast("Focus an input box first")
            return
        }
        val existing = target.text?.toString().orEmpty()
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                if (existing.isBlank()) internalBuffer else "$existing$internalBuffer"
            )
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (target !== lastFocusedEditable) recycleNode(target)
        toast(if (ok) "Pasted from buffer" else "Could not paste into field")
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        node ?: return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableNode(child)
            if (found != null) {
                if (found !== child) recycleNode(child)
                return found
            }
            recycleNode(child)
        }
        return if (node.isEditable) node else null
    }

    private fun clearSelectionHighlight() {
        setOverlayHandleDragging(false)
        selectorOverlay?.clearSelection()
    }

    private fun teardownAllViews() {
        mainHandler.removeCallbacksAndMessages(null)
        val wm = windowManager ?: return
        listOf(selectorOverlay, floatingBarView, miniIconView).forEach { view ->
            if (view != null) {
                try {
                    wm.removeViewImmediate(view)
                } catch (_: Throwable) {
                    try {
                        wm.removeView(view)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        selectorOverlay = null
        floatingBarView = null
        miniIconView = null
        recycleNode(lastFocusedEditable)
        lastFocusedEditable = null
    }

    private fun safeAddView(wm: WindowManager, view: View, params: WindowManager.LayoutParams) {
        try {
            wm.addView(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun safeUpdateView(wm: WindowManager, view: View, params: WindowManager.LayoutParams) {
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun recycleNode(node: AccessibilityNodeInfo?) {
        try {
            @Suppress("DEPRECATION")
            node?.recycle()
        } catch (_: Throwable) {
        }
    }

    private fun toast(msg: String) {
        mainHandler.post {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }
}

class CustomBlueSelectorOverlay(
    context: Context,
    private val onRangeAdjust: (startDelta: Int, endDelta: Int) -> Unit
) : View(context) {

    private val boxes = mutableListOf<Rect>()
    private var label = ""
    private var onDragStateChange: ((Boolean) -> Unit)? = null
    private var draggingStart = false
    private var draggingEnd = false
    private var lastRawX = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4D2196F3")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2196F3")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1976D2")
        style = Paint.Style.FILL
    }

    fun setSelection(text: String, boxes: List<Rect>, onDragStateChange: (Boolean) -> Unit) {
        this.label = text
        this.onDragStateChange = onDragStateChange
        this.boxes.clear()
        this.boxes.addAll(boxes)
        visibility = if (this.boxes.isEmpty()) GONE else VISIBLE
        invalidate()
    }

    fun updateLabel(text: String) {
        label = text
        invalidate()
    }

    fun clearSelection() {
        label = """
        boxes.clear()
        draggingStart = false
        draggingEnd = false
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (rect in boxes) {
            canvas.drawRect(rect, fillPaint)
            canvas.drawRect(rect, borderPaint)
            canvas.drawCircle(rect.left.toFloat(), rect.top.toFloat(), 16f, handlePaint)
            canvas.drawCircle(rect.right.toFloat(), rect.bottom.toFloat(), 16f, handlePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val first = boxes.firstOrNull() ?: return false
        val last = boxes.lastOrNull() ?: return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastRawX = event.rawX
                draggingStart = hypotDist(event.rawX, event.rawY, first.left.toFloat(), first.top.toFloat()) <= 48f
                draggingEnd = !draggingStart &&
                    hypotDist(event.rawX, event.rawY, last.right.toFloat(), last.bottom.toFloat()) <= 48f
                if (!draggingStart && !draggingEnd) {
                    onDragStateChange?.invoke(false)
                    return false
                }
                onDragStateChange?.invoke(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastRawX
                if (abs(dx) > 60f) {
                    val step = if (dx > 0) 1 else -1
                    if (draggingStart) onRangeAdjust(step, 0)
                    if (draggingEnd) onRangeAdjust(0, step)
                    lastRawX = event.rawX
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingStart = false
                draggingEnd = false
                onDragStateChange?.invoke(false)
                return true
            }
        }
        return false
    }

    private fun hypotDist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

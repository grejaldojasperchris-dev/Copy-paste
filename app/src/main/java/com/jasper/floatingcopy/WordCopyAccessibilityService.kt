package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

class WordCopyAccessibilityService : AccessibilityService() {

    companion object {
        const val ACTION_SHOW_BAR = "com.jasper.floatingcopy.ACTION_SHOW_BAR"
        private const val CHUNK_LINES = 1_000

        @Volatile var isRunning: Boolean = false
            private set

        @Volatile private var instance: WordCopyAccessibilityService? = null

        fun requestShowBar() {
            instance?.showFloatingBar()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null

    private var floatingBarView: View? = null
    private var barTextBox: EditText? = null

    private var selectionGuiView: View? = null
    private var lastSelectedText: String = ""
    private var lastEventText: String = ""

    private var pendingChunks: ArrayDeque<String> = ArrayDeque()
    private var isPasting = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW_BAR) showFloatingBar()
        return START_STICKY
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            val eventSlice = event.text?.joinToString(" ")?.trim().orEmpty()
            val nodeSlice = extractSelectedText(rootInActiveWindow).orEmpty().trim()
            val picked = when {
                nodeSlice.isNotEmpty() -> nodeSlice
                eventSlice.isNotEmpty() && eventSlice != lastEventText -> eventSlice
                else -> ""
            }
            if (picked.isNotEmpty()) {
                lastEventText = eventSlice
                lastSelectedText = picked
                showSelectionCopyGui()
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        isRunning = false
        instance = null
        isPasting = false
        pendingChunks.clear()
        handler.removeCallbacksAndMessages(null)
        removeSelectionCopyGui()
        removeFloatingBar()
        super.onDestroy()
    }

    private fun extractSelectedText(node: AccessibilityNodeInfo?): String? {
        node ?: return null
        val start = node.textSelectionStart
        val end = node.textSelectionEnd
        val text = node.text?.toString()
        if (!text.isNullOrEmpty() && start >= 0 && end > start && end <= text.length) {
            val slice = text.substring(start, end)
            node.recycle()
            return slice
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = extractSelectedText(child)
            if (found != null) {
                child.recycle()
                return found
            }
            child.recycle()
        }
        return null
    }

    private fun showSelectionCopyGui() {
        handler.post {
            val wm = windowManager ?: return@post
            removeSelectionCopyGui()

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 24
                y = 240
            }

            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.parseColor("#F01E2430"))
                setPadding(12, 8, 12, 8)
            }

            val btnCopy = Button(this).apply {
                text = "COPY"
                textSize = 11f
                setOnClickListener {
                    val freshSelection = extractSelectedText(rootInActiveWindow).orEmpty()
                    val textToSave = when {
                        freshSelection.isNotBlank() -> freshSelection
                        lastSelectedText.isNotBlank() -> lastSelectedText
                        else -> readClipboardText()
                    }

                    lastSelectedText = ""

                    if (textToSave.isNotEmpty()) {
                        showFloatingBar()
                        barTextBox?.setText(textToSave)
                        Toast.makeText(
                            this@WordCopyAccessibilityService,
                            "Put in box (${textToSave.lines().size} lines).",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(this@WordCopyAccessibilityService, "Nothing selected.", Toast.LENGTH_SHORT).show()
                    }
                    removeSelectionCopyGui()
                }
            }

            val btnClose = Button(this).apply {
                text = "X"
                textSize = 11f
                setOnClickListener {
                    lastSelectedText = ""
                    removeSelectionCopyGui()
                }
            }

            box.addView(btnCopy)
            box.addView(btnClose)

            try {
                wm.addView(box, params)
                selectionGuiView = box
                handler.removeCallbacks(hideSelectionRunnable)
                handler.postDelayed(hideSelectionRunnable, 5000L)
            } catch (_: Exception) {
            }
        }
    }

    private val hideSelectionRunnable = Runnable { removeSelectionCopyGui() }

    private fun removeSelectionCopyGui() {
        val view = selectionGuiView ?: return
        handler.removeCallbacks(hideSelectionRunnable)
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { selectionGuiView = null }
    }

    fun showFloatingBar() {
        handler.post {
            if (floatingBarView != null) return@post

            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 360
            }

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#EE141820"))
                setPadding(16, 12, 16, 12)
            }

            val input = EditText(this).apply {
                hint = "Text from COPY or LOAD appears here..."
                setTextColor(Color.WHITE)
                setHintTextColor(Color.LTGRAY)
                textSize = 12f
                minLines = 2
                maxLines = 5
                setBackgroundColor(Color.parseColor("#262D3B"))
                setPadding(12, 8, 12, 8)
            }
            barTextBox = input

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val btnLoad = Button(this).apply {
                text = "LOAD"
                textSize = 11f
                setOnClickListener {
                    val clip = readClipboardText()
                    if (clip.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Clipboard is empty.", Toast.LENGTH_SHORT).show()
                    } else {
                        input.setText(clip)
                        Toast.makeText(
                            this@WordCopyAccessibilityService,
                            "Loaded clipboard (${clip.lines().size} lines).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }

            val btnPaste = Button(this).apply {
                text = "PASTE"
                textSize = 11f
                setOnClickListener {
                    val text = input.text?.toString().orEmpty()
                    if (text.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Box is empty.", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    startPasteFromBox(text)
                }
            }

            val btnClear = Button(this).apply {
                text = "CLR"
                textSize = 11f
                setOnClickListener {
                    input.setText("")
                    lastSelectedText = ""
                    Toast.makeText(this@WordCopyAccessibilityService, "Cleared.", Toast.LENGTH_SHORT).show()
                }
            }

            val btnHide = Button(this).apply {
                text = "X"
                textSize = 11f
                setOnClickListener { removeFloatingBar() }
            }

            row.addView(btnLoad)
            row.addView(btnPaste)
            row.addView(btnClear)
            row.addView(btnHide)

            container.addView(input)
            container.addView(row)

            var initialY = 0
            var touchY = 0f
            row.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialY = params.y
                        touchY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.y = (initialY + (event.rawY - touchY).toInt()).coerceAtLeast(0)
                        wm.updateViewLayout(container, params)
                        true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(container, params)
                floatingBarView = container
            } catch (e: Exception) {
                Toast.makeText(this, "Overlay failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readClipboardText(): String {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
    }

    private fun startPasteFromBox(text: String) {
        if (isPasting) return
        val allLines = text.split("\n")
        pendingChunks.clear()
        var i = 0
        while (i < allLines.size) {
            val end = (i + CHUNK_LINES).coerceAtMost(allLines.size)
            pendingChunks.addLast(allLines.subList(i, end).joinToString("\n"))
            i = end
        }
        isPasting = true
        pasteNextPendingChunk()
    }

    private fun pasteNextPendingChunk() {
        val chunk = pendingChunks.removeFirstOrNull()
        if (chunk == null) {
            isPasting = false
            Toast.makeText(this, "Pasted box text.", Toast.LENGTH_SHORT).show()
            return
        }

        val target = findFocusedEditableNode(rootInActiveWindow)
        if (target == null) {
            pendingChunks.clear()
            isPasting = false
            Toast.makeText(this, "Tap inside a text box first.", Toast.LENGTH_SHORT).show()
            return
        }

        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("paste", chunk))
        target.performAction(AccessibilityNodeInfo.ACTION_PASTE, Bundle())
        target.recycle()

        if (pendingChunks.isNotEmpty()) {
            handler.postDelayed({ pasteNextPendingChunk() }, 180L)
        } else {
            isPasting = false
            Toast.makeText(this, "Pasted box text.", Toast.LENGTH_SHORT).show()
        }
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
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally {
            floatingBarView = null
            barTextBox = null
        }
    }
}

package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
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
    private var currentSelectionText: String = ""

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
            val selected = extractSelectedText(rootInActiveWindow)
            if (!selected.isNullOrEmpty()) {
                currentSelectionText = selected
                showSelectionCopyGui()
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        isRunning = false
        instance = null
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
                    // Read live selection first; never touch Android's real clipboard
                    val liveSlice = extractSelectedText(rootInActiveWindow).orEmpty()
                    val picked = if (liveSlice.isNotEmpty()) liveSlice else currentSelectionText
                    currentSelectionText = ""

                    if (picked.isNotEmpty()) {
                        showFloatingBar()
                        barTextBox?.setText(picked)
                        Toast.makeText(
                            this@WordCopyAccessibilityService,
                            "Saved (${picked.length} chars).",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            this@WordCopyAccessibilityService,
                            "No selected text found.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    removeSelectionCopyGui()
                }
            }

            val btnClose = Button(this).apply {
                text = "X"
                textSize = 11f
                setOnClickListener {
                    currentSelectionText = ""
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
                hint = "Selected text appears here..."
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

            val btnPaste = Button(this).apply {
                text = "PASTE"
                textSize = 11f
                setOnClickListener {
                    val textToPaste = input.text?.toString().orEmpty()
                    if (textToPaste.isEmpty()) {
                        Toast.makeText(this@WordCopyAccessibilityService, "Box is empty.", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    injectTextIntoFocusedBox(textToPaste)
                }
            }

            val btnClear = Button(this).apply {
                text = "CLR"
                textSize = 11f
                setOnClickListener {
                    input.setText("")
                    currentSelectionText = ""
                    Toast.makeText(this@WordCopyAccessibilityService, "Cleared.", Toast.LENGTH_SHORT).show()
                }
            }

            val btnHide = Button(this).apply {
                text = "X"
                textSize = 11f
                setOnClickListener { removeFloatingBar() }
            }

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

    private fun injectTextIntoFocusedBox(newText: String) {
        val target = findFocusedEditableNode(rootInActiveWindow)
        if (target == null) {
            Toast.makeText(this, "Tap inside a text box first.", Toast.LENGTH_SHORT).show()
            return
        }

        // Insert directly via ACTION_SET_TEXT — zero ClipboardManager involvement
        val existing = target.text?.toString().orEmpty()
        val combined = if (existing.isEmpty() || existing == target.hintText?.toString()) {
            newText
        } else {
            val start = target.textSelectionStart.coerceIn(0, existing.length)
            val end = target.textSelectionEnd.coerceIn(start, existing.length)
            existing.substring(0, start) + newText + existing.substring(end)
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        target.recycle()

        Toast.makeText(
            this,
            if (ok) "Pasted from box." else "App blocked direct paste.",
            Toast.LENGTH_SHORT
        ).show()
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

package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object CopyBufferStore {
    const val FREE_LINE_LIMIT = 10_000
    const val CHUNK_LINE_SIZE = 500

    private const val PREFS_NAME = "floating_copy_prefs"
    private const val KEY_PRO_UNLOCKED = "pro_unlocked"
    private val VALID_KEYS = setOf("PRO-2026-JASPER", "UNLIMITED-345")

    private var lines: List<String> = emptyList()
    private var chunkIndex: Int = 0

    fun isProUnlocked(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PRO_UNLOCKED, false)

    fun unlockPro(context: Context, key: String): Boolean {
        if (key !in VALID_KEYS) return false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PRO_UNLOCKED, true).apply()
        return true
    }

    fun storeFromClipboard(context: Context): Pair<Int, Boolean> {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val raw = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (raw.isEmpty()) {
            lines = emptyList()
            chunkIndex = 0
            return 0 to false
        }
        val splitLines = raw.split("\n")
        val capped = if (!isProUnlocked(context) && splitLines.size > FREE_LINE_LIMIT) {
            lines = splitLines.take(FREE_LINE_LIMIT)
            chunkIndex = 0
            true
        } else {
            lines = splitLines
            chunkIndex = 0
            false
        }
        return lines.size to capped
    }

    fun lineCount(): Int = lines.size

    fun remainingChunks(): Int {
        if (lines.isEmpty()) return 0
        val remaining = (lines.size - chunkIndex).coerceAtLeast(0)
        return (remaining + CHUNK_LINE_SIZE - 1) / CHUNK_LINE_SIZE
    }

    fun nextChunk(): String? {
        if (chunkIndex >= lines.size) return null
        val end = (chunkIndex + CHUNK_LINE_SIZE).coerceAtMost(lines.size)
        val chunk = lines.subList(chunkIndex, end).joinToString("\n")
        chunkIndex = end
        return chunk
    }

    fun resetChunks() {
        chunkIndex = 0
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
    private var floatingBarView: View? = null
    private var statusLabel: TextView? = null
    private var isPastingChunks = false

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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        isRunning = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        removeFloatingBar()
        super.onDestroy()
    }

    fun showFloatingBar() {
        handler.post {
            if (floatingBarView != null) {
                updateBarStatus()
                return@post
            }

            val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }
            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 24
                y = 180
            }

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.parseColor("#E6141820"))
                setPadding(16, 10, 16, 10)
            }

            val tv = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(0, 0, 12, 0)
            }
            statusLabel = tv

            val btnCapture = Button(this).apply {
                text = "LOAD"
                textSize = 11f
                setOnClickListener {
                    val (count, capped) = CopyBufferStore.storeFromClipboard(this@WordCopyAccessibilityService)
                    val msg = if (capped) "Loaded ${CopyBufferStore.FREE_LINE_LIMIT} lines (Free cap hit)" else "Loaded $count lines"
                    Toast.makeText(this@WordCopyAccessibilityService, msg, Toast.LENGTH_SHORT).show()
                    updateBarStatus()
                }
            }

            val btnPaste = Button(this).apply {
                text = "PASTE 500"
                textSize = 11f
                setOnClickListener { startChunkedPaste() }
            }

            val btnHide = Button(this).apply {
                text = "X"
                textSize = 11f
                setOnClickListener { removeFloatingBar() }
            }

            container.addView(tv)
            container.addView(btnCapture)
            container.addView(btnPaste)
            container.addView(btnHide)

            var initialX = 0
            var initialY = 0
            var touchX = 0f
            var touchY = 0f
            container.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = layoutParams.x; initialY = layoutParams.y
                        touchX = event.rawX; touchY = event.rawY; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        layoutParams.x = initialX + (event.rawX - touchX).toInt()
                        layoutParams.y = initialY + (event.rawY - touchY).toInt()
                        wm.updateViewLayout(container, layoutParams); true
                    }
                    else -> false
                }
            }

            try {
                wm.addView(container, layoutParams)
                floatingBarView = container
                updateBarStatus()
            } catch (e: Exception) {
                Toast.makeText(this, "Overlay failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun removeFloatingBar() {
        val view = floatingBarView ?: return
        try { windowManager?.removeView(view) } catch (_: Exception) {}
        finally { floatingBarView = null; statusLabel = null }
    }

    private fun updateBarStatus() {
        statusLabel?.text = "L:${CopyBufferStore.lineCount()} | C:${CopyBufferStore.remainingChunks()}"
    }

    private fun startChunkedPaste() {
        if (isPastingChunks) return
        if (CopyBufferStore.remainingChunks() == 0) {
            Toast.makeText(this, "No buffered chunks left. Tap LOAD.", Toast.LENGTH_SHORT).show()
            return
        }
        isPastingChunks = true
        pasteNextChunkStep()
    }

    private fun pasteNextChunkStep() {
        val chunk = CopyBufferStore.nextChunk() ?: run {
            isPastingChunks = false; updateBarStatus()
            Toast.makeText(this, "Chunked paste complete.", Toast.LENGTH_SHORT).show()
            return
        }
        val target = findFocusedEditableNode(rootInActiveWindow) ?: run {
            CopyBufferStore.resetChunks(); isPastingChunks = false
            Toast.makeText(this, "Focus a text box first.", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("chunk", chunk))
        target.performAction(AccessibilityNodeInfo.ACTION_PASTE, Bundle())
        target.recycle()
        updateBarStatus()
        if (CopyBufferStore.remainingChunks() > 0) handler.postDelayed({ pasteNextChunkStep() }, 180L)
        else isPastingChunks = false
    }

    private fun findFocusedEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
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
}

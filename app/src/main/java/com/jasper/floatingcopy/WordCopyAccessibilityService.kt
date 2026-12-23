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

package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File

class WordCopyAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var popupView: View? = null
    private var lastFocusedNode: AccessibilityNodeInfo? = null
    private var chunkOffset = 0

    private val freeLineLimit = 10_000
    private val pasteChunkLines = 500
    private val prefsName = "floating_copy_prefs"
    private val keyPro = "is_pro_unlocked"

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        event.source?.let { source ->
            if (source.isEditable) lastFocusedNode = source
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
        ) {
            val grabbed = event.source?.text?.toString()
                ?: event.text.joinToString("\n").trim()

            if (grabbed.isNotBlank()) {
                showFloatingPopup(grabbed)
            }
        }
    }

    private fun isPro(): Boolean {
        return getSharedPreferences(prefsName, Context.MODE_PRIVATE).getBoolean(keyPro, false)
    }

    private fun bufferFile(): File = File(filesDir, "copied_buffer.txt")

    private fun showFloatingPopup(rawText: String) {
        removePopup()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xEE181818.toInt())
        }

        val copyBtn = Button(this).apply {
            text = "Copy"
            setOnClickListener {
                val lines = rawText.lines()
                val finalLines = if (!isPro() && lines.size > freeLineLimit) {
                    Toast.makeText(
                        this@WordCopyAccessibilityService,
                        "Free limit: 10,000 lines. Upgrade to Pro for unlimited.",
                        Toast.LENGTH_LONG
                    ).show()
                    lines.take(freeLineLimit)
                } else {
                    lines
                }

                bufferFile().writeText(finalLines.joinToString("\n"))
                chunkOffset = 0

                val firstChunk = finalLines.take(pasteChunkLines).joinToString("\n")
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FloatingCopy", firstChunk))

                Toast.makeText(
                    this@WordCopyAccessibilityService,
                    "Saved ${finalLines.size} lines (${if (isPro()) "PRO" else "FREE"})",
                    Toast.LENGTH_SHORT
                ).show()
                removePopup()
            }
        }

        val pasteBtn = Button(this).apply {
            text = "Paste Next"
            setOnClickListener {
                val file = bufferFile()
                if (!file.exists()) {
                    Toast.makeText(this@WordCopyAccessibilityService, "Nothing copied yet", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val allLines = file.readLines()
                if (chunkOffset >= allLines.size) {
                    chunkOffset = 0
                }
                val nextChunk = allLines.drop(chunkOffset).take(pasteChunkLines).joinToString("\n")
                chunkOffset += pasteChunkLines

                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FloatingCopyChunk", nextChunk))
                lastFocusedNode?.performAction(AccessibilityNodeInfo.ACTION_PASTE)

                Toast.makeText(
                    this@WordCopyAccessibilityService,
                    "Pasted lines ${chunkOffset - pasteChunkLines + 1}..${minOf(chunkOffset, allLines.size)} / ${allLines.size}",
                    Toast.LENGTH_SHORT
                ).show()
                removePopup()
            }
        }

        val closeBtn = Button(this).apply {
            text = "X"
            setOnClickListener { removePopup() }
        }

        container.addView(copyBtn)
        container.addView(pasteBtn)
        container.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        popupView = container
        windowManager?.addView(popupView, params)
    }

    private fun removePopup() {
        popupView?.let {
            windowManager?.removeView(it)
            popupView = null
        }
    }

    override fun onInterrupt() {
        removePopup()
    }
}

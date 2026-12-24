package com.jasper.floatingcopy

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.io.File

object PinStorage {
    const val PREFS_NAME = "floatingcopy_pins"
    private const val KEY_PINS = "pins_json"
    const val SYNC_PREFS = "floatingcopy_prefs"
    private const val KEY_SYNC_KEY = "sync_key"
    private const val DEFAULT_SYNC_KEY = "floatingcopy_default_key"

    fun getSyncKey(context: Context): String {
        val prefs = context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SYNC_KEY, DEFAULT_SYNC_KEY).orEmpty().ifBlank { DEFAULT_SYNC_KEY }
    }

    fun setSyncKey(context: Context, key: String) {
        val clean = key.trim().ifBlank { DEFAULT_SYNC_KEY }
        context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SYNC_KEY, clean)
            .apply()
    }

    private fun sharedPinFile(): File {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(docs, "FloatingCopy")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "pinned_words.json")
    }

    fun loadPins(context: Context): MutableList<String> {
        val out = mutableListOf<String>()
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_PINS, "[]") ?: "[]"
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotBlank() && !out.contains(item)) out.add(item)
            }
            if (out.isNotEmpty()) return out
        } catch (_: Exception) {
        }
        try {
            val file = sharedPinFile()
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "")
                    if (item.isNotBlank() && !out.contains(item)) out.add(item)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun savePins(context: Context, pins: List<String>, syncCloud: Boolean = true) {
        val cleanList = pins.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val arr = JSONArray()
        cleanList.forEach { arr.put(it) }
        val encoded = arr.toString()

        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PINS, encoded)
                .apply()
        } catch (_: Exception) {
        }

        try {
            val file = sharedPinFile()
            file.writeText(encoded)
        } catch (_: Exception) {
        }

        if (syncCloud) {
            val syncKey = getSyncKey(context)
            Thread {
                try {
                    PinCloudSync.savePins(syncKey, cleanList)
                } catch (_: Exception) {
                }
            }.start()
        }
    }

    fun addPin(context: Context, text: String): MutableList<String> {
        val clean = text.trim()
        val pins = loadPins(context)
        if (clean.isNotEmpty()) {
            pins.remove(clean)
            pins.add(0, clean)
            if (pins.size > 50) pins.subList(50, pins.size).clear()
            savePins(context, pins, syncCloud = true)
        }
        return pins
    }

    fun fetchAndMergeFromCloud(context: Context, onComplete: (List<String>) -> Unit) {
        val syncKey = getSyncKey(context)
        Thread {
            val merged = try {
                val remote = PinCloudSync.fetchPins(syncKey)
                val local = loadPins(context)
                val combined = LinkedHashSet<String>()
                combined.addAll(remote)
                combined.addAll(local)
                val list = combined.toList()
                if (remote.isNotEmpty()) {
                    savePins(context, list, syncCloud = false)
                }
                list
            } catch (_: Exception) {
                loadPins(context)
            }
            Handler(Looper.getMainLooper()).post { onComplete(merged) }
        }.start()
    }
}

class MainActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private lateinit var pinsContainer: LinearLayout
    private var undoBanner: LinearLayout? = null
    private var undoProgress: ProgressBar? = null
    private var undoTimerLabel: TextView? = null

    private var pendingDeletedPin: String? = null
    private var pendingDeletedIndex: Int = 0
    private var undoRemainingMs: Long = 0L
    private val undoTotalMs: Long = 20_000L

    private val undoTickRunnable = object : Runnable {
        override fun run() {
            pendingDeletedPin ?: return
            undoRemainingMs -= 100L
            if (undoRemainingMs <= 0L) {
                clearUndoBanner()
                return
            }
            val pct = ((undoRemainingMs.toFloat() / undoTotalMs.toFloat()) * 1000f).toInt().coerceIn(0, 1000)
            undoProgress?.progress = pct
            val secs = (undoRemainingMs / 1000L) + 1L
            undoTimerLabel?.text = "Undo delete (${secs}s)"
            uiHandler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1120"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(root)
        setContentView(scroll)

        val title = TextView(this).apply {
            text = "FloatingCopy"
            textSize = 22f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(title)

        val btnOverlay = makeBtn("1. ALLOW OVERLAY PERMISSION", "#1E293B")
        btnOverlay.setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        root.addView(btnOverlay)

        val btnA11y = makeBtn("2. OPEN ACCESSIBILITY SETTINGS", "#1E293B")
        btnA11y.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(btnA11y)

        val btnShowBar = makeBtn("3. SHOW FLOATING BAR NOW", "#2563EB")
        btnShowBar.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Allow Overlay permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val enabledInSystem = isAccessibilityEnabledForApp()
            if (!enabledInSystem && !WordCopyAccessibilityService.isRunning) {
                Toast.makeText(this, "Turn on Accessibility first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            launchFloatingBarWithText(null)
            Toast.makeText(this, "Requesting floating bar...", Toast.LENGTH_SHORT).show()
        }
        root.addView(btnShowBar)

        val btnClearApp = makeBtn("CLEAR (RESET APP, KEEP PINS)", "#7F1D1D")
        btnClearApp.setOnClickListener {
            clearAppDataKeepingPins()
        }
        root.addView(btnClearApp)

        val pinLabel = TextView(this).apply {
            text = "Pinned Words (Local + Cloud Sync)"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(14), 0, dp(6))
        }
        root.addView(pinLabel)

        // Full-width Pin box with PIN button only shown at bottom inside the box when typing
        val pinBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#1E293B", "#475569", 12)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val manualPinInput = EditText(this).apply {
            hint = "Add a word or note to pin..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = null
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(4), dp(2), dp(4), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val btnAddPin = makeBtn("PIN", "#0F766E").apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            setOnClickListener {
                val txt = manualPinInput.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Type something to pin", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val updated = PinStorage.addPin(this@MainActivity, txt)
                manualPinInput.setText("")
                visibility = View.GONE
                renderPins()
                val syncKey = PinStorage.getSyncKey(this@MainActivity)
                Thread {
                    val ok = PinCloudSync.savePins(syncKey, updated)
                    uiHandler.post {
                        if (!ok && PinCloudSync.lastError.isNotBlank()) {
                            Toast.makeText(
                                this@MainActivity,
                                "Saved local, cloud failed: ${PinCloudSync.lastError}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }

        manualPinInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                btnAddPin.visibility = if (!s.isNullOrBlank()) View.VISIBLE else View.GONE
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        pinBox.addView(manualPinInput)
        pinBox.addView(btnAddPin)
        root.addView(pinBox)

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#172554", "#38BDF8", 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        val bannerTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lbl = TextView(this).apply {
            text = "Undo delete (20s)"
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        undoTimerLabel = lbl
        val btnUndo = makeBtn("UNDO", "#2563EB").apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                val restored = pendingDeletedPin ?: return@setOnClickListener
                val pins = PinStorage.loadPins(this@MainActivity)
                val idx = pendingDeletedIndex.coerceIn(0, pins.size)
                pins.add(idx, restored)
                PinStorage.savePins(this@MainActivity, pins)
                clearUndoBanner()
                renderPins()
                Toast.makeText(this@MainActivity, "Restored pinned word", Toast.LENGTH_SHORT).show()
            }
        }
        bannerTop.addView(lbl)
        bannerTop.addView(btnUndo)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                topMargin = dp(8)
            }
        }
        undoProgress = progress
        banner.addView(bannerTop)
        banner.addView(progress)
        undoBanner = banner
        root.addView(banner)

        pinsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#0F172A", "#334155", 14)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            minimumHeight = dp(240)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        root.addView(pinsContainer)

        renderPins()
        PinStorage.fetchAndMergeFromCloud(this) {
            renderPins()
        }
    }

    override fun onResume() {
        super.onResume()
        renderPins()
        PinStorage.fetchAndMergeFromCloud(this) {
            renderPins()
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(undoTickRunnable)
        super.onDestroy()
    }

    private fun clearAppDataKeepingPins() {
        try {
            // Backup pins & sync key first
            val savedPins = PinStorage.loadPins(this)
            val savedSyncKey = PinStorage.getSyncKey(this)

            // Clear undo state
            clearUndoBanner()

            // Clear cache directories
            try { cacheDir?.deleteRecursively() } catch (_: Exception) {}
            try { externalCacheDir?.deleteRecursively() } catch (_: Exception) {}

            // Clear all other SharedPreferences files except pins & sync key
            val prefsDir = File(applicationInfo.dataDir, "shared_prefs")
            if (prefsDir.exists() && prefsDir.isDirectory) {
                prefsDir.listFiles()?.forEach { file ->
                    val name = file.nameWithoutExtension
                    if (name != PinStorage.PREFS_NAME && name != PinStorage.SYNC_PREFS) {
                        getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().apply()
                    }
                }
            }

            // Ensure pins & sync key stay intact
            PinStorage.setSyncKey(this, savedSyncKey)
            PinStorage.savePins(this, savedPins, syncCloud = false)

            // Clear active clipboard
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("", ""))
            } catch (_: Exception) {}

            Toast.makeText(this, "App cleared & reset. Pinned words kept!", Toast.LENGTH_SHORT).show()

            // Restart MainActivity cleanly
            val restart = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            startActivity(restart)
        } catch (e: Exception) {
            Toast.makeText(this, "Clear error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchFloatingBarWithText(textToPaste: String?) {
        if (textToPaste != null) {
            WordCopyAccessibilityService.requestShowBarWithText(textToPaste)
        } else {
            WordCopyAccessibilityService.requestShowBar()
        }
        val svcIntent = Intent(this, WordCopyAccessibilityService::class.java).apply {
            action = WordCopyAccessibilityService.ACTION_SHOW_BAR
            if (textToPaste != null) {
                putExtra(WordCopyAccessibilityService.EXTRA_PASTE_TEXT, textToPaste)
            }
        }
        try {
            startService(svcIntent)
        } catch (_: Exception) {
        }
    }

    private fun copyPinToClipboardAndGui(word: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("pinned_word", word))

        if (Settings.canDrawOverlays(this)) {
            launchFloatingBarWithText(word)
            Toast.makeText(this, "Copied to clipboard & pasted in GUI", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Copied to clipboard (allow overlay for GUI)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isAccessibilityEnabledForApp(): Boolean {
        // 1. Check AccessibilityManager
        try {
            val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            if (enabled.any { it.resolveInfo?.serviceInfo?.packageName == packageName }) {
                return true
            }
        } catch (_: Exception) {
        }
        // 2. Fallback check in Settings.Secure (prevents false "Turn on Accessibility" glitch)
        try {
            val a11yEnabled = Settings.Secure.getInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            if (a11yEnabled == 1) {
                val services = Settings.Secure.getString(
                    contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                if (services.contains(packageName, ignoreCase = true)) {
                    return true
                }
            }
        } catch (_: Exception) {
        }
        return false
    }

    private fun startUndoCountdown(deletedText: String, index: Int) {
        uiHandler.removeCallbacks(undoTickRunnable)
        pendingDeletedPin = deletedText
        pendingDeletedIndex = index
        undoRemainingMs = undoTotalMs
        undoProgress?.progress = 1000
        undoTimerLabel?.text = "Undo delete (20s)"
        undoBanner?.visibility = View.VISIBLE
        uiHandler.postDelayed(undoTickRunnable, 100L)
    }

    private fun clearUndoBanner() {
        uiHandler.removeCallbacks(undoTickRunnable)
        pendingDeletedPin = null
        undoRemainingMs = 0L
        undoBanner?.visibility = View.GONE
    }

    private fun renderPins() {
        pinsContainer.removeAllViews()
        val pins = PinStorage.loadPins(this)
        if (pins.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (PinCloudSync.lastError.isNotBlank()) {
                    "No pinned words yet. Cloud error: ${PinCloudSync.lastError}"
                } else {
                    "No pinned words yet. Tap PIN on the floating bar to save one."
                }
                setTextColor(Color.parseColor("#64748B"))
                textSize = 13f
            }
            pinsContainer.addView(empty)
            return
        }

        pins.forEachIndexed { idx, word ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg("#1E293B", "#38BDF8", 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            // Gravity.TOP keeps COPY and DELETE anchored at the upper part for long text
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            val tv = TextView(this).apply {
                text = word
                textSize = 14f
                setTextColor(Color.parseColor("#F8FAFC"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(8)
                }
            }

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }

            val btnCopy = makeBtn("COPY", "#2563EB").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    copyPinToClipboardAndGui(word)
                }
            }

            val line = View(this).apply {
                setBackgroundColor(Color.parseColor("#38BDF8"))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)).apply {
                    topMargin = dp(8)
                }
            }

            var deleting = false
            val btnDel = makeBtn("DELETE", "#DC2626").apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener {
                    if (deleting) return@setOnClickListener
                    deleting = true
                    val startTime = System.currentTimeMillis()
                    val durationMs = 700L
                    val shrinkRunnable = object : Runnable {
                        override fun run() {
                            val elapsed = System.currentTimeMillis() - startTime
                            val ratio = (1f - (elapsed.toFloat() / durationMs.toFloat())).coerceIn(0f, 1f)
                            line.layoutParams = LinearLayout.LayoutParams(
                                (row.width * ratio).toInt().coerceAtLeast(0),
                                dp(3)
                            ).apply { topMargin = dp(8) }
                            if (ratio > 0f) {
                                uiHandler.postDelayed(this, 16L)
                            } else {
                                val current = PinStorage.loadPins(this@MainActivity)
                                val actualIdx = current.indexOf(word).let { if (it >= 0) it else idx.coerceIn(0, current.size - 1) }
                                val removed = if (current.isNotEmpty() && actualIdx in current.indices) current.removeAt(actualIdx) else word
                                PinStorage.savePins(this@MainActivity, current)
                                startUndoCountdown(removed, actualIdx)
                                renderPins()
                            }
                        }
                    }
                    uiHandler.post(shrinkRunnable)
                }
            }

            actions.addView(btnCopy)
            actions.addView(btnDel)
            top.addView(tv)
            top.addView(actions)
            row.addView(top)
            row.addView(line)
            pinsContainer.addView(row)
        }
    }

    private fun makeBtn(label: String, hex: String): Button = Button(this).apply {
        text = label
        setTextColor(Color.WHITE)
        background = cardBg(hex, "#475569", 10)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun cardBg(fill: String, stroke: String, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(Color.parseColor(fill))
        setStroke(dp(1), Color.parseColor(stroke))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

package com.jasper.floatingcopy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        keyInput = findViewById(R.id.proKeyInput)

        val btnOverlayPerm = findViewById<Button>(R.id.btnOverlayPerm)
        val btnAccessibilityPerm = findViewById<Button>(R.id.btnAccessibilityPerm)
        val btnShowFloatingBar = findViewById<Button>(R.id.btnShowFloatingBar)
        val btnUnlockPro = findViewById<Button>(R.id.btnUnlockPro)

        btnOverlayPerm.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        btnAccessibilityPerm.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnShowFloatingBar.text = "3. SHOW FLOATING BAR NOW"
        btnShowFloatingBar.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant Display Over Other Apps first.", Toast.LENGTH_SHORT).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }

            if (!WordCopyAccessibilityService.isRunning) {
                Toast.makeText(this, "Enable Accessibility Service first.", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }

            val intent = Intent(this, WordCopyAccessibilityService::class.java).apply {
                action = WordCopyAccessibilityService.ACTION_SHOW_BAR
            }
            startService(intent)
            WordCopyAccessibilityService.requestShowBar()
            Toast.makeText(this, "Floating bar requested.", Toast.LENGTH_SHORT).show()
        }

        btnUnlockPro.setOnClickListener {
            val code = keyInput.text.toString().trim()
            if (CopyBufferStore.unlockPro(this, code)) {
                Toast.makeText(this, "Pro unlocked: Unlimited lines.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Invalid Pro key.", Toast.LENGTH_SHORT).show()
            }
            refreshStatus()
        }

        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val serviceOk = WordCopyAccessibilityService.isRunning
        val proActive = CopyBufferStore.isProUnlocked(this)
        val bufferedLines = CopyBufferStore.lineCount()

        statusText.text = buildString {
            appendLine("Overlay: ${if (overlayOk) "READY" else "MISSING"}")
            appendLine("Accessibility: ${if (serviceOk) "READY" else "OFF"}")
            appendLine("Tier: ${if (proActive) "PRO (Unlimited)" else "FREE (10,000 lines max)"}")
            append("Buffered lines in memory: $bufferedLines")
        }
    }
}

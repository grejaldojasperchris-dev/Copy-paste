package com.jasper.floatingcopy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jasper.floatingcopy.R

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var keyInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layoutId = resources.getIdentifier("activity_main", "layout", packageName)
        if (layoutId != 0) {
            setContentView(layoutId)
            val statusId = resources.getIdentifier("statusText", "id", packageName)
            val keyId = resources.getIdentifier("proKeyInput", "id", packageName)
            val overlayId = resources.getIdentifier("btnOverlayPerm", "id", packageName)
            val accId = resources.getIdentifier("btnAccessibilityPerm", "id", packageName)
            val barId = resources.getIdentifier("btnShowFloatingBar", "id", packageName)
            val unlockId = resources.getIdentifier("btnUnlockPro", "id", packageName)

            if (statusId != 0 && keyId != 0 && overlayId != 0 && accId != 0 && barId != 0 && unlockId != 0) {
                statusText = findViewById(statusId)
                keyInput = findViewById(keyId)
                bindButtons(
                    findViewById(overlayId),
                    findViewById(accId),
                    findViewById(barId),
                    findViewById(unlockId)
                )
                refreshStatus()
                return
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply { textSize = 14f }
        val btnOverlayPerm = Button(this).apply { text = "1. GRANT OVERLAY PERMISSION" }
        val btnAccessibilityPerm = Button(this).apply { text = "2. ENABLE ACCESSIBILITY SERVICE" }
        val btnShowFloatingBar = Button(this).apply { text = "3. SHOW FLOATING BAR NOW" }
        keyInput = EditText(this).apply { hint = "Enter Pro Key" }
        val btnUnlockPro = Button(this).apply { text = "UNLOCK PRO" }

        root.addView(statusText)
        root.addView(btnOverlayPerm)
        root.addView(btnAccessibilityPerm)
        root.addView(btnShowFloatingBar)
        root.addView(keyInput)
        root.addView(btnUnlockPro)
        setContentView(root)

        bindButtons(btnOverlayPerm, btnAccessibilityPerm, btnShowFloatingBar, btnUnlockPro)
        refreshStatus()
    }

    private fun bindButtons(
        btnOverlayPerm: Button,
        btnAccessibilityPerm: Button,
        btnShowFloatingBar: Button,
        btnUnlockPro: Button
    ) {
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
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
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

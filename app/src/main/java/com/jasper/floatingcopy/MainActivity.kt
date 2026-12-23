package com.jasper.floatingcopy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply { textSize = 14f }
        val btnOverlayPerm = Button(this).apply { text = "1. GRANT OVERLAY PERMISSION" }
        val btnAccessibilityPerm = Button(this).apply { text = "2. ENABLE ACCESSIBILITY SERVICE" }
        val btnShowFloatingBar = Button(this).apply { text = "3. SHOW FLOATING BAR NOW" }

        root.addView(statusText)
        root.addView(btnOverlayPerm)
        root.addView(btnAccessibilityPerm)
        root.addView(btnShowFloatingBar)
        setContentView(root)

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
            Toast.makeText(this, "Floating bar opened.", Toast.LENGTH_SHORT).show()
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
        statusText.text = buildString {
            appendLine("Overlay: ${if (overlayOk) "READY" else "MISSING"}")
            appendLine("Accessibility: ${if (serviceOk) "READY" else "OFF"}")
            append("Mode: UNLIMITED (no paywall, no line cap)")
        }
    }
}

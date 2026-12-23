package com.jasper.floatingcopy

import android.content.Context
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

class MainActivity : AppCompatActivity() {

    private val prefsName = "floating_copy_prefs"
    private val keyPro = "is_pro_unlocked"
    // Starter license keys for early testing; swap for server/Play Billing verification before public sales
    private val validProKeys = setOf("PRO-2026-JASPER", "UNLIMITED-345")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        val status = TextView(this).apply {
            textSize = 18f
            text = if (prefs.getBoolean(keyPro, false)) {
                "Plan: PRO (Unlimited lines, no cuts)"
            } else {
                "Plan: FREE (Up to 10,000 lines)"
            }
        }

        val overlayBtn = Button(this).apply {
            text = "1. Allow Display Over Other Apps"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val accessBtn = Button(this).apply {
            text = "2. Enable Accessibility Service"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val keyInput = EditText(this).apply {
            hint = "Enter Pro key (₱345 unlock)"
        }

        val unlockBtn = Button(this).apply {
            text = "Unlock Unlimited Pro"
            setOnClickListener {
                val code = keyInput.text.toString().trim()
                if (code in validProKeys) {
                    prefs.edit().putBoolean(keyPro, true).apply()
                    status.text = "Plan: PRO (Unlimited lines, no cuts)"
                    Toast.makeText(this@MainActivity, "Pro Unlocked!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Invalid key", Toast.LENGTH_SHORT).show()
                }
            }
        }

        layout.addView(status)
        layout.addView(overlayBtn)
        layout.addView(accessBtn)
        layout.addView(keyInput)
        layout.addView(unlockBtn)
        setContentView(layout)
    }
}

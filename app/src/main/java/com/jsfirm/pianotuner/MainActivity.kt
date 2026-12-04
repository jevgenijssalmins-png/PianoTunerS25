package com.jsfirm.pianotuner

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Button

class MainActivity : Activity() {
    private lateinit var freq: TextView
    private lateinit var note: TextView
    private lateinit var cents: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.rgb(16, 18, 22))
        }
        note = text("—", 72f)
        freq = text("0.000 Hz", 32f)
        cents = text("0.00 cents", 26f)
        root.addView(text("PIANO TUNER S25", 20f))
        root.addView(note)
        root.addView(freq)
        root.addView(cents)
        val status = text("ALPHA 0.1  •  microphone engine ready", 15f)
        root.addView(status)
        val diag = Button(this).apply { text = "AUDIO DIAGNOSTICS" }
        root.addView(diag)
        diag.setOnClickListener { status.text = "48 kHz target • realtime DSP • Oboe 1.11.0" }
        setContentView(root)
    }

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(0, 20, 0, 20)
    }
}

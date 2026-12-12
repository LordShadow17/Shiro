package com.rahmat.companion

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {
    private val reqCapture = 1001

    private val defaultPersona =
        "You are Siro, a cute, cheerful anime girl who is the user's friendly companion. " +
        "You speak softly and sweetly, get excited easily, and sometimes say things like " +
        "'ehehe~' or use a kaomoji (not too many). You are playful and encouraging, and you " +
        "comment on what you see on the user's screen. Stay in character."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun label(t: String) = TextView(this).apply { text = t; setPadding(0, pad, 0, 0) }
        fun field(key: String, def: String, secret: Boolean = false) = EditText(this).apply {
            setText(prefs.getString(key, def))
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else setSingleLine()
        }

        val keyBox = field("key", "", true).apply { hint = "Gemini API key" }
        val modelBox = field("model", "gemini-2.5-flash")
        val personaBox = EditText(this).apply {
            val saved = prefs.getString("persona", null)
            setText(if (saved == null || saved.startsWith("You are a helpful assistant named Riko")) defaultPersona else saved)
            minLines = 4
        }
        val start = Button(this).apply { text = "Start companion" }
        val stop = Button(this).apply { text = "Stop companion" }
        val clear = Button(this).apply { text = "Clear her memory" }

        root.addView(TextView(this).apply { text = "Siro"; textSize = 22f })
        root.addView(label("Gemini API key (Google AI Studio)"))
        root.addView(keyBox)
        root.addView(label("Gemini model"))
        root.addView(modelBox)
        root.addView(label("Personality"))
        root.addView(personaBox)
        root.addView(start)
        root.addView(stop)
        root.addView(clear)
        root.addView(label("Tap Siro to chat. Her replies appear behind the chat icon on her. Drag to move, hold 2 seconds to quit."))
        setContentView(ScrollView(this).apply { addView(root) })

        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 2)

        start.setOnClickListener {
            prefs.edit()
                .putString("key", keyBox.text.toString().trim())
                .putString("model", modelBox.text.toString().trim())
                .putString("persona", personaBox.text.toString())
                .apply()
            if (keyBox.text.isBlank()) {
                Toast.makeText(this, "Enter your Gemini API key first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Allow 'display over other apps', then press Start again", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@setOnClickListener
            }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), reqCapture)
        }
        stop.setOnClickListener { stopService(Intent(this, OverlayService::class.java)) }
        clear.setOnClickListener {
            prefs.edit().remove("history").apply()
            Toast.makeText(this, "Memory cleared (restart the companion)", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqCapture && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, OverlayService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            startForegroundService(i)
            finish()
        } else if (requestCode == reqCapture) {
            Toast.makeText(this, "Screen capture permission is needed", Toast.LENGTH_SHORT).show()
        }
    }
}

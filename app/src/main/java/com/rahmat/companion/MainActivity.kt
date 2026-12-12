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
    private val reqFiles = 1002
    private val reqTree = 1003
    private lateinit var modelStatus: TextView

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
        val autoBox = CheckBox(this).apply {
            text = "Let Siro glance at my screen and comment on her own"
            isChecked = prefs.getBoolean("autoTalk", false)
        }
        val minutesBox = field("autoMinutes", "5").apply {
            setText(prefs.getInt("autoMinutes", 5).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val wanderBox = CheckBox(this).apply {
            text = "Let Siro wander around the screen"
            isChecked = prefs.getBoolean("wander", true)
        }
        val start = Button(this).apply { text = "Start companion" }
        val stop = Button(this).apply { text = "Stop companion" }
        val clear = Button(this).apply { text = "Clear her memory" }

        root.addView(TextView(this).apply { text = "Siro"; textSize = 22f })

        // ----- character model -----
        modelStatus = TextView(this)
        refreshModelStatus()
        val driveBox = EditText(this).apply {
            hint = "Drive link (public folder, or a zip file link)"
            setSingleLine()
        }
        val driveBtn = Button(this).apply { text = "Add model from Drive link" }
        val filesBtn = Button(this).apply { text = "Add model files" }
        val folderBtn = Button(this).apply { text = "Add model folder" }
        root.addView(label("Character model"))
        root.addView(modelStatus)
        root.addView(driveBox)
        root.addView(driveBtn)
        root.addView(filesBtn)
        root.addView(folderBtn)
        root.addView(TextView(this).apply {
            text = "Each option replaces the current model, so you can change it any time. Restart the companion afterwards."
            textSize = 12f
        })
        driveBtn.setOnClickListener {
            val link = driveBox.text.toString()
            runImport { ModelImporter.fromLink(this, link) }
        }
        filesBtn.setOnClickListener {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }, reqFiles
            )
        }
        folderBtn.setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), reqTree)
        }
        root.addView(label("Gemini API key (Google AI Studio)"))
        root.addView(keyBox)
        root.addView(label("Gemini model"))
        root.addView(modelBox)
        root.addView(label("Personality"))
        root.addView(personaBox)
        root.addView(label("Autonomous behavior"))
        root.addView(autoBox)
        root.addView(label("Minutes between her glances (each one uses API quota)"))
        root.addView(minutesBox)
        root.addView(wanderBox)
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
                .putBoolean("autoTalk", autoBox.isChecked)
                .putInt("autoMinutes", (minutesBox.text.toString().toIntOrNull() ?: 5).coerceAtLeast(1))
                .putBoolean("wander", wanderBox.isChecked)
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

    private fun refreshModelStatus() {
        val n = getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("modelName", null)
        modelStatus.text = if (n == null) "No model added yet." else "Current model: $n"
    }

    /** Runs a model import on a background thread and shows the result. */
    private fun runImport(work: () -> String) {
        modelStatus.text = "Importing... big files can take a minute."
        Thread {
            val msg = try {
                "Model ready: ${work()}. Restart the companion to see it."
            } catch (e: Exception) {
                "Import failed: ${e.message}"
            }
            runOnUiThread {
                modelStatus.text = msg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqFiles && resultCode == RESULT_OK && data != null) {
            val uris = mutableListOf<Uri>()
            data.clipData?.let { for (i in 0 until it.itemCount) uris.add(it.getItemAt(i).uri) }
            data.data?.let { uris.add(it) }
            runImport { ModelImporter.fromFiles(this, uris) }
            return
        }
        if (requestCode == reqTree && resultCode == RESULT_OK && data?.data != null) {
            val tree = data.data!!
            runImport { ModelImporter.fromTree(this, tree) }
            return
        }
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

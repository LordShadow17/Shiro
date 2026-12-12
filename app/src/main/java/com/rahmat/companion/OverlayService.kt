package com.rahmat.companion

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.abs

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var charFrame: FrameLayout? = null
    private var web: WebView? = null
    private var bubble: TextView? = null
    private var inputBar: LinearLayout? = null

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vDisplay: VirtualDisplay? = null
    private var lastShot: String? = null

    private var icon: TextView? = null
    private var charParams: WindowManager.LayoutParams? = null
    private var touching = false
    private var started = false
    private var autoBusy = false
    private var lastUserMs = 0L
    private var lastReply = ""
    private var lookAtScreen = true
    private var recognizer: SpeechRecognizer? = null
    private val history = mutableListOf<Pair<String, String>>()
    private val hideBubble = Runnable { bubble?.visibility = View.GONE }
    private val quitNow = Runnable { stopSelf() }

    // drag state
    private var startX = 0
    private var startY = 0
    private var touchX = 0f
    private var touchY = 0f
    private var dragged = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        loadHistory()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("data", Intent::class.java)
        else
            @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        if (projection == null && data != null) setupProjection(code, data)
        if (charFrame == null) showCharacter()
        if (!started) {
            started = true
            main.postDelayed(autoRunnable, 60_000L)
            main.postDelayed(wanderRunnable, 20_000L)
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("companion", "AI companion", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "companion")
            .setContentTitle("AI companion is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else
            startForeground(1, n)
    }

    private fun setupProjection(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data)
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, main)
        projection = p
        val dm = resources.displayMetrics
        val w = dm.widthPixels / 2
        val h = dm.heightPixels / 2
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        vDisplay = p.createVirtualDisplay(
            "companion-cap", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null
        )
    }

    /** Returns the newest screenshot as base64 JPEG (or the previous one if the screen hasn't changed). */
    private fun grabScreen(): String? {
        val img = reader?.acquireLatestImage() ?: return lastShot
        try {
            val plane = img.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * img.width
            val bmp = Bitmap.createBitmap(
                img.width + rowPadding / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888
            )
            bmp.copyPixelsFromBuffer(plane.buffer)
            val cropped = Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
            val out = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 70, out)
            lastShot = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            img.close()
        }
        return lastShot
    }

    /** The page URL, pointing at the model the user added in the app (if any). */
    private fun pageUrl(): String {
        var url = "https://appassets.androidplatform.net/assets/web/index.html"
        val mf = getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("modelFile", null)
        if (mf != null && File(filesDir, "model/$mf").exists()) {
            url += "?model=" + Uri.encode("/usermodel/$mf")
        }
        return url
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showCharacter() {
        val lp = WindowManager.LayoutParams(
            dp(220), dp(320),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 0
        lp.y = dp(250)
        charParams = lp

        val frame = FrameLayout(this)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler(
                "/usermodel/",
                WebViewAssetLoader.InternalStoragePathHandler(this, File(filesDir, "model").apply { mkdirs() })
            )
            .build()
        val wv = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView, request: WebResourceRequest
                ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
            }
            loadUrl(pageUrl())
        }
        web = wv
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))

        val b = TextView(this).apply {
            setTextColor(Color.BLACK)
            textSize = 13f
            maxLines = 8
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 255, 255, 255))
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.GONE
        }
        bubble = b
        frame.addView(b, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(44) })

        val ic = TextView(this).apply {
            text = "\uD83D\uDCAC"
            textSize = 20f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            visibility = View.GONE
            setOnClickListener { toggleReply() }
        }
        icon = ic
        frame.addView(ic, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END))

        val touch = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = e.rawX; touchY = e.rawY
                    dragged = false
                    touching = true
                    main.postDelayed(quitNow, 2000)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        dragged = true
                        main.removeCallbacks(quitNow)
                    }
                    if (dragged) {
                        lp.x = startX + dx
                        lp.y = startY + dy
                        wm.updateViewLayout(frame, lp)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(quitNow)
                    touching = false
                    if (!dragged && e.action == MotionEvent.ACTION_UP && e.eventTime - e.downTime < 500) toggleInput()
                }
            }
            true
        }
        wv.setOnTouchListener(touch)
        b.setOnTouchListener(touch)

        wm.addView(frame, lp)
        charFrame = frame
    }

    private fun toggleInput() {
        inputBar?.let { wm.removeView(it); inputBar = null; return }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(245, 255, 255, 255))
                cornerRadius = dp(14).toFloat()
            }
        }
        val et = EditText(this).apply {
            hint = "Talk to her..."
            setSingleLine()
            setTextColor(Color.BLACK)
            setHintTextColor(Color.GRAY)
        }
        val eye = Button(this)
        fun eyeText() { eye.text = if (lookAtScreen) "Screen: on" else "Screen: off" }
        eyeText()
        eye.setOnClickListener { lookAtScreen = !lookAtScreen; eyeText() }
        val mic = Button(this).apply { text = "Mic" }
        mic.setOnClickListener { listen() }
        val send = Button(this).apply { text = "Send" }
        send.setOnClickListener {
            val t = et.text.toString().trim()
            if (t.isNotEmpty()) { et.setText(""); ask(t) }
        }
        val close = Button(this).apply { text = "X" }
        close.setOnClickListener { toggleInput() }

        bar.addView(et, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(mic)
        bar.addView(eye)
        bar.addView(send)
        bar.addView(close)

        val lp = WindowManager.LayoutParams(
            -1, -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.BOTTOM
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        wm.addView(bar, lp)
        inputBar = bar
        et.requestFocus()
    }

    private fun ask(userText: String) {
        lastUserMs = System.currentTimeMillis()
        showBubble("...")
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val key = prefs.getString("key", "") ?: ""
        val model = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        val persona = prefs.getString("persona", "") ?: ""
        val snapshot = history.toList()
        Thread {
            val shot = if (lookAtScreen) grabScreen() else null
            try {
                val reply = GeminiClient.chat(key, model, persona, snapshot, userText, shot)
                main.post {
                    history.add("user" to userText)
                    history.add("model" to reply)
                    while (history.size > 40) history.removeAt(0)
                    saveHistory()
                    deliverReply(reply)
                }
            } catch (e: Exception) {
                main.post { showBubble("Error: ${e.message}") }
            }
        }.start()
    }

    private fun showBubble(text: String) {
        bubble?.let {
            it.text = text
            it.visibility = View.VISIBLE
            main.removeCallbacks(hideBubble)
            main.postDelayed(hideBubble, 8000L + text.length * 60L)
        }
    }

    private fun deliverReply(text: String) {
        lastReply = text
        main.removeCallbacks(hideBubble)
        bubble?.visibility = View.GONE
        icon?.let {
            it.visibility = View.VISIBLE
            (it.background as GradientDrawable).setColor(Color.rgb(255, 150, 190))
        }
        setTalking(true)
        main.postDelayed({ setTalking(false) }, (text.length * 45L).coerceIn(1500L, 6000L))
    }

    private fun toggleReply() {
        val b = bubble ?: return
        if (lastReply.isEmpty()) return
        main.removeCallbacks(hideBubble)
        if (b.visibility == View.VISIBLE) {
            b.visibility = View.GONE
        } else {
            b.text = lastReply
            b.visibility = View.VISIBLE
        }
        (icon?.background as? GradientDrawable)?.setColor(Color.WHITE)
    }

    private val autoRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
            if (prefs.getBoolean("autoTalk", false)) autoComment()
            val mins = prefs.getInt("autoMinutes", 5).coerceAtLeast(1)
            main.postDelayed(this, mins * 60_000L)
        }
    }

    private val wanderRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
            if (prefs.getBoolean("wander", true) && !touching && inputBar == null) wanderStep()
            main.postDelayed(this, 25_000L + (0..20_000).random())
        }
    }

    /** Siro looks at the screen on her own and may say something. */
    private fun autoComment() {
        if (autoBusy || inputBar != null) return
        if (System.currentTimeMillis() - lastUserMs < 60_000L) return
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val key = prefs.getString("key", "") ?: ""
        if (key.isBlank()) return
        val model = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        val persona = prefs.getString("persona", "") ?: ""
        val snapshot = history.toList()
        autoBusy = true
        Thread {
            try {
                val shot = grabScreen() ?: return@Thread
                val prompt = "(You decided to glance at my screen on your own. If there is something " +
                    "interesting or fun to comment on, say one short in-character sentence. " +
                    "If not, reply with exactly: NOTHING)"
                val reply = GeminiClient.chat(key, model, persona, snapshot, prompt, shot)
                if (reply.isNotBlank() && !reply.contains("NOTHING", ignoreCase = true)) {
                    main.post {
                        history.add("user" to "[You glanced at my screen on your own]")
                        history.add("model" to reply)
                        while (history.size > 40) history.removeAt(0)
                        saveHistory()
                        deliverReply(reply)
                    }
                }
            } catch (_: Exception) {
            } finally {
                autoBusy = false
            }
        }.start()
    }

    /** Siro strolls to a random spot on the screen. */
    private fun wanderStep() {
        val lp = charParams ?: return
        val frame = charFrame ?: return
        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - lp.width).coerceAtLeast(0)
        val minY = dp(60)
        val maxY = (dm.heightPixels - lp.height - dp(60)).coerceAtLeast(minY)
        val tx = (0..maxX).random()
        val ty = (minY..maxY).random()
        val sx = lp.x
        val sy = lp.y
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3000
            addUpdateListener {
                if (touching) { cancel(); return@addUpdateListener }
                val f = it.animatedValue as Float
                lp.x = (sx + (tx - sx) * f).toInt()
                lp.y = (sy + (ty - sy) * f).toInt()
                try { wm.updateViewLayout(frame, lp) } catch (_: Exception) {}
            }
            start()
        }
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showBubble("Speech recognition isn't available on this phone.")
            return
        }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { showBubble("Listening...") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { showBubble("Didn't catch that (error $error).") }
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) ask(t)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        )
        recognizer = r
    }

    private fun saveHistory() {
        val arr = JSONArray()
        for ((r, t) in history) arr.put(JSONObject().put("r", r).put("t", t))
        getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("history", arr.toString()).apply()
    }

    private fun loadHistory() {
        try {
            val s = getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("history", null) ?: return
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                history.add(o.getString("r") to o.getString("t"))
            }
        } catch (_: Exception) {
        }
    }

    private fun setTalking(on: Boolean) {
        main.post { web?.evaluateJavascript("setTalking($on)", null) }
    }

    override fun onDestroy() {
        main.removeCallbacks(autoRunnable)
        main.removeCallbacks(wanderRunnable)
        charFrame?.let { wm.removeView(it) }
        inputBar?.let { wm.removeView(it) }
        web?.destroy()
        vDisplay?.release()
        reader?.close()
        projection?.stop()
        recognizer?.destroy()
        super.onDestroy()
    }
}

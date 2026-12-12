package com.jeff.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class JeffOrbWaveView(context: Context) : View(context) {

    @Volatile private var orbState = "connecting"
    @Volatile private var targetLevel = 0f
    private var smoothLevel = 0f
    private var phase = 0f
    @Volatile private var speakerDecayMs = 0L
    private var running = false

    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePath = Path()
    private val rotMatrix = Matrix()

    fun setState(state: String) {
        orbState = state
        if (state == "muted") targetLevel = 0f
        postInvalidateOnAnimation()
    }

    fun setMicLevel(level: Float) {
        if (orbState == "listening") {
            targetLevel = level.coerceIn(0f, 1f)
        }
    }

    fun setSpeakerLevel(level: Float) {
        orbState = "speaking"
        targetLevel = level.coerceIn(0.2f, 1f)
        speakerDecayMs = System.currentTimeMillis() + 360L
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        tick()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    private fun tick() {
        if (!running) return
        if (orbState == "speaking" && System.currentTimeMillis() > speakerDecayMs) {
            targetLevel = 0.12f
        }
        smoothLevel += (targetLevel - smoothLevel) * 0.24f
        val speed = when (orbState) {
            "speaking" -> 0.13f
            "connecting" -> 0.10f
            "listening" -> 0.065f
            else -> 0.02f
        }
        phase += speed
        invalidate()
        postOnAnimation { tick() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val minDim = width.coerceAtMost(height).toFloat()
        if (minDim <= 0f) return

        val baseRadius = minDim * 0.27f
        val energy = if (orbState == "muted") 0f else smoothLevel

        // 1. Soft outer glowing aura
        val auraRadius = baseRadius * (1.55f + energy * 0.55f)
        val auraColor = when (orbState) {
            "speaking" -> Color.argb(145, 129, 140, 248)
            "connecting" -> Color.argb(125, 245, 158, 11)
            "muted" -> Color.argb(70, 100, 116, 139)
            else -> Color.argb(135, 56, 189, 248)
        }
        auraPaint.shader = RadialGradient(
            cx,
            cy,
            auraRadius,
            intArrayOf(auraColor, Color.TRANSPARENT),
            floatArrayOf(0.25f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraRadius, auraPaint)

        // 2. Expanding sonar wave ripples while listening or speaking
        if (orbState == "speaking" || orbState == "listening") {
            for (rIdx in 0..1) {
                val t = ((phase * 0.22f + rIdx * 0.5f) % 1f)
                val rippleR = baseRadius * (1.02f + t * (0.58f + energy * 0.28f))
                val alpha = ((1f - t) * (if (orbState == "speaking") 160f else 110f)).toInt().coerceIn(0, 255)
                ripplePaint.color = if (orbState == "speaking") {
                    Color.argb(alpha, 192, 132, 252)
                } else {
                    Color.argb(alpha, 56, 189, 248)
                }
                ripplePaint.strokeWidth = minDim * 0.018f
                canvas.drawCircle(cx, cy, rippleR, ripplePaint)
            }
        }

        // 3. Organic multi-color Siri-like oscillating fluid waves around the orb
        val waveConfigs = when (orbState) {
            "speaking" -> listOf(
                Triple(Color.parseColor("#38BDF8"), 4f, 1.0f),
                Triple(Color.parseColor("#818CF8"), 5f, -1.35f),
                Triple(Color.parseColor("#E879F9"), 3f, 1.7f)
            )
            "connecting" -> listOf(
                Triple(Color.parseColor("#FBBF24"), 3f, 1.1f),
                Triple(Color.parseColor("#38BDF8"), 4f, -1.2f)
            )
            "muted" -> listOf(
                Triple(Color.parseColor("#64748B"), 2f, 0.5f)
            )
            else -> listOf(
                Triple(Color.parseColor("#22D3EE"), 3f, 1.0f),
                Triple(Color.parseColor("#38BDF8"), 4f, -1.25f),
                Triple(Color.parseColor("#818CF8"), 5f, 1.5f)
            )
        }

        val ampBase = when (orbState) {
            "speaking" -> minDim * (0.045f + energy * 0.085f)
            "listening" -> minDim * (0.022f + energy * 0.068f)
            "connecting" -> minDim * 0.026f
            else -> minDim * 0.006f
        }

        wavePaint.strokeWidth = minDim * 0.026f
        val steps = 72
        for ((idx, cfg) in waveConfigs.withIndex()) {
            val color = cfg.first
            val freq = cfg.second
            val speedMult = cfg.third
            wavePaint.color = Color.argb(
                if (orbState == "muted") 120 else 215,
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
            wavePath.reset()
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * (2f * PI.toFloat())
                val wobble = sin(theta * freq + phase * speedMult + idx * 1.4f) * ampBase
                val r = baseRadius * (1.03f + idx * 0.03f) + wobble
                val px = cx + r * cos(theta)
                val py = cy + r * sin(theta)
                if (i == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
            }
            wavePath.close()
            canvas.drawPath(wavePath, wavePaint)
        }

        // 4. Inner dark glossy sphere + rotating iridescent rim
        val coreR = baseRadius * (0.94f + energy * 0.05f)
        corePaint.shader = RadialGradient(
            cx - coreR * 0.25f,
            cy - coreR * 0.25f,
            coreR * 1.2f,
            intArrayOf(
                when (orbState) {
                    "speaking" -> Color.parseColor("#1E1B4B")
                    "connecting" -> Color.parseColor("#291D0B")
                    "muted" -> Color.parseColor("#1E293B")
                    else -> Color.parseColor("#0C243D")
                },
                Color.parseColor("#060911")
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR, corePaint)

        val sweepColors = when (orbState) {
            "speaking" -> intArrayOf(
                Color.parseColor("#38BDF8"),
                Color.parseColor("#818CF8"),
                Color.parseColor("#E879F9"),
                Color.parseColor("#38BDF8")
            )
            "connecting" -> intArrayOf(
                Color.parseColor("#F59E0B"),
                Color.parseColor("#38BDF8"),
                Color.parseColor("#F59E0B")
            )
            "muted" -> intArrayOf(Color.parseColor("#475569"), Color.parseColor("#94A3B8"), Color.parseColor("#475569"))
            else -> intArrayOf(
                Color.parseColor("#22D3EE"),
                Color.parseColor("#38BDF8"),
                Color.parseColor("#6366F1"),
                Color.parseColor("#22D3EE")
            )
        }
        val sweep = SweepGradient(cx, cy, sweepColors, null)
        rotMatrix.setRotate((phase * 45f) % 360f, cx, cy)
        sweep.setLocalMatrix(rotMatrix)
        rimPaint.shader = sweep
        rimPaint.strokeWidth = minDim * 0.025f
        canvas.drawCircle(cx, cy, coreR, rimPaint)

        // 5. Center voice-wave equalizer bars inside the orb
        val barCount = 5
        val spacing = coreR * 0.26f
        val startX = cx - ((barCount - 1) * spacing) / 2f
        barPaint.strokeWidth = coreR * 0.11f
        for (b in 0 until barCount) {
            val bx = startX + b * spacing
            val waveFactor = 0.5f + 0.5f * sin(phase * 1.9f + b * 0.95f)
            val barHalfH = when (orbState) {
                "muted" -> coreR * 0.08f
                "speaking" -> coreR * (0.14f + (0.28f + energy * 0.35f) * waveFactor)
                "listening" -> coreR * (0.12f + (0.14f + energy * 0.32f) * waveFactor)
                else -> coreR * (0.10f + 0.16f * waveFactor)
            }
            barPaint.color = when {
                orbState == "muted" -> Color.parseColor("#94A3B8")
                orbState == "speaking" && b % 2 == 1 -> Color.parseColor("#E0E7FF")
                orbState == "speaking" -> Color.parseColor("#67E8F9")
                else -> Color.parseColor("#BAE6FD")
            }
            canvas.drawLine(bx, cy - barHalfH, bx, cy + barHalfH, barPaint)
        }
    }
}

class JeffOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var containerView: FrameLayout? = null
    private var orbWaveView: JeffOrbWaveView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var recordThread: Thread? = null
    private val isRecording = AtomicBoolean(false)
    private val isMuted = AtomicBoolean(false)
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var currentPackage = "com.android.launcher"
    private var isCapturingFrame = false

    private val contextRefreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            sendCurrentContextUpdate()
        }
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            val ws = webSocket
            if (ws != null) {
                val pkg = resolveActivePackage()
                if (JeffPrefs.isAppAllowed(this@JeffOverlayService, pkg) && !isCapturingFrame) {
                    val acc = JeffAccessibilityService.instance
                    if (acc != null) {
                        isCapturingFrame = true
                        acc.captureScreenBase64 { b64 ->
                            isCapturingFrame = false
                            if (!b64.isNullOrEmpty() && JeffPrefs.isAppAllowed(this@JeffOverlayService, resolveActivePackage())) {
                                val frameJson = JSONObject().apply {
                                    put("type", "video")
                                    put("data", "data:image/jpeg;base64," + b64)
                                }.toString()
                                webSocket?.send(frameJson)
                            }
                        }
                    }
                }
                mainHandler.postDelayed(this, 1200L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!startOverlayForeground()) {
            stopSelf()
            return
        }
        sendBroadcast(Intent(JeffWakeWordService.ACTION_OVERLAY_OPENED).setPackage(packageName))
        ContextCompat.registerReceiver(
            this,
            contextRefreshReceiver,
            IntentFilter(ACTION_CONTEXT_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        initTts()
        createOrbWindow()
        connectAndStartVoice()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("active_package")?.let {
            if (it.isNotBlank()) currentPackage = it
        }
        sendCurrentContextUpdate()
        return START_NOT_STICKY
    }

    private fun resolveActivePackage(): String {
        val accPkg = JeffAccessibilityService.currentPackage
        return if (accPkg.isNotBlank()) accPkg else currentPackage
    }

    private fun sendCurrentContextUpdate() {
        val ws = webSocket ?: return
        val pkg = resolveActivePackage()
        val label = JeffPrefs.getAppLabel(this, pkg)
        val canSee = JeffPrefs.isAppAllowed(this, pkg)
        val ctxJson = JSONObject().apply {
            put("type", "context")
            put("activeApp", pkg)
            put("appLabel", label)
            put("canSeeScreen", canSee)
            put("screenSource", if (canSee) "external-screen" else "none")
        }.toString()
        ws.send(ctxJson)
    }

    private fun startOverlayForeground(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val channelId = "jeff_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "שיחה קולית עם ג'ף",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("ג'ף מקשיב")
            .setContentText("שיחה קולית פעילה מעל המסך")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        return try {
            ServiceCompat.startForeground(
                this,
                102,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("he", "IL")
                ttsReady = true
            }
        }
    }

    private fun speakFallback(text: String) {
        mainHandler.post {
            if (ttsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jeff_msg")
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOrbWindow() {
        if (containerView != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val boxPx = (132 * density).toInt()
        val closePx = (24 * density).toInt()

        val root = FrameLayout(this)

        val orb = JeffOrbWaveView(this)
        orbWaveView = orb
        root.addView(
            orb,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val closeBtn = TextView(this).apply {
            text = "×"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D90F172A"))
                setStroke(2, Color.parseColor("#64748B"))
            }
            setOnClickListener { stopSelf() }
        }
        val closeLp = FrameLayout.LayoutParams(closePx, closePx, Gravity.TOP or Gravity.END).apply {
            topMargin = (8 * density).toInt()
            marginEnd = (8 * density).toInt()
        }
        root.addView(closeBtn, closeLp)

        val params = WindowManager.LayoutParams(
            boxPx,
            boxPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (72 * density).toInt()
        }
        layoutParams = params

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        params.x = startX + dx
                        params.y = startY - dy
                        windowManager?.updateViewLayout(root, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onOrbTapped()
                    }
                    true
                }
                else -> false
            }
        }

        containerView = root
        windowManager?.addView(root, params)
    }

    private fun onOrbTapped() {
        if (webSocket == null) {
            connectAndStartVoice()
            return
        }
        val nextMute = !isMuted.get()
        isMuted.set(nextMute)
        orbWaveView?.setState(if (nextMute) "muted" else "listening")
    }

    private fun computePcmRms(buf: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val count = (length / 2).coerceAtLeast(1)
        return sqrt(sumSq / count).toFloat()
    }

    private fun connectAndStartVoice() {
        stopVoiceStreaming()
        orbWaveView?.setState("connecting")
        initAudioTrack()

        val reqBuilder = Request.Builder()
            .url(BuildConfig.JEFF_WS_URL)
            .addHeader("Origin", BuildConfig.JEFF_WEB_URL)

        val cookie = CookieManager.getInstance().getCookie(BuildConfig.JEFF_WEB_URL)
        if (!cookie.isNullOrBlank()) {
            reqBuilder.addHeader("Cookie", cookie)
        }

        webSocket = client.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val pkg = resolveActivePackage()
                val label = JeffPrefs.getAppLabel(this@JeffOverlayService, pkg)
                val canSee = JeffPrefs.isAppAllowed(this@JeffOverlayService, pkg)
                val startJson = JSONObject().apply {
                    put("type", "start")
                    put("activeApp", pkg)
                    put("appLabel", label)
                    put("canSeeScreen", canSee)
                    put("screenSource", if (canSee) "external-screen" else "none")
                    put("voiceName", "Puck")
                }
                ws.send(startJson.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("type")) {
                        "ready" -> {
                            orbWaveView?.setState("listening")
                            startMicCapture()
                            mainHandler.removeCallbacks(frameRunnable)
                            mainHandler.postDelayed(frameRunnable, 600L)
                        }
                        "audio" -> {
                            val b64 = msg.optString("data")
                            if (b64.isNotEmpty()) {
                                val pcm = Base64.decode(b64, Base64.DEFAULT)
                                val evenLen = pcm.size - (pcm.size % 2)
                                if (evenLen > 0) {
                                    audioTrack?.write(pcm, 0, evenLen)
                                    val rms = computePcmRms(pcm, evenLen)
                                    orbWaveView?.setSpeakerLevel((rms * 4.8f).coerceIn(0.22f, 1f))
                                }
                            }
                        }
                        "visionCommand" -> {
                            val allowed = msg.optBoolean("canSeeScreen", false)
                            val pkg = resolveActivePackage()
                            JeffPrefs.setAppAllowed(this@JeffOverlayService, pkg, allowed)
                            sendCurrentContextUpdate()
                        }
                        "openApp" -> {
                            val appName = msg.optString("appName", "")
                            if (appName.isNotBlank()) {
                                mainHandler.post {
                                    val launched = JeffPrefs.findAndLaunchApp(this@JeffOverlayService, appName)
                                    if (!launched) {
                                        speakFallback("לא מצאתי את האפליקציה " + appName + " במכשיר")
                                    }
                                }
                            }
                        }
                        "goHome" -> {
                            mainHandler.post {
                                JeffPrefs.goHome(this@JeffOverlayService)
                            }
                        }
                        "interrupted", "turnComplete" -> {
                            if (msg.optString("type") == "interrupted") {
                                try {
                                    audioTrack?.pause()
                                    audioTrack?.flush()
                                    audioTrack?.play()
                                } catch (_: Exception) {
                                    // ignore
                                }
                            }
                            orbWaveView?.setState(if (isMuted.get()) "muted" else "listening")
                        }
                        "error" -> {
                            speakFallback(msg.optString("message", "אירעה שגיאה בחיבור לג'ף"))
                            orbWaveView?.setState("muted")
                        }
                    }
                } catch (_: Exception) {
                    // ignore malformed message
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                webSocket = null
                stopMicOnly()
                orbWaveView?.setState("muted")
                speakFallback("יש לפתוח את אפליקציית ג'ף פעם אחת ולהתחבר לחשבון")
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                webSocket = null
                stopMicOnly()
            }
        })
    }

    private fun initAudioTrack() {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply {
                play()
            }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture() {
        if (isRecording.get()) return
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return
        }

        audioRecord = recorder
        isRecording.set(true)
        recorder.startRecording()

        recordThread = Thread {
            val buf = ByteArray(2048)
            while (isRecording.get()) {
                val read = recorder.read(buf, 0, buf.size)
                if (read > 0 && !isMuted.get()) {
                    val rms = computePcmRms(buf, read)
                    orbWaveView?.setMicLevel((rms * 5.5f).coerceIn(0f, 1f))
                    val b64 = Base64.encodeToString(buf, 0, read, Base64.NO_WRAP)
                    val payload = JSONObject().apply {
                        put("type", "audio")
                        put("data", b64)
                    }.toString()
                    webSocket?.send(payload)
                } else if (isMuted.get()) {
                    orbWaveView?.setMicLevel(0f)
                }
            }
        }.apply { start() }
    }

    private fun stopMicOnly() {
        isRecording.set(false)
        try {
            recordThread?.join(250)
        } catch (_: Exception) {
            // ignore
        }
        recordThread = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
            // ignore
        }
        audioRecord?.release()
        audioRecord = null
    }

    private fun stopVoiceStreaming() {
        mainHandler.removeCallbacks(frameRunnable)
        stopMicOnly()
        try {
            webSocket?.close(1000, "closed")
        } catch (_: Exception) {
            // ignore
        }
        webSocket = null
        try {
            audioTrack?.stop()
        } catch (_: Exception) {
            // ignore
        }
        audioTrack?.release()
        audioTrack = null
    }

    override fun onDestroy() {
        stopVoiceStreaming()
        try {
            unregisterReceiver(contextRefreshReceiver)
        } catch (_: Exception) {
            // ignore
        }
        tts?.stop()
        tts?.shutdown()
        tts = null
        containerView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
                // ignore
            }
        }
        containerView = null
        orbWaveView = null
        sendBroadcast(Intent(JeffWakeWordService.ACTION_OVERLAY_CLOSED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_CONTEXT_REFRESH = "com.jeff.assistant.CONTEXT_REFRESH"
    }
}

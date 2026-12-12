package com.jeff.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class JeffWakeWordService : Service() {

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isActive = true
    private var isPausedForOverlay = false

    private val overlayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_OVERLAY_OPENED -> {
                    isPausedForOverlay = true
                    mainHandler.post {
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                    }
                }
                ACTION_OVERLAY_CLOSED -> {
                    isPausedForOverlay = false
                    mainHandler.postDelayed({ startListeningLoop() }, 450L)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!startForegroundNotification()) {
            stopSelf()
            return
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_OVERLAY_OPENED)
            addAction(ACTION_OVERLAY_CLOSED)
        }
        ContextCompat.registerReceiver(
            this,
            overlayReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        mainHandler.post { startListeningLoop() }
    }

    private fun startForegroundNotification(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        val channelId = "jeff_wake_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "ג'ף מאזין ברקע",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        val summonIntent = Intent(this, JeffOverlayService::class.java)
        val pendingSummon = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                1,
                summonIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                1,
                summonIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("ג'ף פעיל ברקע")
            .setContentText("אמור \"היי ג'ף\" או לחץ כאן לשיחה מכל מסך")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingSummon)
            .setOngoing(true)
            .build()

        return try {
            ServiceCompat.startForeground(
                this,
                101,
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

    private fun startListeningLoop() {
        if (!isActive || isPausedForOverlay || !SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    checkResults(partialResults)
                }

                override fun onResults(results: Bundle?) {
                    checkResults(results)
                    restartDelayed()
                }

                override fun onError(error: Int) {
                    restartDelayed()
                }
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "he-IL")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            restartDelayed()
        }
    }

    private fun checkResults(bundle: Bundle?) {
        if (isPausedForOverlay) return
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val matched = list.any { text ->
            val norm = text.lowercase()
            norm.contains("היי ג'ף") || norm.contains("היי גף") ||
                norm.contains("הי ג'ף") || norm.contains("הי גף") ||
                norm.contains("hey jeff")
        }
        if (matched && Settings.canDrawOverlays(this)) {
            isPausedForOverlay = true
            speechRecognizer?.destroy()
            speechRecognizer = null
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, JeffOverlayService::class.java)
                )
            } catch (_: Exception) {
                isPausedForOverlay = false
                restartDelayed()
            }
        }
    }

    private fun restartDelayed() {
        if (!isActive || isPausedForOverlay) return
        mainHandler.postDelayed({ startListeningLoop() }, 650L)
    }

    override fun onDestroy() {
        isActive = false
        try {
            unregisterReceiver(overlayReceiver)
        } catch (_: Exception) {
            // ignore
        }
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_OVERLAY_OPENED = "com.jeff.assistant.OVERLAY_OPENED"
        const val ACTION_OVERLAY_CLOSED = "com.jeff.assistant.OVERLAY_CLOSED"
    }
}

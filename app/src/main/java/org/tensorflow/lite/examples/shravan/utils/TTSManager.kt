package org.tensorflow.lite.examples.shravan.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.media.audiofx.LoudnessEnhancer
import java.util.Locale

class TTSManager(private val context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private val localeVi = Locale("vi", "VN")
    private var lastSpokenText: String = ""
    private var lastIsVietnamese: Boolean = false
    private var currentSpeechRate: Float = 1.0f
    private var onCompletionListener: (() -> Unit)? = null
    private var currentUtteranceId: String? = null
    private var utteranceCounter = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var audioSessionId: Int = -1

    private data class PendingSpeakRequest(
        val text: String,
        val isQueued: Boolean,
        val isVietnamese: Boolean,
        val onComplete: (() -> Unit)?
    )
    private val pendingRequests = mutableListOf<PendingSpeakRequest>()

    // --- Audio focus + rút tai nghe ---
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var hasAudioFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            // App khác giành hẳn loa (vd mở nhạc): dừng lời đang đọc.
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                interrupt("audio_focus_loss")
            }
            // Mất tạm thời: chính SpeechRecognizer của app (nghe lệnh liên tục) cũng gây ra loại này,
            // nên chỉ dừng khi đúng là có cuộc gọi; "tiếp" để đọc lại.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                if (isCallActive()) interrupt("call")
            }
        }
    }

    private fun isCallActive(): Boolean = when (audioManager.mode) {
        AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> true
        else -> false
    }
    private val focusRequest: AudioFocusRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener, mainHandler)
                .build()
        } else null

    /** Tai nghe (có dây / bluetooth) bị rút khi đang đọc: dừng để không phát to ra loa ngoài. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) interrupt("headset_unplugged")
        }
    }

    /** Bị ngắt do mất audio focus hoặc rút tai nghe. Gọi trên main thread. */
    var onAudioInterrupted: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext, this)
        context.applicationContext.registerReceiver(
            noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        )
    }

    private fun interrupt(reason: String) {
        if (tts?.isSpeaking != true) return
        Log.d("TTSManager", "Interrupted: $reason")
        val cb = onAudioInterrupted
        if (cb != null) cb() else tts?.stop()
        abandonAudioFocus()
    }

    private fun requestAudioFocus() {
        if (hasAudioFocus) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.requestAudioFocus(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.abandonAudioFocusRequest(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    /** Trả loa cho app khác (nhạc to lại) khi đã đọc xong hết, chờ một chút phòng lời kế tiếp. */
    private val releaseFocusIfIdle = Runnable {
        if (tts?.isSpeaking != true) abandonAudioFocus()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            // Attempt to set default language, but don't block initialization if it fails
            val result = tts?.setLanguage(localeVi)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w("TTSManager", "vi-VN not supported, using default")
                tts?.setLanguage(Locale.getDefault())
            }
            
            tts?.setSpeechRate(currentSpeechRate)
            setupProgressListener()
            isInitialized = true
            
            // Process any requests that came in before initialization
            mainHandler.post {
                val requestsToPlay = ArrayList(pendingRequests)
                pendingRequests.clear()
                for (request in requestsToPlay) {
                    speak(request.text, request.isQueued, request.isVietnamese, request.onComplete)
                }
            }
        } else {
            Log.e("TTSManager", "Initialization Failed!")
            initFailed = true
            mainHandler.post { onInitFailed?.invoke() }
            // Fail gracefully by calling onComplete for pending requests
            mainHandler.post {
                val requestsToPlay = ArrayList(pendingRequests)
                pendingRequests.clear()
                for (request in requestsToPlay) {
                    request.onComplete?.invoke()
                }
            }
        }
    }

    private var lastSpeechEndTime: Long = 0

    private fun setupProgressListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                MetricLogger.log(
                    event = "tts_start",
                    baselineMode = context.getSharedPreferences(
                        "shravan_prefs",
                        Context.MODE_PRIVATE
                    ).getBoolean("baseline_mode", false),
                    detail = utteranceId.orEmpty()
                )
            }
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            override fun onError(utteranceId: String?) {
                Log.e("TTSManager", "Utterance error: $utteranceId")
                finish(utteranceId)
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
    }

    /** Chỉ gọi callback của đúng lời vừa kết thúc; lời cũ bị ngắt không được gọi callback của lời mới. */
    private fun finish(utteranceId: String?) {
        lastSpeechEndTime = System.currentTimeMillis()
        mainHandler.removeCallbacks(releaseFocusIfIdle)
        mainHandler.postDelayed(releaseFocusIfIdle, FeedbackConfig.AUDIO_FOCUS_RELEASE_DELAY_MS)
        mainHandler.post {
            if (utteranceId == currentUtteranceId) {
                val listener = onCompletionListener
                onCompletionListener = null
                currentUtteranceId = null
                listener?.invoke()
            }
        }
    }


    /** Máy không có giọng đọc tiếng Việt (báo một lần). Gọi trên main thread. */
    var onVietnameseVoiceMissing: (() -> Unit)? = null
    private var missingVoiceReported = false

    /** Không khởi tạo được TTS (máy không có engine). */
    var onInitFailed: (() -> Unit)? = null
    var initFailed = false
        private set

    fun setLanguage(isVietnamese: Boolean) {
        lastIsVietnamese = isVietnamese
        if (!isInitialized) return

        val locale = if (isVietnamese) localeVi else Locale.US
        val result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.e("TTSManager", "Language not supported: $locale")
            var stillMissing = true
            if (isVietnamese) {
                // Fallback attempt with generic "vi"
                val fallback = tts?.setLanguage(Locale("vi"))
                stillMissing = fallback == TextToSpeech.LANG_MISSING_DATA ||
                    fallback == TextToSpeech.LANG_NOT_SUPPORTED || fallback == null
            }
            if (stillMissing && isVietnamese && !missingVoiceReported) {
                missingVoiceReported = true
                mainHandler.post { onVietnameseVoiceMissing?.invoke() }
            }
        }
        // Re-apply speech rate as setLanguage can sometimes reset it
        tts?.setSpeechRate(currentSpeechRate)
    }

    fun setSpeechRate(rate: Float) {
        currentSpeechRate = rate
        if (isInitialized) {
            tts?.setSpeechRate(rate)
        }
    }

    fun speak(text: String, isQueued: Boolean = false, isVietnamese: Boolean = false, onComplete: (() -> Unit)? = null) {
        if (text.isBlank()) {
            onComplete?.invoke()
            return
        }
        if (isInitialized) {
            val utteranceId = "u${++utteranceCounter}"
            this.onCompletionListener = onComplete
            this.currentUtteranceId = utteranceId
            lastSpokenText = text
            lastIsVietnamese = isVietnamese
            setLanguage(isVietnamese)
            
            val queueMode = if (isQueued) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
            
            val params = Bundle()
            try {
                params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
                params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_MUSIC)
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            } catch (e: Exception) {
                Log.e("TTSManager", "Error setting audio parameters", e)
            }
            
            mainHandler.removeCallbacks(releaseFocusIfIdle)
            requestAudioFocus()
            try {
                val result = tts?.speak(text, queueMode, params, utteranceId)
                if (result == TextToSpeech.ERROR) {
                    Log.e("TTSManager", "speak call returned TextToSpeech.ERROR")
                    mainHandler.post {
                        onComplete?.invoke()
                        onCompletionListener = null
                    }
                }
            } catch (e: Exception) {
                Log.e("TTSManager", "Error in speak call", e)
                mainHandler.post {
                    onComplete?.invoke()
                    onCompletionListener = null
                }
            }
        } else {
            pendingRequests.add(PendingSpeakRequest(text, isQueued, isVietnamese, onComplete))
        }
    }

    fun stopAll() {
        pendingRequests.clear()
        tts?.stop()
        abandonAudioFocus()
    }

    fun repeatLast() {
        if (lastSpokenText.isNotBlank()) {
            speak(lastSpokenText, isQueued = false, isVietnamese = lastIsVietnamese)
        }
    }

    fun isSpeaking(): Boolean {
        val currentlySpeaking = tts?.isSpeaking ?: false
        if (currentlySpeaking) return true
        
        val timeSinceLastSpeech = System.currentTimeMillis() - lastSpeechEndTime
        return timeSinceLastSpeech < FeedbackConfig.TTS_TAIL_BUFFER_MS
    }

    fun stop() {
        tts?.stop()
    }

    fun destroy() {
        tts?.stop()
        tts?.shutdown()
        abandonAudioFocus()
        mainHandler.removeCallbacks(releaseFocusIfIdle)
        try {
            context.applicationContext.unregisterReceiver(noisyReceiver)
        } catch (e: IllegalArgumentException) {
            // chưa đăng ký
        }
    }
}

package com.amirhusainkn.hemi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isListening = false
    private var shouldRestartAfterSpeech = false

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startAutoListening()
            } else {
                tvStatus.text = "Mic ki ijazat zaroori hai"
                appendLog("Hemi: Aamir Hussain, mic ki ijazat dein taake main sun sakoon.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
        requestMicAndStart()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ur", "PK")
            ttsReady = true
        }
    }

    private fun requestMicAndStart() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            startAutoListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvStatus.text = "Speech service uplabdh nahi"
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    tvStatus.text = "Hemi sun raha hai..."
                }

                override fun onBeginningOfSpeech() {
                    tvStatus.text = "Aap bol rahe hain..."
                }

                override fun onRmsChanged(rmsdB: Float) {
                    // Koi beep ya "to-to-to" sound nahi
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    tvStatus.text = "Soch raha hai..."
                }

                override fun onError(error: Int) {
                    isListening = false
                    tvStatus.text = "Hemi tayar hai"
                    if (!shouldRestartAfterSpeech) {
                        scheduleNextListen(1200L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()

                    if (!spoken.isNullOrEmpty()) {
                        handleUserSpeech(spoken)
                    } else {
                        scheduleNextListen(1200L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startAutoListening() {
        if (isListening || speechRecognizer == null) return
        shouldRestartAfterSpeech = false
        muteSystemBeepTemporarily(true)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            muteSystemBeepTemporarily(false)
            scheduleNextListen(1500L)
        }
    }

    private fun handleUserSpeech(message: String) {
        appendLog("Aap: $message")
        val reply = "Aamir Hussain, maine sun liya: $message"
        appendLog("Hemi: $reply")
        shouldRestartAfterSpeech = true
        speakAndContinue(reply)
    }

    private fun speakAndContinue(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hemi_reply")
        }
        scheduleNextListen(1800L)
    }

    private fun scheduleNextListen(delayMs: Long) {
        tvLog.postDelayed({
            if (!isFinishing && !isDestroyed) {
                shouldRestartAfterSpeech = false
                startAutoListening()
            }
        }, delayMs)
    }

    private fun muteSystemBeepTemporarily(mute: Boolean) {
        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (mute) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
            } else {
                audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
            }
        } catch (_: Exception) {
            // Kuch devices par ignore karna surakshit hai
        }
    }

    private fun appendLog(line: String) {
        tvLog.append("\n\n$line")
        scrollLog.post {
            scrollLog.fullScroll(ScrollView.FOCUS_DOWN)
        }
    }

    override fun onDestroy() {
        muteSystemBeepTemporarily(false)
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

package com.amirhusainkn.hemi

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatBubble(
    val text: String,
    val isUser: Boolean
)

class ChatBubbleAdapter(private val items: List<ChatBubble>) :
    RecyclerView.Adapter<ChatBubbleAdapter.BubbleViewHolder>() {

    class BubbleViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rowContainer: LinearLayout = view.findViewById(R.id.rowContainer)
        val tvBubble: TextView = view.findViewById(R.id.tvBubble)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BubbleViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chat_bubble, parent, false)
        return BubbleViewHolder(view)
    }

    override fun onBindViewHolder(holder: BubbleViewHolder, position: Int) {
        val item = items[position]
        holder.tvBubble.text = item.text

        if (item.isUser) {
            holder.rowContainer.gravity = Gravity.END
            holder.tvBubble.setBackgroundResource(R.drawable.bg_bubble_user)
        } else {
            holder.rowContainer.gravity = Gravity.START
            holder.tvBubble.setBackgroundResource(R.drawable.bg_bubble_hemi)
        }
    }

    override fun getItemCount(): Int = items.size
}

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvStatus: TextView
    private lateinit var rvChat: RecyclerView
    private val messages = mutableListOf<ChatBubble>()
    private lateinit var adapter: ChatBubbleAdapter

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var greetedOnStart = false
    private var isListening = false
    private var isSpeaking = false

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                greetAndStartListening()
            } else {
                tvStatus.text = "Mic permission zaroori hai"
                addHemiBubble("Sir, mic ki permission dein taake main sun sakoon.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        rvChat = findViewById(R.id.rvChat)

        adapter = ChatBubbleAdapter(messages)
        rvChat.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = false
        }
        rvChat.adapter = adapter

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
        checkPermissionAndStart()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("en", "IN"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                val hiRes = tts?.setLanguage(Locale("hi", "IN"))
                if (hiRes == TextToSpeech.LANG_MISSING_DATA || hiRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale.US
                }
            }
            tts?.setSpeechRate(0.95f)
            tts?.setPitch(1.0f)
            ttsReady = true

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    runOnUiThread {
                        tvStatus.text = "Hemi bol raha hai..."
                    }
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    runOnUiThread {
                        if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                            startListeningSafe()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    runOnUiThread {
                        startListeningSafe()
                    }
                }
            })

            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                greetAndStartListening()
            }
        } else {
            addHemiBubble("Sir, is phone mein voice engine uplabdh nahi hai.")
            startListeningSafe()
        }
    }

    private fun checkPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (ttsReady && !greetedOnStart) {
                greetAndStartListening()
            } else if (!ttsReady) {
                tvStatus.text = "Voice system shuru ho raha hai..."
            }
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun greetAndStartListening() {
        if (greetedOnStart) {
            startListeningSafe()
            return
        }
        greetedOnStart = true
        val greeting = "My name is Hemi, sabhi system active hain sir."
        addHemiBubble(greeting)
        speakText(greeting, "greeting_done")
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvStatus.text = "Speech recognizer uplabdh nahi"
            addHemiBubble("Sir, is phone par speech recognition service nahi mil rahi.")
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    tvStatus.text = "Hemi sun raha hai..."
                }

                override fun onBeginningOfSpeech() {
                    tvStatus.text = "Sir, aap bol rahe hain..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    tvStatus.text = "Samajh raha hai..."
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (isSpeaking) return

                    tvStatus.text = when (error) {
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_SERVER -> "Offline speech service check karein"
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Hemi sun raha hai..."
                        SpeechRecognizer.ERROR_AUDIO -> "Mic audio error"
                        else -> "Hemi tayar hai"
                    }
                    scheduleListen(2000L)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()

                    if (!text.isNullOrEmpty()) {
                        handleCommand(text)
                    } else {
                        scheduleListen(1800L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListeningSafe() {
        if (isListening || isSpeaking || speechRecognizer == null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            scheduleListen(2500L)
        }
    }

    private fun scheduleListen(delayMs: Long) {
        rvChat.postDelayed({
            if (!isFinishing && !isDestroyed && !isSpeaking && !isListening) {
                startListeningSafe()
            }
        }, delayMs)
    }

    private fun handleCommand(rawText: String) {
        addUserBubble(rawText)
        val lower = rawText.lowercase(Locale.ROOT)

        when {
            lower.contains("time") || lower.contains("samay") || lower.contains("waqt") || lower.contains("baje") -> {
                val ack = "Sir, time dekha ja raha hai."
                addHemiBubble(ack)
                speakText(ack, "working_time")

                rvChat.postDelayed({
                    val nowTime = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                    val reply = "Sir, abhi $nowTime ho raha hai."
                    addHemiBubble(reply)
                    speakText(reply, "task_done")
                }, 1300L)
            }

            lower.contains("battery") || lower.contains("charge") || lower.contains("backup") -> {
                val ack = "Sir, battery backup check kiya ja raha hai."
                addHemiBubble(ack)
                speakText(ack, "working_battery")

                rvChat.postDelayed({
                    val batteryInfo = getBatteryStatusText()
                    addHemiBubble(batteryInfo)
                    speakText(batteryInfo, "task_done")
                }, 1300L)
            }

            else -> {
                val ack = "Sir, yeh kaam kiya ja raha hai."
                addHemiBubble(ack)
                speakText(ack, "working_general")

                rvChat.postDelayed({
                    val reply = "Sir, is command ka feature abhi set nahi hai."
                    addHemiBubble(reply)
                    speakText(reply, "task_done")
                }, 1300L)
            }
        }
    }

    private fun getBatteryStatusText(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val chargeText = if (charging) "charging par hai" else "battery par chal raha hai"
        return if (pct >= 0) {
            "Sir, battery $pct pratishat hai aur phone abhi $chargeText."
        } else {
            "Sir, battery percentage abhi padhi nahi ja saki."
        }
    }

    private fun speakText(text: String, utteranceId: String) {
        if (ttsReady && tts != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            } else {
                @Suppress("DEPRECATION")
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null)
                if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                    scheduleListen(2000L)
                }
            }
        } else if (utteranceId == "greeting_done" || utteranceId == "task_done") {
            scheduleListen(2000L)
        }
    }

    private fun addUserBubble(text: String) {
        messages.add(ChatBubble(text = text, isUser = true))
        adapter.notifyItemInserted(messages.size - 1)
        rvChat.scrollToPosition(messages.size - 1)
    }

    private fun addHemiBubble(text: String) {
        messages.add(ChatBubble(text = text, isUser = false))
        adapter.notifyItemInserted(messages.size - 1)
        rvChat.scrollToPosition(messages.size - 1)
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

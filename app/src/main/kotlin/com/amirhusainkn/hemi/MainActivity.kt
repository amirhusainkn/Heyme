package com.amirhusainkn.hemi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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

class VoiceController(
    context: Context,
    private val onSpeakingChange: (Boolean) -> Unit,
    private val onListenChange: (Boolean) -> Unit,
    private val onSpeechError: (String) -> Unit,
    private val onSpeechResult: (String) -> Unit
) : TextToSpeech.OnInitListener {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var pendingSpeakText: String? = null
    private var pendingSpokenText: String? = null
    private var pendingUtteranceId: String? = null
    private var isCurrentlyListening: Boolean = false
    private var isCurrentlySpeaking: Boolean = false

    private val fallbackListenRunnable = Runnable {
        if (!isCurrentlyListening) {
            isCurrentlySpeaking = false
            onSpeakingChange(false)
            startListening()
        }
    }

    init {
        tts = TextToSpeech(appContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val hiRes = tts?.setLanguage(Locale("hi", "IN"))
            if (hiRes == TextToSpeech.LANG_MISSING_DATA || hiRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                val enRes = tts?.setLanguage(Locale("en", "IN"))
                if (enRes == TextToSpeech.LANG_MISSING_DATA || enRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale.getDefault()
                }
            }
            tts?.setSpeechRate(0.95f)
            tts?.setPitch(1.0f)
            ttsReady = true

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isCurrentlySpeaking = true
                    onSpeakingChange(true)
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.removeCallbacks(fallbackListenRunnable)
                    isCurrentlySpeaking = false
                    onSpeakingChange(false)
                    if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                        mainHandler.postDelayed({ startListening() }, 250L)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.removeCallbacks(fallbackListenRunnable)
                    isCurrentlySpeaking = false
                    onSpeakingChange(false)
                    if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                        mainHandler.postDelayed({ startListening() }, 250L)
                    }
                }
            })

            val queuedDisplay = pendingSpeakText
            val queuedSpoken = pendingSpokenText ?: queuedDisplay
            val queuedId = pendingUtteranceId ?: "task_done"
            pendingSpeakText = null
            pendingSpokenText = null
            pendingUtteranceId = null

            if (!queuedSpoken.isNullOrBlank()) {
                speak(queuedDisplay.orEmpty(), queuedSpoken, queuedId)
            }
        } else {
            onSpeechError("Voice engine uplabdh nahi hai")
            startListening()
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onSpeechError("Speech recognizer uplabdh nahi")
            return null
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isCurrentlyListening = true
                        onListenChange(true)
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {}

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        isCurrentlyListening = false
                        onListenChange(false)
                    }

                    override fun onError(error: Int) {
                        isCurrentlyListening = false
                        onListenChange(false)
                        if (isCurrentlySpeaking) return
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Hemi sun raha hai..."
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_SERVER -> "Offline speech pack check karein"
                            SpeechRecognizer.ERROR_AUDIO -> "Mic audio error"
                            else -> "Dobara koshish karein ($error)"
                        }
                        onSpeechError(msg)
                    }

                    override fun onResults(results: Bundle?) {
                        isCurrentlyListening = false
                        onListenChange(false)
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        onSpeechResult(text)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
        return recognizer
    }

    fun startListening() {
        mainHandler.removeCallbacks(fallbackListenRunnable)
        if (isCurrentlyListening || isCurrentlySpeaking) return

        val rec = ensureRecognizer() ?: return
        try {
            tts?.stop()
        } catch (_: Exception) {
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            isCurrentlyListening = true
            onListenChange(true)
            rec.startListening(intent)
        } catch (_: Exception) {
            isCurrentlyListening = false
            onListenChange(false)
            recognizer?.destroy()
            recognizer = null
            onSpeechError("Sunne mein dikkat aa rahi hai")
        }
    }

    fun stopListening() {
        isCurrentlyListening = false
        onListenChange(false)
        try {
            recognizer?.stopListening()
        } catch (_: Exception) {
        }
    }

    fun speak(
        displayText: String,
        spokenText: String = displayText,
        utteranceId: String = "task_done"
    ) {
        if (spokenText.isBlank()) return
        if (!ttsReady || tts == null) {
            pendingSpeakText = displayText
            pendingSpokenText = spokenText
            pendingUtteranceId = utteranceId
            return
        }

        stopListening()
        isCurrentlySpeaking = true
        onSpeakingChange(true)

        if (utteranceId == "greeting_done" || utteranceId == "task_done") {
            mainHandler.removeCallbacks(fallbackListenRunnable)
            mainHandler.postDelayed(fallbackListenRunnable, 3200L)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val res = tts?.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (res == TextToSpeech.ERROR) {
                mainHandler.removeCallbacks(fallbackListenRunnable)
                isCurrentlySpeaking = false
                onSpeakingChange(false)
                if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                    startListening()
                }
            }
        } else {
            @Suppress("DEPRECATION")
            tts?.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null)
            mainHandler.removeCallbacks(fallbackListenRunnable)
            isCurrentlySpeaking = false
            onSpeakingChange(false)
            if (utteranceId == "greeting_done" || utteranceId == "task_done") {
                startListening()
            }
        }
    }

    fun release() {
        mainHandler.removeCallbacks(fallbackListenRunnable)
        isCurrentlyListening = false
        isCurrentlySpeaking = false
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var rvChat: RecyclerView
    private val messages = mutableListOf<ChatBubble>()
    private lateinit var adapter: ChatBubbleAdapter
    private lateinit var voiceController: VoiceController

    private var greetedOnStart = false
    private var isSpeaking = false
    private var isListening = false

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

        voiceController = VoiceController(
            context = this,
            onSpeakingChange = { speaking ->
                isSpeaking = speaking
                runOnUiThread {
                    if (speaking) {
                        tvStatus.text = "Hemi bol raha hai..."
                    } else if (!isListening) {
                        tvStatus.text = "Hemi tayar hai"
                    }
                }
            },
            onListenChange = { listening ->
                isListening = listening
                runOnUiThread {
                    if (listening && !isSpeaking) {
                        tvStatus.text = "Hemi sun raha hai..."
                    }
                }
            },
            onSpeechError = { errMsg ->
                runOnUiThread {
                    isListening = false
                    tvStatus.text = errMsg
                    if (!isFinishing && !isDestroyed && !isSpeaking) {
                        rvChat.postDelayed({
                            if (!isFinishing && !isDestroyed && !isSpeaking && !isListening) {
                                voiceController.startListening()
                            }
                        }, 1800L)
                    }
                }
            },
            onSpeechResult = { text ->
                runOnUiThread {
                    isListening = false
                    val clean = text.trim()
                    if (clean.isNotEmpty()) {
                        handleCommand(clean)
                    } else {
                        voiceController.startListening()
                    }
                }
            }
        )

        checkPermissionAndStart()
    }

    private fun checkPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            greetAndStartListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun greetAndStartListening() {
        if (greetedOnStart) {
            voiceController.startListening()
            return
        }
        greetedOnStart = true
        val greeting = "My name is Hemi, sabhi system active hain sir."
        addHemiBubble(greeting)
        voiceController.speak(greeting, greeting, "greeting_done")
    }

    private fun handleCommand(rawText: String) {
        addUserBubble(rawText)
        val lower = rawText.lowercase(Locale.ROOT)

        when {
            lower.contains("time") || lower.contains("samay") || lower.contains("waqt") || lower.contains("baje") -> {
                val ack = "Sir, time dekha ja raha hai."
                addHemiBubble(ack)
                voiceController.speak(ack, ack, "working_time")

                rvChat.postDelayed({
                    val nowTime = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                    val reply = "Sir, abhi $nowTime ho raha hai."
                    addHemiBubble(reply)
                    voiceController.speak(reply, reply, "task_done")
                }, 1300L)
            }

            lower.contains("battery") || lower.contains("charge") || lower.contains("backup") -> {
                val ack = "Sir, battery backup check kiya ja raha hai."
                addHemiBubble(ack)
                voiceController.speak(ack, ack, "working_battery")

                rvChat.postDelayed({
                    val batteryInfo = getBatteryStatusText()
                    addHemiBubble(batteryInfo)
                    voiceController.speak(batteryInfo, batteryInfo, "task_done")
                }, 1300L)
            }

            lower.contains("din") || lower.contains("day") || lower.contains("aaj") || lower.contains("war") || lower.contains("vaar") -> {
                val ack = "Sir, aaj ka din dekha ja raha hai."
                addHemiBubble(ack)
                voiceController.speak(ack, ack, "working_day")

                rvChat.postDelayed({
                    val dayName = SimpleDateFormat("EEEE", Locale.getDefault()).format(Date())
                    val reply = "Sir, aaj $dayName hai."
                    addHemiBubble(reply)
                    voiceController.speak(reply, reply, "task_done")
                }, 1300L)
            }

            else -> {
                val ack = "Sir, yeh kaam kiya ja raha hai."
                addHemiBubble(ack)
                voiceController.speak(ack, ack, "working_general")

                rvChat.postDelayed({
                    val reply = "Sir, is command ka feature abhi set nahi hai."
                    addHemiBubble(reply)
                    voiceController.speak(reply, reply, "task_done")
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
        voiceController.release()
        super.onDestroy()
    }
}

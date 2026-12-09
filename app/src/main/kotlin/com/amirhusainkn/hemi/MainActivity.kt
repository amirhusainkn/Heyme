package com.amirhusainkn.hemi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatBubble(
    val text: String,
    val isUser: Boolean
)

class ChatBubbleAdapter(
    private val items: List<ChatBubble>
) : RecyclerView.Adapter<ChatBubbleAdapter.BubbleViewHolder>() {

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

class OfflineVoiceController(
    private val context: Context,
    private val onSpeakingChange: (Boolean) -> Unit,
    private val onListenChange: (Boolean) -> Unit,
    private val onCannotHear: (String) -> Unit,
    private val onSpeechResult: (String) -> Unit
) : TextToSpeech.OnInitListener, RecognitionListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val pendingSpeechQueue = ArrayDeque<Triple<String, String, String>>()

    private var voskModel: Model? = null
    private var speechService: SpeechService? = null
    private var modelReady = false
    private var shouldListenAfterSpeech = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var silenceTimerRunnable: Runnable? = null

    init {
        tts = TextToSpeech(context, this)
        prepareModelAsync()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val langResult = tts?.setLanguage(Locale("hi", "IN"))
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.US)
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post {
                        stopListeningInternal()
                        onSpeakingChange(true)
                    }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        onSpeakingChange(false)
                        if (pendingSpeechQueue.isEmpty() && shouldListenAfterSpeech) {
                            shouldListenAfterSpeech = false
                            startListening()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        onSpeakingChange(false)
                        if (pendingSpeechQueue.isEmpty() && shouldListenAfterSpeech) {
                            shouldListenAfterSpeech = false
                            startListening()
                        }
                    }
                }
            })
            ttsReady = true
            while (pendingSpeechQueue.isNotEmpty()) {
                val item = pendingSpeechQueue.removeFirst()
                speak(item.first, item.second, item.third)
            }
        }
    }

    private fun prepareModelAsync() {
        Thread {
            val targetDir = File(context.filesDir, "vosk-model")
            try {
                if (targetDir.exists()) {
                    targetDir.deleteRecursively()
                }
                copyAssetFolderIfNeeded("vosk-model", targetDir)
                val loadedModel = Model(targetDir.absolutePath)
                mainHandler.post {
                    voskModel = loadedModel
                    modelReady = true
                    if (shouldListenAfterSpeech) {
                        shouldListenAfterSpeech = false
                        startListening()
                    }
                }
            } catch (e: Exception) {
                val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                val treeSummary = buildFileSummary(targetDir)
                mainHandler.post {
                    modelReady = false
                    onCannotHear("Model error: $reason\n\n$treeSummary")
                }
            }
        }.start()
    }

    private fun buildFileSummary(root: File): String {
        if (!root.exists()) return "Target folder does not exist."
        val lines = mutableListOf<String>()
        root.walkTopDown().maxDepth(3).forEach { file ->
            if (file != root) {
                val relPath = file.relativeTo(root).path
                if (file.isDirectory) {
                    lines.add("[$relPath/]")
                } else {
                    lines.add("$relPath (${file.length()} B)")
                }
            }
        }
        return if (lines.isEmpty()) "No files extracted." else lines.joinToString("\n")
    }

    private fun copyAssetFolderIfNeeded(assetPath: String, targetDir: File) {
        val assetManager = context.assets
        val children = assetManager.list(assetPath) ?: emptyArray()
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        for (child in children) {
            if (child == ".keep" || child == "Keep") continue
            val childAssetPath = "$assetPath/$child"
            val childTargetFile = File(targetDir, child)
            val subChildren = assetManager.list(childAssetPath)
            if (subChildren != null && subChildren.isNotEmpty()) {
                copyAssetFolderIfNeeded(childAssetPath, childTargetFile)
            } else {
                copySingleAssetFile(childAssetPath, childTargetFile)
            }
        }
    }

    @Throws(IOException::class)
    private fun copySingleAssetFile(assetPath: String, outFile: File) {
        outFile.parentFile?.mkdirs()
        val tempFile = File(outFile.parentFile, "${outFile.name}.tmp")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(8192)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
        if (outFile.exists()) {
            outFile.delete()
        }
        tempFile.renameTo(outFile)
    }

    fun speak(spokenText: String, displayText: String, utteranceId: String) {
        if (utteranceId == "greeting_done" || utteranceId == "task_done") {
            shouldListenAfterSpeech = true
        }
        if (!ttsReady || tts == null) {
            pendingSpeechQueue.addLast(Triple(spokenText, displayText, utteranceId))
            return
        }
        stopListeningInternal()
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        tts?.speak(spokenText, TextToSpeech.QUEUE_ADD, params, utteranceId)
    }

    fun startListening() {
        val model = voskModel
        if (!modelReady || model == null) {
            shouldListenAfterSpeech = true
            return
        }
        stopListeningInternal()
        try {
            val recognizer = Recognizer(model, 16000.0f)
            val service = SpeechService(recognizer, 16000.0f)
            speechService = service
            service.startListening(this)
            onListenChange(true)
            resetSilenceTimer()
        } catch (e: Exception) {
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            onListenChange(false)
            onCannotHear("Mic error: $reason")
        }
    }

    private fun resetSilenceTimer() {
        cancelSilenceTimer()
        silenceTimerRunnable = Runnable {
            stopListeningInternal()
            onListenChange(false)
            onCannotHear("Sir, mujhe koi aawaz sunai nahi di.")
        }
        mainHandler.postDelayed(silenceTimerRunnable!!, 7000L)
    }

    private fun cancelSilenceTimer() {
        silenceTimerRunnable?.let { mainHandler.removeCallbacks(it) }
        silenceTimerRunnable = null
    }

    private fun stopListeningInternal() {
        cancelSilenceTimer()
        try {
            speechService?.stop()
            speechService?.shutdown()
        } catch (_: Exception) {
        }
        speechService = null
    }

    override fun onPartialResult(hypothesis: String?) {
        val text = extractTextFromJson(hypothesis)
        if (text.isNotBlank()) {
            resetSilenceTimer()
        }
    }

    override fun onResult(hypothesis: String?) {
        cancelSilenceTimer()
        val text = extractTextFromJson(hypothesis)
        stopListeningInternal()
        onListenChange(false)
        if (text.isNotBlank()) {
            onSpeechResult(text)
        } else {
            onCannotHear("Sir, mujhe samajh mein nahi aaya.")
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        cancelSilenceTimer()
        val text = extractTextFromJson(hypothesis)
        stopListeningInternal()
        onListenChange(false)
        if (text.isNotBlank()) {
            onSpeechResult(text)
        }
    }

    override fun onError(exception: Exception?) {
        cancelSilenceTimer()
        stopListeningInternal()
        onListenChange(false)
        onCannotHear("Sir, aawaz samajhne mein dikkat aayi.")
    }

    override fun onTimeout() {
        cancelSilenceTimer()
        stopListeningInternal()
        onListenChange(false)
        onCannotHear("Sir, mujhe koi aawaz sunai nahi di.")
    }

    private fun extractTextFromJson(jsonStr: String?): String {
        if (jsonStr.isNullOrBlank()) return ""
        return try {
            val obj = JSONObject(jsonStr)
            obj.optString("text", obj.optString("partial", "")).trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun release() {
        pendingSpeechQueue.clear()
        cancelSilenceTimer()
        stopListeningInternal()
        tts?.stop()
        tts?.shutdown()
        tts = null
        voskModel?.close()
        voskModel = null
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var rvChat: RecyclerView
    private lateinit var tvStatus: TextView
    private lateinit var voiceController: OfflineVoiceController

    private val messages = mutableListOf<ChatBubble>()
    private lateinit var adapter: ChatBubbleAdapter

    private var greetedOnStart = false
    private var isListening = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            greetAndStartListening()
        } else {
            val msg = "Sir, voice command ke liye microphone permission zaroori hai."
            tvStatus.text = "Permission required"
            addHemiBubble(msg)
            voiceController.speak(msg, msg, "permission_denied")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rvChat = findViewById(R.id.rvChat)
        tvStatus = findViewById(R.id.tvStatus)

        adapter = ChatBubbleAdapter(messages)
        rvChat.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = false
        }
        rvChat.adapter = adapter

        tvStatus.text = "Initializing..."

        voiceController = OfflineVoiceController(
            context = this,
            onSpeakingChange = { speaking ->
                runOnUiThread {
                    if (speaking) {
                        tvStatus.text = "Speaking..."
                    } else if (!isListening) {
                        tvStatus.text = "Ready"
                    }
                }
            },
            onListenChange = { listening ->
                runOnUiThread {
                    isListening = listening
                    if (listening) {
                        tvStatus.text = "Hearing..."
                    } else if (tvStatus.text.toString() == "Hearing...") {
                        tvStatus.text = "Ready"
                    }
                }
            },
            onCannotHear = { msg ->
                runOnUiThread {
                    isListening = false
                    tvStatus.text = "Ready"
                    addHemiBubble(msg)
                    voiceController.speak(msg, msg, "task_done")
                }
            },
            onSpeechResult = { text ->
                runOnUiThread {
                    isListening = false
                    addUserBubble(text.trim())
                    handleCommand(text.trim())
                }
            }
        )

        checkPermissionAndStart()
    }

    private fun checkPermissionAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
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
        val cleanText = rawText.trim()
        if (cleanText.isEmpty()) {
            val notUnderstood = "Sir, mujhe samajh mein nahi aaya."
            addHemiBubble(notUnderstood)
            voiceController.speak(notUnderstood, notUnderstood, "task_done")
            return
        }

        val lower = cleanText.lowercase(Locale.ROOT)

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
                }, 1500L)
            }

            lower.contains("battery") || lower.contains("charge") || lower.contains("backup") -> {
                val ack = "Sir, battery backup check kiya ja raha hai."
                addHemiBubble(ack)
                voiceController.speak(ack, ack, "working_battery")
                rvChat.postDelayed({
                    val batteryInfo = getBatteryStatusText()
                    addHemiBubble(batteryInfo)
                    voiceController.speak(batteryInfo, batteryInfo, "task_done")
                }, 1500L)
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
                }, 1500L)
            }

            else -> {
                val notUnderstood = "Sir, mujhe samajh mein nahi aaya."
                addHemiBubble(notUnderstood)
                voiceController.speak(notUnderstood, notUnderstood, "task_done")
            }
        }
    }

    private fun getBatteryStatusText(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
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

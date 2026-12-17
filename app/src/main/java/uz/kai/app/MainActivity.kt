package uz.kai.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity(), RecognitionListener {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var screen: TextView
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var active = false
    private var awakeUntil = 0L
    private var pendingCall: Pair<String, String>? = null // name, number

    private val listen = Runnable {
        if (!active || speaking) return@Runnable
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "uz-UZ")
        recognizer?.cancel()
        recognizer?.startListening(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen = TextView(this).apply { textSize = 22f; setPadding(48, 96, 48, 48) }
        setContentView(screen)
        tts = TextToSpeech(this) { status ->
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val engine = tts ?: return@TextToSpeech
            // Uzbek voice is missing on many phones, so fall back to Turkish
            val locale = listOf(Locale("uz", "UZ"), Locale("tr", "TR"))
                .firstOrNull { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
            if (locale != null) engine.language = locale
            engine.setPitch(0.8f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = finishSpeaking()
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = finishSpeaking()
            })
            ttsReady = true
        }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS), 1)
    }

    override fun onResume() {
        super.onResume()
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            screen.text = "Mikrofonga ruxsat bering."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            screen.text = "Ovozni tanish xizmati topilmadi. Google ilovasini yoqing."
            return
        }
        active = true
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            .also { it.setRecognitionListener(this) }
        screen.text = "\"Kai\" deb chaqiring."
        restart()
    }

    override fun onPause() {
        active = false
        pendingCall = null
        handler.removeCallbacks(listen)
        recognizer?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun restart(delay: Long = 400) {
        handler.removeCallbacks(listen)
        handler.postDelayed(listen, delay)
    }

    private fun say(text: String) {
        screen.text = text
        if (!ttsReady) return restart()
        speaking = true
        recognizer?.cancel()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kai")
    }

    private fun finishSpeaking() {
        handler.post {
            speaking = false
            awakeUntil = System.currentTimeMillis() + 10_000
            restart()
        }
    }

    private fun handle(heard: String) {
        val called = Commands.afterWake(heard)
        val awake = System.currentTimeMillis() < awakeUntil
        if (called == null && !awake) return restart()
        val text = called ?: Commands.normalize(heard)
        if (text.isEmpty()) return say("Labbay, Chief")

        val command = Commands.parse(text)
        val waiting = pendingCall
        pendingCall = null
        awakeUntil = 0
        when (command) {
            is Command.Call -> prepareCall(command.name)
            is Command.Open -> open(command.app)
            Command.Yes -> if (waiting != null) call(waiting.second) else say("Buyrug'ingizni ayting, Chief")
            Command.No -> say("Bekor qilindi, Chief")
            Command.Unknown -> say("Tushunmadim, Chief")
        }
    }

    private fun prepareCall(name: String) {
        if (!granted(Manifest.permission.READ_CONTACTS)) return say("Kontaktlarga ruxsat bering, Chief")
        // "onamga" -> try "onam" first, then "ona"
        val found = findContact(name) ?: findContact(name.removeSuffix("m"))
            ?: return say("$name kontaktlarda topilmadi, Chief")
        pendingCall = found
        say("${found.first}ga qo'ng'iroq qilaymi, Chief?")
    }

    private fun findContact(query: String): Pair<String, String>? {
        if (query.length < 2) return null
        val all = mutableListOf<Pair<String, String>>()
        contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                all.add(name to number)
            }
        }
        return all.firstOrNull { Commands.normalize(it.first) == query }
            ?: all.firstOrNull { p -> Commands.normalize(p.first).split(" ").any { it == query } }
    }

    private fun call(number: String) {
        if (!granted(Manifest.permission.CALL_PHONE)) return say("Qo'ng'iroqqa ruxsat bering, Chief")
        startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)))
    }

    private fun open(spoken: String) {
        val aliases = mapOf("telegram" to "telegram", "vatsap" to "whatsapp", "instagram" to "instagram",
            "xarita" to "maps", "musiqa" to "music", "soat" to "clock", "budilnik" to "clock",
            "eslatmalar" to "notes", "ob havo" to "weather", "gugl" to "google")
        val wanted = aliases[spoken] ?: spoken
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
        val app = apps.firstOrNull { it.loadLabel(packageManager).toString().lowercase() == wanted }
            ?: apps.firstOrNull { it.loadLabel(packageManager).toString().lowercase().contains(wanted) }
            ?: return say("$spoken ilovasi topilmadi, Chief")
        val intent = packageManager.getLaunchIntentForPackage(app.activityInfo.packageName)
            ?: return say("Ocholmadim, Chief")
        startActivity(intent)
    }

    override fun onResults(results: Bundle?) {
        if (!active || speaking) return
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (heard == null) restart() else {
            screen.text = heard
            handle(heard)
            if (!speaking) restart()
        }
    }

    override fun onError(error: Int) {
        if (active && !speaking) restart(1000)
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}

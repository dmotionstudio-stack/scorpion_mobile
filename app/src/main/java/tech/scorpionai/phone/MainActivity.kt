package tech.scorpionai.phone

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.provider.Settings
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Looper
import android.text.InputType
import android.text.format.DateUtils
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Scorpion on the phone: chat, voice and the orb, with the model running on the phone itself. */
class MainActivity : ComponentActivity() {
    private lateinit var store: ModelStore
    private lateinit var voice: Voice
    private lateinit var neural: NeuralVoice
    private lateinit var unlock: Unlock
    private val playModel by lazy { PlayModel(this) }
    private lateinit var wake: WakeWord
    private lateinit var face: FaceTrack
    private var faceCount = 0 // how many faces the camera sees
    private var faceToldSeen = false // "I can see you" is said once each time face tracking is switched on
    private var faceSeenAt = 0L // when a face was last seen
    private var lastGreetAt = 0L
    private var lastSmileAt = 0L
    private var resumed = false
    private val syncRunnable = Runnable { applyWake() }
    private var conversing = false // a hands-free conversation: it listens again by itself after each answer
    private var quietSince = 0L // when it started listening after the last answer (0: not yet); the conversation ends after 15 seconds without a word
    private lateinit var floaters: LinearLayout // the buttons that float over the orb: Chat, Type and Menu while the controls are hidden, or Full screen
    private var wakeHold = false // true between the wake word and the start of listening for the question
    private lateinit var prefs: SharedPreferences
    private lateinit var palette: Palette
    private lateinit var phone: PhoneInfo
    private lateinit var frame: FrameLayout
    private lateinit var root: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var logo: LogoView
    private lateinit var menuBtn: Button
    private lateinit var orb: OrbWeb
    private lateinit var header: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var orbHolder: FrameLayout
    private lateinit var activity: ActivityBars
    private lateinit var micFab: Button
    private var controlsShown = true // in the orb screen: whether the menu and the text box are showing
    private val hideControlsRunnable = Runnable { hideControls() }
    private lateinit var caption: TextView
    private lateinit var statusText: TextView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var micBtn: Button
    private lateinit var progress: ProgressBar

    private lateinit var chats: ChatStore
    private lateinit var chat: Chat // the conversation on the screen
    private val history get() = chat.messages // role to text, oldest first
    private val deleted = HashSet<Long>() // conversations that were deleted: an answer still being written does not bring them back
    private val written = HashMap<TextView, String>() // what each answer on the screen says, with the marks the model wrote
    private var actions: LinearLayout? = null // Copy, Share and so on, under the last answer
    private var cutOff = false // the last answer stopped because it reached the longest length

    private var generating = false
    private var modelLoading = false
    private var listening = false
    private var speaking = false
    private var speakNext = false
    @Volatile
    private var speakAloud = false
    private var spokenTo = 0 // how much of the (cleaned) answer has been handed to the voice
    private var orbFull = false // the orb screen: the orb fills the phone and the answer is shown under it
    private var orbProblems = 0 // how many problems the orb has reported (only the first are shown as a message)
    private var intro: IntroPanel? = null // the introduction shown while a model is being installed
    private var upgradeWaiting = false // the offer of a better model, waiting for the introduction to close
    private val ticker = Handler(Looper.getMainLooper())
    private val beat = object : Runnable {
        override fun run() {
            // While listening the level comes from the microphone, while speaking from the voice itself (the phone's voice gives a beat for each
            // word, which fades here). A phone voice that tells nothing at all gets a steady beat, so the orb never stands still while it talks.
            val now = SystemClock.uptimeMillis()
            when (orb.state) {
                OrbState.SPEAKING ->
                    if (now - maxOf(speechLevelAt, speakingSince) > 1500) {
                        setLevel((0.4 + 0.35 * Math.sin(now / 90.0) + 0.15 * Math.random()).toFloat().coerceIn(0f, 1f))
                    } else if (now - speechLevelAt > 90 && orb.level > 0f) {
                        setLevel(if (orb.level < 0.03f) 0f else orb.level * 0.72f)
                    }
                OrbState.LISTENING -> {}
                else -> if (orb.level != 0f) setLevel(0f)
            }
            ticker.postDelayed(this, 70)
        }
    }
    private var speechLevelAt = 0L // when its own voice last told how loud it is
    private var speakingSince = 0L

    /** How loud it is now: moves the orb and the bars together. */
    private fun setLevel(v: Float) {
        orb.level = v
        activity.level = v
    }

    private var downloading: ModelInfo? = null
    @Volatile
    private var cancelDownload = false

    /** What the model is told first: who it is, the day and the time (it cannot know them otherwise), and what the person wants it to keep in mind. */
    private fun systemPrompt(): String {
        val about = prefs.getString("about", "").orEmpty().trim()
        return "You are Scorpion, a helpful AI assistant that runs privately on this phone. Be clear and concise, and answer in the language the person writes in." +
            " Today is " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date()) + ", and the time is " + SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date()) + "." +
            (if (about.isEmpty()) "" else "\n\nThe person you talk with wrote this about themselves and how you should answer:\n$about")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        Fonts.load(this)
        store = ModelStore(this)
        prefs = getSharedPreferences("scorpion", MODE_PRIVATE)
        palette = Themes.resolve(prefs.getString("theme", null), prefs.getString("mode", null), isSystemDark())
        phone = phoneInfo(this)
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys are for its voice, also while it is quiet
        chats = ChatStore(File(filesDir, "chats"))
        chats.takeOver(File(filesDir, "chat.json"))
        chat = chats.all().firstOrNull() ?: chats.fresh()
        buildUi()
        voice = Voice(
            this,
            onPartial = { s ->
                input.setText(s)
                input.setSelection(s.length)
                if (orbFull) setCaption(s)
            },
            onHeard = { s ->
                input.setText("")
                quietSince = 0L
                if (conversing && isStopPhrase(s)) {
                    endConversation("Conversation ended.")
                } else {
                    speakNext = true
                    send(s)
                }
            },
            onListening = { on ->
                listening = on
                updateTalkButtons()
                refreshOrb()
            },
            onLevel = { v -> if (orb.state == OrbState.LISTENING) setLevel(v) },
            onSpeechLevel = { v ->
                if (orb.state == OrbState.SPEAKING) {
                    speechLevelAt = SystemClock.uptimeMillis()
                    setLevel(v)
                }
            },
            onProblem = { msg ->
                toast(msg)
                if (conversing) endConversation("Conversation ended.")
            },
            onSilence = {
                // In a conversation: nothing heard once is fine, twice ends it.
                if (conversing) {
                    if (quietSince > 0 && System.currentTimeMillis() - quietSince >= 15000) endConversation("Conversation ended: nothing heard for 15 seconds.") else resumeConversation()
                }
            },
        )
        orb.look = prefs.getString("look", "classic") ?: "classic"
        orb.onProblem = { msg ->
            // Told a couple of times at most: the details are always under Menu, Orb diagnostics.
            if (orbProblems++ < 2) toast("The orb had a problem: " + msg.take(140))
        }
        setOrbFull(prefs.getBoolean("orbfull", true)) // the orb (or the humanoid) fills the phone, unless that was switched off in the menu
        applyOrbColour()
        voice.setRate(prefs.getFloat("rate", 1f))
        voice.setPitch(prefs.getFloat("pitch", 1f))
        voice.useVoice(prefs.getString("tts_voice", null))
        unlock = Unlock(this, prefs) { refreshUnlockDialog() }
        unlock.start()
        neural = NeuralVoice(this)
        // The natural voice runs in a process of its own: when that one fails, only the voice is lost, and the phone's own voice takes over.
        neural.onCrash = {
            if (prefs.getBoolean("neural", true)) {
                // Once can be bad luck (the phone was out of memory, say): it is started again. Twice in a row, and it stays off.
                if (naturalCrashes++ == 0) {
                    ticker.postDelayed({ if (prefs.getBoolean("neural", true) && !isDestroyed) setNeural(true) }, 3000)
                } else {
                    prefs.edit().putBoolean("neural", false).apply()
                    toast("The natural voice stopped working, so the phone's own voice is used now. You can try the natural voice again in the menu.")
                }
            }
        }
        neural.speakerId = prefs.getInt("neural_speaker", 3)
        neural.speed = prefs.getFloat("rate", 1f)
        voice.neural = neural
        // The natural voice comes inside the app: unpack it on the first start (a few seconds, in the background), then use it unless it was switched off.
        if (prefs.getBoolean("neural", true)) {
            naturalStarting = true
            Thread {
                val problem = if (neural.installed()) null else if (neural.bundled()) neural.extractBundled() else "missing"
                runOnUiThread {
                    naturalStarting = false
                    if (problem == null && prefs.getBoolean("neural", true) && !isDestroyed) setNeural(true) else voice.voiceReady()
                }
            }.start()
        }
        wake = WakeWord(
            this,
            onWake = { rest -> heardWakeWord(rest) },
            onHeardText = { text -> setStatus("Heard: \"" + text.take(60) + "\" (say Hey Scorpion)") },
            onProblem = { msg ->
                prefs.edit().putBoolean("wake", false).apply()
                syncScreen()
                toast(msg)
            },
        )
        syncScreen()
        face = FaceTrack(this) { seen -> runOnUiThread { onFace(seen) } }
        val shared = savedInstanceState == null && takeShared(intent)
        // The spoken hello, once, when the app starts (not when it is turned around, comes back, or is asked about something from another app).
        if (savedInstanceState == null && !shared && prefs.getBoolean("intro", true)) introduce()
        showChat()
        loadFirstModel()
        updateButtons()
    }

    override fun onPause() {
        resumed = false
        if (conversing) endConversation("Conversation ended.") else if (listening) voice.cancelListening()
        applyWake() // the microphone is let go of at once when the app is left
        applyFace() // and so is the camera
        orb.pause()
        ticker.removeCallbacks(beat)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        unlock.restore()
        orb.resume()
        ticker.removeCallbacks(beat)
        ticker.post(beat)
        syncWake()
        applyFace()
    }

    /** Another app shared some text while this one was open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeShared(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (prefs.getString("mode", null) == "system") applyPalette() // the phone went dark or light
    }

    /** Text that was shared with the app, or selected in another one: it goes into the text box, to be sent (or not) by the person. */
    private fun takeShared(intent: Intent?): Boolean {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }?.trim()?.take(20_000)
        if (text.isNullOrEmpty()) return false
        if (conversing) endConversation("Conversation ended.")
        input.setText(text + "\n\n")
        input.setSelection(input.text.length)
        startTyping()
        return true
    }

    /** The text box, with the keyboard up. */
    private fun startTyping() {
        if (orbFull) showControls()
        input.requestFocus()
        input.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0) }, 200)
    }

    override fun onDestroy() {
        ticker.removeCallbacksAndMessages(null)
        cancelDownload = true // (what is here is kept, and continued the next time)
        wake.stop()
        face.stop()
        voice.close()
        unlock.close()
        Brain.stop()
        orb.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- screen

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(palette.bg)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }

        header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(12), dp(8), dp(12), dp(4))
        logo = LogoView(this, palette)
        header.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(4) })
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.setPadding(dp(10), 0, dp(8), 0)
        titleText = TextView(this)
        titleText.text = "Scorpion"
        titleText.typeface = Fonts.display
        titleText.textSize = 32f
        statusText = TextView(this)
        statusText.typeface = Fonts.mono
        statusText.textSize = 11f
        titles.addView(titleText)
        titles.addView(statusText)
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        menuBtn = Button(this)
        menuBtn.text = "Menu"
        menuBtn.setOnClickListener { openMenu() }
        header.addView(menuBtn)
        root.addView(header)

        // The orb (or the humanoid): small above the chat, or filling the phone in the orb screen. Tap it to talk.
        orb = OrbWeb(this) { onOrbTap() }
        orbHolder = FrameLayout(this)
        orbHolder.addView(orb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Bars while it listens or speaks, dots while it thinks and writes: so it is clear at a glance what it is doing.
        activity = ActivityBars(this)
        orbHolder.addView(activity, FrameLayout.LayoutParams(dp(150), dp(60), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        caption = TextView(this)
        caption.typeface = Fonts.display
        val tablet = resources.configuration.smallestScreenWidthDp >= 600
        caption.textSize = if (tablet) 32f else 23f
        caption.maxWidth = dp(if (tablet) 760 else 600)
        caption.setLineSpacing(0f, 1.1f)
        caption.gravity = Gravity.CENTER
        caption.maxLines = 7 // a longer answer can be scrolled
        caption.movementMethod = ScrollingMovementMethod()
        caption.setOnClickListener { onOrbTap() }
        caption.setPadding(dp(24), dp(14), dp(24), dp(14))
        caption.setTextColor(0xFFFFFFFF.toInt())
        val fade = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC05070D.toInt()))
        caption.background = fade
        caption.visibility = View.GONE
        orbHolder.addView(caption, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(96) })
        micFab = Button(this)
        micFab.text = "Talk"
        micFab.visibility = View.GONE
        micFab.setOnClickListener { micClicked() }
        orbHolder.addView(micFab, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(32) })
        floaters = LinearLayout(this)
        floaters.orientation = LinearLayout.HORIZONTAL
        floaters.visibility = View.GONE
        for ((label, action) in listOf<Pair<String, () -> Unit>>("Full screen" to { setOrbFull(true) }, "Chat" to { setOrbFull(false) }, "Type" to { startTyping() }, "Menu" to { openMenu() })) {
            val b = TextView(this)
            b.text = label
            b.typeface = Fonts.mono
            b.textSize = 12f
            b.setTextColor(0xCCFFFFFF.toInt())
            b.setPadding(dp(12), dp(8), dp(12), dp(8))
            b.minHeight = dp(48)
            b.gravity = Gravity.CENTER
            b.setOnClickListener { action() }
            floaters.addView(b)
        }
        orbHolder.addView(floaters, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { topMargin = dp(28); marginEnd = dp(8) })
        root.addView(orbHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 1000
        progress.visibility = View.GONE
        // A rounded bar in the theme's colours (the accent on a dim track): easy to see, not the thin grey default.
        fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(5).toFloat() }
        progress.progressDrawable = LayerDrawable(
            arrayOf(
                pill(palette.line),
                android.graphics.drawable.ClipDrawable(pill(palette.accent), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL),
            ),
        ).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply { setMargins(dp(12), dp(4), dp(12), dp(4)) })

        scroll = ScrollView(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(4), dp(12), dp(8))
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), dp(4), dp(8), dp(8))
        input = EditText(this)
        input.hint = "Ask anything"
        input.typeface = Fonts.body
        input.textSize = 16f
        input.setPadding(dp(14), dp(12), dp(14), dp(12))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        micBtn = Button(this)
        micBtn.text = "Talk"
        micBtn.setOnClickListener { micClicked() }
        bar.addView(micBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        sendBtn = Button(this)
        sendBtn.text = "Send"
        sendBtn.setOnClickListener {
            if (generating) stopAnswer() else send(input.text.toString())
        }
        bar.addView(sendBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        root.addView(bar)

        frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        applyTheme()

        // The welcome: the ball swells in over the app, the name appears, and it all fades away (a tap skips it).
        if (prefs.getBoolean("welcome", true)) {
            val splash = Splash(this, palette) { afterWelcome() }
            frame.addView(splash, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            splash.play()
        } else {
            frame.post { afterWelcome() }
        }
    }

    private fun addBubble(text: String, mine: Boolean): TextView {
        val tv = TextView(this)
        if (mine) tv.text = text else setAnswer(tv, text)
        tv.typeface = Fonts.body
        tv.textSize = 16.5f
        tv.setLineSpacing(0f, 1.18f)
        tv.tag = if (mine) "mine" else "bot"
        tv.setTextIsSelectable(true)
        if (mine) tv.setPadding(dp(14), dp(10), dp(14), dp(10)) else tv.setPadding(dp(16), dp(2), dp(8), dp(2))
        styleBubble(tv, mine)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (mine) Gravity.END else Gravity.START
        lp.topMargin = dp(10)
        lp.bottomMargin = dp(10)
        if (mine) lp.marginStart = dp(48) else lp.marginEnd = dp(48)
        list.addView(tv, lp)
        scrollDown()
        return tv
    }

    /** Puts an answer on the screen, with its bold words, lists and code. */
    private fun setAnswer(tv: TextView, text: String) {
        written[tv] = text
        tv.text = richText(Markdown.parse(text), palette, resources.displayMetrics.density)
    }

    /** The text under the orb. With [follow] the end of a long answer stays in view while it is written, unless it was scrolled back. */
    private fun setCaption(raw: String, follow: Boolean = false) {
        fun lowest() = ((caption.layout?.height ?: 0) - (caption.height - caption.totalPaddingTop - caption.totalPaddingBottom)).coerceAtLeast(0)
        val atEnd = caption.scrollY >= lowest() - dp(40)
        // (The orb screen is dark in every theme, so its code and quotes take the dark colours.)
        caption.text = richText(Markdown.parse(raw), Themes.resolve(palette.id, "dark", true), resources.displayMetrics.density)
        if (!follow) caption.scrollTo(0, 0) else if (atEnd) caption.post { caption.scrollTo(0, lowest()) }
    }

    /** True when the end of the conversation is in view: only then does the page follow an answer being written. */
    private fun atBottom() = list.height - scroll.scrollY - scroll.height < dp(100)

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setStatus(s: String) {
        statusText.text = s
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    private fun refreshOrb() {
        val before = orb.state
        orb.state = when {
            listening -> OrbState.LISTENING
            speaking -> OrbState.SPEAKING
            generating || modelLoading -> OrbState.THINKING
            else -> OrbState.IDLE
        }
        if (orb.state == OrbState.SPEAKING && before != OrbState.SPEAKING) speakingSince = SystemClock.uptimeMillis()
        activity.state = orb.state
        syncWake()
    }

    // ---------------------------------------------------------------- face tracking

    private fun faceVisible(): Boolean = face.running && faceCount > 0 && System.currentTimeMillis() - faceSeenAt < 3000

    /** Starts or stops the camera: on only while the app is open and face tracking is switched on. */
    private fun applyFace() {
        val want = prefs.getBoolean("face", false) && resumed && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (want && !face.running) face.start() else if (!want && face.running) {
            face.stop()
            faceCount = 0
            faceToldSeen = false
            orb.gaze(0f, 0f)
            syncWake()
        }
    }

    /** What the camera sees (null: nobody). The orb looks at the face, and a few things follow from there. */
    private fun onFace(seen: FaceTrack.Face?) {
        val now = System.currentTimeMillis()
        if (seen == null) {
            if (faceCount > 0 && now - faceSeenAt > 1500) {
                faceCount = 0
                orb.gaze(0f, 0f)
                syncWake()
            }
            return
        }
        val appeared = faceCount == 0
        if (appeared && !faceToldSeen) {
            faceToldSeen = true
            toast("I can see you")
        }
        val away = if (faceSeenAt == 0L) Long.MAX_VALUE else now - faceSeenAt
        faceCount = seen.count
        faceSeenAt = now
        orb.gaze(seen.x, seen.y)
        if (appeared) syncWake() // for "listen only when I am looking at it"
        val idle = !generating && !speaking && !listening && !modelLoading
        // Somebody turns up after a while: say hello (if that is switched on).
        if (appeared && away > 60_000 && idle && prefs.getBoolean("greet", false) && now - lastGreetAt > 60_000) {
            lastGreetAt = now
            orb.react("wave")
            sayAloud("Hello!")
        }
        // A smile: the orb answers with a nod (or a ring), now and then.
        if (seen.smile > 0.85f && idle && now - lastSmileAt > 8000) {
            lastSmileAt = now
            orb.react("nod")
        }
    }

    /** Turns face tracking on or off (asks for the camera the first time). */
    private fun setFace(on: Boolean) {
        if (!on) {
            prefs.edit().putBoolean("face", false).apply()
            applyFace()
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        prefs.edit().putBoolean("face", true).apply()
        applyFace()
        toast("Face tracking is on: look at the front camera")
    }

    /** Says something short out loud now. */
    private fun sayAloud(text: String) {
        voice.afterReady {
            speaking = true
            refreshOrb()
            voice.startStream {
                speaking = false
                refreshOrb()
            }
            voice.enqueue(text)
            voice.closeStream()
        }
    }

    // ---------------------------------------------------------------- always listening

    /** Looks at what the app is doing a moment from now, and starts or stops the wake word listener to match. */
    private fun syncWake() {
        ticker.removeCallbacks(syncRunnable)
        ticker.postDelayed(syncRunnable, 400)
    }

    private fun applyWake() {
        val want = prefs.getBoolean("wake", false) && resumed && !generating && !speaking && !listening && !modelLoading && !wakeHold && !conversing && (!prefs.getBoolean("facegate", false) || faceVisible())
        if (want && !wake.active) {
            wake.start()
            if (wake.active) setStatus("Listening: say \"Hey Scorpion\" or \"Scorpion\"")
        } else if (!want && wake.active) {
            wake.stop()
        }
    }

    /** "Hey Scorpion" was heard. With a question after it, answer it; on its own, listen for the question. */
    private fun heardWakeWord(rest: String) {
        if (rest.isNotEmpty()) {
            speakNext = true
            send(rest)
        } else {
            // The wake word recognizer was only just let go of: starting the next one at once gives "busy" (code 8). Wait a moment, and keep
            // the wake word listener from starting again meanwhile.
            wakeHold = true
            chime()
            ticker.postDelayed({
                wakeHold = false
                voice.listen()
            }, 700)
        }
        syncWake()
    }

    /** A short sound to say that it is listening now. */
    private fun chime() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            ticker.postDelayed({ tone.release() }, 400)
        } catch (_: Exception) { /* no sound: it still listens */ }
    }

    /** The screen stays on while it always listens, and during a download (with the screen off the phone stops the download). */
    private fun syncScreen() {
        val on = prefs.getBoolean("wake", false) || downloading != null || neuralBusy
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Always listening keeps the microphone on, so it asks first and says what it does: only then the phone's own permission is asked for. */
    private fun askWake() {
        AlertDialog.Builder(this)
            .setTitle("Turn on Always listening?")
            .setMessage("Scorpion will keep the microphone on, while the app is open, to hear \"Hey Scorpion\".\n\nIt uses only the phone's own speech recognition, so no sound leaves the phone. It also keeps the screen on and uses more battery.\n\nYou can turn it off here at any time.")
            .setPositiveButton("Turn on") { _, _ -> setWake(true) }
            .setNegativeButton("Not now", null)
            .show()
    }

    /** Turns always listening on or off. False when it cannot be turned on (the sheet is closed then). */
    private fun setWake(on: Boolean): Boolean {
        if (!on) {
            prefs.edit().putBoolean("wake", false).apply()
            syncScreen()
            syncWake()
            return true
        }
        if (!onDeviceSpeechAvailable(this)) {
            toast("Always listening only works with the phone's own speech recognition, so that nothing is sent away. Install the offline speech pack for your language in the phone's settings (Google app, Settings, Voice, Offline speech recognition), then try again.")
            return false
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_WAKE)
            return true
        }
        prefs.edit().putBoolean("wake", true).apply()
        syncScreen()
        syncWake()
        return true
    }

    /** Runs [block] once the natural voice is ready, when it is on its way; after eight seconds it is not waited for (the phone's voice speaks then). */
    private fun whenNatural(tries: Int = 40, block: () -> Unit) {
        if (tries > 0 && (naturalStarting || neural.loading)) ticker.postDelayed({ whenNatural(tries - 1, block) }, 200) else block()
    }

    /** The spoken hello when the app opens. */
    private fun introduce() {
        val how = if (prefs.getBoolean("wake", false)) "Say hey Scorpion whenever you need me." else "Tap the orb and talk to me."
        whenNatural { if (!generating && !listening && !speaking) sayAloud("Hello, I'm Scorpion. I run privately on this phone. $how") }
    }

    private fun updateButtons() {
        sendBtn.text = if (generating) "Stop" else "Send"
        sendBtn.isEnabled = !modelLoading
        refreshOrb()
    }

    // ---------------------------------------------------------------- chatting

    private fun send(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        if (generating || modelLoading) {
            toast(if (generating) "Still answering: press Stop first." else "The model is still loading. One moment.")
            return
        }
        if (Brain.loadedPath == null) {
            toast("Choose or download a model first: Menu, then Model.")
            return
        }
        input.setText("")
        if (history.isEmpty()) list.removeAllViews() // the greeting
        history.add(Pair("user", text))
        addBubble(text, true)
        chat.changed = System.currentTimeMillis()
        chats.save(chat)
        answer()
    }

    /** Lets the model answer the last thing that was said. */
    private fun answer() {
        val path = Brain.loadedPath ?: return
        if (generating || modelLoading || history.lastOrNull()?.first != "user") return
        voice.stopSpeaking()
        speaking = false
        generating = true
        cutOff = false
        removeActions()
        val mine = chat // the answer belongs to this conversation, also when another one is opened meanwhile
        val view = addBubble("...", false)
        if (orbFull) setCaption("...")
        updateButtons()

        speakAloud = conversing || (speakNext && prefs.getBoolean("voice", true))
        speakNext = false
        spokenTo = 0
        if (speakAloud) voice.startStream {
            speaking = false
            refreshOrb()
            resumeConversation()
        }
        val messages = buildMessages(path)
        val written = StringBuilder()
        val started = System.currentTimeMillis()
        var firstAt = 0L
        var pieces = 0
        var lastShown = 0L
        setStatus("Thinking ...")
        Brain.ready()
        worker.execute {
            Brain.reply(
                messages,
                emit = { piece ->
                    written.append(piece)
                    if (pieces++ == 0) firstAt = System.currentTimeMillis()
                    if (speakAloud) {
                        val chunk = nextSpeech(Markdown.withoutCode(Brain.clean(written.toString())), false)
                        if (chunk != null) runOnUiThread { speakChunk(chunk) }
                    }
                    val now = System.currentTimeMillis()
                    // The screen is updated about ten times a second, not for every word: each update costs time the model could use.
                    if (now - lastShown >= 100) {
                        lastShown = now
                        val shown = Brain.clean(written.toString()).ifEmpty { "..." }
                        val rate = pieces * 1000.0 / (now - firstAt).coerceAtLeast(1)
                        val counted = now - firstAt > 1000
                        runOnUiThread {
                            if (mine === chat && generating) {
                                val follow = atBottom()
                                setAnswer(view, shown)
                                if (orbFull) setCaption(shown, true)
                                if (counted) setStatus("Answering: %.1f tokens per second".format(rate))
                                if (follow) scrollDown()
                            }
                        }
                    }
                },
                finish = { problem ->
                    val finalText = Brain.clean(written.toString()).trimEnd()
                    val seconds = (System.currentTimeMillis() - started) / 1000.0
                    val summary = if (pieces > 0) "Answered in %.0f s (%d tokens, %.1f per second)".format(seconds, pieces, pieces / seconds.coerceAtLeast(0.001)) else null
                    val rest = if (speakAloud) nextSpeech(Markdown.withoutCode(finalText), true) else null
                    runOnUiThread {
                        if (rest != null) speakChunk(rest)
                        if (speakAloud) voice.closeStream()
                        cutOff = pieces >= Prompt.ANSWER * 0.95
                        finishReply(mine, view, finalText, problem)
                        if (summary != null) setStatus(summary)
                    }
                },
            )
        }
    }

    private fun finishReply(mine: Chat, view: TextView, text: String, problem: String?) {
        generating = false
        if (text.isNotEmpty() && mine.id !in deleted) {
            mine.messages.add(Pair("assistant", text))
            mine.changed = System.currentTimeMillis()
            chats.save(mine)
        }
        if (mine === chat) {
            val follow = atBottom()
            val shown = text.ifEmpty { if (problem != null) "Sorry, something went wrong: $problem" else "Stopped before there was an answer." }
            setAnswer(view, shown)
            if (orbFull) setCaption(shown, true)
            showActions(text)
            if (follow) scrollDown()
        }
        updateButtons()
        if (!speakAloud || text.isEmpty()) resumeConversation()
    }

    /** Stops the answer, written and spoken. */
    private fun stopAnswer() {
        speakAloud = false
        voice.stopSpeaking()
        speaking = false
        Brain.stop()
        refreshOrb()
    }

    private fun removeActions() {
        actions?.let { list.removeView(it) }
        actions = null
    }

    /** What can be done with the last answer ([text]; empty when there is none, and it can only be tried again). */
    private fun showActions(text: String) {
        removeActions()
        val line = LinearLayout(this)
        line.orientation = LinearLayout.HORIZONTAL
        val can = ArrayList<Pair<String, () -> Unit>>()
        if (text.isNotEmpty()) {
            if (cutOff) can.add("Continue" to { send("Continue.") })
            can.add("Copy" to { copy(Markdown.parse(text).text) })
            can.add("Listen" to { readAloud(text) })
            can.add("Share" to { share(Markdown.parse(text).text) })
        }
        can.add("Retry" to { retry() })
        for ((label, action) in can) {
            val b = TextView(this)
            b.text = label
            b.typeface = Fonts.mono
            b.textSize = 12f
            b.setTextColor(palette.accentText)
            b.gravity = Gravity.CENTER
            b.minHeight = dp(48)
            b.setPadding(dp(10), 0, dp(10), 0)
            b.setOnClickListener { action() }
            line.addView(b)
        }
        // On a narrow screen, or with large letters, the row can be pushed sideways.
        val holder = LinearLayout(this)
        val scroller = android.widget.HorizontalScrollView(this)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(line)
        holder.addView(scroller)
        list.addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        actions = holder
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Scorpion", text))
        if (Build.VERSION.SDK_INT < 33) toast("Copied") // newer phones say so themselves
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "Share"))
    }

    /** Says an answer aloud, or stops saying it. */
    private fun readAloud(text: String) {
        if (generating || listening) return
        if (speaking) {
            voice.stopSpeaking()
            speaking = false
            refreshOrb()
            return
        }
        sayAloud(Markdown.withoutCode(text))
    }

    /** Asks for another answer to the same question. */
    private fun retry() {
        if (generating || modelLoading) return
        if (history.lastOrNull()?.first == "assistant") history.removeAt(history.size - 1)
        showChat()
        answer()
    }

    // ---------------------------------------------------------------- conversations

    /** Puts the conversation on the screen: its last part, with the earlier part one tap away. */
    private fun showChat(all: Boolean = false) {
        list.removeAllViews()
        written.clear()
        actions = null
        cutOff = false
        val from = if (all) 0 else (history.size - 40).coerceAtLeast(0)
        if (from > 0) addPrompt("Show the earlier messages (" + from + ")") {
            showChat(true)
            scroll.post { scroll.scrollTo(0, 0) }
        }
        for (i in from until history.size) addBubble(history[i].second, history[i].first == "user")
        if (history.isEmpty()) {
            if (prefs.getBoolean("greeted", false)) {
                addBubble("What shall we talk about?", false)
            } else {
                prefs.edit().putBoolean("greeted", true).apply()
                addBubble("Hi, I'm Scorpion. I run on this phone, so what we say stays here. I come with a light model, so we can talk right away with no internet. For better answers, open Menu, then Model, and download a larger one when you have Wi-Fi.", false)
            }
            for (s in listOf("Explain how rainbows form", "Help me write a kind birthday message", "Give me an idea for dinner tonight")) addPrompt(s) { send(s) }
        } else if (!generating) {
            showActions(history.last().let { if (it.first == "assistant") it.second else "" })
        }
        if (orbFull) setCaption(history.lastOrNull { it.first == "assistant" }?.second ?: "")
        scrollDown()
    }

    /** A line in the conversation that can be tapped. */
    private fun addPrompt(text: String, onClick: () -> Unit) {
        val tv = TextView(this)
        tv.text = text
        tv.typeface = Fonts.body
        tv.textSize = 15f
        tv.tag = "prompt"
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.minHeight = dp(48)
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        tv.setOnClickListener { onClick() }
        styleBubble(tv, false)
        list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun openChat(c: Chat) {
        if (conversing) endConversation("Conversation ended.")
        if (generating) stopAnswer() else if (speaking) micClicked()
        chat = c
        showChat()
    }

    private fun openChats(back: (() -> Unit)? = { openMenu() }) {
        val all = chats.all()
        showSheet(this, palette, "Chats", back) {
            row("New chat", null, null, onClick = { openChat(chats.fresh()) })
            if (all.isEmpty()) return@showSheet note("Your conversations are kept here, only on this phone.")
            var found: android.widget.LinearLayout? = null
            fun fill(words: String) {
                val into = found ?: return
                into.removeAllViews()
                val hits = all.filter { c -> words.isBlank() || c.messages.any { it.second.contains(words.trim(), ignoreCase = true) } }
                into(into) {
                    if (hits.isEmpty()) note("Nothing found.")
                    for (c in hits.take(200)) {
                        val time = if (System.currentTimeMillis() - c.changed < DateUtils.MINUTE_IN_MILLIS) "Just now" else DateUtils.getRelativeTimeSpanString(c.changed, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                        row(c.title, time + ", " + c.messages.size + (if (c.messages.size == 1) " message" else " messages"), if (c.id == chat.id) "Open" else null, onHold = {
                            close()
                            deleteChat(c, back)
                        }, onClick = { openChat(c) })
                    }
                }
            }
            field("Search in your chats") { fill(it) }
            note("Hold a chat to delete it.")
            found = region()
            fill("")
            row("Delete all chats", "Every conversation on this phone", null, onClick = {
                confirm("Delete all chats?", "All " + all.size + " of your conversations are deleted from this phone. This cannot be undone.", "Delete all") {
                    all.forEach { deleted.add(it.id) }
                    deleted.add(chat.id)
                    chats.deleteAll()
                    openChat(chats.fresh())
                }
            })
        }
    }

    private fun deleteChat(c: Chat, back: (() -> Unit)?) {
        confirm("Delete this chat?", "\"" + c.title + "\"\n\nThis cannot be undone.", "Delete", { openChats(back) }) {
            deleted.add(c.id)
            chats.delete(c.id)
            if (c.id == chat.id) openChat(chats.fresh())
            openChats(back)
        }
    }

    private fun confirm(title: String, text: String, yes: String, onNo: () -> Unit = {}, onYes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text)
            .setPositiveButton(yes) { _, _ -> onYes() }
            .setNegativeButton("Keep") { _, _ -> onNo() }
            .show()
    }

    /** What the person wants the model to keep in mind in every chat. */
    private fun openInstructions() {
        val box = EditText(this)
        box.setText(prefs.getString("about", ""))
        box.hint = "For example: My name is Sam. I am learning Spanish. Keep answers short."
        box.typeface = Fonts.body
        box.textSize = 16f
        box.minLines = 4
        box.maxLines = 8
        box.gravity = Gravity.TOP
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        box.filters = arrayOf(android.text.InputFilter.LengthFilter(800))
        val around = FrameLayout(this)
        around.setPadding(dp(20), dp(8), dp(20), 0)
        around.addView(box)
        AlertDialog.Builder(this).setTitle("About you").setMessage("Scorpion keeps this in mind in every chat. It stays on this phone.").setView(around)
            .setPositiveButton("Save") { _, _ -> prefs.edit().putString("about", box.text.toString().trim()).apply() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private val recalls = listOf(2500 to "Normal", 5000 to "Longer", 7000 to "Longest")

    private fun recallName() = recalls.firstOrNull { it.first == prefs.getInt("recall", 2500) }?.second ?: "Normal"

    private fun openRecall() {
        showSheet(this, palette, "Memory", { openMenu() }) {
            note("How much of the conversation the model reads again before each answer. More means that it remembers further back, and that you wait longer for an answer to begin.")
            for ((n, name) in recalls) {
                row(name, "About the last " + n / 5 / 100 * 100 + " words", if (name == recallName()) "Selected" else null, onClick = { prefs.edit().putInt("recall", n).apply() })
            }
        }
    }

    /** The orb screen: the orb (or humanoid) fills the phone with the answer under it; otherwise it is small above the chat. */
    private fun setOrbFull(on: Boolean) {
        orbFull = on
        prefs.edit().putBoolean("orbfull", on).apply()
        scroll.visibility = if (on) View.GONE else View.VISIBLE
        caption.visibility = if (on) View.VISIBLE else View.GONE
        micFab.visibility = if (on) View.VISIBLE else View.GONE
        moveControls(on)
        orbHolder.layoutParams = if (on) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170))
        root.setBackgroundColor(if (on) 0xFF05070D.toInt() else palette.bg)
        immersive(on)
        // Below the menu bar and the Type and Menu buttons in the orb screen; at the top of the small orb otherwise.
        activity.layoutParams = (activity.layoutParams as FrameLayout.LayoutParams).apply { topMargin = dp(if (on) 88 else 6) }
        if (on) {
            setCaption(history.lastOrNull { it.first == "assistant" }?.second ?: "")
            controlsShown = false
            header.visibility = View.GONE
            bar.visibility = View.GONE
            header.alpha = 0f
            bar.alpha = 0f
        } else {
            ticker.removeCallbacks(hideControlsRunnable)
            controlsShown = true
            header.alpha = 1f
            bar.alpha = 1f
            header.visibility = View.VISIBLE
            bar.visibility = View.VISIBLE
        }
        updateFloaters()
    }

    private fun updateFloaters() {
        // In the orb screen: Chat, Type and Menu, while the menu bar and the text box are hidden. Over the small orb: the way back to the full screen.
        for (i in 0 until floaters.childCount) floaters.getChildAt(i).visibility = if ((i == 0) != orbFull) View.VISIBLE else View.GONE
        floaters.visibility = if (orbFull && controlsShown) View.GONE else View.VISIBLE
        floaters.layoutParams = (floaters.layoutParams as FrameLayout.LayoutParams).apply { topMargin = dp(if (orbFull) 28 else 0) }
    }

    /** In the orb screen the menu bar and the text box float over the orb (it fills the whole phone); otherwise they are in the page as usual. */
    private fun moveControls(floating: Boolean) {
        (header.parent as? ViewGroup)?.removeView(header)
        (bar.parent as? ViewGroup)?.removeView(bar)
        if (floating) {
            orbHolder.addView(header, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            orbHolder.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            header.setBackgroundColor(0xB005070D.toInt())
            bar.setBackgroundColor(0xB005070D.toInt())
            val keep = View.OnTouchListener { _, _ ->
                scheduleHide()
                false
            }
            header.setOnTouchListener(keep)
            bar.setOnTouchListener(keep)
        } else {
            header.background = null
            bar.background = null
            header.setOnTouchListener(null)
            bar.setOnTouchListener(null)
            root.addView(header, 0)
            root.addView(bar)
        }
    }

    /** The menu bar and the text box come back (a tap on the orb), and hide again after a few seconds. */
    private fun showControls() {
        controlsShown = true
        updateFloaters()
        header.visibility = View.VISIBLE
        bar.visibility = View.VISIBLE
        header.animate().alpha(1f).setDuration(180).start()
        bar.animate().alpha(1f).setDuration(180).start()
        scheduleHide()
    }

    private fun scheduleHide() {
        ticker.removeCallbacks(hideControlsRunnable)
        if (orbFull) ticker.postDelayed(hideControlsRunnable, 4000)
    }

    private fun hideControls() {
        if (!orbFull) return
        // Not while something is being typed, or while the phone is listening for what is said.
        if (input.hasFocus() || listening) {
            scheduleHide()
            return
        }
        controlsShown = false
        updateFloaters()
        header.animate().alpha(0f).setDuration(260).withEndAction { if (!controlsShown) header.visibility = View.GONE }.start()
        bar.animate().alpha(0f).setDuration(260).withEndAction { if (!controlsShown) bar.visibility = View.GONE }.start()
    }

    /** A tap on the orb talks to it, or stops it (listening, speaking, or still thinking). */
    private fun onOrbTap() {
        if (!generating) {
            micClicked()
            return
        }
        stopAnswer() // (in a conversation it listens for the next thing then)
    }

    /** Full screen: the status bar and the navigation bar go away (a swipe from the edge brings them back for a moment). */
    private fun immersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController ?: return
            if (on) {
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsets.Type.systemBars())
            } else {
                c.show(WindowInsets.Type.systemBars())
            }
        }
    }

    private fun speakChunk(chunk: String) {
        if (!speakAloud) return // it was stopped a moment ago
        speaking = true
        refreshOrb()
        voice.enqueue(chunk)
    }

    /**
     * The next piece of the answer to say aloud: whole sentences once they are written (a long run without an ending is cut at a comma or
     * a space), never a tiny piece (it sounds choppy), and everything that is left when [last]. null when nothing is ready yet.
     */
    private fun nextSpeech(text: String, last: Boolean): String? {
        if (spokenTo >= text.length) return null
        val rest = text.substring(spokenTo)
        var cut = -1
        for (i in rest.indices) {
            val c = rest[i]
            val ends = ((c == '.' || c == '!' || c == '?' || c == ':' || c == ';') && (i == rest.length - 1 || rest[i + 1].isWhitespace())) || c == '\u000A'
            if (ends) cut = i + 1
        }
        if (cut < 0 && rest.length > 140) {
            val comma = rest.lastIndexOf(", ")
            val space = rest.lastIndexOf(' ')
            cut = if (comma > 40) comma + 1 else if (space > 40) space else -1
        }
        if (last) cut = rest.length
        if (cut <= 0) return null
        if (!last && cut < 25) return null
        spokenTo += cut
        return rest.substring(0, cut)
    }

    /** The system prompt and as much of the conversation as fits the model's memory (newest first). */
    private fun buildMessages(modelPath: String): List<Pair<String, String>> {
        val system = systemPrompt()
        // Every answer starts by reading the whole conversation again, so a long one makes each answer slower: only the recent part is kept.
        val choice = Prompt.pick(history, system, prefs.getInt("recall", 2500))
        if (choice.shortened) toast("That is more than the model can read at once: the middle part is left out.")
        val picked = choice.messages.toMutableList()
        // (The 2507 "Instruct" versions have no thinking phase, so they need no switch.)
        // (Qwen3.5 models turn their thinking off differently: Brain.reply skips it.)
        if (modelPath.contains("Qwen3", ignoreCase = true) && !modelPath.contains("Qwen3.5", ignoreCase = true) && !modelPath.contains("2507") && picked.isNotEmpty() && picked.last().first == "user") {
            // Qwen3 can "think" for a long time first: on a phone, answer straight away.
            picked[picked.size - 1] = Pair("user", picked.last().second + " /no_think")
        }
        return listOf(Pair("system", system)) + picked
    }

    // ---------------------------------------------------------------- voice

    /**
     * The Talk button starts a conversation: it listens, answers aloud, and listens again by itself, until End is pressed, a stop word is said
     * ("stop", "goodbye", "end conversation"), or two turns in a row pass in silence.
     */
    private fun micClicked() {
        if (conversing) {
            endConversation("Conversation ended.")
            return
        }
        if (listening) {
            voice.stopListening()
            return
        }
        if (speaking) {
            speakAloud = false
            voice.stopSpeaking()
            speaking = false
            refreshOrb()
            return
        }
        if (generating || modelLoading) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startConversation()
    }

    private fun startConversation() {
        conversing = true
        quietSince = System.currentTimeMillis()
        speakNext = true
        wake.stop()
        updateTalkButtons()
        setStatus("Listening: tap the orb to stop. It stops by itself after 15 seconds of silence.")
        voice.listen()
    }

    private fun endConversation(message: String) {
        if (!conversing) return
        conversing = false
        speakAloud = false // the rest of an answer still being written is not read out
        speakNext = false
        voice.cancelListening()
        voice.stopSpeaking()
        speaking = false
        updateTalkButtons()
        refreshOrb()
        setStatus(message)
    }

    /** After an answer (or a silence): listen again, a moment later so that the end of its own voice is not heard. */
    private fun resumeConversation() {
        if (!conversing) return
        ticker.postDelayed({
            if (conversing && !generating && !speaking && !listening && !modelLoading) {
                if (quietSince == 0L) quietSince = System.currentTimeMillis()
                voice.listen()
            }
        }, 500)
    }

    private fun isStopPhrase(heard: String): Boolean {
        val said = heard.lowercase().trim().trimEnd('.', '!', '?', ',')
        return said in setOf("stop", "stop listening", "end conversation", "end the conversation", "goodbye", "good bye", "bye", "that's all", "thats all", "that is all")
    }

    private fun updateTalkButtons() {
        micBtn.text = if (conversing) "End" else "Talk"
        micFab.text = micBtn.text
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val allowed = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQ_CAMERA) {
            if (allowed) setFace(true) else toast("Without the camera there is no face tracking.")
        } else if (requestCode == REQ_WAKE) {
            if (allowed) {
                setWake(true)
            } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                // The phone will not ask again: the only way is the app's page in its settings.
                AlertDialog.Builder(this)
                    .setTitle("The microphone is blocked")
                    .setMessage("Always listening needs the microphone, and the phone is set not to ask again. Open the app's settings, choose Permissions, and allow the Microphone.")
                    .setPositiveButton("Open settings") { _, _ ->
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    }
                    .setNegativeButton("Not now", null)
                    .show()
            } else {
                toast("Without the microphone I can't listen for you.")
            }
        } else if (requestCode == REQ_MIC && allowed) {
            startConversation()
        } else if (requestCode == REQ_MIC) {
            toast("Without the microphone I can't hear you, but typing works.")
        }
    }

    // ---------------------------------------------------------------- models

    /**
     * Starts the model that was used last. One that closed the app twice in a row while it was loading (too big for the memory, mostly) is not
     * tried a third time: otherwise the app could never be opened again.
     */
    private fun loadFirstModel() {
        val saved = prefs.getString("model", null)?.let { File(it) }?.takeIf { it.exists() }
        val died = if (firstStart) prefs.getString("loading", null) else null
        firstStart = false
        val times = if (died == null) 0 else prefs.getInt("loadfails", 0) + 1
        prefs.edit().putInt("loadfails", times).remove("loading").apply()
        if (died != null && times >= 2) {
            prefs.edit().putInt("loadfails", 0).remove("model").apply()
            val name = File(died).name
            if (name != builtIn().file) {
                toast(name.removeSuffix(".gguf") + " closed the app while it was loading, so the built-in model is used. A smaller model may work.")
                useBuiltIn()
            } else {
                setStatus("The model closed the app while it was loading. Close other apps, then choose it again in Menu, Model.")
                updateButtons()
            }
            return
        }
        if (saved != null) loadModel(saved) else useBuiltIn()
    }

    private fun loadModel(file: File) {
        if (generating) stopAnswer()
        modelLoading = true
        setStatus("Loading ${file.name} ...")
        intro?.setStatus("Loading the model ...")
        intro?.setProgress(-1f)
        updateButtons()
        worker.execute {
            prefs.edit().putString("loading", file.absolutePath).commit() // written down first: see loadFirstModel
            val ok = try { Brain.load(file.absolutePath) } catch (_: Throwable) { false }
            prefs.edit().remove("loading").putInt("loadfails", 0).commit()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                modelLoading = false
                if (ok) {
                    prefs.edit().putString("model", file.absolutePath).apply()
                    setStatus("Ready: ${file.name.removeSuffix(".gguf")}, running on this phone")
                    intro?.finished("Ready: " + file.name.removeSuffix(".gguf"))
                    if (file.name == builtIn().file && !prefs.getBoolean("offered", false)) {
                        prefs.edit().putBoolean("offered", true).apply()
                        // (Not on top of the introduction: it is offered when that is closed.)
                        if (intro != null) upgradeWaiting = true else offerUpgrade()
                    }
                } else {
                    setStatus("That model could not be loaded. Try a smaller one.")
                    intro?.failed("That model could not be loaded. Try a smaller one in the menu.")
                }
                updateButtons()
            }
        }
    }

    /** The introduction shown over the app while a model is installed: a few cards about the app, with the progress under them. */
    private fun showIntro() {
        if (intro != null) return
        val panel = IntroPanel(this, palette) {
            intro = null
            if (upgradeWaiting) {
                upgradeWaiting = false
                offerUpgrade()
            }
        }
        // Above the app, but under the welcome animation while that still plays.
        frame.addView(panel, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        panel.start()
        intro = panel
    }

    private var unlockDialog: AlertDialog? = null
    private var unlockFor: ModelInfo? = null

    /** The first model (the one that used to be built in) is free; in the Google Play build the others need the one-time unlock. */
    private fun needsUnlock(m: ModelInfo): Boolean = BuildConfig.STORE && !m.bundled && !unlock.unlocked

    private fun showUnlock(m: ModelInfo) {
        unlockFor = m
        unlockDialog?.dismiss()
        unlockDialog = AlertDialog.Builder(this)
            .setTitle("Unlock every model")
            .setMessage(unlockText())
            .setPositiveButton(if (unlock.price.isEmpty()) "Unlock" else "Unlock for " + unlock.price, null)
            .setNegativeButton("Not now", null)
            .create()
        unlockDialog?.setOnShowListener {
            // This keeps the dialog open (the answer from Google Play comes a moment later).
            unlockDialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { unlock.buy() }
        }
        unlockDialog?.show()
        // An earlier purchase on this Google account is found by itself: no separate Restore button to press.
        unlock.restore()
    }

    private fun unlockText(): String =
        "One purchase, once, unlocks every other model: bigger and smarter, all running on your phone. If you bought it before, it is found by itself." +
            (if (unlock.message.isNotEmpty()) "\n\n" + unlock.message else "")

    /** Called when Google Play answers: the price, the purchase made, or a problem. */
    private fun refreshUnlockDialog() {
        val d = unlockDialog
        if (d != null && d.isShowing) {
            if (unlock.unlocked) {
                d.dismiss()
                toast("Unlocked. Thank you!")
                unlockFor?.let { startDownload(it) }
                unlockFor = null
            } else {
                d.setMessage(unlockText())
                d.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (unlock.price.isEmpty()) "Unlock" else "Unlock for " + unlock.price
            }
        }
    }

    private fun confirmDownload(m: ModelInfo) {
        if (needsUnlock(m)) {
            showUnlock(m)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Download ${m.name}?")
            .setMessage(
                "${sizeText(m.bytes)} from huggingface.co. Use Wi-Fi. This is the only time Scorpion uses the internet; after it, chats and answers stay on the phone." +
                    (fitNote(m, phone)?.let { "\n\nOn this phone (${phone.summary}) it is $it." } ?: "") +
                    if (m.uncensored) "\n\nThis model has had its refusals removed: it will answer almost anything, including things you may find offensive, and it can be wrong or unsafe. You are responsible for how you use it." else "",
            )
            .setPositiveButton(if (tooBig(m, phone)) "Download anyway" else "Download") { _, _ -> startDownload(m) }
            .setNegativeButton("Not now") { _, _ -> openModels() }
            .show()
    }

    private fun startDownload(m: ModelInfo) {
        if (needsUnlock(m)) {
            showUnlock(m)
            return
        }
        if (downloading != null) {
            toast("A download is already running.")
            return
        }
        downloading = m
        syncScreen()
        cancelDownload = false
        progress.progress = 0
        progress.visibility = View.VISIBLE
        setStatus("Downloading ${m.name} ...")
        showIntro()
        intro?.setStatus("Downloading " + m.name + " ...")
        intro?.setProgress(0f)
        Thread {
            val problem = store.download(
                m,
                { done, total ->
                    runOnUiThread {
                        progress.progress = (done * 1000 / total).toInt()
                        setStatus("Downloading ${m.name}: ${(done * 100 / total)}%, ${sizeText(done)} of ${sizeText(total)}")
                        intro?.setStatus("Downloading " + m.name + ": " + (done * 100 / total) + "%, " + sizeText(done) + " of " + sizeText(total))
                        intro?.setProgress(done.toFloat() / total)
                    }
                },
                { cancelDownload },
                onWaiting = {
                    runOnUiThread {
                        setStatus("The connection dropped. Waiting to go on with ${m.name} ...")
                        intro?.setStatus("The connection dropped. Waiting to go on ...")
                    }
                },
            )
            runOnUiThread {
                downloading = null
                syncScreen()
                if (isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                if (problem == null) {
                    loadModel(store.fileFor(m))
                } else {
                    setStatus(problem)
                    intro?.failed(problem)
                }
            }
        }.start()
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        setStatus("Copying the model file ...")
        progress.progress = 0
        progress.visibility = View.VISIBLE
        Thread {
            val (file, problem) = store.copyIn(uri) { done, total ->
                runOnUiThread {
                    if (total > 0) progress.progress = (done * 1000 / total).toInt().coerceIn(0, 1000)
                    setStatus("Copying the model file: ${sizeText(done)}" + if (total > 0) " of ${sizeText(total)}" else "")
                }
            }
            runOnUiThread {
                progress.visibility = View.GONE
                if (file != null) loadModel(file) else setStatus(problem ?: "The file could not be copied.")
            }
        }.start()
    }

    // ---------------------------------------------------------------- menu

    private val menuScroll = SheetScroll()

    private fun openMenu() {
        val model = Brain.loadedPath?.let { File(it).name.removeSuffix(".gguf") } ?: "none yet"
        val look = if (orb.look == "humanoid") "Humanoid" else "Orb"
        val orbColour = ORB_COLOURS.firstOrNull { it.second == orbColourSetting() }?.first ?: "Custom"
        showSheet(this, palette, "Scorpion", scroll = menuScroll) {
            section("Chat")
            row("New chat", null, null, onClick = { openChat(chats.fresh()) })
            row("Chats", "Open, search or delete your conversations", null, onClick = { openChats() })
            if (history.isNotEmpty()) row("Share this chat", "As text, to an app you choose", null, onClick = { share(chat.asText()) })
            row("About you", "What Scorpion should know, and how it should answer", if (prefs.getString("about", "").isNullOrBlank()) "Empty" else "Set", onClick = { openInstructions() })
            row("Memory", "How far back in a conversation it remembers", recallName(), onClick = { openRecall() })
            section("Model")
            row("Model", "Choose, download or switch the AI that runs on this phone", model, onClick = { openModels() })
            section("Appearance")
            row("Theme", "The colours of the whole app", palette.name, onClick = { openThemes() })
            row("Mode", "Dark, light, or as the phone is set", modeName(), onClick = { openModes() })
            row("Orb look", "The 3D orb or the glowing humanoid", look, onClick = { openLooks() })
            row("Orb colour", null, orbColour, onClick = { openOrbColours() })
            toggle("Orb screen", "The orb fills the phone; the menu and text box hide by themselves", orbFull, onChange = { on -> setOrbFull(on) })
            toggle("Welcome animation", "Shown when the app opens", prefs.getBoolean("welcome", true), onChange = { on -> prefs.edit().putBoolean("welcome", on).apply() })
            section("Voice")
            toggle(
                "Always listening",
                "Say \"Hey Scorpion\" or \"Scorpion\" to talk. Uses the phone's own speech recognition (nothing is sent away) while the app is open, and keeps the screen on",
                prefs.getBoolean("wake", false),
                onChange = { on ->
                    if (on) {
                        close()
                        askWake()
                    } else {
                        setWake(false)
                    }
                },
            )
            toggle("Read answers aloud", "After you speak to it", prefs.getBoolean("voice", true), onChange = { on -> prefs.edit().putBoolean("voice", on).apply() })
            toggle("Spoken hello", "Scorpion introduces itself when the app opens", prefs.getBoolean("intro", true), onChange = { on -> prefs.edit().putBoolean("intro", on).apply() })
            row("Natural voice", "A human-sounding voice that comes with the app and runs on the phone", naturalLabel(), onClick = { openNatural() })
            row("Phone voice", "The voice installed on the phone, used when the natural voice is off", voiceLabel(), onClick = { openVoices() })
            row("Voice speed", null, rateName(prefs.getFloat("rate", 1f)), onClick = { openSpeeds() })
            row("Voice pitch", null, pitchName(prefs.getFloat("pitch", 1f)), onClick = { openPitches() })
            section("Camera")
            toggle(
                "Face tracking",
                "The orb looks at you. The camera is used only while the app is open; pictures are analysed on the phone, never stored or sent",
                prefs.getBoolean("face", false),
                onChange = { on -> setFace(on) },
            )
            toggle("Greet me when I appear", "Says hello when you come back after a minute away", prefs.getBoolean("greet", false), onChange = { on -> prefs.edit().putBoolean("greet", on).apply() })
            toggle(
                "Listen only when I look at it",
                "With Always listening: it hears \"Hey Scorpion\" only while the camera sees your face (needs Face tracking). Fewer false wake-ups, less battery",
                prefs.getBoolean("facegate", false),
                onChange = { on ->
                    prefs.edit().putBoolean("facegate", on).apply()
                    syncWake()
                },
            )
            section("Help")
            row("Voice and camera check", "Shows why the microphone or the camera may not be working", null, onClick = { openChecks() })
            row("Last crash", "Why the app closed the last times (send this if it closes by itself)", null, onClick = {
                val report = CrashLog.report(this@MainActivity)
                AlertDialog.Builder(this@MainActivity).setTitle("Last crash").setMessage(report)
                    .setPositiveButton("OK", null)
                    .setNeutralButton("Copy") { _, _ -> copy(report) }
                    .show()
            })
            row("Orb diagnostics", "What the graphics report: useful if the orb looks wrong", null, onClick = { openOrbDiagnostics() })
            row("About Scorpion", "Version " + versionName(), null, onClick = { openAbout() })
        }
    }

    /** What has to be true for Always listening and Face tracking to work, one line each, so it can be seen what is missing. */
    private fun openChecks() {
        fun yn(b: Boolean) = if (b) "Yes" else "No"
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val offline = onDeviceSpeechAvailable(this)
        val wakeOn = prefs.getBoolean("wake", false)
        val faceOn = prefs.getBoolean("face", false)
        showSheet(this, palette, "Voice and camera check", { openMenu() }) {
            section("Microphone")
            row("Microphone allowed", if (mic) null else "Phone settings, Apps, Scorpion, Permissions, Microphone", yn(mic), keepOpen = true, onClick = {})
            row("Offline speech recognition", if (offline) null else "Needed for Always listening: install the offline pack for your language (Google app, Settings, Voice, Offline speech recognition)", yn(offline), keepOpen = true, onClick = {})
            row("Always listening switched on", "Menu, Voice", yn(wakeOn), keepOpen = true, onClick = {})
            row("Listening right now", if (wakeOn && !wake.active) "It pauses while Scorpion thinks, speaks or listens for a question, and when a model is loading" else null, yn(wake.active), keepOpen = true, onClick = {})
            section("Camera")
            row("Camera allowed", if (cam) null else "Phone settings, Apps, Scorpion, Permissions, Camera", yn(cam), keepOpen = true, onClick = {})
            row("Face tracking switched on", "Menu, Camera", yn(faceOn), keepOpen = true, onClick = {})
            row("Camera running", if (faceOn && !face.running) "It runs only while the app is open and the camera is allowed" else null, yn(face.running), keepOpen = true, onClick = {})
            row("A face is seen right now", if (face.running && !faceVisible()) "Face the front camera in good light, about an arm's length away" else null, if (faceVisible()) "Yes (" + faceCount + ")" else "No", keepOpen = true, onClick = {})
            section("Again")
            row("Check again", null, null, onClick = { openChecks() })
        }
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    /** The categories on the Models sheet. */
    private val modelCategories = listOf(
        "All", "Installed", "Light", "Medium", "Large", "Most accurate", "Fastest",
        "Uncensored", "Standard", "Qwen", "DeepSeek", "Gemma", "Llama",
    ).filter { !BuildConfig.STORE || it != "Uncensored" }

    private fun openModels(start: String = "All") {
        val current = Brain.loadedPath?.let { File(it).name }
        showSheet(this, palette, "Models", { openMenu() }) {
            note("Your phone: " + phone.summary + ". The models run on the phone's processor, so a smaller one answers faster. Pick a category:")
            val list = region()
            fun fill(category: String) {
                list.removeAllViews()
                into(list) { modelsFor(category, current) }
            }
            chips(modelCategories, start) { fill(it) }
            fill(start)
        }
    }

    /** One list under the chips: a flat, sorted list for a category, or the grouped list for "All". */
    private fun SheetBuilder.modelsFor(category: String, current: String?) {
        fun show(title: String, blurb: String, models: List<ModelInfo>) {
            section(title)
            note(blurb)
            if (models.isEmpty()) note("Nothing here yet.")
            for (m in models) modelRow(m, current, null)
        }
        val all = CATALOG
        when (category) {
            "Installed" -> {
                val here = all.filter { store.isInstalled(it) || it.file == current }
                section("On this phone")
                if (here.isEmpty()) note("No model yet. The built-in one is copied out on the first start.")
                for (m in here) modelRow(m, current, null)
                ownFiles(current)
                removable(current)
            }
            "Light" -> show("Light: under 1.5 GB", "The quickest, with the simplest answers. Good for short questions.", all.filter { it.light }.sortedBy { it.bytes })
            "Medium" -> show("Medium: 1.5 to 4.5 GB", "A good balance of answer quality and speed.", all.filter { !it.light && !it.large }.sortedBy { it.bytes })
            "Large" -> show("Large: 9 billion parameters", "The best answers, but a phone's processor runs them slowly and they need a lot of memory.", all.filter { it.large }.sortedBy { it.bytes })
            "Most accurate" -> show(
                "Most accurate first",
                "More parameters usually means more accurate answers. The biggest ones are slow on a phone; each shows how it fits this one.",
                all.sortedWith(compareByDescending<ModelInfo> { it.billions }.thenByDescending { it.bytes }),
            )
            "Fastest" -> show("Fastest first", "Smaller models answer faster: these are sorted by size, smallest first.", all.sortedBy { it.bytes })
            "Uncensored" -> show("Uncensored: refusals removed", "These answer almost anything, and can be wrong or unsafe. You are responsible for how you use them.", all.filter { it.uncensored }.sortedBy { it.bytes })
            "Standard" -> show("Standard", "Models as their makers released them, with their usual safety behaviour.", all.filter { !it.uncensored }.sortedBy { it.bytes })
            "Qwen", "DeepSeek", "Gemma", "Llama" -> show(category, "Models of the " + category + " kind, smallest first.", all.filter { it.family == category }.sortedBy { it.bytes })
            else -> {
                val rec = recommended(phone)
                val best = bestFit(phone)
                section("Built in (works with no internet)")
                modelRow(builtIn(), current, null)
                // (The built-in model is the recommended one on most phones: it is not listed twice.)
                if (rec.file != builtIn().file || best != null) section("Recommended for this phone")
                if (rec.file != builtIn().file) modelRow(rec, current, "Fast and capable")
                if (best != null && best.file != rec.file && best.file != builtIn().file) modelRow(best, current, "Best answers this phone can hold (slower)")
                section("Other models")
                for (m in all) {
                    if (!m.bundled && !m.uncensored && !m.large && m.file != rec.file && m.file != best?.file) modelRow(m, current, null)
                }
                if (!BuildConfig.STORE) {
                    section("Uncensored (refusals removed)")
                    for (m in all) {
                        if (m.uncensored && !m.large) modelRow(m, current, null)
                    }
                }
                section("Large, 9 billion parameters (the best answers, slow on a phone)")
                for (m in all) {
                    if (m.large) modelRow(m, current, null)
                }
                ownFiles(current)
            }
        }
        section("More")
        row("Pick a .gguf file from this phone", "It is copied into the app", null, onClick = { pickFile() })
        val running = downloading
        if (running != null) row("Stop the download", running.name, null, onClick = { cancelDownload = true })
    }

    /** Model files on the phone that are not in the list (ones that were picked). */
    private fun SheetBuilder.ownFiles(current: String?) {
        val known = CATALOG.map { it.file }.toSet()
        val own = store.installed().filter { it.name !in known }
        if (own.isEmpty()) return
        section("Your own files")
        for (f in own) {
            row(f.name.removeSuffix(".gguf"), sizeText(f.length()), if (f.name == current) "In use" else "Use", onClick = { loadModel(f) })
        }
    }

    /** The files that can be deleted to make room: not the model in use, nor the one that comes with the app (it would only be copied out again). */
    private fun SheetBuilder.removable(current: String?) {
        val busy = downloading?.let { it.file + ".part" }
        val files = store.installed().filter { it.name != current && !(it.name == builtIn().file && store.hasBundled(builtIn())) } + store.unfinished().filter { it.name != busy && !modelLoading }
        if (files.isEmpty()) return
        section("Free up space")
        for (f in files) {
            val half = f.name.endsWith(".part")
            val name = f.name.removeSuffix(".part").removeSuffix(".gguf")
            row("Delete " + name, (if (half) "A download that was not finished, " else "") + sizeText(f.length()), null, onClick = {
                confirm("Delete this model?", name + " (" + sizeText(f.length()) + ") is deleted from this phone. To use it again it has to be downloaded or copied again.", "Delete", { openModels("Installed") }) {
                    if (f.name == Brain.loadedPath?.let { File(it).name }) toast("That model is in use.") else if (!f.delete()) toast("It could not be deleted.")
                    openModels("Installed")
                }
            })
        }
    }

    private fun SheetBuilder.modelRow(m: ModelInfo, current: String?, why: String?) {
        val state = when {
            m.file == current -> "In use"
            store.isInstalled(m) -> "Use"
            else -> "Download"
        }
        val fit = fitNote(m, phone)
        row(m.name, (why ?: m.note) + " - " + (if (m.params.isNotEmpty()) m.params + ", " else "") + sizeText(m.bytes) + ", " + m.accuracy + (if (fit != null) " - $fit" else ""), state, onClick = {
            when {
                store.isInstalled(m) -> loadModel(store.fileFor(m))
                store.hasBundled(m) -> useBuiltIn()
                BuildConfig.STORE && m.bundled -> useFromPlay()
                else -> confirmDownload(m)
            }
        })
    }

    private fun openThemes() {
        showSheet(this, palette, "Theme", { openMenu() }) {
            for (t in Themes.all) {
                row(t.name, null, if (t.id == palette.id) "Selected" else null, swatch = t.accent, onClick = { setTheme(t) })
            }
        }
    }

    private fun setTheme(t: Palette) {
        prefs.edit().putString("theme", t.id).apply()
        applyPalette()
    }

    private fun isSystemDark(): Boolean = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** The palette for the chosen theme and mode, put on the whole app. */
    private fun applyPalette() {
        palette = Themes.resolve(prefs.getString("theme", null), prefs.getString("mode", null), isSystemDark())
        applyTheme()
        applyOrbColour()
    }

    private fun modeName(): String = when (prefs.getString("mode", null)) {
        "light" -> "Light"
        "system" -> "As the phone"
        else -> "Dark"
    }

    private fun openModes() {
        val current = prefs.getString("mode", null) ?: "dark"
        showSheet(this, palette, "Mode", { openMenu() }) {
            note("Each theme comes in a dark and a light form. The light form keeps the theme's accent colour on sand and ink.")
            section("Choose")
            for ((id, name) in listOf("dark" to "Dark", "light" to "Light", "system" to "As the phone")) {
                row(name, null, if (id == current) "Selected" else null, keepOpen = true, onClick = {
                    prefs.edit().putString("mode", id).apply()
                    applyPalette()
                })
            }
        }
    }

    private fun openOrbDiagnostics() {
        showSheet(this, palette, "Orb diagnostics", { openMenu() }) {
            note("Graphics: " + orb.info)
            note("Look: " + orb.look + ", state: " + orb.state.js)
            note("Camera: " + (if (face.running) "on, seeing " + faceCount + (if (faceCount == 1) " face" else " faces") else "off"))
            if (orb.log.isEmpty()) {
                note("No messages from the orb.")
            } else {
                for (line in orb.log.takeLast(12)) note(line)
            }
        }
    }

    private fun openLooks() {
        showSheet(this, palette, "Orb look", { openMenu() }) {
            row("Orb", "A 3D sphere with rings of light", if (orb.look != "humanoid") "Selected" else null, onClick = { setLook("classic") })
            row("Humanoid", "A glowing figure that turns and nods", if (orb.look == "humanoid") "Selected" else null, onClick = { setLook("humanoid") })
        }
    }

    private fun setLook(look: String) {
        orb.look = look
        prefs.edit().putString("look", look).apply()
    }

    private fun orbColourSetting(): String = prefs.getString("accent", "theme") ?: "theme"

    private fun applyOrbColour() {
        val s = orbColourSetting()
        orb.accent = if (s == "theme") palette.accentHex else s
    }

    private fun openOrbColours() {
        showSheet(this, palette, "Orb colour", { openMenu() }) {
            for ((name, value) in ORB_COLOURS) {
                val shown = if (value == "theme") palette.accent else Color.parseColor(value)
                row(name, null, if (value == orbColourSetting()) "Selected" else null, swatch = shown, onClick = {
                    prefs.edit().putString("accent", value).apply()
                    applyOrbColour()
                })
            }
        }
    }

    private fun rateName(r: Float): String = when {
        r < 0.9f -> "Slow"
        r < 1.1f -> "Normal"
        r < 1.4f -> "Fast"
        else -> "Very fast"
    }

    private fun voiceLabel(): String {
        val name = prefs.getString("tts_voice", null) ?: return "Automatic"
        val n = voice.choices().indexOfFirst { it.name == name }
        return if (n >= 0) "Voice " + (n + 1) else "Automatic"
    }

    /** The voices installed on the phone for its language, best first: tapping one selects it and says a sentence in it. */
    private fun openVoices() {
        val choices = voice.choices()
        showSheet(this, palette, "Voice", { openMenu() }) {
            note("These are the voices installed on this phone. The ones marked very high or high quality sound the most natural. For the best sound install the full voice data: phone Settings, then System, Languages and input, Text-to-speech, and the settings of Google's speech services.")
            section("Pick one")
            row("Automatic", "The best installed voice for your language", if (prefs.getString("tts_voice", null) == null) "Selected" else null, keepOpen = true, onClick = {
                prefs.edit().remove("tts_voice").apply()
                voice.useVoice(null)
                voice.sample()
            })
            for ((i, c) in choices.withIndex()) {
                row("Voice " + (i + 1), c.label, if (prefs.getString("tts_voice", null) == c.name) "Selected" else null, keepOpen = true, onClick = {
                    prefs.edit().putString("tts_voice", c.name).apply()
                    voice.useVoice(c.name)
                    voice.sample()
                })
            }
            if (choices.isEmpty()) note("No voice data is installed for your language, or the phone has not finished loading its voices. Try again in a moment.")
        }
    }

    private fun naturalLabel(): String = when {
        neuralBusy -> "Downloading"
        !neural.installed() -> if (neural.bundled()) "Preparing" else "Not installed"
        prefs.getBoolean("neural", true) -> NEURAL_SPEAKERS.firstOrNull { it.id == neural.speakerId }?.name ?: "On"
        else -> "Off"
    }

    private var neuralBusy = false

    /** The natural voice: download it once, switch it on or off, pick who speaks. */
    private fun openNatural() {
        showSheet(this, palette, "Natural voice", { openMenu() }) {
            note("A neural voice (Kokoro) that sounds much more like a person than the phone's own voice. It comes with the app and runs on this phone, so what it says is never sent away and no download is needed.")
            if (neuralBusy) {
                note("Downloading now. The progress is shown at the top of the chat.")
            } else if (!neural.installed() && neural.bundled()) {
                note("Getting the voice ready: it is unpacked the first time the app starts. Close this and open it again in a few seconds.")
            } else if (!neural.installed()) {
                section("Get it")
                row("Download the natural voice", "132 MB, once", null, onClick = { confirmNeural() })
            } else {
                section("Use it")
                toggle("Natural voice", "Reads the answers in the voice picked below", prefs.getBoolean("neural", true), onChange = { on -> setNeural(on) })
                section("Who speaks")
                for (s in NEURAL_SPEAKERS) {
                    row(s.name, s.note, if (neural.speakerId == s.id) "Selected" else null, keepOpen = true, onClick = {
                        neural.speakerId = s.id
                        prefs.edit().putInt("neural_speaker", s.id).apply()
                        setNeural(true) { voice.sample() }
                    })
                }
                section("Storage")
                row("Delete the natural voice", "Frees about 150 MB; it can be downloaded again later", null, onClick = {
                    prefs.edit().putBoolean("neural", false).apply()
                    neural.remove()
                    toast("The natural voice was deleted.")
                })
            }
        }
    }

    private var naturalStarting = false // true while the natural voice is being unpacked
    private var naturalCrashes = 0

    /** Switches the natural voice on or off; [then] runs once it is ready (or turned out not to work). */
    private fun setNeural(on: Boolean, then: () -> Unit = {}) {
        prefs.edit().putBoolean("neural", on).apply()
        if (on) {
            val crashes = naturalCrashes
            neural.load { ok ->
                voice.voiceReady()
                then()
                if (!ok && crashes == naturalCrashes && naturalCrashes == 0) {
                    prefs.edit().putBoolean("neural", false).apply()
                    toast("The natural voice could not start, so the phone's voice is used.")
                }
            }
        } else {
            neural.release()
        }
    }

    private fun confirmNeural() {
        AlertDialog.Builder(this)
            .setTitle("Download the natural voice?")
            .setMessage("132 MB from github.com, once. Use Wi-Fi. After it the voice works with no internet, and what it says stays on the phone.")
            .setPositiveButton("Download") { _, _ -> startNeuralDownload() }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun startNeuralDownload() {
        if (neuralBusy) return
        neuralBusy = true
        syncScreen()
        progress.progress = 0
        progress.visibility = View.VISIBLE
        setStatus("Downloading the natural voice ...")
        Thread {
            val problem = neural.install(
                onProgress = { done, total ->
                    runOnUiThread {
                        progress.progress = if (total > 0) (done * 1000 / total).toInt().coerceIn(0, 1000) else 0
                        setStatus("Downloading the natural voice: " + (if (total > 0) (done * 100 / total).toString() + "%, " else "") + sizeText(done) + " of " + sizeText(total))
                    }
                },
                cancelled = { false },
            )
            runOnUiThread {
                neuralBusy = false
                syncScreen()
                progress.visibility = View.GONE
                if (problem == null) {
                    setStatus("The natural voice is installed.")
                    setNeural(true) { voice.sample() }
                } else {
                    setStatus(problem)
                    toast(problem)
                }
            }
        }.start()
    }

    private fun pitchName(p: Float): String = when {
        p < 0.95f -> "Lower"
        p < 1.05f -> "Natural"
        else -> "Higher"
    }

    private fun openPitches() {
        val current = prefs.getFloat("pitch", 1f)
        showSheet(this, palette, "Voice pitch", { openMenu() }) {
            section("How high")
            for (v in listOf(0.88f, 1.0f, 1.12f)) {
                row(pitchName(v), null, if (pitchName(v) == pitchName(current)) "Selected" else null, keepOpen = true, onClick = {
                    prefs.edit().putFloat("pitch", v).apply()
                    voice.setPitch(v)
                    voice.sample()
                })
            }
        }
    }

    private fun openSpeeds() {
        val rate = prefs.getFloat("rate", 1f)
        showSheet(this, palette, "Voice speed", { openMenu() }) {
            for (r in listOf(0.8f, 1.0f, 1.25f, 1.5f)) {
                row(rateName(r), null, if (rateName(r) == rateName(rate)) "Selected" else null, onClick = {
                    prefs.edit().putFloat("rate", r).apply()
                    voice.setRate(r)
                    neural.speed = r
                })
            }
        }
    }

    private fun openAbout() {
        showSheet(this, palette, "About Scorpion", { openMenu() }) {
            note("The model runs on this phone with llama.cpp. Chats are kept only in this app, and the internet is used only to download a model you choose. Tap the orb to talk to it.")
            note("The orb and the humanoid are from Scorpion for desktop: the orb by Sagar Tamang (MIT licence), drawn with three.js (MIT licence).")
            note("Type: DM Serif Display, IBM Plex Sans and IBM Plex Mono (SIL Open Font Licence; the licences are in the app's fonts folder).")
            note("Version " + versionName())
        }
    }

    /** First start with no model: say what suits this phone, and offer to download it. */
    private fun offerRecommended() {
        val m = recommended(phone)
        AlertDialog.Builder(this)
            .setTitle("A model for your phone")
            .setMessage("This phone has " + phone.summary + ". I recommend " + m.name + " (" + sizeText(m.bytes) + "): " + m.note + ". Download it now? Use Wi-Fi.")
            .setPositiveButton("Download") { _, _ -> startDownload(m) }
            .setNeutralButton("Choose another") { _, _ -> openModels() }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun afterWelcome() {
        // With the built-in model there is something to talk to already: the better model is offered once it is ready (offerUpgrade).
        if (store.hasBundled(builtIn()) || BuildConfig.STORE) return // (in the Google Play build the model comes from Google Play: see useBuiltIn)
        if (Brain.loadedPath == null && prefs.getString("model", null) == null && store.installed().isEmpty() && downloading == null) offerRecommended()
    }

    /** The model that came with the app, ready to use: copied out of the app the first time, then loaded. */
    private fun useBuiltIn() {
        if (BuildConfig.STORE) {
            useFromPlay()
            return
        }
        val m = builtIn()
        if (!store.hasBundled(m)) {
            setStatus("No model yet: open Menu, then Models.")
            return
        }
        if (store.isInstalled(m)) {
            loadModel(store.fileFor(m))
            return
        }
        modelLoading = true
        progress.progress = 0
        progress.visibility = View.VISIBLE
        setStatus("Getting the built-in model ready (first start only) ...")
        showIntro()
        intro?.setStatus("Getting the built-in model ready (first start only) ...")
        intro?.setProgress(0f)
        updateButtons()
        Thread {
            val problem = store.extractBundled(m) { done ->
                runOnUiThread {
                    progress.progress = (done * 1000 / m.bytes).toInt()
                    intro?.setProgress(done.toFloat() / m.bytes)
                }
            }
            runOnUiThread {
                progress.visibility = View.GONE
                modelLoading = false
                if (problem == null) {
                    loadModel(store.fileFor(m))
                } else {
                    setStatus(problem)
                    intro?.failed(problem)
                    updateButtons()
                }
            }
        }.start()
    }

    /** The Google Play build: the built-in model is delivered by Google Play (a download that starts by itself after the install); it is used where Play puts it. */
    private fun useFromPlay() {
        playModel.file()?.let {
            loadModel(it)
            return
        }
        modelLoading = true
        progress.progress = 0
        progress.visibility = View.VISIBLE
        setStatus("Google Play is getting the built-in model (first start only) ...")
        showIntro()
        intro?.setStatus("Google Play is getting the built-in model (first start only) ...")
        intro?.setProgress(0f)
        updateButtons()
        playModel.fetch(
            onProgress = { done, total, text ->
                runOnUiThread {
                    val f = if (total > 0) done.toFloat() / total else 0f
                    progress.progress = (f * 1000).toInt()
                    intro?.setProgress(f)
                    val line = if (total > 0) text + " " + sizeText(done) + " of " + sizeText(total) else text
                    setStatus(line)
                    intro?.setStatus(line)
                }
            },
            onDone = { file ->
                runOnUiThread {
                    progress.visibility = View.GONE
                    modelLoading = false
                    loadModel(file)
                }
            },
            onFail = { problem ->
                runOnUiThread {
                    progress.visibility = View.GONE
                    modelLoading = false
                    setStatus(problem)
                    intro?.failed(problem)
                    updateButtons()
                    if (Brain.loadedPath == null && downloading == null && !isDestroyed) offerRecommended()
                }
            },
        )
    }

    /** Once, after the built-in model is running: say that a better one is there to download when there is Wi-Fi. */
    private fun offerUpgrade() {
        // The built-in model is already the quick, capable one: what is offered is the bigger model this phone can hold (if it can hold one).
        val m = bestFit(phone)?.takeIf { it.file != builtIn().file }
        if (m == null) return
        AlertDialog.Builder(this)
            .setTitle("Better answers")
            .setMessage("Scorpion is using its built-in model, which works with no internet. For better answers (a little slower), download " + m.name + " (" + sizeText(m.bytes) + ") when you have Wi-Fi. You can also pick any other model later in Menu, then Model.")
            .setPositiveButton("Download " + m.name) { _, _ -> startDownload(m) }
            .setNeutralButton("Choose another") { _, _ -> openModels() }
            .setNegativeButton("Later", null)
            .show()
    }

    // ---------------------------------------------------------------- colours

    private fun applyTheme() {
        val p = palette
        root.setBackgroundColor(p.bg)
        titleText.setTextColor(p.text)
        logo.setPalette(p)
        statusText.setTextColor(p.sub)
        input.setTextColor(p.text)
        input.setHintTextColor(p.sub)
        val box = GradientDrawable()
        box.cornerRadius = dp(3).toFloat()
        box.setColor(Color.TRANSPARENT)
        box.setStroke(dp(1), (p.sub and 0x00FFFFFF) or 0x66000000)
        input.background = box
        styleButton(micFab, true)
        activity.color = p.accent
        progress.progressTintList = ColorStateList.valueOf(p.accent)
        orb.setBackgroundColor(0xFF05070D.toInt()) // the orb is drawn with light: it always sits on a dark panel
        styleButton(menuBtn, false)
        styleButton(micBtn, false)
        styleButton(sendBtn, true)
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i)
            if (v !is TextView) continue
            written[v]?.let { setAnswer(v, it) } // (its code and quotes have colours of the theme too)
            styleBubble(v, v.tag == "mine")
        }
        if (actions != null && !generating) showActions(history.lastOrNull()?.takeIf { it.first == "assistant" }?.second ?: "")
        val light = (Color.red(p.bg) * 299 + Color.green(p.bg) * 587 + Color.blue(p.bg) * 114) / 1000 > 140
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        }
    }

    /** A flat, square-cornered button with a thin outline and small monospace capitals (filled with the accent when it is the main one). */
    private fun styleButton(b: Button, primary: Boolean) {
        val shape = GradientDrawable()
        shape.cornerRadius = dp(2).toFloat()
        shape.setColor(if (primary) palette.accent else Color.TRANSPARENT)
        shape.setStroke(dp(1), if (primary) palette.accent else (palette.sub and 0x00FFFFFF) or 0x88000000.toInt())
        b.background = shape
        b.typeface = Fonts.monoMedium
        b.textSize = 12f
        b.letterSpacing = 0.12f
        b.setTextColor(if (primary) palette.onAccent else palette.text)
        b.isAllCaps = true
        b.minWidth = 0
        b.minimumWidth = 0
        b.setPadding(dp(16), dp(10), dp(16), dp(10))
    }

    /** Your messages are boxed with a thin outline; the answers are plain text with a thin line of the accent colour at the left. */
    private fun styleBubble(tv: TextView, mine: Boolean) {
        tv.typeface = Fonts.body
        tv.setTextColor(palette.text)
        if (mine) {
            val shape = GradientDrawable()
            shape.cornerRadius = dp(3).toFloat()
            shape.setColor(palette.mine)
            shape.setStroke(dp(1), (palette.sub and 0x00FFFFFF) or 0x44000000)
            tv.background = shape
        } else {
            val rule = GradientDrawable()
            rule.setColor(palette.accent)
            val fill = GradientDrawable()
            fill.setColor(palette.bg)
            val layers = LayerDrawable(arrayOf(rule, fill))
            layers.setLayerInset(1, dp(2), 0, 0, 0)
            tv.background = layers
        }
    }

    companion object {
        // One for the whole app, not one for each screen: the model must never be loaded and asked at the same time.
        private val worker = Executors.newSingleThreadExecutor()
        private var firstStart = true // until the first model is loaded after the app was started (not after the screen was made anew)

        private const val REQ_MIC = 1
        private const val REQ_PICK = 2
        private const val REQ_WAKE = 3
        private const val REQ_CAMERA = 4
    }
}

package app.bmax.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.util.Log
import app.bmax.media.Audio
import app.bmax.system.MaxAssistService
import app.bmax.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Max: hands-free voice control. Whistle (or Voz) hears you, then either one of the on-device
 * models handles it (clipboard skills, notes, Lens) or Needle 3 picks a phone action.
 * Runs entirely on the device. The always-on loop lives in [app.bmax.system.JarvisService];
 * the power-button overlay lives in [app.bmax.system.MaxSession].
 */
object Jarvis {
    enum class Phase { Off, Waiting, Hearing, Thinking }

    data class Event(val heard: String, val result: String, val ok: Boolean, val at: Long = System.currentTimeMillis())

    private val _phase = MutableStateFlow(Phase.Off)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _log = MutableStateFlow<List<Event>>(emptyList())
    val log: StateFlow<List<Event>> = _log.asStateFlow()
    private val _heard = MutableStateFlow<String?>(null)
    /** Last thing Whistle heard, shown even when it was ignored, so you can see Max is hearing you. */
    val heard: StateFlow<String?> = _heard.asStateFlow()

    /** Commands run here so they finish even when the overlay closes (Android hides it when an app opens). */
    val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** True while the power-button overlay is open; the background loop hands it the microphone. */
    val sessionActive = MutableStateFlow(false)

    /** Wake word "Max" (also "Hey Max", "Bmax"), plus the spellings Whistle tends to write for it. */
    private val wake = Regex("""\b(?:hey\W+|okay\W+|ok\W+)?(?:b\W?|be\W?|bee\W?)?(?:max|maxx|maxe|maxi|macs|maks|mack|mac|mags|marks|mux|mex)\b\W*""", RegexOption.IGNORE_CASE)

    /** Length of the wake-word prefix at the start of [text] (0 if none), so corrections can skip it. */
    fun wakePrefix(text: String): Int {
        val m = wake.find(text) ?: return 0
        return if (afterWake(text) != null) m.range.last + 1 else 0
    }
    private val stopWords = Regex("""^\W*(?:stop listening|go to sleep|goodbye|good bye|that's all|thats all)\W*$""", RegexOption.IGNORE_CASE)

    /** Finds the wake word within the first few words ("Okay, hey Max, …" still counts). Returns the command after it. */
    fun afterWake(heard: String): String? {
        val m = wake.find(heard) ?: return null
        val wordsBefore = heard.substring(0, m.range.first).split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
        return if (wordsBefore <= 3) heard.substring(m.range.last + 1).trim() else null
    }

    private const val PREFS = "jarvis"
    private const val TAG = "Max"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, 0)
    fun needsWakeWord(ctx: Context) = alwaysOn(ctx) || prefs(ctx).getBoolean("wake", true)
    fun setNeedsWakeWord(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("wake", on).apply()
    /** "Always listening for Max": the background loop restarts whenever Bmax or the overlay opens. */
    fun alwaysOn(ctx: Context) = prefs(ctx).getBoolean("always", false)
    fun setAlwaysOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("always", on).apply()

    /** Models Max needs, in the order they run. */
    fun missing(): List<String> = buildList {
        if (ModelHub.speechModel() == null) add("whistle")
        if (!ModelHub.isReady("needle3")) add("needle3")
    }

    internal fun setPhase(p: Phase) { _phase.value = p; if (p != Phase.Waiting && p != Phase.Hearing) _level.value = 0f }
    internal fun setLevel(v: Float) { _level.value = v }

    /** Transcribes one utterance with the best installed speech model. */
    suspend fun transcribe(ctx: Context, pcm: Pcm): String? {
        val heard = Hearing.transcribe(ctx, pcm)
        Log.d(TAG, "heard=\"$heard\" (${"%.1f".format(pcm.seconds)} s)")
        if (heard != null) _heard.value = heard
        return heard
    }

    /**
     * Transcribes [first] and, if you trailed off ("open YouTube and… umm"), keeps listening for
     * the rest (up to 3 more pauses) so a thinking pause never cuts your command short.
     */
    suspend fun hearCommand(ctx: Context, first: Pcm, shouldStop: () -> Boolean, onLevel: (Float) -> Unit, onPartial: (String) -> Unit = {}, knownUnfinished: String? = null): String? {
        var h = knownUnfinished?.let { Hearing.Heard(it, true) } ?: Hearing.hear(ctx, first) ?: return null
        var text = h.text
        var rounds = 0
        while (h.unfinished && rounds < 3 && !shouldStop()) {
            rounds++
            if (text.isNotBlank()) { onPartial(text); _heard.value = "$text …" }
            Log.d(TAG, "unfinished \"$text\" - still listening")
            val more = Audio.listenUtterance(onLevel = onLevel, shouldStop = shouldStop, endSilenceMs = 1_000, waitForSpeechMs = 2_500) ?: break
            h = Hearing.hear(ctx, more) ?: break
            text = Hearing.correct("$text ${h.text}")
        }
        Log.d(TAG, "command=\"$text\" (${rounds} continuation${if (rounds == 1) "" else "s"})")
        if (text.isNotBlank()) _heard.value = text
        return text.ifBlank { null }
    }

    // ------------------------------------------------------------------ commands

    /**
     * Runs one spoken command. Model skills first (they need the clipboard or a specific model),
     * then Needle 3 for phone actions. Everything stays on the phone.
     */
    suspend fun execute(ctx: Context, command: String): Event {
        val c = command.trim().trimEnd('.', '!', '?')
        val e = try {
            skill(ctx, c) ?: run {
                val out = ModelHub.run("needle3", ModelInput.Text(c))
                val call = out.calls.firstOrNull()
                Log.d(TAG, "result=\"${out.headline}\" calls=${out.calls.map { it.name }}")
                val failed = listOf("Turn on", "Android", "No app", "Couldn't", "No text box", "This app has no", "I don't", "Missing", "Could not")
                Event(c, out.headline, call != null && out.calls.none { o -> failed.any { o.outcome.startsWith(it) } })
            }
        } catch (e: ModelException) {
            Event(c, e.message ?: "Couldn't do that", false)
        }
        _log.update { (listOf(e) + it).take(30) }
        return e
    }

    private fun has(c: String, pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(c)

    /** Voice access to the other models: they work on whatever you copied in any app. */
    private suspend fun skill(ctx: Context, c: String): Event? {
        val clipRef = "(?:clipboard|what i copied|copied text|this text|the text|(?:my |the |this )?screen|this page|this chat|this|that|it)"
        val wantsScreen = has(c, "\\b(?:screen|this page|this chat|this article|this message)\\b")
        // Text to work on: the screen when asked (Screen actions), else the clipboard, else the screen.
        val clip: () -> String = {
            val screen = { app.bmax.system.ScreenAgent.screenText() }
            val cm = ctx.getSystemService(ClipboardManager::class.java)
            val copied = { runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.takeIf { it.isNotBlank() } }.getOrNull() }
            (if (wantsScreen) screen() ?: throw ModelException(app.bmax.system.ScreenAgent.NEED) else copied() ?: screen())
                ?: throw ModelException("Copy some text first, then ask again.")
        }
        fun put(text: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Max", text))
        suspend fun model(id: String, input: String): Output {
            if (!ModelHub.isReady(id) && !Catalog[id].bundled) throw ModelException("Download ${Catalog[id].name} in Bmax for that.")
            return ModelHub.run(id, ModelInput.Text(input))
        }
        return when {
            has(c, "^(?:read|summari[sz]e|sum up|title|give (?:me )?(?:a )?(?:title|summary)(?: for| of)?|what(?:'s| is) (?:on )?(?:my )?clipboard)\\b.*$clipRef") ||
                has(c, "^summari[sz]e (?:my )?clipboard") ||
                has(c, "^what(?:'s| is) (?:on )?(?:my |the |this )?screen|^what am i (?:looking at|reading)") -> {
                val o = model("title", clip()); put("${o.headline}\n\n${o.detail.orEmpty()}")
                Event(c, "${o.headline} — summary copied", true)
            }
            has(c, "(?:hide|remove|redact|scrub|clean)(?: the)? (?:personal|private|sensitive)(?: info| information| details| data)?") ||
                has(c, "^redact\\b") -> {
                val o = model("redact", clip()); put(o.headline)
                Event(c, "${o.detail ?: "Done"} — clean text copied", true)
            }
            has(c, "what language|which language|detect(?: the)? language") -> {
                val o = model("tongue", clip()); Event(c, "That's ${o.headline}", true)
            }
            has(c, "(?:add|suggest|give me|find) (?:some )?emojis?") -> {
                val text = clip(); val o = model("emo", text); put("$text ${o.headline.split("  ").take(3).joinToString("")}")
                Event(c, "${o.headline} — added and copied", true)
            }
            has(c, "(?:check|what's|what is|how's|is)(?: the)? (?:tone|toxic|rude|offensive|mean)") -> {
                val o = model("toxic", clip()); Event(c, o.headline, true)
            }
            has(c, "(?:what(?:'s| is) (?:this|that) (?:about|topic)|tag (?:this|it)|topic of)") -> {
                val o = model("gist", clip()); Event(c, "Topic: ${o.headline}", true)
            }
            has(c, "^(?:take|make|write|save) (?:a )?note\\b|^note (?:that|down)\\b|^remember (?:that )?") -> {
                val body = c.replace(Regex("^(?:take|make|write|save) (?:a )?note(?: that| saying)?|^note (?:that|down)|^remember (?:that )?", RegexOption.IGNORE_CASE), "").trim()
                    .ifBlank { throw ModelException("Say the note after “take a note”.") }
                val title = if (ModelHub.isReady("title")) runCatching { ModelHub.run("title", ModelInput.Text(body)).headline }.getOrNull() else null
                put(listOfNotNull(title, body).joinToString("\n\n"))
                Event(c, "Note copied${title?.let { ": $it" } ?: ""}", true)
            }
            has(c, "^(?:what (?:do you|can you) see|what(?:'s| is) (?:this|in front of me|that)|describe (?:this|what you see|what's in front of me)|look at this|open lens|scan this|read this sign)") -> {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "lens").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Event(c, "Lens opened — point and tap", true)
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ always-on loop

    /**
     * Listens until [running] turns false. When it hears "Max", it opens the power-button overlay
     * (if Bmax is the phone's assistant) so you get the glow and the result over any app.
     */
    suspend fun loop(ctx: Context, running: () -> Boolean, onEvent: (Event) -> Unit) {
        val tones = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55) }.getOrNull()
        var armedUntil = 0L
        try {
            while (running()) {
                if (sessionActive.value) { setPhase(Phase.Waiting); delay(250); continue } // overlay has the mic
                if (lowBattery(ctx)) { onEvent(Event("", "Paused: battery below 15%", false)); break }
                setPhase(Phase.Waiting)
                val onLevel: (Float) -> Unit = { v -> _level.value = v; if (v > 0.1f && _phase.value == Phase.Waiting) _phase.value = Phase.Hearing }
                val stopNow = { !running() || sessionActive.value }
                val pcm = Audio.listenUtterance(onLevel = onLevel, shouldStop = stopNow, endSilenceMs = 900) ?: continue
                if (sessionActive.value) continue
                setPhase(Phase.Thinking)
                // Only wait for the rest of a command that was addressed to Max (no follow-ups on chatter).
                val first = transcribe(ctx, pcm) ?: continue
                val addressed = afterWake(first) != null || !needsWakeWord(ctx) || System.currentTimeMillis() < armedUntil
                val heard = if (addressed && Hearing.lastUnfinished) hearCommand(ctx, pcm, stopNow, onLevel, knownUnfinished = first) ?: continue else first

                val afterWake = afterWake(heard)
                val armed = System.currentTimeMillis() < armedUntil
                val command = when {
                    afterWake != null -> afterWake
                    !needsWakeWord(ctx) || armed -> heard.trim()
                    else -> { Log.d(TAG, "no wake word, ignored"); continue } // background chatter
                }
                armedUntil = 0
                if (stopWords.matches(command)) { onEvent(Event(command, "Stopped listening", true)); setAlwaysOn(ctx, false); break }

                // Best experience: the overlay (glow + result) over whatever app is open.
                if (MaxAssistService.show(command.ifBlank { null })) continue

                if (command.isBlank()) { // "Max?" -> listen for the follow-up
                    tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                    armedUntil = System.currentTimeMillis() + 7_000
                    continue
                }
                setPhase(Phase.Thinking)
                val e = execute(ctx, command)
                tones?.startTone(if (e.ok) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 150)
                onEvent(e)
            }
        } finally {
            tones?.release()
            setPhase(Phase.Off)
        }
    }

    private fun lowBattery(ctx: Context): Boolean {
        val bm = ctx.getSystemService(BatteryManager::class.java) ?: return false
        return !bm.isCharging && bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..14
    }
}

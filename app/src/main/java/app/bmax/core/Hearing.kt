package app.bmax.core

import android.content.Context
import android.content.Intent
import android.util.Log
import app.bmax.media.Audio
import java.util.Locale
import kotlin.math.sqrt

/**
 * The best possible transcription of a short spoken command, entirely on the phone:
 *  1. Clear removes background noise first when the recording is noisy (if installed).
 *  2. Voz (Parakeet 0.6B, the most accurate) transcribes when installed; otherwise Whistle,
 *     pinned to your phone's language and biased toward command words and your app names.
 *  3. A small correction pass fixes the words speech models typically get wrong for commands.
 */
object Hearing {
    private const val TAG = "Max"
    private val whistleLangs = setOf("en", "de", "fr", "es", "it", "nl", "pl")

    @Volatile private var appWords: String? = null

    /** Command vocabulary for Whistle's keyword biasing: the wake word, verbs, and installed app names. */
    fun warm(ctx: Context) {
        if (appWords != null) return
        val pm = ctx.packageManager
        val apps = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.loadLabel(pm).toString().trim() }
                .filter { it.length in 3..18 && it.any(Char::isLetter) }
                .distinct().take(60)
        }.getOrDefault(emptyList())
        appWords = (BASE + apps).joinToString(", ")
    }

    private val BASE = listOf(
        "Max", "open", "close", "flashlight", "torch", "timer", "alarm", "volume", "mute", "unmute",
        "pause", "play", "next", "previous", "YouTube", "WhatsApp", "Instagram", "Spotify", "Maps", "Chrome",
        "camera", "screenshot", "quick settings", "notifications", "Bluetooth", "Wi-Fi", "directions", "search",
        "summarize", "clipboard", "redact", "emoji", "note",
    )

    /** Which engine Max will use, for the UI. */
    fun engine(): String? = when {
        ModelHub.isReady("voz") -> "voz"
        ModelHub.isReady("whistle") -> "whistle"
        else -> null
    }

    class Heard(val text: String, val unfinished: Boolean)

    /** Whether the last transcription trailed off (filler / joining word at the end). */
    @Volatile var lastUnfinished = false
        private set

    suspend fun transcribe(ctx: Context, pcm: Pcm): String? = hear(ctx, pcm)?.text

    suspend fun hear(ctx: Context, pcm: Pcm): Heard? {
        warm(ctx)
        var audio = pcm
        val noisy = isNoisy(pcm)
        if (noisy && ModelHub.isReady("clear")) {
            runCatching { ModelHub.run("clear", ModelInput.Audio(pcm)).audio }.getOrNull()?.let { audio = it }
        }
        val started = System.nanoTime()
        val engine = engine() ?: throw ModelException("Download Whistle to talk to Max.")
        val raw = try {
            if (engine == "voz") ModelHub.run("voz", ModelInput.Audio(Audio.normalize(audio))).headline
            else ModelHub.transcribeWhistle(audio, language(), appWords)
        } catch (e: ModelException) {
            Log.w(TAG, "transcribe: ${e.message}"); null
        }?.takeIf { it.isNotBlank() && it != "No speech heard." } ?: return null
        val fixed = correct(raw)
        Log.d(TAG, "hear[$engine${if (noisy) "+noisy" else ""}] \"$raw\" -> \"$fixed\" in ${(System.nanoTime() - started) / 1_000_000} ms")
        lastUnfinished = incomplete(raw)
        return Heard(fixed, lastUnfinished).takeIf { fixed.isNotBlank() || it.unfinished }
    }

    /** The phone's language when Whistle speaks it; pinning it stops Whistle guessing a wrong language on short commands. */
    private fun language(): String? = Locale.getDefault().language.takeIf { it in whistleLangs }

    /** Background noise estimate: quiet parts (the pre-roll) compared with the loudest parts. */
    private fun isNoisy(pcm: Pcm): Boolean {
        val win = pcm.sampleRate / 20
        if (pcm.samples.size < win * 6) return false
        val rms = (0 until pcm.samples.size / win).map { w ->
            var s = 0.0
            for (i in w * win until (w + 1) * win) s += pcm.samples[i] * pcm.samples[i]
            sqrt(s / win)
        }.sorted()
        val floor = rms[rms.size / 10].coerceAtLeast(1e-6)
        val loud = rms[rms.size * 9 / 10]
        return loud / floor < 6.0 // under ~15 dB of headroom
    }

    private val fixes: List<Pair<Regex, String>> = listOf(
        """\b(?:what'?s ?app|what sap|whatsapp)\b""" to "WhatsApp",
        """\b(open|launch|start|message|on) (?:what'?s ?up|what is up|watts ?up|what's hop)\b""" to "$1 WhatsApp",
        """\b(?:low[- ]?fi|low[- ]?fe|lo[- ]fi|low five|lowfi)[- ]?(music)?""" to "lofi $1",
        """^paused\b""" to "pause",
        """^(?:said|sat|send) (a (?:timer|alarm))""" to "set $1",
        """\b(?:you ?tube|you to|youtub|u tube)\b""" to "YouTube",
        """\binsta ?gram\b""" to "Instagram",
        """\b(?:flash ?light|flesh ?light|flashlite)\b""" to "flashlight",
        """\b(?:spot ?ify|spotty fi)\b""" to "Spotify",
        """\b(?:screen ?shot|screen shut)\b""" to "screenshot",
        """\b(?:blue ?tooth)\b""" to "Bluetooth",
        """\b(?:wi-? ?fi|why fi|wifi)\b""" to "Wi-Fi",
        """\bun ?mute\b""" to "unmute",
        """\bturn of\b""" to "turn off",
        """\b(?:g ?mail|gee mail)\b""" to "Gmail",
        """\bchat ?gpt\b""" to "ChatGPT",
        """\btik ?tok\b""" to "TikTok",
        """\bface ?book\b""" to "Facebook",
    ).map { (p, r) -> Regex(p, RegexOption.IGNORE_CASE) to r }

    /** "umm", "uh", "erm", "hmm" and false starts like "open, open YouTube". */
    private val fillers = Regex("""(?:^|(?<=[\s,.]))(?:u+h*m+|u+h+|e+r+m+|e+r+|a+h+|h+m+|m+h*m+|uhm+)(?=[\s,.!?]|$)[,.]?""", RegexOption.IGNORE_CASE)
    private val stutter = Regex("""\b(\w+)(?:[,.]?\s+\1\b)+""", RegexOption.IGNORE_CASE)

    // Hesitations transcribed as spelled letters ("U. M. M.", "A. A.") between pauses.
    private val spelled = Regex("""(?:(?<=^)|(?<=[.,]\s))(?:[AaUuMmEeHh]\.\s*)+""")

    fun stripFillers(text: String): String =
        stutter.replace(fillers.replace(spelled.replace(text, " "), " "), "$1").replace(Regex("\\s+"), " ").replace(Regex("\\s+([.,!?])"), "$1")
            .replace(Regex("^[\\s,.]+"), "").replace(Regex("([,.])\\s*[,.]+"), "$1").trim()

    /**
     * True when a command clearly isn't finished: it trails off in a filler, a joining word or an
     * open preposition ("open YouTube and…", "set a timer for…", "umm"). Max then keeps listening.
     */
    fun incomplete(raw: String): Boolean {
        val t = raw.trim().lowercase().trimEnd('.', ',', '…', ' ')
        if (t.isEmpty()) return false
        if (raw.trim().endsWith("...") || raw.trim().endsWith("…")) return true
        val last = t.split(Regex("[\\s,]+")).lastOrNull().orEmpty()
        return Regex("""u+h*m+|u+h+|e+r+m*|a+h+|h+m+|and|then|to|for|the|a|an|my|of|with|on|in|at|about|play|open|search|set|call|tell|text|send|like|so""").matches(last)
    }

    fun correct(text: String): String {
        var t = stripFillers(text.trim().replace(Regex("\\s+"), " "))
        // Apply per clause so "^" rules also work right after the wake word ("Max, paused the music").
        val wake = Jarvis.wakePrefix(t)
        val head = t.substring(0, wake); var rest = t.substring(wake)
        // A spoken command is one sentence: pauses Whistle wrote as "." or "," inside it are dropped.
        rest = rest.replace(Regex("""(?<=\w)[.,](?=\s+\w)"""), "").replace(Regex("^[\\s.,]+"), "")
        for ((re, to) in fixes) rest = re.replace(rest, to)
        t = (head + rest).replace(Regex("\\s+"), " ").replace(Regex(" ([.,!?])"), "$1").trim()
        return t
    }
}

package app.bmax.core

import ai.desertant.align.Align
import ai.desertant.clear.Clear
import ai.desertant.ear.Ear
import ai.desertant.emo.Emo
import ai.desertant.face.Face
import ai.desertant.gist.Gist
import ai.desertant.moderator.Moderator
import ai.desertant.redact.Redact
import ai.desertant.shapes.Point
import ai.desertant.shapes.Shapes
import ai.desertant.shapes.Stroke
import ai.desertant.title.Titles
import ai.desertant.tongue.Tongue
import ai.desertant.toxic.Toxic
import ai.desertant.uhm.Uhm
import ai.desertant.voz.Voz
import ai.desertant.who.Who
import android.content.Context
import java.util.Locale

/**
 * Owns one instance per Desert Ant model, created on first use and closed on memory pressure.
 * Every SDK call here is a suspend function that does its own threading.
 */
class DesertAntRunner(private val context: Context) {
    // Access-ordered so the least recently used model is first in line to be closed.
    private val instances = LinkedHashMap<String, AutoCloseable>(16, 0.75f, true)
    private val runLock = kotlinx.coroutines.sync.Mutex()
    private val heavy = setOf("voz", "title")
    private val tongue by lazy { Tongue.bundled(context) }

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    private fun <T : AutoCloseable> get(id: String): T = instances.getOrPut(id) {
        when (id) {
            "align" -> Align(context)
            "clear" -> Clear(context)
            "ear" -> Ear(context)
            "emo" -> Emo(context)
            "face" -> Face(context)
            "gist" -> Gist(context)
            "moderator" -> Moderator(context)
            "redact" -> Redact(context)
            "shapes" -> Shapes(context)
            "title" -> Titles(context)
            "toxic" -> Toxic(context)
            "uhm" -> Uhm(context)
            "voz" -> Voz(context)
            "who" -> Who(context)
            else -> throw ModelException("Unknown model $id")
        }
    } as T

    fun isDownloaded(id: String): Boolean = when (id) {
        "tongue" -> true
        "align" -> get<Align>(id).isDownloaded()
        "clear" -> get<Clear>(id).isDownloaded()
        "ear" -> get<Ear>(id).isDownloaded()
        "emo" -> get<Emo>(id).isDownloaded()
        "face" -> get<Face>(id).isDownloaded()
        "gist" -> get<Gist>(id).isDownloaded()
        "moderator" -> get<Moderator>(id).isDownloaded()
        "redact" -> get<Redact>(id).isDownloaded()
        "shapes" -> get<Shapes>(id).isDownloaded()
        "title" -> get<Titles>(id).isDownloaded()
        "toxic" -> get<Toxic>(id).isDownloaded()
        "uhm" -> get<Uhm>(id).isDownloaded()
        "voz" -> get<Voz>(id).isDownloaded()
        "who" -> get<Who>(id).isDownloaded()
        else -> false
    }

    suspend fun download(id: String) {
        when (id) {
            "tongue" -> Unit
            "align" -> get<Align>(id).download()
            "clear" -> get<Clear>(id).download()
            "ear" -> get<Ear>(id).download()
            "emo" -> get<Emo>(id).download()
            "face" -> get<Face>(id).download()
            "gist" -> get<Gist>(id).download()
            "moderator" -> get<Moderator>(id).download()
            "redact" -> get<Redact>(id).download()
            "shapes" -> get<Shapes>(id).download()
            "title" -> get<Titles>(id).download()
            "toxic" -> get<Toxic>(id).download()
            "uhm" -> get<Uhm>(id).download()
            "voz" -> get<Voz>(id).download()
            "who" -> get<Who>(id).download()
        }
    }

    /**
     * One model at a time, and only a few kept in memory: running everything at once (live mode,
     * Max, flows) otherwise loads well over a gigabyte of weights and Android kills the app.
     */
    suspend fun run(id: String, input: ModelInput): Output = runLock.withLockCompat {
        makeRoom(id)
        runInner(id, input)
    }

    private suspend inline fun <T> kotlinx.coroutines.sync.Mutex.withLockCompat(block: () -> T): T {
        lock(); try { return block() } finally { unlock() }
    }

    @Synchronized
    private fun makeRoom(id: String) {
        val needs = when (id) { "align", "uhm" -> setOf(id, "voz"); else -> setOf(id) }
        val keep = if (needs.any { it in heavy }) needs
        else needs + instances.keys.filter { it !in heavy }.takeLast(3)
        instances.keys.filter { it !in keep }.forEach { k -> runCatching { instances.remove(k)?.close() } }
    }

    private suspend fun runInner(id: String, input: ModelInput): Output = when (id) {
        "redact" -> {
            // Every label the model knows, not just the default set.
            val all = ai.desertant.redact.Options(ai.desertant.redact.Options().minimumConfidence, ai.desertant.redact.Labels.ALL)
            val r = get<Redact>(id).redaction(input.text(), all)
            // Redact has no label for secrets or birth dates; catch the explicit "password is …" / "born …" forms locally.
            val extra = ArrayList<Score>()
            var n = 0
            val text = secretRule.replace(r.redactedText) { m -> extra += Score("Secret · ${m.groupValues[2]}", 1.0); "${m.groupValues[1]}[SECRET_${++n}]" }
                .let { t -> var k = 0; birthRule.replace(t) { m -> extra += Score("Date of birth · ${m.groupValues[2]}", 0.9); "${m.groupValues[1]}[BIRTH_DATE_${++k}]" } }
            val count = r.items.size + extra.size
            Output(
                headline = text,
                detail = if (count == 0) "Nothing personal found." else "$count item${plural(count)} hidden",
                scores = r.items.map { Score("${pretty(it.label)} · ${it.original}", it.confidence) } + extra,
            )
        }
        "emo" -> {
            val s = get<Emo>(id).suggestions(input.text(), 8)
            Output(
                headline = s.joinToString("  ") { it.emoji },
                scores = s.map { Score(it.emoji, it.confidence) },
            )
        }
        "tongue" -> {
            val d = tongue.detect(input.text())
            Output(
                headline = languageName(d.language),
                detail = if (d.isTooCloseToCall) "Too close to call" else "Reliability: ${pretty(d.reliability.name)}",
                scores = d.candidates.take(5).map { Score(languageName(it.language), it.probability) },
            )
        }
        "gist" -> {
            val topics = get<Gist>(id).classify(input.text(), 5)
            Output(
                headline = topics.firstOrNull()?.name?.let(::pretty) ?: "No clear topic",
                scores = topics.map { Score(pretty(it.name), it.score) },
            )
        }
        "toxic" -> {
            // Use the model's own tuned thresholds; who is targeted only matters once something is flagged.
            val a = get<Toxic>(id).analyze(input.text())
            val content = a.content.map { Score(pretty(it.id), a.score(it)) }.sortedByDescending { it.value }
            val targets = a.targets.map { Score("Targets ${pretty(it.id).lowercase()}", a.score(it)) }.sortedByDescending { it.value }
            val flagged = a.flagged.filter { !it.isTarget }.map { pretty(it.id).lowercase() }
            val aimed = a.flagged.filter { it.isTarget }.map { pretty(it.id).lowercase() }
            Output(
                headline = if (!a.isToxic) "Looks fine" else "Flagged: " + flagged.ifEmpty { listOf("toxic") }.joinToString(", "),
                detail = if (a.isToxic && aimed.isNotEmpty()) "Aimed at: ${aimed.joinToString(", ")}" else null,
                scores = if (a.isToxic) content + targets.take(3) else content,
            )
        }
        "title" -> {
            val card = get<Titles>(id).describe(input.text())
            Output(headline = card.title, detail = card.description)
        }
        "moderator" -> {
            // ACCURATE tier plus the per-region breakdown.
            val d = ai.desertant.moderator.Options()
            val m = get<Moderator>(id).analyze(input.bitmap(), ai.desertant.moderator.Options(d.threshold, d.policy, ai.desertant.moderator.Quality.ACCURATE))
            val r = m.regions
            Output(
                headline = if (m.isNSFW) "Explicit" else "Safe",
                // Region breakdown only when the photo is flagged; on safe photos it is noise.
                scores = listOf(Score("Explicit content", m.score)) + if (!m.isNSFW) emptyList() else listOfNotNull(r).flatMap {
                    listOf(Score("Nudity", it.nude), Score("Sexual activity", it.sexAct), Score("Genitals", it.genitals), Score("Breasts", it.nipples), Score("Buttocks", it.buttocks))
                }.filter { it.value >= 0.2 }.sortedByDescending { it.value },
            )
        }
        "face" -> {
            val pair = input as? ModelInput.ImagePair ?: throw ModelException("Pick two photos.")
            val face = get<Face>(id)
            val a = face.faces(pair.first).maxByOrNull { it.confidence } ?: throw ModelException("No face found in the first photo.")
            val b = face.faces(pair.second).maxByOrNull { it.confidence } ?: throw ModelException("No face found in the second photo.")
            val sim = a.faceprint.similarity(b.faceprint)
            Output(
                headline = if (a.faceprint.isSamePerson(b.faceprint)) "Same person" else "Different people",
                scores = listOf(Score("Similarity", sim.coerceIn(0.0, 1.0))),
            )
        }
        "voz" -> {
            val pcm = input.pcm()
            val t = get<Voz>(id).transcribe(pcm.samples, pcm.sampleRate.toDouble())
            Output(
                headline = t.text.ifBlank { "No speech heard." },
                segments = t.words.map { Segment(it.text, it.start, it.end) },
            )
        }
        "ear" -> {
            val pcm = input.pcm()
            val d = get<Ear>(id).identify(pcm.samples, pcm.sampleRate.toDouble())
            Output(
                headline = languageName(d.language),
                detail = if (d.isReliable) null else "Low confidence. Try a longer clip.",
                scores = d.candidates.take(5).map { Score(languageName(it.language), it.probability) },
            )
        }
        "who" -> {
            val pcm = input.pcm()
            val d = get<Who>(id).diarize(pcm.samples, pcm.sampleRate.toDouble())
            // Merge same-speaker turns split by short gaps and drop sub-250 ms blips.
            val merged = ArrayList<Triple<Int, Double, Double>>()
            d.turns.sortedBy { it.start }.forEach { t ->
                val last = merged.lastOrNull()
                if (last != null && last.first == t.speaker && t.start - last.third < 0.6) merged[merged.size - 1] = Triple(last.first, last.second, maxOf(last.third, t.end))
                else merged += Triple(t.speaker, t.start, t.end)
            }
            val turns = merged.filter { it.third - it.second >= 0.25 }
            val talk = turns.groupBy { it.first }.mapValues { (_, t) -> t.sumOf { it.third - it.second } }
            val total = talk.values.sum().coerceAtLeast(1e-6)
            Output(
                headline = "${talk.size} speaker${plural(talk.size)}",
                detail = "${turns.size} turns over %.1f s".format(Locale.US, d.duration),
                scores = talk.entries.sortedByDescending { it.value }.map { Score("Speaker ${it.key + 1} talk time", it.value / total) },
                segments = turns.map { Segment("Speaker ${it.first + 1}", it.second, it.third) },
            )
        }
        "clear" -> {
            val pcm = input.pcm()
            val r = get<Clear>(id).enhance(pcm.samples, pcm.sampleRate.toDouble())
            Output(
                headline = "Cleaned",
                detail = buildString {
                    append("%.1fx faster than real time".format(Locale.US, r.realtimeFactor))
                    r.measuredLufs?.let { append(" · %.1f LUFS".format(Locale.US, it)) }
                    r.measuredTruePeakDbfs?.let { append(" · peak %.1f dBFS".format(Locale.US, it)) }
                },
                audio = Pcm(r.samples, r.sampleRate.toInt()),
            )
        }
        "uhm" -> {
            val pcm = input.pcm()
            val rate = pcm.sampleRate.toDouble()
            // Uhm is sharper with word timings; Voz supplies them when it's installed.
            val words = if (isDownloaded("voz")) runCatching {
                get<Voz>("voz").transcribe(pcm.samples, rate).words.map { ai.desertant.uhm.Word(it.start, it.end, it.text) }
            }.getOrDefault(emptyList()) else emptyList()
            val r = get<Uhm>(id).detect(pcm.samples, rate, ai.desertant.uhm.Options(), words)
            val kinds = r.fillers.groupingBy { (it.type ?: "filler").ifBlank { "filler" } }.eachCount()
            val clean = r.words.orEmpty().filterNot { w -> r.fillers.any { f -> w.start < f.end && w.end > f.start } }.joinToString(" ") { it.text }
                .replace(Regex("(?i)(^|[\\s,])(u+m+|u+h+|e+r+m*|a+h+|h+m+|m+h*m+)[,.]?(?=\\s|$)"), "$1").replace(Regex("\\s+,"), ",").replace(Regex("\\s{2,}"), " ").trim()
            Output(
                headline = when (r.fillers.size) { 0 -> "No fillers"; 1 -> "1 filler"; else -> "${r.fillers.size} fillers" } +
                    if (kinds.isEmpty()) "" else ": " + kinds.entries.joinToString(", ") { "${it.key} ×${it.value}" },
                detail = clean.takeIf { it.isNotBlank() }?.let { "Without fillers: $it" },
                scores = r.fillers.map { Score("${(it.type ?: "filler").ifBlank { "filler" }} @ %.1fs".format(Locale.US, it.start), it.confidence) },
                segments = r.fillers.map { Segment((it.type ?: "filler").ifBlank { "filler" }, it.start, it.end) },
            )
        }
        "align" -> {
            if (!isDownloaded("voz")) throw ModelException("Align refines Voz's word timings. Download Voz first.")
            val pcm = input.pcm()
            val rate = pcm.sampleRate.toDouble()
            val draft = get<Voz>("voz").transcribe(pcm.samples, rate)
            val words = draft.words.map { ai.desertant.align.Word(it.text, it.start, it.end, false) }
            // Align needs the transcript's language; Tongue (built in) reads it from Voz's text.
            val lang = tongue.detect(draft.text).language?.takeIf { Align.isSupported(it) }
                ?: throw ModelException("Align supports English, Spanish, French, Italian, Portuguese, German, Japanese, Korean and Chinese.")
            val refined = get<Align>(id).refine(pcm.samples, rate, words, lang)
            Output(
                headline = draft.text.ifBlank { "No speech heard." },
                detail = "${refined.count { it.refined }} of ${refined.size} words re-timed",
                segments = refined.map { Segment(it.text, it.start, it.end) },
            )
        }
        "shapes" -> {
            val ink = input as? ModelInput.Ink ?: throw ModelException("Draw something first.")
            val strokes = ink.strokes.filter { it.size > 1 }.map { s ->
                Stroke(s.map { Point(it.first.toDouble(), it.second.toDouble()) }, s.map { it.third })
            }
            if (strokes.isEmpty()) throw ModelException("Draw something first.")
            val shape: ai.desertant.shapes.Shape? = get<Shapes>(id).recognize(strokes)
            val detail = when (shape) {
                is ai.desertant.shapes.Shape.Arrow -> if (shape.startHead && shape.endHead) "Double-headed" else "One head"
                is ai.desertant.shapes.Shape.Ellipse -> if (shape.semiMinor / shape.semiMajor > 0.9) "Near-perfect circle" else "Oval"
                is ai.desertant.shapes.Shape.Star -> "Star"
                null -> null
                else -> "${shape.outline.size}-point clean outline"
            }
            Output(headline = shape?.kind?.name?.let(::pretty) ?: "Not a shape", detail = detail)
        }
        else -> throw ModelException("Unknown model $id")
    }

    @Synchronized
    fun release() {
        instances.values.forEach { runCatching { it.close() } }
        instances.clear()
    }

    private fun ModelInput.text() = (this as? ModelInput.Text)?.text?.takeIf { it.isNotBlank() } ?: throw ModelException("Type some text first.")
    private fun ModelInput.bitmap() = (this as? ModelInput.Image)?.bitmap ?: throw ModelException("Pick a photo first.")
    private fun ModelInput.pcm() = (this as? ModelInput.Audio)?.pcm?.takeIf { it.seconds >= 0.5 } ?: throw ModelException("Record at least half a second.")
}

private val secretRule = Regex("(?i)\\b((?:password|passcode|passwd|pin|api[ _-]?key|secret|token|otp)\\s*(?:is|:|=)\\s*)([^\\s,;]+?)(?=[.,;]?(?:\\s|$))")
private val birthRule = Regex("(?i)\\b((?:born(?: on)?|date of birth(?: is|:)?|dob:?)\\s+)((?:\\d{1,2}(?:st|nd|rd|th)?\\s+[A-Za-z]+|[A-Za-z]+\\s+\\d{1,2}(?:st|nd|rd|th)?,?)\\s+\\d{4}|\\d{1,4}[./-]\\d{1,2}[./-]\\d{1,4})")

internal fun plural(n: Int) = if (n == 1) "" else "s"

internal fun pretty(raw: String): String =
    raw.replace('_', ' ').replace('-', ' ').lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }

internal fun languageName(code: String?): String {
    if (code.isNullOrBlank() || code == "und") return "Unknown"
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
    return if (name.isBlank() || name == code) code.uppercase(Locale.ROOT) else name
}

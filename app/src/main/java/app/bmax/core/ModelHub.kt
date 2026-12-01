package app.bmax.core

import android.content.Context
import android.util.Log
import app.bmax.engine.CactusEngine
import app.bmax.media.Audio
import app.bmax.system.ScreenAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Single entry point for every model: state, downloads and inference. */
object ModelHub {
    private const val TAG = "ModelHub"
    private lateinit var app: Context
    private lateinit var cactus: CactusEngine
    private lateinit var desertAnt: DesertAntRunner
    lateinit var tools: ToolBelt
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val _states = MutableStateFlow<Map<String, ModelState>>(emptyMap())
    val states: StateFlow<Map<String, ModelState>> = _states.asStateFlow()
    private val pretty = Json { prettyPrint = true }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        cactus = CactusEngine(app)
        desertAnt = DesertAntRunner(app)
        tools = ToolBelt(app)
        _states.value = Catalog.all.associate { it.id to if (it.unavailable != null) ModelState.Unavailable else ModelState.Absent }
        refresh()
    }

    fun refresh() {
        scope.launch {
            Catalog.runnable.forEach { spec ->
                if (_states.value[spec.id] is ModelState.Downloading) return@forEach
                val ready = runCatching { isDownloaded(spec) }.onFailure { Log.w(TAG, "state ${spec.id}", it) }.getOrDefault(false)
                set(spec.id, if (ready) ModelState.Ready else ModelState.Absent)
            }
        }
    }

    fun state(id: String): ModelState = _states.value[id] ?: ModelState.Absent
    fun isReady(id: String) = state(id) == ModelState.Ready

    private fun isDownloaded(spec: ModelSpec) = when (spec.vendor) {
        Vendor.CACTUS -> cactus.isDownloaded(spec)
        Vendor.DESERT_ANT -> desertAnt.isDownloaded(spec.id)
    }

    fun download(id: String) {
        val spec = Catalog[id]
        if (spec.unavailable != null || jobs[id]?.isActive == true) return
        set(id, ModelState.Downloading(null))
        jobs[id] = scope.launch {
            try {
                when (spec.vendor) {
                    Vendor.CACTUS -> cactus.download(spec) { p -> set(id, ModelState.Downloading(p)) }
                    // The Desert Ant SDK fetches and verifies its own weights; it reports no progress.
                    Vendor.DESERT_ANT -> desertAnt.download(id)
                }
                set(id, ModelState.Ready)
            } catch (e: kotlinx.coroutines.CancellationException) {
                set(id, ModelState.Absent)
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "download $id", e)
                set(id, ModelState.Failed(friendly(e)))
            }
        }
    }

    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        set(id, ModelState.Absent)
    }

    /** Only Cactus files live in our storage; Desert Ant manages its own cache. */
    fun canDelete(id: String) = Catalog[id].vendor == Vendor.CACTUS && isReady(id)

    fun delete(id: String) {
        if (!canDelete(id)) return
        cactus.delete(Catalog[id])
        set(id, ModelState.Absent)
    }

    suspend fun run(id: String, input: ModelInput): Output = withContext(Dispatchers.Default) {
        val spec = Catalog[id]
        if (spec.unavailable != null) throw ModelException(spec.unavailable)
        if (!isReady(id) && !spec.bundled) throw ModelException("Download ${spec.name} first.")
        val started = System.nanoTime()
        val out = try {
            when (spec.vendor) {
                Vendor.DESERT_ANT -> desertAnt.run(id, input)
                Vendor.CACTUS -> runCactus(spec, input)
            }
        } catch (e: ModelException) {
            throw e
        } catch (e: OutOfMemoryError) {
            desertAnt.release()
            throw ModelException("Not enough memory for ${spec.name}. Close other apps and try again.")
        } catch (e: Throwable) {
            Log.e(TAG, "run $id", e)
            throw ModelException(friendly(e))
        }
        out.copy(millis = (System.nanoTime() - started) / 1_000_000)
    }

    private suspend fun runCactus(spec: ModelSpec, input: ModelInput): Output = when (spec.id) {
        "needle3" -> {
            val text = (input as? ModelInput.Text)?.text?.takeIf { it.isNotBlank() } ?: throw ModelException("Say or type a request.")
            // Needle 3 picks one action per request, so "open YouTube then play X" runs as steps, in order.
            // One-sentence goals ("message Mom on WhatsApp saying hi") become explicit steps.
            val planned = Planner.expand(text)
            // Whole-sentence goal first; otherwise split into steps and expand each one.
            val steps = if (planned.size > 1) planned else ToolBelt.splitSteps(text).flatMap { Planner.expand(it) }
            tools.lastApp = null
            val calls = ArrayList<ToolCall>()
            val raws = ArrayList<String>()
            var reply: String? = null
            var opened: String? = null
            for ((i, step) in steps.withIndex()) {
                val prev = calls.lastOrNull()
                // A step failed: stop instead of tapping around in the wrong place.
                if (prev != null && Planner.failed(prev.outcome)) break
                if (i > 0 && prev?.name in setOf("web_search", "navigate", "take_photo", "open_settings")) kotlinx.coroutines.delay(1_500)
                if (i > 0 && prev?.name in setOf("open_app", "youtube")) {
                    val pkg = tools.lastApp
                    if (pkg != null) { opened = pkg; ScreenAgent.waitForApp(pkg) } else kotlinx.coroutines.delay(700)
                }
                // Inside an app we just opened, "open X" / "go to X" means a button or tab there.
                if (opened != null && Regex("^(?:open|go to)\\b", RegexOption.IGNORE_CASE).containsMatchIn(step)) {
                    val inApp = ScreenAgent.handle(step, opened)
                    if (inApp != null && !inApp.outcome.startsWith("Couldn't find")) { calls += inApp; continue }
                }
                val quick = withContext(Dispatchers.Main) { tools.quick(step) }
                if (quick != null) { calls += quick; if (quick.name == "open_app") opened = tools.lastApp; continue }
                // Acting inside the app on screen: tap, type, search, scroll (needs Screen actions).
                val inApp = ScreenAgent.handle(step, opened)
                if (inApp != null) { calls += inApp; continue }
                val raw = cactus.complete(spec, ToolBelt.SYSTEM_PROMPT, tools.schemaJson, step)
                raws += raw
                val (c, r) = withContext(Dispatchers.Main) { tools.execute(raw) }
                calls += c; if (c.isEmpty()) reply = reply ?: r
                if (c.any { it.name == "open_app" }) opened = tools.lastApp
            }
            Log.d(TAG, "needle \"$text\" -> " + calls.joinToString { "${it.name}${it.arguments} => ${it.outcome}" }.ifEmpty { "no action" })
            Output(
                headline = when {
                    calls.isEmpty() -> "No matching action"
                    calls.size == 1 -> calls[0].outcome
                    else -> calls.joinToString(" · ") { it.outcome }
                },
                detail = if (calls.isEmpty()) reply ?: "Try something like \"set a timer for 10 minutes\"." else null,
                calls = calls,
                json = raws.joinToString("\n") { prettyOrNull(it) ?: it }.ifBlank { null },
            )
        }
        "whistle" -> {
            val pcm = (input as? ModelInput.Audio)?.pcm?.takeIf { it.seconds >= 0.5 } ?: throw ModelException("Record at least half a second.")
            val raw = cactus.transcribe(spec, Audio.normalize(Audio.resample(pcm, 16_000)).samples)
            val obj = parse(raw) as? JsonObject
            val text = obj?.get("text")?.str() ?: raw
            val words = (obj?.get("words") as? JsonArray)?.mapNotNull { w ->
                val o = w as? JsonObject ?: return@mapNotNull null
                Segment(o["word"]?.str() ?: o["text"]?.str() ?: return@mapNotNull null, o["start"].num(), o["end"].num())
            }.orEmpty()
            Output(
                headline = text.trim().ifBlank { "No speech heard." },
                detail = obj?.get("language")?.str()?.takeIf { it.isNotBlank() }?.let { "Language: ${languageName(it)}" },
                segments = words,
                json = prettyOrNull(raw),
            )
        }
        "mirage" -> {
            val bmp = (input as? ModelInput.Image)?.bitmap ?: throw ModelException("Pick a photo first.")
            // Every section the engine offers; masks off (they cost ~10x the time and the UI doesn't draw them).
            val raw = runCatching { cactus.describe(spec, bmp, options = MIRAGE_FULL) }.getOrElse { cactus.describe(spec, bmp) }
            val obj = parse(raw) as? JsonObject
            val reasoning = obj?.get("reasoning")?.str()?.split('|')?.map { it.trim() }?.filter { it.isNotBlank() && !it.startsWith("lang:") }.orEmpty()
            val objects = (obj?.get("objects") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val regions = (obj?.get("regions") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val names = (objects + regions).associate { (it["id"]?.num() ?: -1.0).toInt() to (it["name"]?.str() ?: "thing") }
            val relations = (obj?.get("relations") as? JsonArray).orEmpty().mapNotNull { r ->
                val o = r as? JsonObject ?: return@mapNotNull null
                val s = names[o["subject"].num().toInt()] ?: return@mapNotNull null
                val t = names[o["object"].num().toInt()] ?: return@mapNotNull null
                "$s ${o["predicate"]?.str()?.replace('_', ' ') ?: "near"} $t"
            }
            val texts = regions.mapNotNull { (it["string"] ?: it["text"])?.str()?.takeIf { s -> s.isNotBlank() } } + listOfNotNull(mirageText(obj))
            val scene = (obj?.get("scene") as? JsonObject)?.let { s -> listOfNotNull(s["style"]?.str(), s["background"]?.str()?.let { "$it background" }).joinToString(", ") }
            Output(
                headline = reasoning.firstOrNull()?.replaceFirstChar { it.uppercase() } ?: mirageCaption(obj) ?: scene ?: "Described",
                detail = buildList {
                    if (texts.isNotEmpty()) add("Text: " + texts.joinToString(" · "))
                    if (relations.isNotEmpty()) add(relations.joinToString("; ").replaceFirstChar { it.uppercase() })
                    reasoning.drop(1).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(". ").replaceFirstChar { c -> c.uppercase() }) }
                    scene?.takeIf { it.isNotBlank() }?.let { add("Scene: $it") }
                }.joinToString("\n").ifBlank { null },
                scores = objects.mapNotNull { io ->
                    val label = io["name"]?.str() ?: return@mapNotNull null
                    val desc = (io["description"] as? JsonObject)?.values?.mapNotNull { it.str() }?.joinToString(" ").orEmpty()
                    Score(pretty("$desc $label".trim()) + (io["position"]?.str()?.let { " · $it" } ?: ""), io["score"].num().takeIf { it > 0 } ?: 1.0)
                }.take(12),
                json = prettyOrNull(raw),
            )
        }
        else -> throw ModelException("Unknown model ${spec.id}")
    }

    // ---- Mirage output: the schema is not documented, so read it defensively ----

    private const val MIRAGE_FULL =
        """{"sections":["scene","objects","regions","relations","events","reasoning"],"fields":["bbox","score","position","description"],"max_text_lines":40}"""

    private val captionKeys = listOf("description", "caption", "scene", "summary", "text")

    private fun mirageCaption(el: JsonElement?): String? {
        val o = el as? JsonObject ?: return el?.str()
        captionKeys.forEach { k -> o[k]?.let { v -> v.str()?.takeIf { it.isNotBlank() }?.let { return it }; mirageCaption(v)?.let { return it } } }
        return null
    }

    private fun mirageText(el: JsonElement?): String? {
        val o = el as? JsonObject ?: return null
        val ocr = (o["ocr"] ?: o["text_lines"] ?: o["lines"]) as? JsonArray ?: return null
        return ocr.mapNotNull { (it as? JsonObject)?.get("text")?.str() ?: it.str() }.joinToString("\n").ifBlank { null }
    }

    private fun mirageObjects(el: JsonElement?): List<Score> {
        val o = el as? JsonObject ?: return emptyList()
        val arr = (o["objects"] ?: o["detections"]) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val io = item as? JsonObject ?: return@mapNotNull null
            val label = (io["label"] ?: io["name"] ?: io["class"])?.str() ?: return@mapNotNull null
            Score(pretty(label), (io["confidence"] ?: io["score"] ?: io["conf"]).num().takeIf { it > 0 } ?: 1.0)
        }.take(12)
    }

    // ---- Helpers ----

    /** Best installed speech model for system-wide dictation. */
    fun speechModel(): String? = listOf("whistle", "voz").firstOrNull { isReady(it) }

    /** Whistle with a pinned language and keyword biasing (for Max). Falls back to plain decoding if hints are refused. */
    suspend fun transcribeWhistle(pcm: Pcm, language: String?, keywords: String?): String = withContext(Dispatchers.Default) {
        val spec = Catalog["whistle"]
        if (!isReady("whistle")) throw ModelException("Download Whistle first.")
        if (pcm.seconds < 0.5) throw ModelException("Record at least half a second.")
        val samples = Audio.normalize(Audio.resample(pcm, 16_000)).samples
        val raw = try {
            cactus.transcribe(spec, samples, language, keywords, wordTimestamps = false)
        } catch (e: ModelException) {
            Log.w(TAG, "whistle hints refused (${e.message}); plain decode")
            cactus.transcribe(spec, samples, null, null, wordTimestamps = false)
        }
        ((parse(raw) as? JsonObject)?.get("text")?.str() ?: raw).trim()
    }

    fun release() = desertAnt.release()

    /** Raw Mirage call with explicit engine options (debug tooling and advanced callers). */
    suspend fun describeRaw(bitmap: android.graphics.Bitmap, options: String?): String = cactus.describe(Catalog["mirage"], bitmap, options = options)

    private fun set(id: String, s: ModelState) = _states.update { it + (id to s) }

    private fun parse(raw: String) = runCatching { Json.parseToJsonElement(raw.trim()) }.getOrNull()
    private fun prettyOrNull(raw: String) = parse(raw)?.let { pretty.encodeToString(JsonElement.serializer(), it) } ?: raw.ifBlank { null }
    private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.num(): Double = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() } ?: 0.0

    private fun friendly(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is java.net.UnknownHostException || "Unable to resolve host" in m -> "No internet connection."
            e is java.net.SocketTimeoutException -> "The connection timed out. Try again."
            "No space" in m || "ENOSPC" in m -> "Not enough storage space."
            m.isNotBlank() -> m.lineSequence().first().take(160)
            else -> "Something went wrong."
        }
    }
}

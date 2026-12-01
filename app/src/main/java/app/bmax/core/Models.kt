package app.bmax.core

import android.graphics.Bitmap

enum class Vendor(val label: String, val site: String) {
    DESERT_ANT("Desert Ant Labs", "desertant.com"),
    CACTUS("Cactus", "cactuscompute.com"),
}

enum class Modality(val label: String) {
    TEXT("Text"), VISION("Vision"), SOUND("Sound"), INK("Ink"), ACTION("Action"),
}

enum class InputKind { TEXT, IMAGE, IMAGE_PAIR, AUDIO, INK, NONE }

data class ModelSpec(
    val id: String,
    val name: String,
    val vendor: Vendor,
    val modality: Modality,
    val input: InputKind,
    /** Three to six words; shown in lists. */
    val task: String,
    /** One or two plain sentences; shown on the model page. */
    val about: String,
    val sizeMb: Double,
    val sample: String? = null,
    /** Shipped inside the app; nothing to download. */
    val bundled: Boolean = false,
    /** Null when the model runs on Android today; otherwise why it doesn't. */
    val unavailable: String? = null,
    val downloadUrl: String? = null,
)

object Catalog {
    private const val HF = "https://huggingface.co/Cactus-Compute"

    val all: List<ModelSpec> = listOf(
        // Cactus
        ModelSpec(
            "needle3", "Needle 3", Vendor.CACTUS, Modality.ACTION, InputKind.TEXT,
            "Turns requests into phone actions",
            "Reads a request and picks the right action with its arguments: alarms, timers, calls, maps, search, apps and more. Bmax runs the action it picks.",
            35.3, sample = "Wake me up at 6:45 tomorrow",
            downloadUrl = "$HF/needle3/resolve/main/needle3.cact",
        ),
        ModelSpec(
            "mirage", "Mirage", Vendor.CACTUS, Modality.VISION, InputKind.IMAGE,
            "Describes scenes, objects and text",
            "One image in, a structured description out: the scene, objects with positions, and printed text in Latin scripts.",
            21.6, downloadUrl = "$HF/mirage/resolve/main/mirage.cact",
        ),
        ModelSpec(
            "whistle", "Whistle", Vendor.CACTUS, Modality.SOUND, InputKind.AUDIO,
            "Fast speech to text, 7 languages",
            "Transcribes English, German, French, Spanish, Italian, Dutch and Polish, and detects which one you spoke.",
            16.9, downloadUrl = "$HF/whistle/resolve/main/whistle.cact",
        ),
        // Desert Ant Labs: text
        ModelSpec(
            "redact", "Redact", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Hides personal details in text",
            "Finds names, emails, phone numbers, addresses and other personal data in 27 languages and swaps them for placeholders.",
            24.5, sample = "Email Anna Kovács at anna@example.hu or call +36 30 123 4567.",
        ),
        ModelSpec(
            "emo", "Emo", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Suggests emoji for any phrase",
            "Picks fitting emoji from 812 candidates for a short phrase in 22 languages.",
            11.0, sample = "Going for a run before work",
        ),
        ModelSpec(
            "tongue", "Tongue", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Names the language of text",
            "Identifies 84 languages from a few words, and says when two are too close to call.",
            2.0, sample = "kann ich das haben", bundled = true,
        ),
        ModelSpec(
            "gist", "Gist", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Tags text with topics",
            "Sorts a title or post into a 36-topic taxonomy, in 101 languages.",
            74.0, sample = "The new graphics card runs every game at 4K without breaking a sweat.",
        ),
        ModelSpec(
            "toxic", "Toxic", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Scores hate, abuse and threats",
            "Rates text for hateful, abusive and threatening content in 35 languages.",
            103.0, sample = "You did a great job on the presentation today.",
        ),
        ModelSpec(
            "title", "Title", Vendor.DESERT_ANT, Modality.TEXT, InputKind.TEXT,
            "Writes a title and summary",
            "Reads a passage and writes a 3 to 8 word title with a one or two sentence description.",
            364.0,
            sample = "We walked the coast path from the harbour to the lighthouse, stopped for chips at the old pier, and watched seals on the rocks until the tide came in.",
        ),
        // Desert Ant Labs: vision
        ModelSpec(
            "face", "Face", Vendor.DESERT_ANT, Modality.VISION, InputKind.IMAGE_PAIR,
            "Checks if two faces match",
            "Finds faces in two photos and tells you whether they show the same person.",
            52.0,
        ),
        ModelSpec(
            "moderator", "Moderator", Vendor.DESERT_ANT, Modality.VISION, InputKind.IMAGE,
            "Flags explicit images",
            "Scores an image for nudity and sexual content before you share or store it.",
            9.2,
        ),
        // Desert Ant Labs: sound
        ModelSpec(
            "voz", "Voz", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Accurate speech to text, 25 languages",
            "Transcribes 25 European languages with word timings. Based on NVIDIA Parakeet TDT 0.6B v3.",
            1245.0,
        ),
        ModelSpec(
            "ear", "Ear", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Hears which language is spoken",
            "Identifies the spoken language from a short clip, across about 100 languages.",
            10.7,
        ),
        ModelSpec(
            "who", "Who", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Splits audio by speaker",
            "Marks who spoke when, to the nearest 10 milliseconds, for up to four speakers.",
            32.0,
        ),
        ModelSpec(
            "clear", "Clear", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Removes noise and echo",
            "Cleans up recorded speech: strips background noise and room echo, then evens out loudness.",
            24.0,
        ),
        ModelSpec(
            "uhm", "Uhm", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Finds filler words",
            "Marks every um, uh and er in a recording with its timing.",
            51.0,
        ),
        ModelSpec(
            "align", "Align", Vendor.DESERT_ANT, Modality.SOUND, InputKind.AUDIO,
            "Tightens word timings",
            "Takes a transcript's word timings and snaps each word to where it is actually spoken. Uses Voz for the first draft.",
            1.0,
        ),
        // Desert Ant Labs: ink
        ModelSpec(
            "shapes", "Shapes", Vendor.DESERT_ANT, Modality.INK, InputKind.INK,
            "Recognises hand-drawn shapes",
            "Turns a rough stroke into a clean shape: circles, arrows, stars, ticks, hearts and 14 more.",
            1.8,
        ),
    )

    private val byId = all.associateBy { it.id }
    operator fun get(id: String): ModelSpec = byId.getValue(id)
    val runnable get() = all.filter { it.unavailable == null }
}

// ---- Inputs and outputs shared by every model ----

class Pcm(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Double get() = samples.size / sampleRate.toDouble()
}

sealed interface ModelInput {
    data class Text(val text: String) : ModelInput
    data class Image(val bitmap: Bitmap) : ModelInput
    data class ImagePair(val first: Bitmap, val second: Bitmap) : ModelInput
    data class Audio(val pcm: Pcm) : ModelInput
    /** Each stroke is a list of (x, y, timeSeconds). */
    data class Ink(val strokes: List<List<Triple<Float, Float, Double>>>) : ModelInput
}

data class Score(val label: String, val value: Double)
data class Segment(val label: String, val start: Double, val end: Double)
data class ToolCall(val name: String, val arguments: Map<String, String>, val outcome: String)

data class Output(
    val headline: String,
    val detail: String? = null,
    val scores: List<Score> = emptyList(),
    val segments: List<Segment> = emptyList(),
    val audio: Pcm? = null,
    val json: String? = null,
    val calls: List<ToolCall> = emptyList(),
    val millis: Long = 0,
) {
    /** Text worth copying or pasting back into another app. */
    val copyText: String get() = detail?.takeIf { headline.isBlank() } ?: headline
}

sealed interface ModelState {
    data object Absent : ModelState
    data class Downloading(val progress: Float?) : ModelState
    data object Ready : ModelState
    data class Failed(val message: String) : ModelState
    data object Unavailable : ModelState
}

class ModelException(message: String) : Exception(message)

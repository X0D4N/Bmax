package app.bmax.core

/**
 * Flows chain models together: each step's output feeds the next. Everything runs on the phone,
 * one model after another, through [ModelHub].
 */
class FlowStep(val label: String, val models: List<String>, private val best: List<String> = models) {
    /** Best installed model that can do this step (e.g. Voz when installed, else Whistle). */
    fun pick(): String? = best.firstOrNull { ModelHub.isReady(it) || Catalog[it].bundled }
    val preferred: String get() = models.first()
}

class FlowResult(val output: Output, val share: String?)

class Flow(
    val id: String,
    val name: String,
    val line: String,
    val input: InputKind,
    val steps: List<FlowStep>,
    val run: suspend FlowRun.(ModelInput) -> FlowResult,
) {
    val missing: List<String> get() = steps.filter { it.pick() == null }.map { it.preferred }
}

sealed interface Stage {
    data object Waiting : Stage
    data class Running(val model: String) : Stage
    data class Done(val model: String, val out: Output) : Stage
    data class Failed(val model: String, val message: String) : Stage
}

class FlowRun(private val flow: Flow, private val report: (Int, Stage) -> Unit) {
    suspend fun step(index: Int, input: ModelInput): Output {
        val s = flow.steps[index]
        val model = s.pick() ?: throw ModelException("Download ${Catalog[s.preferred].name} first.")
        report(index, Stage.Running(model))
        return try {
            ModelHub.run(model, input).also { report(index, Stage.Done(model, it)) }
        } catch (e: ModelException) {
            report(index, Stage.Failed(model, e.message ?: "Failed")); throw e
        }
    }
}

object Flows {
    private val hear = FlowStep("Hear", listOf("whistle", "voz"), best = listOf("voz", "whistle"))
    private val act = FlowStep("Act", listOf("needle3"))
    private val read = FlowStep("Read", listOf("mirage"))
    private val hide = FlowStep("Hide personal details", listOf("redact"))
    private val title = FlowStep("Title and summary", listOf("title"))

    private fun Output.spoken() = headline.takeIf { it.isNotBlank() && it != "No speech heard." } ?: throw ModelException("No speech heard. Try again a little closer.")

    val all: List<Flow> = listOf(
        Flow("command", "Speak a command", "Say what you want; your phone does it.", InputKind.AUDIO, listOf(hear, act)) { input ->
            val said = step(0, input).spoken()
            val out = step(1, ModelInput.Text(said))
            FlowResult(out.copy(detail = listOfNotNull("You said: “$said”", out.detail).joinToString("\n")), null)
        },
        Flow("note", "Voice note, titled", "Talk freely. Get a title, a summary and the full text.", InputKind.AUDIO, listOf(hear, title)) { input ->
            val text = step(0, input).spoken()
            val card = step(1, ModelInput.Text(text))
            val body = listOfNotNull(card.detail, text).joinToString("\n\n")
            FlowResult(Output(headline = card.headline, detail = body), "${card.headline}\n\n$body")
        },
        Flow("private", "Private dictation", "Speak, and names, numbers and emails are hidden before you paste.", InputKind.AUDIO, listOf(hear, hide)) { input ->
            val text = step(0, input).spoken()
            val r = step(1, ModelInput.Text(text))
            FlowResult(r, r.headline)
        },
        Flow("photo_act", "Act on a photo", "Snap a poster, card or sign. Bmax reads it and calls, maps or saves it.", InputKind.IMAGE, listOf(read, act)) { input ->
            val seen = step(0, input)
            val request = (seen.detail ?: seen.headline).lineSequence().joinToString(" ").take(400)
            val out = step(1, ModelInput.Text(request))
            FlowResult(out.copy(detail = listOfNotNull("Read: “$request”", out.detail).joinToString("\n")), null)
        },
        Flow("photo_scrub", "Scrub a screenshot", "Reads the text in an image and hides the personal parts.", InputKind.IMAGE, listOf(read, hide)) { input ->
            val seen = step(0, input)
            val text = seen.detail ?: throw ModelException("Mirage found no printed text in that image.")
            val r = step(1, ModelInput.Text(text))
            FlowResult(r, r.headline)
        },
        Flow("safe_share", "Check before sharing", "Looks for explicit content in a photo before you send it.", InputKind.IMAGE,
            listOf(FlowStep("Explicit content", listOf("moderator")))) { input ->
            val m = step(0, input)
            val explicit = m.scores.firstOrNull()?.value ?: 0.0
            val verdict = if (m.headline == "Explicit") "Don't share this" else "Safe to share"
            FlowResult(Output(
                headline = verdict,
                detail = "Explicit: ${(explicit * 100).toInt()}%",
                scores = m.scores,
            ), null)
        },
        Flow("clean_transcribe", "Clean, then transcribe", "Strips noise and echo first, so noisy recordings transcribe better.", InputKind.AUDIO,
            listOf(FlowStep("Remove noise", listOf("clear")), hear)) { input ->
            val clean = step(0, input)
            val pcm = clean.audio ?: throw ModelException("Clear returned no audio.")
            val t = step(1, ModelInput.Audio(pcm))
            FlowResult(t.copy(detail = "Noise removed first · ${clean.detail.orEmpty()}", audio = pcm), t.headline)
        },
        Flow("meeting", "Meeting notes", "Who spoke when, what was said, and a title for it.", InputKind.AUDIO,
            listOf(hear, FlowStep("Speakers", listOf("who")), title)) { input ->
            val text = step(0, input).spoken()
            val speakers = step(1, input)
            val card = step(2, ModelInput.Text(text))
            FlowResult(Output(
                headline = card.headline,
                detail = listOfNotNull(speakers.headline, card.detail, text).joinToString("\n\n"),
                segments = speakers.segments,
            ), "${card.headline}\n\n${card.detail.orEmpty()}\n\n$text")
        },
        Flow("read_room", "Read the room", "Before you send a message: its language, its tone and fitting emoji.", InputKind.TEXT,
            listOf(FlowStep("Language", listOf("tongue")), FlowStep("Tone", listOf("toxic")), FlowStep("Emoji", listOf("emo")))) { input ->
            val lang = step(0, input)
            val tone = step(1, input)
            val emo = step(2, input)
            FlowResult(Output(headline = tone.headline, detail = "${lang.headline} · ${emo.headline}", scores = tone.scores.take(4)), emo.headline)
        },
    )

    private val byId = all.associateBy { it.id }
    operator fun get(id: String) = byId.getValue(id)
}

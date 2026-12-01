package app.bmax.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import app.bmax.BuildConfig
import app.bmax.core.Hearing
import app.bmax.core.Jarvis
import app.bmax.core.ModelHub
import app.bmax.core.ModelInput
import app.bmax.media.Audio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug builds only: lets adb (shell holds DUMP; ordinary apps don't) test Max without speaking.
 *   am broadcast -a app.bmax.debug.CMD --es text "open youtube"
 *   am broadcast -a app.bmax.debug.HEAR --es file cmd.wav      (file in the app's files dir)
 */
object DebugHooks {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun install(ctx: Context) {
        if (!BuildConfig.DEBUG) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                scope.launch {
                    runCatching {
                        when (i.action) {
                            "app.bmax.debug.CMD" -> {
                                val e = Jarvis.execute(c, i.getStringExtra("text").orEmpty())
                                Log.d("MaxTest", "CMD \"${e.heard}\" ok=${e.ok} -> ${e.result}")
                            }
                            "app.bmax.debug.HEAR" -> {
                                val pcm = Audio.decode(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("file").orEmpty())))
                                val plain = runCatching { ModelHub.run("whistle", ModelInput.Audio(pcm)).headline }.getOrElse { "ERR ${it.message}" }
                                val best = Hearing.transcribe(c, pcm)
                                Log.d("MaxTest", "HEAR plain=\"$plain\" best=\"$best\" unfinished=${Hearing.incomplete(plain)}")
                                if (i.getBooleanExtra("run", false) && best != null) {
                                    val e = Jarvis.execute(c, Jarvis.afterWake(best) ?: best)
                                    Log.d("MaxTest", "RUN ok=${e.ok} -> ${e.result}")
                                }
                            }
                            "app.bmax.debug.MIRAGE" -> {
                                val bmp = app.bmax.media.Images.load(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("image").orEmpty())))
                                val t0 = System.currentTimeMillis()
                                val raw = runCatching { ModelHub.describeRaw(bmp, i.getStringExtra("opts")) }.getOrElse { "ERR ${it.message}" }
                                Log.d("MaxTest", "MIRAGE ${System.currentTimeMillis() - t0}ms")
                                raw.replace(Regex("\\s+"), " ").chunked(900).take(10).forEach { Log.d("MaxTest", "MJ $it") }
                            }
                            "app.bmax.debug.BUBBLE" -> {
                                if (i.getBooleanExtra("stop", false)) BubbleService.stop(c)
                                else if (!BubbleService.canDraw(c)) Log.d("MaxTest", "BUBBLE needs overlay permission")
                                else BubbleService.start(c)
                                Log.d("MaxTest", "BUBBLE canDraw=${BubbleService.canDraw(c)}")
                            }
                            "app.bmax.debug.SHOW" -> Log.d("MaxTest", "SHOW ${MaxAssistService.show(i.getStringExtra("text"))}")
                            "app.bmax.debug.DOWNLOAD" -> {
                                val ids = i.getStringExtra("id")?.split(',') ?: app.bmax.core.Catalog.runnable.map { it.id }
                                ids.forEach { id -> if (!ModelHub.isReady(id)) ModelHub.download(id) }
                                Log.d("MaxTest", "DOWNLOAD started for $ids")
                            }
                            "app.bmax.debug.STATES" -> Log.d("MaxTest", "REDACT all=${ai.desertant.redact.Labels.ALL} default=${ai.desertant.redact.Labels.DEFAULT} minConf=${ai.desertant.redact.Options().minimumConfidence}").also { Log.d("MaxTest", "STATES " + app.bmax.core.Catalog.runnable.joinToString { "${it.id}=${ModelHub.states.value[it.id]?.let { s -> s::class.simpleName + ((s as? app.bmax.core.ModelState.Downloading)?.progress?.let { p -> " ${(p * 100).toInt()}%" } ?: "") + ((s as? app.bmax.core.ModelState.Failed)?.message?.let { m -> " $m" } ?: "") }}" }) }
                            "app.bmax.debug.RUN" -> {
                                val id = i.getStringExtra("id").orEmpty()
                                val input: ModelInput = when {
                                    i.hasExtra("text") -> ModelInput.Text(i.getStringExtra("text")!!)
                                    i.hasExtra("ink") -> ModelInput.Ink(syntheticInk(i.getStringExtra("ink")!!))
                                    i.hasExtra("image") -> ModelInput.Image(app.bmax.media.Images.load(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("image")!!))))
                                    i.hasExtra("image2") -> ModelInput.ImagePair(
                                        app.bmax.media.Images.load(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("image2")!!.substringBefore('|')))),
                                        app.bmax.media.Images.load(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("image2")!!.substringAfter('|')))))
                                    else -> ModelInput.Audio(Audio.decode(c, Uri.fromFile(File(c.filesDir, i.getStringExtra("file").orEmpty()))))
                                }
                                val o = runCatching { ModelHub.run(id, input) }
                                o.onSuccess { out ->
                                    Log.d("MaxTest", "RUN $id ${out.millis}ms headline=\"${out.headline}\" detail=\"${out.detail?.replace('\n', ' ')?.take(300)}\" scores=${out.scores.take(6).joinToString { "${it.label}:${"%.2f".format(it.value)}" }} segs=${out.segments.size} ${out.segments.take(6).joinToString { "${it.label}@${"%.2f".format(it.start)}-${"%.2f".format(it.end)}" }} audio=${out.audio?.seconds}")
                                    out.json?.let { j -> j.replace(Regex("\\s+"), " ").chunked(900).take(6).forEach { Log.d("MaxTest", "JSON $id $it") } }
                                }.onFailure { Log.d("MaxTest", "RUN $id FAILED ${it.message}") }
                            }
                        }
                    }.onFailure { Log.e("MaxTest", "failed", it) }
                }
            }
        }
        val f = IntentFilter().apply {
            listOf("CMD", "HEAR", "SHOW", "DOWNLOAD", "STATES", "RUN", "MIRAGE", "BUBBLE").forEach { addAction("app.bmax.debug.$it") }
        }
        ContextCompat.registerReceiver(ctx, r, f, "android.permission.DUMP", null, ContextCompat.RECEIVER_EXPORTED)
    }

    /** Slightly wobbly hand-drawn shapes, one stroke per list, with timestamps in seconds. */
    private fun syntheticInk(kind: String): List<List<Triple<Float, Float, Double>>> {
        val rnd = java.util.Random(7)
        fun j() = (rnd.nextGaussian() * 2.5).toFloat()
        fun poly(pts: List<Pair<Float, Float>>, steps: Int = 12) = buildList {
            for (k in 0 until pts.size - 1) for (s in 0 until steps) {
                val t = s / steps.toFloat(); val (ax, ay) = pts[k]; val (bx, by) = pts[k + 1]
                add(ax + (bx - ax) * t + j() to ay + (by - ay) * t + j())
            }
            add(pts.last())
        }
        fun timed(p: List<Pair<Float, Float>>, t0: Double = 0.0) = p.mapIndexed { n, (x, y) -> Triple(x, y, t0 + n * 0.012) }
        val c = 200f
        return when (kind) {
            "circle" -> listOf(timed((0..72).map { val a = it * Math.PI * 2 / 72; (c + 120 * Math.cos(a)).toFloat() + j() to (c + 115 * Math.sin(a)).toFloat() + j() }))
            "triangle" -> listOf(timed(poly(listOf(c to 60f, 330f to 320f, 70f to 320f, c to 60f))))
            "rectangle" -> listOf(timed(poly(listOf(60f to 100f, 340f to 100f, 340f to 300f, 60f to 300f, 60f to 100f))))
            "star" -> listOf(timed(poly((0..5).map { val a = -Math.PI / 2 + it * 4 * Math.PI / 5; (c + 140 * Math.cos(a)).toFloat() to (c + 140 * Math.sin(a)).toFloat() })))
            "check" -> listOf(timed(poly(listOf(80f to 200f, 160f to 290f, 330f to 80f))))
            "arrow" -> listOf(timed(poly(listOf(60f to 200f, 340f to 200f))), timed(poly(listOf(280f to 140f, 340f to 200f, 280f to 260f)), 1.0))
            else -> listOf(timed(poly(listOf(60f to 60f, 340f to 340f))))
        }
    }
}

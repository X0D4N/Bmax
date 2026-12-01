package app.bmax.engine

import android.content.Context
import android.graphics.Bitmap
import app.bmax.core.ModelException
import app.bmax.core.ModelSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Runs Cactus .cact models (Mirage, Whistle, Needle 3) through the native runtime.
 * The runtime is a process-wide singleton, so every call goes through one mutex.
 */
class CactusEngine(context: Context) {
    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    private val lock = Mutex()

    val supported: Boolean get() = CactusNative.available

    fun file(spec: ModelSpec) = File(dir, "${spec.id}.cact")
    fun isDownloaded(spec: ModelSpec) = file(spec).let { it.exists() && it.length() > 0 }

    fun delete(spec: ModelSpec) {
        file(spec).delete()
        File(dir, "${spec.id}.part").delete()
    }

    /** Resumable download into filesDir/models. Reports 0..1 progress. */
    suspend fun download(spec: ModelSpec, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val url = spec.downloadUrl ?: throw ModelException("No download source")
        val part = File(dir, "${spec.id}.part")
        var attempt = 0
        while (true) {
            try {
                fetch(url, part, onProgress)
                break
            } catch (e: java.io.IOException) {
                // Flaky mobile networks: retry from where we stopped, with backoff.
                if (++attempt >= 4) throw ModelException("Download interrupted. Check your connection and try again.")
                kotlinx.coroutines.delay(1500L * attempt)
            }
        }
        if (!part.renameTo(file(spec))) throw ModelException("Could not save the model file")
    }

    private suspend fun fetch(url: String, part: File, onProgress: (Float) -> Unit) {
        var have = if (part.exists()) part.length() else 0L
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        try {
            val code = conn.responseCode
            if (code == 416) return // already complete
            if (code !in 200..299) throw ModelException("Server answered $code")
            if (code == 200) have = 0 // server ignored Range; start over
            val total = have + conn.contentLengthLong.coerceAtLeast(0)
            conn.inputStream.use { input ->
                FileOutputStream(part, have > 0).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = have
                    var lastReport = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0 && done - lastReport > 512 * 1024) {
                            lastReport = done
                            onProgress(done.toFloat() / total)
                        }
                    }
                    if (total > 0 && done < total) throw java.io.IOException("short read")
                }
            }
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }

    private fun ensureLoaded(spec: ModelSpec, capability: Int) {
        if (!supported) throw ModelException("This phone's processor isn't supported by the Cactus runtime (needs 64-bit ARM).")
        if (!isDownloaded(spec)) throw ModelException("Download ${spec.name} first.")
        // Models load side by side; each one owns a distinct capability bit.
        if (CactusNative.models() and capability != 0) return
        val err = CactusNative.load(file(spec).absolutePath)
        if (err.isNotEmpty()) throw ModelException(clean(err))
    }

    suspend fun complete(spec: ModelSpec, system: String?, toolsJson: String?, input: String, maxTokens: Int = 256): String =
        run { ensureLoaded(spec, CactusNative.TEXT); CactusNative.complete(system, toolsJson, input, maxTokens) }

    suspend fun transcribe(spec: ModelSpec, pcm16k: FloatArray, language: String? = null, keywords: String? = null, wordTimestamps: Boolean = true): String =
        run { ensureLoaded(spec, CactusNative.SPEECH); CactusNative.transcribe(pcm16k, language, keywords, wordTimestamps) }

    suspend fun describe(spec: ModelSpec, bitmap: Bitmap, language: String? = "en", options: String? = null): String {
        val (rgb, w, h) = toRgb(bitmap)
        return run { ensureLoaded(spec, CactusNative.VISION); CactusNative.describe(rgb, w, h, options, language) }
    }

    private suspend fun run(block: () -> String): String = withContext(Dispatchers.Default) {
        lock.withLock {
            val out = block()
            if (out.startsWith("!ERR")) throw ModelException(clean(out))
            out
        }
    }

    private fun clean(err: String) = err.removePrefix("!ERR").trim().replaceFirstChar { it.uppercase() }

    companion object {
        /** Packs a bitmap into tightly packed RGB bytes, downscaled so the long edge is at most 1024 px. */
        fun toRgb(src: Bitmap): Triple<ByteArray, Int, Int> {
            val scale = minOf(1f, 1024f / maxOf(src.width, src.height))
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, w, 0, 0, w, h)
            val out = ByteArray(w * h * 3)
            for (i in px.indices) {
                val c = px[i]
                out[i * 3] = (c shr 16 and 0xFF).toByte()
                out[i * 3 + 1] = (c shr 8 and 0xFF).toByte()
                out[i * 3 + 2] = (c and 0xFF).toByte()
            }
            return Triple(out, w, h)
        }
    }
}

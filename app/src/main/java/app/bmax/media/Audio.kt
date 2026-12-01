package app.bmax.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.util.Log
import app.bmax.core.ModelException
import app.bmax.core.Pcm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

object Audio {
    const val RATE = 16_000
    private const val MAX_SECONDS = 120

    /**
     * Records mono 16 kHz float audio until the coroutine is cancelled or [shouldStop] returns true.
     * [onLevel] receives a 0..1 loudness value about 20 times a second.
     */
    @SuppressLint("MissingPermission") // callers check RECORD_AUDIO first
    suspend fun record(onLevel: (Float) -> Unit, shouldStop: () -> Boolean, onChunk: ((FloatArray, Int) -> Unit)? = null): Pcm = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBuf <= 0) throw ModelException("This phone can't record at 16 kHz.")
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, RATE / 5 * 4))
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw ModelException("The microphone is busy or blocked.")
        }
        val out = FloatArrayBuilder(RATE * 8)
        val chunk = FloatArray(RATE / 20)
        try {
            rec.startRecording()
            while (coroutineContext.isActive && !shouldStop() && out.size < RATE * MAX_SECONDS) {
                val n = rec.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                out.add(chunk, n)
                onChunk?.invoke(chunk, n)
                var sum = 0f
                for (i in 0 until n) sum += chunk[i] * chunk[i]
                onLevel((sqrt(sum / n) * 6f).coerceIn(0f, 1f))
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        Pcm(out.build(), RATE)
    }

    /**
     * Hands-free capture: waits for speech, then records until a pause of [endSilenceMs].
     * Silence never leaves this function, so models only ever see actual speech.
     * Returns null if [shouldStop] fires before anything is said.
     */
    @SuppressLint("MissingPermission")
    suspend fun listenUtterance(
        onLevel: (Float) -> Unit,
        shouldStop: () -> Boolean,
        endSilenceMs: Int = 800,
        maxSeconds: Int = 12,
        /** Give up (return null) if nobody starts talking within this long. 0 = wait forever. */
        waitForSpeechMs: Long = 0,
    ): Pcm? = withContext(Dispatchers.IO) {
        val began = System.currentTimeMillis()
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBuf <= 0) throw ModelException("This phone can't record at 16 kHz.")
        // MIC (not VOICE_RECOGNITION) for hands-free: it keeps the phone's auto gain, so speech
        // from arm's length is loud enough to detect. Whistle gets a normalised copy anyway.
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, RATE / 5 * 4))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw ModelException("The microphone is busy or blocked.") }
        val chunkLen = RATE / 20                       // 50 ms
        val preRoll = ArrayDeque<FloatArray>()          // keeps the first syllable
        val out = FloatArrayBuilder(RATE * 4)
        // The VOICE_RECOGNITION source is unprocessed (no auto gain), so speech can be quiet.
        // Thresholds are relative to the room's own noise floor, with low absolute minimums.
        var floor = 0.002f
        var loudRun = 0; var quietMs = 0; var speaking = false
        var peak = 0f; var lastLog = System.currentTimeMillis()
        try {
            rec.startRecording()
            while (coroutineContext.isActive && !shouldStop()) {
                val chunk = FloatArray(chunkLen)
                val n = rec.read(chunk, 0, chunkLen, AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                var sum = 0f
                for (i in 0 until n) sum += chunk[i] * chunk[i]
                val rms = sqrt(sum / n)
                peak = maxOf(peak, rms)
                onLevel((rms * 40f).coerceIn(0f, 1f))
                val start = maxOf(0.0016f, floor * 4f)   // to begin an utterance
                val keep = maxOf(0.0010f, floor * 2.2f)  // to stay in one (hysteresis)
                if (System.currentTimeMillis() - lastLog > 2000) {
                    Log.d(TAG, "mic floor=%.4f peak=%.4f start=%.4f speaking=%b".format(floor, peak, start, speaking))
                    peak = 0f; lastLog = System.currentTimeMillis()
                }
                if (!speaking) {
                    if (waitForSpeechMs > 0 && System.currentTimeMillis() - began > waitForSpeechMs) break
                    if (rms < start) floor = (floor * 0.97f + rms * 0.03f).coerceAtLeast(0.0005f)
                    preRoll.addLast(chunk); if (preRoll.size > 8) preRoll.removeFirst()
                    loudRun = if (rms > start) loudRun + 1 else 0
                    if (loudRun >= 2) { speaking = true; preRoll.forEach { out.add(it, it.size) }; preRoll.clear() }
                } else {
                    out.add(chunk, n)
                    quietMs = if (rms > keep) 0 else quietMs + 50
                    if (quietMs >= endSilenceMs || out.size >= RATE * maxSeconds) break
                }
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        if (!speaking) return@withContext null
        // Speech models want at least ~1 s; pad a short "Max?" with silence instead of dropping it.
        val pcm = out.build()
        val padded = if (pcm.size >= RATE) pcm else pcm.copyOf(RATE)
        Log.d(TAG, "utterance %.2f s".format(padded.size / RATE.toFloat()))
        Pcm(padded, RATE)
    }

    private const val TAG = "BmaxAudio"

    /** Decodes any audio file Android can read into mono float PCM at its native rate. */
    suspend fun decode(context: Context, uri: Uri): Pcm = withContext(Dispatchers.IO) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw ModelException("That file has no audio track.")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmFloat = false
            val out = FloatArrayBuilder(rate * 30)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            try {
                while (true) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        if (pcmFloat) {
                            val fb = buf.asFloatBuffer()
                            val frame = FloatArray(channels)
                            while (fb.remaining() >= channels) { fb.get(frame); out.add(frame.average().toFloat()) }
                        } else {
                            val sb = buf.asShortBuffer()
                            while (sb.remaining() >= channels) {
                                var s = 0f
                                repeat(channels) { s += sb.get() / 32768f }
                                out.add(s / channels)
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        if (out.size > rate * 600) break // 10 minute cap keeps memory bounded
                    }
                }
            } finally {
                codec.stop(); codec.release()
            }
            Pcm(out.build(), rate)
        } finally {
            ex.release()
        }
    }

    /** Lifts quiet recordings so the loudest moment sits near 0.9 (gain capped at 40x). Loud audio is left alone. */
    fun normalize(pcm: Pcm): Pcm {
        var peak = 0f
        for (v in pcm.samples) { val a = if (v < 0) -v else v; if (a > peak) peak = a }
        if (peak <= 0f || peak >= 0.3f) return pcm
        val g = minOf(0.9f / peak, 40f)
        return Pcm(FloatArray(pcm.samples.size) { pcm.samples[it] * g }, pcm.sampleRate)
    }

    /** Linear resampling; plenty for speech models. */
    fun resample(pcm: Pcm, rate: Int): Pcm {
        if (pcm.sampleRate == rate) return pcm
        val ratio = pcm.sampleRate.toDouble() / rate
        val n = (pcm.samples.size / ratio).toInt()
        val out = FloatArray(n)
        val src = pcm.samples
        for (i in 0 until n) {
            val x = i * ratio
            val j = x.toInt()
            val f = (x - j).toFloat()
            val a = src[j]
            val b = if (j + 1 < src.size) src[j + 1] else a
            out[i] = a + (b - a) * f
        }
        return Pcm(out, rate)
    }

    /** Plays PCM once; returns when playback ends or the coroutine is cancelled. */
    suspend fun play(pcm: Pcm) = withContext(Dispatchers.IO) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(pcm.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(pcm.sampleRate * 4 / 2)
            .build()
        try {
            track.play()
            var i = 0
            val step = pcm.sampleRate / 10
            while (i < pcm.samples.size && coroutineContext.isActive) {
                val n = minOf(step, pcm.samples.size - i)
                track.write(pcm.samples, i, n, AudioTrack.WRITE_BLOCKING)
                i += n
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private class FloatArrayBuilder(initial: Int) {
        private var data = FloatArray(initial)
        var size = 0; private set
        fun add(v: Float) { grow(1); data[size++] = v }
        fun add(src: FloatArray, n: Int) { grow(n); System.arraycopy(src, 0, data, size, n); size += n }
        private fun grow(n: Int) { if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n)) }
        fun build() = data.copyOf(size)
    }
}

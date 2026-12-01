package app.bmax.engine

/** Thin JNI surface over cactus.h. Strings starting with "!ERR" are errors. */
internal object CactusNative {
    val available: Boolean = runCatching { System.loadLibrary("bmax_cactus") }.isSuccess

    external fun load(path: String): String
    external fun models(): Int
    external fun complete(system: String?, toolsJson: String?, input: String, maxTokens: Int): String
    external fun transcribe(pcm: FloatArray, language: String?, keywords: String?, wordTimestamps: Boolean): String
    external fun describe(rgb: ByteArray, width: Int, height: Int, options: String?, language: String?): String
    external fun embed(input: String): FloatArray?
    external fun lastError(): String

    const val TEXT = 1
    const val SPEECH = 2
    const val VISION = 4
}

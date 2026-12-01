package app.bmax.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import app.bmax.core.ModelException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object Images {
    /** Decodes a picked or shared image, upright and capped at [maxEdge] px, in software ARGB_8888. */
    suspend fun load(context: Context, uri: Uri, maxEdge: Int = 1600): Bitmap = withContext(Dispatchers.IO) {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longEdge = maxOf(info.size.width, info.size.height)
                if (longEdge > maxEdge) {
                    val s = maxEdge.toFloat() / longEdge
                    decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
                }
            }.let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, false) else it }
        } catch (e: Exception) {
            android.util.Log.w("Images", "decode $uri", e)
            throw ModelException("Couldn't open that image.")
        }
    }
}

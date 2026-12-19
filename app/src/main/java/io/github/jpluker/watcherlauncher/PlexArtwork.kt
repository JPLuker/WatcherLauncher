package io.github.jpluker.watcherlauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Small memory-only artwork cache; never writes signed image URLs or credentials to disk. */
internal object PlexArtworkCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun clear() = synchronized(cache) { cache.evictAll() }

    suspend fun artwork(config: PlexConfig, clientId: String, path: String): Bitmap? {
        if (!PlexPaths.safeArtwork(path)) return null
        // Include an irreversible credential fingerprint in cache key so profiles cannot
        // see one another's restricted thumbnails from memory.
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((config.serverUrl + "|" + config.token + "|" + path).toByteArray())
            .joinToString("") { "%02x".format(it) }
        synchronized(cache) { cache.get(fingerprint) }?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            val bytes = PlexClient(config, clientId).artwork(path)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outHeight <= 0 || options.outWidth <= 0) return@withContext null
            var sample = 1
            while ((options.outWidth / sample) > 640 || (options.outHeight / sample) > 800) {
                sample *= 2
            }
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }
            )
        } ?: return null
        synchronized(cache) { cache.put(fingerprint, bitmap) }
        return bitmap
    }
}

@Composable
internal fun PlexArtwork(
    config: PlexConfig,
    clientId: String,
    path: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, config, path, clientId) {
        value = if (path.isNullOrBlank()) null else {
            try { PlexArtworkCache.artwork(config, clientId, path) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
    }
    Box(modifier.background(Color(0xFF222837))) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale
            )
        }
    }
}

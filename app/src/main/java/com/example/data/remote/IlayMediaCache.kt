package com.example.data.remote

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.IlayApplication
import okhttp3.OkHttpClient
import java.io.File

/**
 * Shared Jetpack Media3 playback & persistent disk-cache manager for Ilay for X:
 * - Backs both fullscreen videos/GIFs and inline feed GIFs with a single 250 MB LRU [SimpleCache]
 *   so replaying a video or expanding a tapped inline GIF reuses cached chunks instead of
 *   re-downloading from the network.
 * - Uses a cache-free OkHttp client derived from [AppContainer.okHttpClient] (same HTTP/2 pool
 *   with `cache(null)`) so Media3's [SimpleCache] is the single disk store.
 * - Upgrades legacy `http://` media URLs to `https://` to prevent cleartext playback failures.
 */
@OptIn(UnstableApi::class)
object IlayMediaCache {

    const val MEDIA_DISK_CACHE_DIR = "ilay_media_disk_cache"
    const val MEDIA_DISK_CACHE_MAX_BYTES = 250L * 1024L * 1024L

    @Volatile
    private var cacheInstance: SimpleCache? = null

    fun normalizeMediaStreamUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://${trimmed.substring(7)}"
        } else {
            trimmed
        }
    }

    fun getOrCreateCache(context: Context): SimpleCache {
        cacheInstance?.let { return it }
        synchronized(this) {
            cacheInstance?.let { return it }
            val appCtx = context.applicationContext
            val cacheDir = File(appCtx.cacheDir, MEDIA_DISK_CACHE_DIR)
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val databaseProvider = StandaloneDatabaseProvider(appCtx)
            val created = try {
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(MEDIA_DISK_CACHE_MAX_BYTES),
                    databaseProvider,
                )
            } catch (_: Throwable) {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(MEDIA_DISK_CACHE_MAX_BYTES),
                    databaseProvider,
                )
            }
            cacheInstance = created
            return created
        }
    }

    fun resolveOkHttpClient(context: Context, overrideClient: OkHttpClient?): OkHttpClient {
        val base = overrideClient
            ?: (context.applicationContext as? IlayApplication)?.container?.okHttpClient
            ?: OkHttpClient()
        return base.newBuilder()
            .cache(null)
            .build()
    }

    fun buildCacheDataSourceFactory(
        context: Context,
        okHttpClient: OkHttpClient?,
    ): CacheDataSource.Factory {
        val upstreamFactory = OkHttpDataSource.Factory(resolveOkHttpClient(context, okHttpClient))
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            )
        return CacheDataSource.Factory()
            .setCache(getOrCreateCache(context))
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun createExoPlayer(
        context: Context,
        okHttpClient: OkHttpClient?,
    ): ExoPlayer {
        val appCtx = context.applicationContext
        val mediaSourceFactory = DefaultMediaSourceFactory(appCtx)
            .setDataSourceFactory(buildCacheDataSourceFactory(appCtx, okHttpClient))
        return ExoPlayer.Builder(appCtx)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    false,
                )
            }
    }

    fun buildMediaItem(mediaId: String, normalizedUrl: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(normalizedUrl)
            .build()
}

package io.github.avikulin.thud.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import io.github.avikulin.thud.util.WebMercatorTiles
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Loads OpenTopoMap PNG tiles (USGS Topo as fallback) and caches them under
 * `cacheDir/course_tiles/` so a previously viewed course can redraw offline.
 */
class CourseTileLoader(context: Context) {

    companion object {
        private const val TAG = "CourseTileLoader"
        const val USER_AGENT = "tHUD Course Mode/0.8 (Android treadmill HUD; https://github.com/reichley/thud)"
        private const val CACHE_DIR = "course_tiles"
        private const val PROVIDER_OPENTOPO = "opentopomap"
        private const val PROVIDER_USGS = "usgs"
    }

    private val cacheRoot = File(context.cacheDir, CACHE_DIR)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun cachedOrFetch(tile: WebMercatorTiles.TileId): Bitmap? {
        decodeCache(PROVIDER_OPENTOPO, tile)?.let { return it }
        decodeCache(PROVIDER_USGS, tile)?.let { return it }

        fetchToCache(PROVIDER_OPENTOPO, openTopoUrl(tile), tile)?.let { return it }
        return fetchToCache(PROVIDER_USGS, usgsUrl(tile), tile)
    }

    fun hasAnyCached(tiles: List<WebMercatorTiles.TileId>): Boolean {
        return tiles.any { tile ->
            cacheFile(PROVIDER_OPENTOPO, tile).isFile || cacheFile(PROVIDER_USGS, tile).isFile
        }
    }

    private fun decodeCache(provider: String, tile: WebMercatorTiles.TileId): Bitmap? {
        val file = cacheFile(provider, tile)
        if (!file.isFile || file.length() <= 0L) return null
        return BitmapFactory.decodeFile(file.absolutePath)
    }

    private fun fetchToCache(
        provider: String,
        url: String,
        tile: WebMercatorTiles.TileId
    ): Bitmap? {
        val bytes = download(url) ?: return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        try {
            val file = cacheFile(provider, tile)
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cache $provider ${tile.z}/${tile.x}/${tile.y}: ${e.message}")
        }
        return bitmap
    }

    private fun download(url: String): ByteArray? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Tile HTTP ${response.code} for $url")
                    return null
                }
                response.body?.bytes()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tile fetch failed for $url: ${e.message}")
            null
        }
    }

    private fun cacheFile(provider: String, tile: WebMercatorTiles.TileId): File {
        return File(cacheRoot, "$provider/${tile.z}/${tile.x}/${tile.y}.png")
    }

    private fun openTopoUrl(tile: WebMercatorTiles.TileId): String {
        return "https://tile.opentopomap.org/${tile.z}/${tile.x}/${tile.y}.png"
    }

    private fun usgsUrl(tile: WebMercatorTiles.TileId): String {
        // USGS National Map uses {z}/{y}/{x}.
        return "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/${tile.z}/${tile.y}/${tile.x}"
    }
}

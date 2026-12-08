package app.ember.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import app.ember.browser.data.SearchEngine
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Search engine logos: fetched once from the engine's own site, cached in filesDir/engines. */
object EngineIcons {
    private val cache = HashMap<SearchEngine, Bitmap?>()
    private val pending = HashSet<SearchEngine>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Cached logo, or null (and [ready] is called once it arrives). */
    fun get(ctx: Context, e: SearchEngine, ready: () -> Unit): Bitmap? {
        if (cache.containsKey(e)) return cache[e]
        if (e.icon.isEmpty() || !pending.add(e)) return null
        val f = File(ctx.filesDir, "engines/${e.name}.png")
        io.execute {
            var bmp = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
            if (bmp == null) bmp = runCatching {
                val c = URL(e.icon).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                val bytes = c.inputStream.use { it.readBytes() }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { b ->
                    f.parentFile?.mkdirs()
                    f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }.getOrNull()
            main.post { cache[e] = bmp; pending.remove(e); if (bmp != null) ready() }
        }
        return null
    }
}

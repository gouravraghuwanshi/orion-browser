package app.ember.browser.adblock

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import app.ember.browser.data.Prefs
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

data class FilterList(val id: String, val name: String, val url: String)

/**
 * Owns the native adblock engine: loading the cached engine at startup, downloading and
 * compiling filter lists, and answering block / cosmetic queries from WebView threads.
 */
object Adblock {
    private const val TAG = "EmberAdblock"
    private const val ENGINE_FORMAT = 1 // bump when the Rust side changes the serialized format
    private const val UPDATE_EVERY_MS = 4L * 24 * 3600 * 1000

    val defaultLists = listOf(
        FilterList("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt"),
        FilterList("easyprivacy", "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt"),
        FilterList("ubo-filters", "uBlock filters", "https://ublockorigin.github.io/uAssets/filters/filters.txt"),
        FilterList("ubo-privacy", "uBlock filters – Privacy", "https://ublockorigin.github.io/uAssets/filters/privacy.txt"),
        FilterList("ubo-unbreak", "uBlock filters – Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt"),
    )

    private lateinit var dir: File
    private val lock = ReentrantReadWriteLock()
    @Volatile private var handle = 0L
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var status: String = "Starting…"
        private set
    val ready get() = handle != 0L
    private val listeners = mutableListOf<() -> Unit>()

    fun onStatusChange(l: () -> Unit) { listeners += l }
    private fun setStatus(s: String) {
        status = s
        Log.i(TAG, s)
        main.post { listeners.forEach { it() } }
    }

    fun init(c: Context) {
        dir = File(c.filesDir, "adblock").apply { mkdirs() }
        io.execute {
            val dat = File(dir, "engine-v$ENGINE_FORMAT.dat")
            if (dat.exists()) {
                val t = System.nanoTime()
                val h = runCatching { AdblockNative.deserialize(dat.readBytes()) }.getOrDefault(0L)
                if (h != 0L) {
                    swap(h)
                    setStatus("Ready (loaded in ${(System.nanoTime() - t) / 1_000_000} ms)")
                }
            }
            if (handle == 0L || System.currentTimeMillis() - Prefs.listsUpdatedAt > UPDATE_EVERY_MS) {
                updateNow()
            }
        }
    }

    /** Download all lists and rebuild the engine (runs on the adblock thread). */
    fun update() = io.execute { updateNow() }

    private fun updateNow() {
        setStatus("Updating filter lists…")
        val texts = ArrayList<String>()
        var failed = 0
        for (l in defaultLists) {
            val f = File(dir, "${l.id}.txt")
            val txt = runCatching { download(l.url) }.getOrNull()
            if (txt != null && txt.length > 100) {
                f.writeText(txt); texts += txt
            } else {
                failed++
                if (f.exists()) texts += f.readText()
            }
        }
        if (texts.isEmpty()) {
            setStatus(if (ready) "Update failed, using saved lists" else "No filter lists yet (offline?)")
            return
        }
        val t = System.nanoTime()
        val h = AdblockNative.createFromLists(texts.toTypedArray())
        val ms = (System.nanoTime() - t) / 1_000_000
        runCatching {
            dir.listFiles { f -> f.name.endsWith(".dat") }?.forEach { it.delete() }
            File(dir, "engine-v$ENGINE_FORMAT.dat").writeBytes(AdblockNative.serialize(h))
        }
        swap(h)
        if (failed == 0) Prefs.listsUpdatedAt = System.currentTimeMillis()
        setStatus("Ready · ${defaultLists.size - failed}/${defaultLists.size} lists updated · built in $ms ms")
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Orion")
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }

    private fun swap(h: Long) {
        val old = lock.write { val o = handle; handle = h; o }
        if (old != 0L) AdblockNative.destroy(old)
    }

    // ------------------------------------------------------------------ network blocking

    private val EMPTY = ByteArray(0)

    /** Returns an empty response if the request should be blocked, else null. */
    fun intercept(req: WebResourceRequest, pageUrl: String?): WebResourceResponse? {
        if (!Prefs.adblockEnabled || req.isForMainFrame || handle == 0L) return null
        val url = req.url.toString()
        if (!url.startsWith("http")) return null
        val source = pageUrl?.takeIf { it.startsWith("http") } ?: url
        if (Prefs.isAdblockDisabledFor(Uri.parse(source).host)) return null
        val type = requestType(req)
        val blocked = lock.read { handle != 0L && AdblockNative.check(handle, url, source, type) == 1 }
        return if (blocked) WebResourceResponse("text/plain", "utf-8", 200, "OK", emptyMap(), ByteArrayInputStream(EMPTY)) else null
    }

    /** WebView doesn't report resource types, so infer them from headers and file extension. */
    private fun requestType(req: WebResourceRequest): String {
        val h = req.requestHeaders
        val accept = (h["Accept"] ?: h["accept"] ?: "").lowercase()
        val path = (req.url.path ?: "").lowercase()
        val ext = path.substringAfterLast('.', "")
        return when {
            accept.startsWith("text/css") || ext == "css" -> "stylesheet"
            accept.startsWith("image/") || ext in IMG -> "image"
            ext == "js" || ext == "mjs" -> "script"
            ext in FONT -> "font"
            ext in MEDIA || accept.startsWith("video/") || accept.startsWith("audio/") -> "media"
            accept.startsWith("text/html") -> "sub_frame"
            h.containsKey("X-Requested-With") -> "xmlhttprequest"
            else -> "other"
        }
    }

    private val IMG = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp")
    private val FONT = setOf("woff", "woff2", "ttf", "otf", "eot")
    private val MEDIA = setOf("mp4", "webm", "m3u8", "mp3", "m4a", "ogg", "ts", "mpd")

    // ------------------------------------------------------------------ cosmetic filtering

    /** Exposed to pages as window.__emberAb (read only; returns CSS selectors). */
    class Bridge {
        @JavascriptInterface
        fun cosmetic(url: String): String {
            if (!Prefs.adblockEnabled || handle == 0L) return "{}"
            if (Prefs.isAdblockDisabledFor(runCatching { Uri.parse(url).host }.getOrNull())) return "{}"
            return lock.read { if (handle != 0L) AdblockNative.cosmetic(handle, url) else "{}" }
        }

        @JavascriptInterface
        fun generic(classesJson: String, idsJson: String, exceptionsJson: String): String {
            if (!Prefs.adblockEnabled || handle == 0L) return "[]"
            val c = jsonArray(classesJson); val i = jsonArray(idsJson); val e = jsonArray(exceptionsJson)
            return lock.read { if (handle != 0L) AdblockNative.hiddenClassIdSelectors(handle, c, i, e) else "[]" }
        }

        private fun jsonArray(s: String): Array<String> = runCatching {
            val a = org.json.JSONArray(s); Array(a.length()) { a.getString(it) }
        }.getOrDefault(emptyArray())
    }

    lateinit var cosmeticScript: String
        private set

    fun loadScripts(c: Context) {
        if (!::cosmeticScript.isInitialized) {
            cosmeticScript = c.assets.open("cosmetic.js").bufferedReader().use { it.readText() }
        }
    }
}

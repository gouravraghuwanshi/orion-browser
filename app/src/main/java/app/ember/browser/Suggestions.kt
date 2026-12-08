package app.ember.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.TextView
import app.ember.browser.data.Db
import app.ember.browser.data.Prefs
import app.ember.browser.ui.Palette
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** One row in the address bar dropdown. url == null means "search for text". */
data class Suggestion(val text: String, val url: String?, val sub: String = "", val cmd: String? = null)

/** Address bar suggestions from bookmarks/history plus the search engine's suggest API. */
class Suggestions(private val ctx: Context, private val onResult: (List<Suggestion>) -> Unit) : BaseAdapter() {
    private val items = ArrayList<Suggestion>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0

    /** Commands typed with ">" (filled in by the activity). */
    var commands: List<Pair<String, String>> = emptyList()

    /** Row text colours (the island turns dark in incognito). */
    var ink = Palette.INK
    var soft = Palette.SOFT

    fun query(q: String, incognito: Boolean) {
        val gen = ++generation
        if (q.startsWith(">")) {
            val f = q.removePrefix(">").trim().lowercase()
            items.clear()
            items.addAll(commands.filter { f.isEmpty() || it.first.contains(f) || it.second.lowercase().contains(f) }
                .map { Suggestion(it.second, null, ">" + it.first, it.first) }.reversed())
            notifyDataSetChanged(); onResult(items); return
        }
        if (q.isBlank()) {
            // Nothing typed yet: recent sites, so the panel is never an empty sheet.
            io.execute {
                val recent = Db.history("", 40).filter { it.url.startsWith("http") }.distinctBy { it.url }.take(5)
                    .map { Suggestion(it.title.ifBlank { it.url }, it.url, it.url.removePrefix("https://").removePrefix("www.")) }
                post(gen, recent.reversed())
            }
            return
        }
        io.execute {
            if (gen != generation) return@execute
            // The list is stacked from the bottom, so the best match sits next to the thumb:
            // build it best-first, then reverse.
            val local = Db.suggest(q, 4).map { Suggestion(it.title.ifBlank { it.url }, it.url, it.url) }
            post(gen, local.reversed())
            val remote = if (Prefs.searchSuggestions && !incognito) fetchRemote(q) else emptyList()
            if (gen != generation) return@execute
            val merged = local + remote.filter { r -> local.none { it.text == r } }.take(5).map { Suggestion(it, null) }
            post(gen, merged.reversed())
        }
    }

    private fun post(gen: Int, list: List<Suggestion>) = main.post {
        if (gen != generation) return@post
        items.clear(); items.addAll(list); notifyDataSetChanged(); onResult(items)
    }

    private fun fetchRemote(q: String): List<String> = runCatching {
        val tpl = Prefs.searchEngine.suggest.ifBlank { return emptyList() }
        val c = URL(tpl.replace("%s", URLEncoder.encode(q, "UTF-8"))).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val arr = org.json.JSONArray(body).getJSONArray(1)
        List(arr.length()) { arr.getString(it) }
    }.getOrDefault(emptyList())

    fun cancel() { generation++; items.clear(); notifyDataSetChanged() }

    override fun getCount() = items.size
    override fun getItem(p: Int) = items[p]
    override fun getItemId(p: Int) = p.toLong()

    override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
        val row = (convert as? LinearLayout) ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(14)
            setPadding(pad, dp(10), pad, dp(10))
            // Rows live inside the dark island.
            addView(TextView(ctx).apply { textSize = 15f; setSingleLine(); setTextColor(Palette.INK); ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(TextView(ctx).apply { textSize = 12f; setSingleLine(); setTextColor(Palette.SOFT); ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        val s = items[p]
        (row.getChildAt(0) as TextView).text = when {
            s.cmd != null -> s.text
            s.url == null -> "🔍  ${s.text}"
            else -> "🕘  ${s.text}"
        }
        (row.getChildAt(0) as TextView).setTextColor(ink)
        (row.getChildAt(1) as TextView).apply { setTextColor(soft); text = s.sub; visibility = if (s.sub.isEmpty()) View.GONE else View.VISIBLE }
        return row
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}

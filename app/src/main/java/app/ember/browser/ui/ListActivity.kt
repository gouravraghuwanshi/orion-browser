package app.ember.browser.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import app.ember.browser.R
import app.ember.browser.data.Db
import app.ember.browser.data.Entry

/** Bookmarks or history list (basic placeholder UI). Returns the chosen URL as extra "url". */
class ListActivity : Activity() {
    private companion object {
        const val REQ_EXPORT = 1
        const val REQ_IMPORT = 2
    }

    private lateinit var mode: String
    private val items = ArrayList<Entry>()
    private lateinit var adapter: BaseAdapter
    private lateinit var search: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra("mode") ?: "history"
        val isBm = mode == "bookmarks"

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)) }
        val top = LinearLayout(this).apply { setPadding(dp(12), dp(8), dp(8), dp(8)); gravity = android.view.Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = if (isBm) "Bookmarks" else "History"; textSize = 22f; setTextColor(getColor(R.color.ink))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(Button(this).apply {
            text = "⋯"; background = null; textSize = 20f; setTextColor(getColor(R.color.ink))
            setOnClickListener { moreMenu(it) }
        })
        root.addView(top)
        search = EditText(this).apply {
            hint = "Search"; setSingleLine(); setBackgroundResource(R.drawable.bg_field); setPadding(dp(14), 0, dp(14), 0)
            setTextColor(getColor(R.color.ink)); setHintTextColor(getColor(R.color.soft))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = reload()
            })
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(44)).apply { setMargins(dp(12), 0, dp(12), dp(8)) })

        val list = ListView(this)
        adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(p: Int) = items[p]
            override fun getItemId(p: Int) = items[p].id
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                val e = items[p]
                val row = (cv as? LinearLayout) ?: LinearLayout(this@ListActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10))
                    addView(TextView(context).apply { textSize = 15f; setSingleLine(); setTextColor(getColor(R.color.ink)) })
                    addView(TextView(context).apply { textSize = 12f; setSingleLine(); setTextColor(getColor(R.color.soft)) })
                }
                (row.getChildAt(0) as TextView).text = e.title.ifBlank { e.url }
                (row.getChildAt(1) as TextView).text = if (isBm) e.url
                else "${DateUtils.getRelativeTimeSpanString(e.time)} · ${e.url}"
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> setResult(RESULT_OK, Intent().putExtra("url", items[p].url)); finish() }
        list.setOnItemLongClickListener { _, _, p, _ -> itemMenu(items[p]); true }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom); insets
            }
        }
        reload()
    }

    private fun reload() {
        val q = search.text.toString()
        items.clear()
        items.addAll(if (mode == "bookmarks") Db.bookmarks(q) else Db.history(q))
        adapter.notifyDataSetChanged()
    }

    private fun itemMenu(e: Entry) {
        val opts = if (mode == "bookmarks") arrayOf("Edit", "Delete") else arrayOf("Bookmark", "Delete")
        AlertDialog.Builder(this).setTitle(e.title.ifBlank { e.url }).setItems(opts) { _, i ->
            when (opts[i]) {
                "Delete" -> { if (mode == "bookmarks") Db.deleteBookmark(e.id) else Db.deleteHistory(e.id); reload() }
                "Bookmark" -> { Db.addBookmark(e.url, e.title); Toast.makeText(this, "Bookmarked", Toast.LENGTH_SHORT).show() }
                "Edit" -> edit(e)
            }
        }.show()
    }

    private fun edit(e: Entry) {
        val title = EditText(this).apply { setText(e.title); hint = "Name" }
        val url = EditText(this).apply { setText(e.url); hint = "Address" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), 0); addView(title); addView(url) }
        AlertDialog.Builder(this).setTitle("Edit bookmark").setView(box)
            .setPositiveButton("Save") { _, _ -> Db.renameBookmark(e.id, title.text.toString(), url.text.toString()); reload() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun moreMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        if (mode == "bookmarks") {
            pm.menu.add(0, 1, 0, "Export bookmarks (HTML)")
            pm.menu.add(0, 2, 0, "Import bookmarks (HTML)")
        } else {
            pm.menu.add(0, 3, 0, "Clear all history")
        }
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/html").putExtra(Intent.EXTRA_TITLE, "ember-bookmarks.html"), REQ_EXPORT)
                2 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/html"), REQ_IMPORT)
                3 -> AlertDialog.Builder(this).setMessage("Clear all history?")
                    .setPositiveButton("Clear") { _, _ -> Db.clearHistory(); reload() }
                    .setNegativeButton("Cancel", null).show()
            }
            true
        }
        pm.show()
    }

    @Deprecated("plain Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        runCatching {
            when (requestCode) {
                REQ_EXPORT -> {
                    contentResolver.openOutputStream(uri)!!.use { it.write(Db.exportBookmarksHtml().toByteArray()) }
                    Toast.makeText(this, "Bookmarks exported", Toast.LENGTH_SHORT).show()
                }
                REQ_IMPORT -> {
                    val html = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                    val n = Db.importBookmarksHtml(html)
                    Toast.makeText(this, "Imported $n bookmarks", Toast.LENGTH_SHORT).show()
                    reload()
                }
            }
        }.onFailure { Toast.makeText(this, "Failed: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

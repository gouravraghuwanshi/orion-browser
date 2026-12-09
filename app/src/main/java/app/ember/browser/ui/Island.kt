package app.ember.browser.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

enum class Face {
    IDLE, MINI, MEDIA, DOWNLOAD, FLASH, ASK, FIND, ADDRESS, SHIELD;
    val big get() = this == ASK || this == FIND || this == ADDRESS || this == SHIELD
}

interface IslandHost {
    fun islandAddressChanged(text: String)
    fun islandAddressSubmit(text: String)
    fun islandSwipeTab(dir: Int)
    fun islandOpenTabs()
    fun islandMediaToggle()
    fun islandMediaTap()
    fun islandDownloadTap()
    fun islandCommand(id: String)
    fun islandFind(text: String)
    fun islandFindNext(forward: Boolean)
    fun islandFindClosed()
    fun islandShieldToggleSite()
    fun islandShieldUpdate()
    fun islandFaceChanged(face: Face)
    fun islandEngineTap()
}

/**
 * The Ember Island: one slim capsule at the bottom that morphs into whatever is needed
 * (address bar, find, shield, prompts, media, downloads). "( )" brackets either side hint
 * that it can be swiped to change tabs. Layout: [ ( ] [ island ] [ bubble ] [ ) ].
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class Island(ctx: Context, private val host: IslandHost) : LinearLayout(ctx) {

    var face = Face.IDLE; private set
    private val main = Handler(Looper.getMainLooper())
    private val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    // state
    private var siteColor = Palette.ACCENT
    private var incognito = false
    private var readingMini = false
    private var mediaOn = false
    private var downloadOn = false
    private var pendingAsk: ((Boolean) -> Unit)? = null
    private var available = 0
    private var flashWidth = 0f

    // ------------------------------------------------------------------ the capsule
    inner class Card(c: Context) : FrameLayout(c) {
        var curW = 0f; var curH = 0f
        val bg = GradientDrawable().apply { setColor(Palette.SOLID); setStroke(c.dp(1f).toInt().coerceAtLeast(1), Palette.BORDER) }
        var loading = false
            set(v) {
                if (field == v) return
                field = v
                if (v) loader.start() else { loader.cancel(); invalidate() }
            }
        private var phase = 0f
        private val loader = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        private val path = Path(); private val seg = Path(); private val pm = PathMeasure(); private val r = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

        init {
            background = bg
            clipToOutline = true
            elevation = c.dp(8f)
        }

        fun applySize() {
            val lp = layoutParams ?: return
            lp.width = curW.toInt(); lp.height = curH.toInt()
            bg.cornerRadius = if (face.big) min(dp(26f), curH / 2) else curH / 2
            layoutParams = lp
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            if (!loading) return
            val s = dp(2.5f)
            paint.strokeWidth = s
            paint.color = loaderColor()
            r.set(s / 2, s / 2, width - s / 2, height - s / 2)
            val rad = bg.cornerRadius - s / 2
            path.reset(); path.addRoundRect(r, rad, rad, Path.Direction.CW)
            pm.setPath(path, false)
            val len = pm.length
            if (len <= 0f) return
            val segLen = len * 0.22f
            val start = phase * len
            seg.reset()
            if (start + segLen <= len) pm.getSegment(start, start + segLen, seg, true)
            else { pm.getSegment(start, len, seg, true); pm.getSegment(0f, start + segLen - len, seg, true) }
            c.drawPath(seg, paint)
        }

        override fun onInterceptTouchEvent(e: MotionEvent) = !face.big

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (face.big) return super.onTouchEvent(e)
            gesture(e)
            return true
        }
    }

    private fun loaderColor(): Int {
        val c = siteColor
        val l = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255
        return if (!Palette.light && l < 0.3) Palette.ACCENT else if (Palette.light && l > 0.8) Palette.ACCENT else c
    }

    val card = Card(ctx)
    private val brL = BracketView(ctx, true)
    private val brR = BracketView(ctx, false)
    private val bubbleRing = RingView(ctx)
    private val bubble = FrameLayout(ctx)

    private val W = Spring.prop<Card>("w", { it.curW }, { v, x -> v.curW = x; v.applySize() })
    private val H = Spring.prop<Card>("h", { it.curH }, { v, x -> v.curH = x; v.applySize() })

    // ------------------------------------------------------------------ faces
    private val faces = HashMap<Face, View>()

    // idle
    // One UI 9.5: a wide rounded tile that almost fills the pill's height
    private val idleFav = FavView(ctx, 30f, 10f, 14f, widthDp = 54f)
    private val idleText = label(15f, Palette.INK, true).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    // mini
    // mini (while reading): the same One UI pill, just smaller — small wide tile + bold label
    private val miniFav = FavView(ctx, 22f, 7f, 10f, widthDp = 38f)
    private val miniText = label(12.5f, Palette.INK, true).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    /** Reading progress: the mini pill fills with the site's colour from left to right. */
    private val miniFill = FillView(ctx)
    // media
    private val mediaThumb = FavView(ctx, 32f, 10f, 15f, widthDp = 60f)
    private val mediaTitle = label(13.5f, Palette.INK, true)
    private val mediaSub = label(11f, Palette.SOFT, true)
    private val playBtn = roundButton("❚❚", 32f)
    // download
    // download: same filling pill as reading — tile, file name, percentage
    private val dlFill = FillView(ctx)
    private val dlTile = FavView(ctx, 30f, 10f, 15f, widthDp = 54f)
    private val dlTitle = label(13.5f, Palette.SOFT, true)
    private val dlPct = label(15f, Palette.INK, true)
    // flash
    private val flashText = label(13.5f, Palette.INK, true).apply { gravity = Gravity.CENTER }
    // ask
    private val askIcon = roundButton("", 38f)
    private val askTitle = label(15f, Palette.INK, true)
    private val askSub = label(12.5f, Palette.SOFT, true)
    private val askNo = pillButton("Block", false)
    private val askYes = pillButton("Allow", true)
    // find
    val findInput = field("Find in page")
    private val findCount = label(12f, Palette.SOFT, true)
    // address
    val addressInput = field("Search or type a site")
    val suggestList = ListView(ctx)
    private val engineBtn = FavView(ctx, 30f, 15f, 13f)
    private var suggestCount = 0
    /** On the home tab the idle face shows the search engine; tapping it switches engines. */
    var engineOnIdle = false
    private val chips = LinearLayout(ctx)
    // shield
    private val shTitle = label(12f, Palette.SOFT, true)
    private val shStats = Array(3) { label(20f, Palette.ACCENT, true).apply { gravity = Gravity.CENTER } }
    private val shLabels = Array(3) { label(11f, Palette.SOFT, true).apply { gravity = Gravity.CENTER } }
    private val shToggle = pillButton("Turn off here", false)
    private val shUpdate = pillButton("Update lists", true)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        clipChildren = false; clipToPadding = false

        addView(brL, LayoutParams(dpi(7f), dpi(26f)).apply { marginEnd = dpi(4f) })
        addView(card, LayoutParams(dpi(280f), dpi(38f)))
        bubble.background = rounded(Palette.SOLID, dp(19f)).apply { setStroke(1, Palette.BORDER) }; bubble.elevation = dp(8f)
        bubble.addView(bubbleRing, FrameLayout.LayoutParams(dpi(28f), dpi(28f), Gravity.CENTER))
        bubble.visibility = GONE
        bubble.setOnClickListener { Haptics.tap(it); host.islandDownloadTap() }
        addView(bubble, LayoutParams(dpi(38f), dpi(38f)).apply { marginStart = dpi(8f) })
        addView(brR, LayoutParams(dpi(7f), dpi(26f)).apply { marginStart = dpi(4f) })

        buildFaces()
        faces.values.forEach { it.visibility = INVISIBLE; it.alpha = 0f }
        faces[Face.IDLE]!!.apply { visibility = VISIBLE; alpha = 1f }
        val (w, h) = target(Face.IDLE)
        card.curW = w; card.curH = h
        post { card.applySize() }
    }

    // ------------------------------------------------------------------ building

    private fun label(sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = sp; setTextColor(color); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        includeFontPadding = false
    }

    private fun roundButton(text: String, sizeDp: Float) = TextView(context).apply {
        this.text = text; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Palette.INK)
        background = rounded(Palette.RAISED, dp(sizeDp / 2)); layoutParams = LayoutParams(dpi(sizeDp), dpi(sizeDp))
    }

    private fun pillButton(text: String, primary: Boolean) = TextView(context).apply {
        this.text = text; gravity = Gravity.CENTER; textSize = 14f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(if (primary) Palette.ON_ACCENT else Palette.INK)
        background = rounded(if (primary) Palette.ACCENT else Palette.RAISED, dp(21f))
        setOnTouchListener(pressSpring)
    }

    private fun field(hint: String) = EditText(context).apply {
        this.hint = hint; setHintTextColor(Palette.SOFT); setTextColor(Palette.INK); textSize = 15f
        background = null; setSingleLine(); setPadding(0, 0, 0, 0)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    /** Buttons squish slightly under the finger and spring back. */
    @SuppressLint("ClickableViewAccessibility")
    private val pressSpring = OnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { v.spring(Spring.SCALE_X, 0.94f); v.spring(Spring.SCALE_Y, 0.94f) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.spring(Spring.SCALE_X, 1f); v.spring(Spring.SCALE_Y, 1f) }
        }
        false
    }

    private fun twoLine(a: TextView, b: TextView) = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(a); addView(b, LayoutParams(-2, -2).apply { topMargin = dpi(2f) })
    }

    private fun row(l: Float, r: Float, vararg views: View) = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(l), 0, dpi(r), 0)
        views.forEach { addView(it) }
    }

    private fun gap(dpW: Float) = View(context).apply { layoutParams = LayoutParams(dpi(dpW), 1) }
    private fun grow(v: View) = v.apply { layoutParams = LayoutParams(0, -2, 1f) }

    private fun addFace(f: Face, v: View) {
        faces[f] = v
        card.addView(v, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildFaces() {
        // idle: [fav] host · title
        addFace(Face.IDLE, row(4f, 16f, idleFav, gap(14f), grow(idleText)))

        // mini: tiny capsule with reading progress
        addFace(Face.MINI, FrameLayout(context).apply {
            addView(miniFill, FrameLayout.LayoutParams(-1, -1))
            addView(row(4f, 4f, miniFav), FrameLayout.LayoutParams(-1, -1))
        })

        // media
        addFace(Face.MEDIA, row(3f, 4f, mediaThumb, gap(12f), grow(twoLine(mediaTitle, mediaSub)), gap(8f), playBtn))

        // download
        addFace(Face.DOWNLOAD, FrameLayout(context).apply {
            addView(dlFill, FrameLayout.LayoutParams(-1, -1))
            addView(row(4f, 16f, dlTile, gap(12f), grow(dlTitle), gap(10f), dlPct), FrameLayout.LayoutParams(-1, -1))
        })

        // flash
        addFace(Face.FLASH, FrameLayout(context).apply {
            addView(flashText, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dpi(14f), 0, dpi(14f), 0) })
        })

        // ask (permissions, open-in-app, downloads)
        addFace(Face.ASK, LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(dpi(14f), dpi(14f), dpi(14f), dpi(14f))
            askIcon.textSize = 16f
            addView(row(2f, 2f, askIcon, gap(12f), grow(twoLine(askTitle, askSub))))
            addView(View(context), LayoutParams(1, 0, 1f))
            addView(LinearLayout(context).apply {
                addView(askNo, LayoutParams(0, dpi(42f), 1f))
                addView(gap(8f)); addView(askYes, LayoutParams(0, dpi(42f), 1f))
            })
        })
        askNo.setOnClickListener { answer(false) }
        askYes.setOnClickListener { answer(true) }

        // find
        val findField = row(16f, 12f, grow(findInput), findCount).apply { background = rounded(Palette.RAISED, dp(19f)) }
        val prev = roundButton("‹", 34f).apply { background = null; textSize = 20f }
        val next = roundButton("›", 34f).apply { background = null; textSize = 20f }
        val close = roundButton("✕", 34f).apply { background = null }
        addFace(Face.FIND, LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(4f), dpi(4f), dpi(4f), dpi(4f))
            addView(findField, LayoutParams(0, -1, 1f)); addView(prev); addView(next); addView(close)
        })
        findInput.addTextChangedListener(watcher { host.islandFind(it) })
        findInput.setOnEditorActionListener { _, _, _ -> host.islandFindNext(true); true }
        prev.setOnClickListener { Haptics.tick(it); host.islandFindNext(false) }
        next.setOnClickListener { Haptics.tick(it); host.islandFindNext(true) }
        close.setOnClickListener { rest() }

        // address
        suggestList.divider = null
        suggestList.isStackFromBottom = true
        suggestList.selector = rounded(Palette.RAISED, dp(14f))
        suggestList.isVerticalScrollBarEnabled = false
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            addView(chips)
        }
        addressInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        addressInput.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        addressInput.setSelectAllOnFocus(true)
        val addrClose = roundButton("✕", 34f)
        engineBtn.setOnTouchListener(pressSpring)
        engineBtn.setOnClickListener { Haptics.tap(it); host.islandEngineTap() }
        val addrField = row(7f, 5f, engineBtn, gap(10f), grow(addressInput), addrClose).apply { background = rounded(Palette.RAISED, dp(22f)) }
        addFace(Face.ADDRESS, LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(dpi(10f), dpi(12f), dpi(10f), dpi(10f))
            addView(suggestList, LayoutParams(-1, 0, 1f))
            addView(chipScroll, LayoutParams(-1, -2).apply { setMargins(0, dpi(6f), 0, dpi(10f)) })
            addView(addrField, LayoutParams(-1, dpi(44f)))
        })
        addressInput.addTextChangedListener(watcher { if (face == Face.ADDRESS) host.islandAddressChanged(it) })
        addressInput.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                host.islandAddressSubmit(addressInput.text.toString()); true
            } else false
        }
        addrClose.setOnClickListener { rest() }

        // shield
        addFace(Face.SHIELD, LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(dpi(14f), dpi(14f), dpi(14f), dpi(14f))
            shTitle.isAllCaps = true; shTitle.letterSpacing = 0.08f
            addView(shTitle, LayoutParams(-1, -2).apply { setMargins(dpi(4f), 0, 0, dpi(10f)) })
            addView(LinearLayout(context).apply {
                for (i in 0..2) {
                    val box = LinearLayout(context).apply {
                        orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(0, dpi(10f), 0, dpi(10f))
                        background = rounded(Palette.RAISED, dp(14f))
                        addView(shStats[i]); addView(shLabels[i], LayoutParams(-2, -2).apply { topMargin = dpi(4f) })
                    }
                    addView(box, LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dpi(8f) })
                }
            })
            addView(View(context), LayoutParams(1, 0, 1f))
            addView(LinearLayout(context).apply {
                addView(shToggle, LayoutParams(0, dpi(42f), 1f)); addView(gap(8f)); addView(shUpdate, LayoutParams(0, dpi(42f), 1f))
            })
        })
        shLabels[0].text = "blocked here"; shLabels[1].text = "blocked in total"; shLabels[2].text = "filter lists"
        shToggle.setOnClickListener { Haptics.confirm(it); host.islandShieldToggleSite(); rest() }
        shUpdate.setOnClickListener { Haptics.confirm(it); host.islandShieldUpdate(); rest() }
    }

    private fun watcher(f: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
    }

    // ------------------------------------------------------------------ sizes & morphing

    private fun target(f: Face): Pair<Float, Float> {
        val sw = resources.displayMetrics.widthPixels.toFloat()
        val small = min(sw - dp(80f), dp(280f))
        val big = min(sw - dp(24f), dp(440f))
        return when (f) {
            Face.IDLE -> idleWidth(small) to dp(38f)
            Face.MINI -> dp(124f) to dp(30f)
            Face.MEDIA -> (if (downloadOn) small - dp(48f) else small) to dp(38f)
            Face.DOWNLOAD -> small to dp(38f)
            Face.FLASH -> flashWidth to dp(40f)
            Face.ASK -> big to dp(122f)
            Face.FIND -> big to dp(46f)
            Face.ADDRESS -> {
                val max = (if (available > 0) min(dp(380f), available * 0.82f) else dp(340f)).coerceAtLeast(dp(120f))
                big to min(max, dp(116f) + suggestCount * dp(52f))
            }
            Face.SHIELD -> big to dp(200f)
        }
    }

    /** One UI pill: only as wide as tile + text. */
    private fun idleWidth(max: Float): Float {
        val text = idleText.paint.measureText(idleText.text?.toString() ?: "")
        return (dp(4f + 54f + 14f + 18f) + text).coerceIn(dp(160f), max)
    }

    private fun setFace(f: Face) {
        val prev = face
        face = f
        if (prev != f) {
            faces[prev]?.let { v ->
                v.animate().cancel()
                v.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setStartDelay(0).setDuration(110)
                    .withEndAction { if (face != prev) v.visibility = INVISIBLE }.start()
            }
            faces[f]?.let { v ->
                v.animate().cancel()
                v.visibility = VISIBLE; v.alpha = 0f; v.scaleX = 0.96f; v.scaleY = 0.96f
                v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(70).setDuration(200).start()
            }
            if (prev.big && !f.big) hideIme()
            host.islandFaceChanged(f)
        }
        resize()
        updateBrackets()
        updateBubble()
        tintCard()
    }

    private var cardColor = 0
    private fun tintCard() {
        val to = if (incognito) Palette.SOLID_INCOG else if (face.big) Palette.SOLID_BIG else Palette.SOLID
        if (to == cardColor) return
        val from = if (cardColor == 0) to else cardColor
        cardColor = to
        ValueAnimator.ofArgb(from, to).apply {
            duration = 220
            addUpdateListener { card.bg.setColor(it.animatedValue as Int) }
            start()
        }
    }

    // Brackets only where there is a tab to swipe to, in that tab's colour.
    private var hasPrev = false; private var hasNext = false
    fun setNeighbours(prev: Int?, next: Int?) {
        brL.tint = prev; brR.tint = next
        val p = prev != null; val n = next != null
        if (p != hasPrev || n != hasNext) { hasPrev = p; hasNext = n; updateBrackets() }
    }

    private fun resize() {
        val (w, h) = target(face)
        val damping = if (face.big) Spring.SMOOTH else Spring.BOUNCY
        card.spring(W, w, Spring.STIFF, damping)
        card.spring(H, h, Spring.STIFF, damping)
    }

    private fun updateBrackets() {
        val big = face.big
        for (b in arrayOf(brL, brR)) {
            val present = if (b === brL) hasPrev else hasNext
            b.spring(Spring.ALPHA, if (big || !present) 0f else if (face == Face.MINI) 0.7f else 1f, Spring.SOFT, Spring.SMOOTH)
            b.spring(Spring.SCALE_X, if (big) 0.4f else 1f)
            b.spring(Spring.SCALE_Y, if (big) 0.4f else if (face == Face.MINI) 0.65f else 1f)
        }
    }

    private fun updateBubble() {
        val show = downloadOn && face == Face.MEDIA
        if (show && bubble.visibility != VISIBLE) {
            bubble.visibility = VISIBLE
            bubble.spring(Spring.SCALE_X, 1f, from = 0.3f); bubble.spring(Spring.SCALE_Y, 1f, from = 0.3f)
            bubble.spring(Spring.ALPHA, 1f, from = 0f)
        } else if (!show && bubble.visibility == VISIBLE) {
            bubble.visibility = GONE
        }
    }

    private fun restingFace() = when {
        readingMini -> Face.MINI
        mediaOn -> Face.MEDIA
        downloadOn -> Face.DOWNLOAD
        else -> Face.IDLE
    }

    // ------------------------------------------------------------------ gestures (small faces)

    private var sx = 0f; private var sy = 0f; private var moved = false; private var crossed = false
    private var vt: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val longPress = Runnable {
        if (!moved) { Haptics.long(card); openAddress("", commands = true) }
    }

    private fun gesture(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sx = e.rawX; sy = e.rawY; moved = false; crossed = false
                vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(e) }
                main.postDelayed(longPress, 430)
                card.spring(Spring.SCALE_X, 0.97f); card.spring(Spring.SCALE_Y, 0.97f)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.rawX - sx; val dy = e.rawY - sy
                if (!moved && hypot(dx, dy) > slop) { moved = true; main.removeCallbacks(longPress) }
                if (moved && abs(dx) > abs(dy)) {
                    translationX = dx * 0.28f
                    brL.hot = dx > dp(30f); brR.hot = dx < -dp(30f)
                    val over = abs(dx) > dp(56f)
                    if (over && !crossed) { crossed = true; Haptics.threshold(card) } else if (!over) crossed = false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(longPress)
                card.spring(Spring.SCALE_X, 1f); card.spring(Spring.SCALE_Y, 1f)
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f; val vy = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null
                spring(Spring.TX, 0f, Spring.SOFT, 0.55f, velocity = vx * 0.28f)
                val dx = e.rawX - sx; val dy = e.rawY - sy
                if (e.actionMasked == MotionEvent.ACTION_CANCEL) { brL.hot = false; brR.hot = false; return }
                val fling = dp(900f)
                when {
                    abs(dx) > abs(dy) && (abs(dx) > dp(56f) || (abs(vx) > fling && abs(dx) > dp(20f))) -> {
                        val dir = if (dx < 0) 1 else -1
                        Haptics.tick(card)
                        val b = if (dir > 0) brR else brL
                        b.hot = true
                        b.spring(Spring.TX, 0f, from = if (dir > 0) dp(6f) else -dp(6f), damping = 0.45f)
                        main.postDelayed({ brL.hot = false; brR.hot = false }, 350)
                        host.islandSwipeTab(dir)
                    }
                    dy < -dp(40f) || (vy < -fling && dy < -dp(16f)) -> {
                        brL.hot = false; brR.hot = false; Haptics.open(card); host.islandOpenTabs()
                    }
                    dy > dp(40f) || (vy > fling && dy > dp(16f)) -> {
                        brL.hot = false; brR.hot = false; Haptics.open(card); openAddress("")
                    }
                    !moved -> { brL.hot = false; brR.hot = false; tap(e) }
                    else -> { brL.hot = false; brR.hot = false }
                }
            }
        }
    }

    private fun tap(e: MotionEvent) {
        Haptics.tap(card)
        when (face) {
            Face.IDLE -> {
                val loc = IntArray(2); idleFav.getLocationOnScreen(loc)
                val onLogo = e.rawX <= loc[0] + idleFav.width + dp(10f)
                if (engineOnIdle && onLogo) { openAddress(""); host.islandEngineTap() } else openAddress(null)
            }
            Face.MINI -> setReading(false)
            Face.MEDIA -> {
                val loc = IntArray(2); playBtn.getLocationOnScreen(loc)
                val hit = e.rawX >= loc[0] - dp(8f) && e.rawX <= loc[0] + playBtn.width + dp(8f)
                if (hit) host.islandMediaToggle() else host.islandMediaTap()
            }
            Face.DOWNLOAD -> host.islandDownloadTap()
            Face.FLASH -> rest()
            else -> {}
        }
    }

    // Island text/field colours. Incognito makes the island dark even in the white theme,
    // so every view built with the normal colours is switched over (and back).
    private var cols = intArrayOf(Palette.INK, Palette.SOFT, Palette.RAISED)
    val ink get() = cols[0]
    val soft get() = cols[1]
    val raised get() = cols[2]

    private fun colorsFor(incog: Boolean) =
        if (incog && Palette.light) intArrayOf(0xFFF5F5F7.toInt(), 0xFFB4ACC6.toInt(), 0x24FFFFFF)
        else intArrayOf(Palette.INK, Palette.SOFT, Palette.RAISED)

    fun softFor(incog: Boolean) = colorsFor(incog)[1]

    private fun recolor(v: View, from: IntArray, to: IntArray) {
        if (v is TextView) {
            val i = from.indexOf(v.currentTextColor)
            if (i == 0 || i == 1) v.setTextColor(to[i])
            if (v is EditText) v.setHintTextColor(to[1])
        }
        (v.background as? GradientDrawable)?.let { g -> if (g.color?.defaultColor == from[2]) g.setColor(to[2]) }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) recolor(v.getChildAt(i), from, to)
    }

    // ------------------------------------------------------------------ public API

    /** Text to show in the address field when the user starts editing (current URL). */
    var currentUrl: String = ""

    fun setSite(color: Int, letter: String, icon: Bitmap?, line: CharSequence, incog: Boolean, art: Bitmap? = null) {
        siteColor = color
        incognito = incog
        idleFav.set(color, letter, icon); idleFav.setArt(art)
        miniFav.set(color, letter, icon); miniFav.setArt(art)
        idleText.text = line
        if (face == Face.IDLE) resize()
        brL.hotColor = loaderColor(); brR.hotColor = loaderColor()
        tintCard()
        val next = colorsFor(incog)
        if (!next.contentEquals(cols)) {
            recolor(card, cols, next); cols = next
            suggestList.selector = rounded(raised, dp(14f))
            shStats.forEach { it.setTextColor(if (incog && Palette.light) ink else Palette.ACCENT) }
        }
        (bubble.background as GradientDrawable).setColor(if (incog) Palette.SOLID_INCOG else Palette.SOLID)
        // the site's colour, lifted a little so it glows on the black pill
        val glow = loaderColor().let { c ->
            Color.argb(0xB3, Color.red(c) + (255 - Color.red(c)) / 5, Color.green(c) + (255 - Color.green(c)) / 5, Color.blue(c) + (255 - Color.blue(c)) / 5)
        }
        miniFill.color = glow; dlFill.color = glow
        dlTile.set(loaderColor(), if (dlDone) "✓" else "⬇", null)
        bubbleRing.color = loaderColor()
        card.invalidate()
    }

    fun setLoading(on: Boolean) { card.loading = on }

    fun setEngine(color: Int, letter: String, icon: Bitmap?) = engineBtn.set(color, letter, icon)

    fun setSuggestCount(n: Int) {
        if (suggestCount == n) return
        suggestCount = n
        if (face == Face.ADDRESS) resize()
    }

    fun setReading(mini: Boolean) {
        if (readingMini == mini) return
        readingMini = mini
        if (!face.big && face != Face.FLASH) setFace(restingFace())
    }

    val isReading get() = readingMini

    fun setReadProgress(p: Float, minutesLeft: Int) {
        miniFill.animateTo(p.coerceIn(0f, 1f))

    }

    fun setMedia(title: String?, sub: String, playing: Boolean, color: Int, letter: String, icon: Bitmap?, art: Bitmap? = null) {
        val was = mediaOn
        mediaOn = title != null
        if (title != null) {
            mediaTitle.text = title; mediaSub.text = sub
            playBtn.text = if (playing) "❚❚" else "▶"
            mediaThumb.set(color, letter, icon); mediaThumb.setArt(art)
        }
        if (was != mediaOn && !face.big && face != Face.FLASH) setFace(restingFace())
    }

    private var dlDone = false

    fun setDownload(name: String?, progress: Float, sub: String, done: Boolean) {
        val was = downloadOn
        downloadOn = name != null
        if (name != null) {
            dlTitle.text = name
            dlPct.text = if (done) "Done" else "${(progress * 100).toInt().coerceIn(0, 100)}%"
            if (!was) dlFill.p = 0f
            dlFill.animateTo(if (done) 1f else progress.coerceIn(0f, 1f))
            dlDone = done
            dlTile.set(loaderColor(), if (done) "✓" else "⬇", null)
            bubbleRing.progress = progress; bubbleRing.glyph = if (done) "✓" else "⬇"
        }
        if (was != downloadOn && !face.big && face != Face.FLASH) setFace(restingFace())
        else if (face == Face.MEDIA) { resize(); updateBubble() }
    }

    private val unflash = Runnable { if (face == Face.FLASH) setFace(restingFace()) }

    /** Short confirmation ("✓ Copied"). Replaces toasts. */
    fun flash(text: String) {
        if (face == Face.ASK || face == Face.ADDRESS) return
        flashText.text = text
        val sw = resources.displayMetrics.widthPixels.toFloat()
        flashWidth = (flashText.paint.measureText(text) + dp(40f)).coerceIn(dp(140f), sw - dp(80f))
        main.removeCallbacks(unflash)
        setFace(Face.FLASH)
        main.postDelayed(unflash, 1600)
    }

    /** A question inside the island (permissions, open in app, downloads). Dismissing = no. */
    fun ask(icon: String, title: String, sub: String, no: String, yes: String, cb: (Boolean) -> Unit) {
        pendingAsk?.invoke(false)
        pendingAsk = cb
        val bg = loaderColor()
        val light = (0.2126 * Color.red(bg) + 0.7152 * Color.green(bg) + 0.0722 * Color.blue(bg)) / 255 > 0.6
        askIcon.text = icon; askIcon.background = rounded(bg, dp(19f))
        askIcon.setTextColor(if (light) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt())
        askTitle.text = title; askSub.text = sub
        askNo.text = no; askYes.text = yes
        Haptics.tick(card)
        setFace(Face.ASK)
    }

    private fun answer(yes: Boolean) {
        val cb = pendingAsk ?: return
        pendingAsk = null
        if (yes) Haptics.confirm(card) else Haptics.reject(card)
        setFace(restingFace())
        cb(yes)
    }

    /** prefill: null = current URL (selected), "" = empty. commands = show the command list. */
    fun openAddress(prefill: String?, commands: Boolean = false) {
        setFace(Face.ADDRESS)
        val text = if (commands) ">" else prefill ?: currentUrl
        addressInput.setText(text)
        host.islandAddressChanged(text)
        main.postDelayed({
            addressInput.requestFocus()
            if (prefill == null && text.isNotEmpty()) addressInput.selectAll() else addressInput.setSelection(addressInput.length())
            imm.showSoftInput(addressInput, 0)
        }, 60)
    }

    fun setCommands(list: List<Pair<String, String>>) {
        chips.removeAllViews()
        list.forEachIndexed { i, (id, text) ->
            val chip = TextView(context).apply {
                this.text = text; textSize = 12.5f; setTextColor(ink); gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dpi(13f), 0, dpi(13f), 0); background = rounded(raised, dp(16f))
                setOnTouchListener(pressSpring)
                setOnClickListener { Haptics.tap(it); host.islandCommand(id) }
            }
            chips.addView(chip, LayoutParams(-2, dpi(32f)).apply { if (i > 0) marginStart = dpi(8f) })
        }
    }

    fun openFind() {
        setFace(Face.FIND)
        findInput.setText(""); findCount.text = ""
        main.postDelayed({ findInput.requestFocus(); imm.showSoftInput(findInput, 0) }, 60)
    }

    fun setFindCount(text: String) { findCount.text = text }

    fun openShield(hostName: String, blocked: String, total: String, lists: String, toggleLabel: String?) {
        shTitle.text = "🛡  Shield · $hostName"
        shStats[0].text = blocked; shStats[1].text = total; shStats[2].text = lists
        shToggle.visibility = if (toggleLabel == null) GONE else VISIBLE
        shToggle.text = toggleLabel ?: ""
        setFace(Face.SHIELD)
    }

    /** Height available above the keyboard / nav bar, for the expanded address face. */
    fun setAvailableHeight(px: Int) {
        if (available == px) return
        available = px
        if (face == Face.ADDRESS) resize()
    }

    /** Close any expanded face and return to the resting state. */
    fun rest() {
        if (face == Face.FIND) host.islandFindClosed()
        pendingAsk?.let { pendingAsk = null; it(false) }
        main.removeCallbacks(unflash)
        setFace(restingFace())
    }

    private fun hideIme() {
        imm.hideSoftInputFromWindow(windowToken, 0)
        addressInput.clearFocus(); findInput.clearFocus()
    }

    fun refreshSize() = resize()

}

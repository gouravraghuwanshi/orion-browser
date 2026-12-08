package app.ember.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CardInfo(
    val id: Long, val title: String, val host: String, val color: Int, val letter: String,
    val icon: Bitmap?, val thumb: Bitmap?, val incognito: Boolean, val playing: Boolean = false,
)

interface WalletHost {
    fun walletPick(id: Long)
    fun walletClose(id: Long)
    fun walletNew(incognito: Boolean)
    fun walletReorder(ids: List<Long>)
    fun walletDismissed()
}

/**
 * Tabs as cards, modelled on Samsung Wallet.
 *
 * LIST  – a vertical deck: each card shows its top strip, the last one is fully visible.
 *         Scrolls with momentum. Hold a card and drag to reorder.
 * FOCUS – tap a card: it rises to the top at full size and the others sink into a small
 *         pile below it. Tap the focused card to open the tab; swipe it down or tap the
 *         pile to go back to the deck.
 * Fling any card sideways to close the tab.
 *
 * Cards are positioned only with translation/scale (no layout changes), so every move is a spring.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility", "SetTextI18n")
class Wallet(ctx: Context, private val host: WalletHost) : FrameLayout(ctx) {

    private enum class Mode { LIST, FOCUS }

    private val header = LinearLayout(ctx)
    private val title = TextView(ctx)
    private val subtitle = TextView(ctx)
    private val bottom = LinearLayout(ctx)
    private val area = Area(ctx)
    private val main = Handler(Looper.getMainLooper())

    private val cards = ArrayList<View>()      // in tab order
    private var mode = Mode.LIST
    private var focused: View? = null
    private var currentId = -1L
    private var offset = 0f                     // LIST scroll
    private val scroller = OverScroller(ctx)

    private var cardW = 0f
    private var cardH = 0f
    private val peek = dp(72f)
    private val padTop = dp(10f)
    private val side = dp(16f)

    var showing = false; private set

    init {
        setBackgroundColor(Palette.WALLET_BG)
        visibility = GONE
        isClickable = true

        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dpi(22f), dpi(16f), dpi(16f), dpi(8f))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        title.textSize = 28f; title.setTextColor(Palette.WALLET_INK)
        title.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); title.letterSpacing = -0.02f
        subtitle.textSize = 13f; subtitle.setTextColor(Palette.SOFT)
        texts.addView(title); texts.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(2f) })
        header.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(pill("Done", false, small = true) { dismiss() })

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(header)
        col.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(col, LayoutParams(-1, -1))

        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER
        bottom.addView(pill("🕶  Incognito", false) { host.walletNew(true) })
        bottom.addView(View(ctx), LinearLayout.LayoutParams(dpi(10f), 1))
        bottom.addView(pill("＋  New tab", true) { host.walletNew(false) })
        addView(bottom, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dpi(20f) })
    }

    private fun pill(text: String, primary: Boolean, small: Boolean = false, click: () -> Unit) = TextView(context).apply {
        this.text = text; textSize = if (small) 13f else 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setTextColor(if (primary) Palette.ON_ACCENT else Palette.INK)
        background = rounded(if (primary) Palette.ACCENT else Palette.SOLID, dp(23f)).apply { setStroke(1, Palette.BORDER) }
        elevation = dp(if (small) 1f else 4f)
        setPadding(dpi(if (small) 16f else 22f), 0, dpi(if (small) 16f else 22f), 0)
        layoutParams = LinearLayout.LayoutParams(-2, dpi(if (small) 36f else 46f))
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.spring(Spring.SCALE_X, 0.94f); v.spring(Spring.SCALE_Y, 0.94f) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.spring(Spring.SCALE_X, 1f); v.spring(Spring.SCALE_Y, 1f) }
            }
            false
        }
        setOnClickListener { Haptics.tap(it); click() }
    }

    fun setInsets(top: Int, bottomInset: Int) {
        header.setPadding(dpi(22f), dpi(16f) + top, dpi(16f), dpi(8f))
        (bottom.layoutParams as LayoutParams).bottomMargin = dpi(20f) + bottomInset
        bottom.requestLayout()
    }

    private fun updateTitles() {
        val n = cards.size
        title.text = "Tabs"
        subtitle.text = when {
            mode == Mode.FOCUS -> "Tap the card to open · swipe down for all"
            n > 1 -> "$n open tabs · tap to open · hold to reorder"
            n == 1 -> "1 open tab"
            else -> "$n open tabs · hold a card to reorder"
        }
    }

    // ================================================================== geometry

    private fun measureCards() {
        cardW = area.width - side * 2
        cardH = cardW * 0.64f // close to a payment card's proportions
    }

    private fun listY(i: Int) = padTop + i * peek - offset

    private fun maxOffset(): Float {
        val content = padTop + (cards.size - 1) * peek + cardH + dp(110f)
        return max(0f, content - area.height)
    }

    private val focusY get() = padTop + dp(6f)
    private val pileTop get() = focusY + cardH + dp(26f)
    private val pileStep get() = dp(13f)
    private val pileMax = 4

    private class Target(val y: Float, val scale: Float, val alpha: Float, val z: Float)

    private fun target(card: View): Target {
        val i = cards.indexOf(card)
        val f = focused
        if (mode == Mode.LIST || f == null) return Target(listY(i), 1f, 1f, i * 0.2f)
        if (card === f) return Target(focusY, 1f, 1f, 50f)
        // others sink into a pile under the focused card; the front of the pile is the largest
        val others = cards.filter { it !== f }
        val j = others.indexOf(card)
        val visible = min(pileMax, others.size)
        val fromBack = j - (others.size - visible) // <0 = hidden behind the pile
        return if (fromBack < 0) Target(pileTop, 0.86f, 0f, 0f)
        else Target(pileTop + fromBack * pileStep, 0.88f + fromBack * (0.1f / pileMax), 1f, 1f + fromBack * 0.2f)
    }

    /** Move every card to where it belongs. animate=false for scrolling (exact tracking). */
    private fun layoutCards(animate: Boolean, skip: View? = null) {
        for (c in cards) {
            if (c === skip) continue
            val t = target(c)
            c.translationZ = t.z
            if (animate) {
                c.spring(Spring.TY, t.y, 360f, 0.8f)
                c.spring(Spring.SCALE_X, t.scale, 360f, 0.8f); c.spring(Spring.SCALE_Y, t.scale, 360f, 0.8f)
                c.spring(Spring.ALPHA, t.alpha, 400f, 1f)
            } else {
                c.stopSprings()
                c.translationY = t.y; c.scaleX = t.scale; c.scaleY = t.scale; c.alpha = t.alpha
            }
        }
    }

    // ================================================================== show / dismiss / modes

    fun show(list: List<CardInfo>, current: Long) {
        showing = true
        currentId = current
        area.removeAllViews(); cards.clear()
        mode = Mode.LIST; focused = null; offset = 0f
        visibility = VISIBLE; alpha = 1f
        area.post {
            measureCards()
            for (c in list) {
                val v = makeCard(c, c.id == current)
                area.addView(v, LayoutParams(cardW.toInt(), cardH.toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                v.pivotY = 0f
                cards += v
            }
            // scroll so the current tab sits near the bottom, fully visible
            val ci = cards.indexOfFirst { it.tag == current }.coerceAtLeast(0)
            offset = (padTop + ci * peek + cardH + dp(130f) - area.height).coerceIn(0f, maxOffset())
            updateTitles()
            val h = area.height.toFloat()
            cards.forEachIndexed { i, v ->
                val t = target(v)
                v.translationZ = t.z
                v.translationY = h + i * dp(18f); v.rotationX = -20f; v.cameraDistance = dp(2600f)
                val delay = (abs(i - ci)).coerceAtMost(8) * 32L
                main.postDelayed({
                    v.spring(Spring.TY, target(v).y, 240f, 0.78f)
                    v.spring(Spring.ROT_X, 0f, 240f, 0.85f)
                }, delay)
            }
        }
        bottom.alpha = 0f; bottom.translationY = dp(30f)
        bottom.animate().alpha(1f).translationY(0f).setStartDelay(160).setDuration(260).start()
        header.alpha = 0f
        header.animate().alpha(1f).setStartDelay(60).setDuration(220).start()
    }

    /** Back: from a focused card to the deck, otherwise close. */
    fun back() { if (mode == Mode.FOCUS) toList() else dismiss() }

    fun dismiss(then: (() -> Unit)? = null) {
        if (!showing) return
        showing = false
        scroller.forceFinished(true)
        val h = area.height.toFloat()
        cards.forEachIndexed { i, v ->
            v.stopSprings()
            v.animate().translationY(h + dp(40f)).rotationX(-16f).setStartDelay(i.coerceAtMost(8) * 14L).setDuration(250).start()
        }
        bottom.animate().alpha(0f).translationY(dp(30f)).setStartDelay(0).setDuration(140).start()
        header.animate().alpha(0f).setStartDelay(0).setDuration(140).start()
        animate().alpha(0f).setStartDelay(170).setDuration(150).withEndAction {
            visibility = GONE; alpha = 1f
            area.removeAllViews(); cards.clear()
            host.walletDismissed(); then?.invoke()
        }.start()
    }

    private fun focus(card: View) {
        Haptics.tick(card)
        mode = Mode.FOCUS; focused = card
        scroller.forceFinished(true)
        layoutCards(true)
        updateTitles()
    }

    private fun toList() {
        val f = focused
        mode = Mode.LIST; focused = null
        // keep the card that was focused in view
        if (f != null) {
            val i = cards.indexOf(f)
            offset = (padTop + i * peek + cardH + dp(130f) - area.height).coerceIn(0f, maxOffset())
        }
        layoutCards(true)
        updateTitles()
    }

    private fun open(card: View) {
        Haptics.confirm(card)
        card.spring(Spring.SCALE_X, 1.04f, 500f, 0.7f); card.spring(Spring.SCALE_Y, 1.04f, 500f, 0.7f)
        val id = card.tag as Long
        main.postDelayed({ dismiss { host.walletPick(id) } }, 90)
    }

    private fun close(card: View, dir: Int) {
        val id = card.tag as Long
        Haptics.reject(card)
        card.stopSprings()
        card.animate().translationX(dir * width * 1.15f).rotation(dir * 12f).alpha(0f).setDuration(210).withEndAction {
            area.removeView(card)
        }.start()
        cards.remove(card)
        if (focused === card) { focused = null; mode = Mode.LIST }
        offset = offset.coerceIn(0f, maxOffset())
        layoutCards(true)
        host.walletClose(id)
        updateTitles()
        if (cards.isEmpty()) main.postDelayed({ dismiss() }, 220)
    }

    // ================================================================== card design

    private fun makeCard(c: CardInfo, current: Boolean): View {
        val card = FrameLayout(context)
        card.background = GradientDrawable().apply {
            setColor(c.color); cornerRadius = dp(22f); setStroke(1, 0x26FFFFFF)
        }
        card.clipToOutline = true
        card.elevation = dp(6f)
        card.tag = c.id

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(14f), 0, dpi(12f), 0)
        }
        val tile = FrameLayout(context).apply { background = rounded(0xFFFFFFFF.toInt(), dp(11f)) }
        tile.addView(FavView(context, 28f, 8f, 13f).apply { set(c.color, if (c.incognito) "🕶" else c.letter, c.icon) },
            LayoutParams(dpi(28f), dpi(28f), Gravity.CENTER))
        top.addView(tile, LinearLayout.LayoutParams(dpi(38f), dpi(38f)))

        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12f), 0, dpi(8f), 0) }
        texts.addView(TextView(context).apply {
            text = c.title; textSize = 15f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(TextView(context).apply {
            text = buildString { if (current) append("Current · "); if (c.incognito) append("Incognito · "); append(c.host) }
            textSize = 12f; setTextColor(0xD9FFFFFF.toInt()); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(1f) })
        top.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

        if (c.playing) top.addView(TextView(context).apply {
            text = "♪ Playing"; textSize = 11f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(dpi(9f), 0, dpi(9f), 0); background = rounded(0x33000000, dp(12f))
        }, LinearLayout.LayoutParams(-2, dpi(24f)).apply { marginEnd = dpi(8f) })

        val x = TextView(context).apply {
            text = "✕"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 12f
            background = rounded(0x2E000000, dp(16f)); tag = "close"
        }
        top.addView(x, LinearLayout.LayoutParams(dpi(32f), dpi(32f)))
        card.addView(top, LayoutParams(-1, peek.toInt()))

        val prev = FrameLayout(context).apply { background = rounded(0xFFFFFFFF.toInt(), dp(15f)); clipToOutline = true }
        if (c.thumb != null) prev.addView(TopCropImageView(context).apply { setImageBitmap(c.thumb) }, LayoutParams(-1, -1))
        else prev.addView(TextView(context).apply {
            text = if (c.incognito) "🕶" else c.letter; textSize = 54f; gravity = Gravity.CENTER
            setTextColor(c.color); alpha = 0.2f; typeface = Typeface.DEFAULT_BOLD
        }, LayoutParams(-1, -1))
        card.addView(prev, LayoutParams(-1, -1).apply { setMargins(dpi(8f), peek.toInt(), dpi(8f), dpi(8f)) })
        return card
    }

    // ================================================================== touch

    /** All gestures are handled here, so cards never fight a ScrollView. */
    private inner class Area(c: Context) : FrameLayout(c) {
        private var sx = 0f; private var sy = 0f; private var lastY = 0f
        private var hit: View? = null
        private var gesture = 0 // 0 undecided, 1 swipe-close, 2 scroll / pull, 3 reorder
        private var vt: VelocityTracker? = null
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var dragStartY = 0f
        private val hold = Runnable { if (gesture == 0 && mode == Mode.LIST && hit != null) startReorder() }

        init { clipChildren = false }

        override fun onInterceptTouchEvent(e: MotionEvent) = true

        /** Topmost card under the finger (highest Z first). */
        private fun cardAt(x: Float, y: Float): View? =
            cards.sortedByDescending { it.translationZ }.firstOrNull { v ->
                if (v.alpha < 0.5f) return@firstOrNull false
                val l = v.left + v.translationX; val t = v.top + v.translationY
                val visibleH = if (mode == Mode.LIST) {
                    val i = cards.indexOf(v)
                    if (i == cards.size - 1) v.height.toFloat() else peek
                } else v.height.toFloat()
                x >= l && x <= l + v.width && y >= t && y <= t + visibleH * v.scaleY
            }

        private fun hitClose(v: View, rawX: Float, rawY: Float): Boolean {
            val x = v.findViewWithTag<View>("close") ?: return false
            val r = Rect(); x.getGlobalVisibleRect(r); r.inset(-dpi(8f), -dpi(8f))
            return r.contains(rawX.toInt(), rawY.toInt())
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scroller.forceFinished(true)
                    sx = e.x; sy = e.y; lastY = e.y; gesture = 0
                    hit = cardAt(e.x, e.y)
                    vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(e) }
                    hit?.let { if (it !== focused) { it.spring(Spring.SCALE_X, 0.985f); it.spring(Spring.SCALE_Y, 0.985f) } }
                    main.postDelayed(hold, 380)
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    val dx = e.x - sx; val dy = e.y - sy
                    if (gesture == 0 && (abs(dx) > slop || abs(dy) > slop)) {
                        main.removeCallbacks(hold)
                        gesture = if (abs(dx) > abs(dy) && hit != null) 1 else 2
                        settlePress()
                    }
                    when (gesture) {
                        1 -> hit?.let { it.translationX = dx; it.rotation = dx / 26f; it.alpha = 1f - (abs(dx) / (width * 0.9f)).coerceAtMost(0.6f) }
                        2 -> if (mode == Mode.LIST) {
                            // rubber-band past the ends
                            val outside = offset < 0f || offset > maxOffset()
                            offset -= (e.y - lastY) * (if (outside) 0.45f else 1f)
                            layoutCards(false)
                        } else focused?.let { f ->
                            // pull the focused card down to return to the deck
                            if (dy > 0) f.translationY = focusY + dy * 0.5f
                        }
                        3 -> dragReorder(e.y)
                    }
                    lastY = e.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(hold)
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val vx = vt?.xVelocity ?: 0f; val vy = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    val dx = e.x - sx; val dy = e.y - sy
                    val h = hit
                    when (gesture) {
                        1 -> if (h != null) {
                            if (abs(dx) > dp(110f) || abs(vx) > dp(1000f)) close(h, if (dx > 0) 1 else -1)
                            else {
                                h.spring(Spring.TX, 0f, velocity = vx); h.spring(Spring.ROT, 0f)
                                h.spring(Spring.ALPHA, 1f)
                            }
                        }
                        2 -> if (mode == Mode.LIST) {
                            if (offset < 0f || offset > maxOffset()) settleScroll()
                            else fling(-vy)
                        } else {
                            if (dy > dp(70f) || vy > dp(900f)) toList() else layoutCards(true)
                        }
                        3 -> endReorder()
                        else -> {
                            settlePress()
                            if (e.actionMasked == MotionEvent.ACTION_UP) tap(h, e)
                        }
                    }
                    gesture = 0; hit = null
                }
            }
            return true
        }

        private fun settlePress() {
            val h = hit ?: return
            if (gesture == 3) return
            val t = target(h)
            h.spring(Spring.SCALE_X, t.scale); h.spring(Spring.SCALE_Y, t.scale)
        }

        private fun tap(h: View?, e: MotionEvent) {
            if (h == null) { if (mode == Mode.FOCUS) toList(); return }
            if (hitClose(h, e.rawX, e.rawY)) { close(h, 1); return }
            when {
                mode == Mode.LIST -> open(h)
                h === focused -> open(h)
                else -> toList() // tapped the pile
            }
        }

        private fun settleScroll() {
            val target = offset.coerceIn(0f, maxOffset())
            val from = offset
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280; interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { offset = from + (target - from) * (it.animatedValue as Float); layoutCards(false) }
                start()
            }
        }

        private fun fling(v: Float) {
            scroller.fling(0, offset.toInt(), 0, v.toInt(), 0, 0, 0, maxOffset().toInt(), 0, dpi(40f))
            postOnAnimation(object : Runnable {
                override fun run() {
                    if (scroller.computeScrollOffset() && mode == Mode.LIST) {
                        offset = scroller.currY.toFloat(); layoutCards(false); postOnAnimation(this)
                    }
                }
            })
        }

        // ---- hold to reorder ----
        private fun startReorder() {
            val h = hit ?: return
            gesture = 3
            Haptics.long(h)
            dragStartY = h.translationY - sy
            h.translationZ = 80f
            h.spring(Spring.SCALE_X, 1.04f, 500f, 0.7f); h.spring(Spring.SCALE_Y, 1.04f, 500f, 0.7f)
        }

        private fun dragReorder(y: Float) {
            val h = hit ?: return
            // auto-scroll near the edges
            val edge = dp(90f)
            val before = offset
            if (y < edge && offset > 0f) offset = max(0f, offset - dp(9f))
            else if (y > height - edge && offset < maxOffset()) offset = min(maxOffset(), offset + dp(9f))
            val scrolled = offset != before
            h.translationY = dragStartY + y
            val i = cards.indexOf(h)
            val slot = ((h.translationY - padTop + offset) / peek).roundToInt().coerceIn(0, cards.size - 1)
            if (slot != i) {
                cards.removeAt(i); cards.add(slot, h)
                Haptics.tick(h)
                layoutCards(true, skip = h)
            } else if (scrolled) layoutCards(false, skip = h)
            h.translationZ = 80f
        }

        private fun endReorder() {
            val h = hit ?: return
            val t = target(h)
            h.spring(Spring.TY, t.y, 420f, 0.74f)
            h.spring(Spring.SCALE_X, 1f); h.spring(Spring.SCALE_Y, 1f)
            h.translationZ = t.z
            Haptics.confirm(h)
            host.walletReorder(cards.map { it.tag as Long })
        }
    }
}

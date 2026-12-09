package app.ember.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/** Island looks, chosen in Settings → Appearance. */
enum class IslandStyle(val label: String) { ONEUI("One UI · black pill"), SYSTEM("Follow system"), WHITE("Minimal white"), MIDNIGHT("Midnight"), WARM("Warm ember") }

/** Accent colours offered in Settings. */
val ACCENTS = listOf(
    "Graphite" to 0xFF2C2C2E.toInt(), "Ember" to 0xFFF08A4B.toInt(), "Ocean" to 0xFF0A84FF.toInt(),
    "Mint" to 0xFF30B158.toInt(), "Violet" to 0xFF8E6CEF.toInt(), "Rose" to 0xFFFF375F.toInt(),
)

/**
 * Colours for all of Ember's own UI. Loaded from Prefs by [load]; the browser recreates itself
 * when [version] changes so every view picks the new colours up.
 */
object Palette {
    var SOLID = 0; private set          // island / bubble background
    var SOLID_INCOG = 0xFF2A2140.toInt(); private set
    var SOLID_BIG = 0; private set      // island background while expanded
    var BORDER = 0; private set         // hairline around the island (white theme)
    var RAISED = 0; private set         // buttons / fields inside the island
    var INK = 0; private set            // main text on the island
    var SOFT = 0; private set           // secondary text
    var ACCENT = 0; private set
    var ON_ACCENT = 0; private set      // text on accent buttons
    var WALLET_BG = 0; private set
    var WALLET_INK = 0; private set
    var BRACKET = 0; private set
    var light = true; private set       // island is light (dark text)
    var version = 0; private set

    private var key = ""

    fun load(style: IslandStyle, accent: Int, systemNight: Boolean) {
        val k = "$style/$accent/$systemNight"
        if (k == key) return
        key = k
        val s = if (style == IslandStyle.SYSTEM) (if (systemNight) IslandStyle.MIDNIGHT else IslandStyle.WHITE) else style
        when (s) {
            IslandStyle.ONEUI -> {
                // One UI 9.5 live notification pill: pure black, hairline edge, white text; light wallet.
                SOLID = 0xFF000000.toInt(); BORDER = 0x24FFFFFF; RAISED = 0x1FFFFFFF
                INK = 0xFFFFFFFF.toInt(); SOFT = 0xFFA1A1A6.toInt()
                WALLET_BG = 0xFFF2F2F4.toInt(); WALLET_INK = 0xFF1C1C1E.toInt(); BRACKET = 0x8C8E8E93.toInt(); light = false
            }
            IslandStyle.WHITE -> {
                SOLID = 0xFFFFFFFF.toInt(); BORDER = 0x14000000; RAISED = 0x0D000000
                INK = 0xFF1C1C1E.toInt(); SOFT = 0xFF8E8E93.toInt()
                WALLET_BG = 0xFFF2F2F4.toInt(); WALLET_INK = 0xFF1C1C1E.toInt(); BRACKET = 0x59000000; light = true
            }
            IslandStyle.MIDNIGHT -> {
                SOLID = 0xFF1C1C1E.toInt(); BORDER = 0x1AFFFFFF; RAISED = 0x17FFFFFF
                INK = 0xFFF5F5F7.toInt(); SOFT = 0xFF98989F.toInt()
                WALLET_BG = 0xFF0E0E10.toInt(); WALLET_INK = 0xFFF5F5F7.toInt(); BRACKET = 0x70FFFFFF; light = false
            }
            else -> {
                SOLID = 0xFF1F1814.toInt(); BORDER = 0x14FFFFFF; RAISED = 0x17FFFFFF
                INK = 0xFFFFF6EC.toInt(); SOFT = 0xFFB5A79B.toInt()
                WALLET_BG = 0xFF16110E.toInt(); WALLET_INK = 0xFFFFF6EC.toInt(); BRACKET = 0x70FFF6EC; light = false
            }
        }
        SOLID_BIG = if (s == IslandStyle.ONEUI) 0xFF1C1C1E.toInt() else SOLID
        ACCENT = accent
        ON_ACCENT = if (usable(accent)) 0xFFFFFFFF.toInt() else 0xFF1C1C1E.toInt()
        version++
    }

    private val warm = intArrayOf(
        0xFFE07A3F.toInt(), 0xFFD93025.toInt(), 0xFF5B6B85.toInt(), 0xFFE8590C.toInt(),
        0xFF2D333B.toInt(), 0xFF2E7D5B.toInt(), 0xFF7B4FA0.toInt(), 0xFFB5651D.toInt(), 0xFF1F6FB2.toInt(),
    )

    /** Stable color per site when the page doesn't declare a usable theme-color. */
    fun forHost(host: String?): Int = if (host.isNullOrEmpty()) 0xFF8E8E93.toInt() else warm[Math.floorMod(host.hashCode(), warm.size)]

    /** White text must stay readable on cards and icons. */
    fun usable(c: Int): Boolean {
        val l = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255
        return l < 0.72
    }
}

fun Context.dp(v: Float) = v * resources.displayMetrics.density
fun View.dp(v: Float) = context.dp(v)
fun View.dpi(v: Float) = context.dp(v).toInt()

fun rounded(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

/** Site icon: favicon if we have one, else the first letter on the site color. */
class FavView(ctx: Context, sizeDp: Float, radiusDp: Float, textSp: Float, widthDp: Float = sizeDp) : FrameLayout(ctx) {
    private val letter = TextView(ctx).apply {
        gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = textSp; typeface = Typeface.DEFAULT_BOLD
    }
    private val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    /** Full-bleed picture (album-art style): the page's own image, or a soft wash made from the icon. */
    private val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = GONE }
    private var lastIcon: Bitmap? = null
    private val bg = rounded(Palette.ACCENT, ctx.dp(radiusDp))

    init {
        background = bg
        clipToOutline = true
        addView(art, LayoutParams(-1, -1))
        addView(letter, LayoutParams(-1, -1))
        // icon stays square and centred, so a wide tile (One UI style) doesn't stretch it
        val icon = ctx.dp(sizeDp * 0.62f).toInt()
        addView(img, LayoutParams(icon, icon, Gravity.CENTER))
        layoutParams = LayoutParams(ctx.dp(widthDp).toInt(), ctx.dp(sizeDp).toInt())
    }

    /** The icon's background colour if its edges are one solid colour, else null. */
    private fun edgeColor(b: Bitmap): Int? = runCatching {
        val w = b.width; val h = b.height
        val pts = listOf(w / 2 to h / 12, w / 2 to h - 1 - h / 12, w / 12 to h / 2, w - 1 - w / 12 to h / 2)
        val px = pts.map { (x, y) -> b.getPixel(x, y) }
        val first = px[0]
        fun close(a: Int, c: Int) = Math.abs(Color.red(a) - Color.red(c)) + Math.abs(Color.green(a) - Color.green(c)) + Math.abs(Color.blue(a) - Color.blue(c)) < 40
        if (px.all { Color.alpha(it) > 230 && close(it, first) }) first or 0xFF000000.toInt() else null
    }.getOrNull()

    fun set(color: Int, text: String, icon: Bitmap?) {
        // An icon with its own solid background (e.g. Wikipedia's white square) gets a tile of that
        // colour, so the icon melts into the tile instead of sitting in it as a box.
        bg.setColor(icon?.let { edgeColor(it) } ?: color)
        letter.text = text
        img.setImageBitmap(icon)
        img.visibility = if (icon != null) VISIBLE else GONE
        letter.visibility = if (icon != null) GONE else VISIBLE
        lastIcon = icon
        art.visibility = GONE
    }

    /**
     * Fill the tile like One UI's album art: the picture covers the whole tile. Without one the tile
     * stays a clean solid colour with the icon in the middle (like One UI's Torch tile).
     */
    fun setArt(picture: Bitmap?) {
        when {
            picture != null -> {
                art.scaleType = ImageView.ScaleType.CENTER_CROP
                art.setImageBitmap(picture); art.visibility = VISIBLE
                img.visibility = GONE; letter.visibility = GONE
            }
            else -> art.visibility = GONE
        }
        if (picture != null) art.alpha = 1f
    }
}

/** Circular progress ring with a centre glyph. */
class RingView(ctx: Context) : View(ctx) {
    var progress = 0f; set(v) { field = v; invalidate() }
    var glyph = "⬇"; set(v) { field = v; invalidate() }
    var color = Palette.ACCENT; set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.INK; textAlign = Paint.Align.CENTER }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = dp(3.5f)
        track.strokeWidth = s; arc.strokeWidth = s; arc.color = color
        track.color = Palette.RAISED or 0x10000000; text.color = Palette.INK
        r.set(s, s, width - s, height - s)
        c.drawOval(r, track)
        c.drawArc(r, -90f, 360f * progress.coerceIn(0f, 1f), false, arc)
        text.textSize = height * 0.38f
        c.drawText(glyph, width / 2f, height / 2f - (text.descent() + text.ascent()) / 2, text)
    }
}

/**
 * One of the "( )" hints either side of the island, as in ColorOS: a thin, shallow arc in a
 * soft translucent tone that fades out at both ends. Turns the site colour while swiping.
 */
class BracketView(ctx: Context, private val left: Boolean) : View(ctx) {
    var hot = false; set(v) { if (field != v) { field = v; invalidate() } }
    var hotColor = Palette.ACCENT
    /** Colour of the tab this bracket leads to (null = plain grey). */
    var tint: Int? = null; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = dp(3.2f)
        p.strokeWidth = s
        // the neighbour tab's colour, lifted toward white so even dark sites stay visible
        val base = tint?.let {
            val r = (Color.red(it) + (255 - Color.red(it)) * 0.45f).toInt()
            val g = (Color.green(it) + (255 - Color.green(it)) * 0.45f).toInt()
            val b = (Color.blue(it) + (255 - Color.blue(it)) * 0.45f).toInt()
            Color.argb(0xD0, r, g, b)
        } ?: Palette.BRACKET
        p.color = if (hot) hotColor else base
        // a short slice of a tall ellipse, hugging the pill like One UI's activity hint
        val inset = s / 2 + dp(1f)
        if (left) { r.set(inset, inset, w * 5f, h - inset); c.drawArc(r, 156f, 48f, false, p) }
        else { r.set(-w * 4f, inset, w - inset, h - inset); c.drawArc(r, -24f, 48f, false, p) }
    }
}

/** Shows the top of a page screenshot, scaled to the card width. */
@SuppressLint("AppCompatCustomView")
class TopCropImageView(ctx: Context) : ImageView(ctx) {
    init { scaleType = ScaleType.MATRIX }

    override fun setFrame(l: Int, t: Int, r: Int, b: Int): Boolean {
        val changed = super.setFrame(l, t, r, b)
        drawable?.let { d ->
            if (d.intrinsicWidth > 0) {
                val s = (r - l).toFloat() / d.intrinsicWidth
                imageMatrix = Matrix().apply { setScale(s, s) }
            }
        }
        return changed
    }
}


/** A pill that fills from the left with [color]; [animateTo] glides to the new value. */
class FillView(ctx: Context) : View(ctx) {
    var p = 0f; set(v) { field = v; invalidate() }
    var color = Palette.ACCENT; set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rr = RectF()
    private var anim: android.animation.ValueAnimator? = null

    fun animateTo(target: Float) {
        if (kotlin.math.abs(target - p) < 0.002f) return
        anim?.cancel()
        anim = android.animation.ValueAnimator.ofFloat(p, target).apply {
            duration = 260; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { p = it.animatedValue as Float }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        if (p <= 0f) return
        paint.color = color
        rr.set(0f, 0f, (width * p).coerceAtLeast(h), h)
        c.drawRoundRect(rr, h / 2, h / 2, paint)
    }
}

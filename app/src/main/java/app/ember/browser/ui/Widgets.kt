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
enum class IslandStyle(val label: String) { SYSTEM("Follow system"), WHITE("Minimal white"), MIDNIGHT("Midnight"), WARM("Warm ember") }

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
class FavView(ctx: Context, sizeDp: Float, radiusDp: Float, textSp: Float) : FrameLayout(ctx) {
    private val letter = TextView(ctx).apply {
        gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = textSp; typeface = Typeface.DEFAULT_BOLD
    }
    private val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val bg = rounded(Palette.ACCENT, ctx.dp(radiusDp))

    init {
        background = bg
        clipToOutline = true
        addView(letter, LayoutParams(-1, -1))
        val pad = ctx.dp(sizeDp * 0.16f).toInt()
        addView(img, LayoutParams(-1, -1).apply { setMargins(pad, pad, pad, pad) })
        layoutParams = LayoutParams(ctx.dp(sizeDp).toInt(), ctx.dp(sizeDp).toInt())
    }

    fun set(color: Int, text: String, icon: Bitmap?) {
        bg.setColor(color)
        letter.text = text
        img.setImageBitmap(icon)
        img.visibility = if (icon != null) VISIBLE else GONE
        letter.visibility = if (icon != null) GONE else VISIBLE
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
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = dp(1.7f)
        p.strokeWidth = s
        val col = if (hot) hotColor else Palette.BRACKET
        // fade toward both tips
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h,
            intArrayOf(col and 0x00FFFFFF, col, col, col and 0x00FFFFFF), floatArrayOf(0f, 0.3f, 0.7f, 1f),
            android.graphics.Shader.TileMode.CLAMP)
        // shallow curve: a slice of a wide ellipse
        if (left) { r.set(s, 0f, w * 3.2f, h); c.drawArc(r, 140f, 80f, false, p) }
        else { r.set(-w * 2.2f, 0f, w - s, h); c.drawArc(r, -40f, 80f, false, p) }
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

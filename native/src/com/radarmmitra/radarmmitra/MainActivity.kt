package com.radarmmitra.radarmmitra

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult as BleResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.*

// RadarMitra native (Kotlin, manual aapt2+kotlinc+d8 toolchain like FormMitra/GhostMesh).
// Wi-Fi + Bluetooth LE scan, RSSI distance estimate, compass-tagged direction estimate.

object C {
    val BG = Color.parseColor("#05090D")
    val PANEL = Color.parseColor("#0B141C")
    val PANEL2 = Color.parseColor("#0E1B26")
    val LINE = Color.parseColor("#1C2E3D")
    val TEXT = Color.parseColor("#E8F4F2")
    val MUTED = Color.parseColor("#8FA6B3")
    val GREEN = Color.parseColor("#2EE6A8")
    val CYAN = Color.parseColor("#38D6F5")
    val AMBER = Color.parseColor("#FFC24B")
    val RED = Color.parseColor("#FF5D6C")
    val DISC = Color.parseColor("#07111A")
}

fun withAlpha(color: Int, alpha: Float): Int =
    Color.argb((alpha * 255).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

object RadarMath {
    fun angDiff(a: Double, b: Double): Double {
        var d = abs(a - b) % 360; if (d > 180) d = 360 - d; return d
    }

    fun freqToChannel(f: Int) = when {
        f in 2412..2472 -> (f - 2412) / 5 + 1
        f == 2484 -> 14
        f in 5000..5900 -> (f - 5000) / 5
        f in 5955..7115 -> (f - 5950) / 5
        else -> 0
    }

    /** Log-distance path-loss estimate, metres. */
    fun distance(kind: String, freq: Int, rssi: Int, txPower: Int?): Double {
        val tx = txPower?.toDouble() ?: when {
            kind == "ble" -> -59.0
            freq > 4900 -> -45.0
            else -> -40.0
        }
        val n = if (kind == "ble") 2.2 else 2.7
        return 10.0.pow((tx - rssi) / (10 * n)).coerceIn(0.3, 120.0)
    }

    /** Bearing from heading-tagged RSSI samples: circular weighted mean of strongest headings. */
    fun bearing(samples: List<DoubleArray>): Pair<Double?, Double> {
        if (samples.size < 6) return null to 0.0
        val maxR = samples.maxOf { it[1] }; val minR = samples.minOf { it[1] }
        if (maxR - minR < 4) return null to 0.0
        var sx = 0.0; var sy = 0.0; var sw = 0.0
        for (s in samples) {
            val w = (s[1] - minR + 1).pow(2)
            sx += w * cos(Math.toRadians(s[0])); sy += w * sin(Math.toRadians(s[0])); sw += w
        }
        val r = sqrt(sx * sx + sy * sy) / sw
        if (r < 0.25) return null to r
        var deg = Math.toDegrees(atan2(sy, sx)); if (deg < 0) deg += 360
        val coverage = samples.map { (it[0] / 30).toInt() }.distinct().size / 12.0
        return deg to (r * coverage).coerceIn(0.0, 1.0)
    }

    fun distLabel(d: Double) = if (d < 10) String.format("%.1f m", d) else "${d.roundToInt()} m"

    fun dirLabel(bearing: Double?): String {
        if (bearing == null) return "Direction not yet available"
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return "${dirs[(((bearing + 22.5) % 360) / 45).toInt()]} ${bearing.roundToInt()}°"
    }

    /** Log scale: 0.3 m at centre, 60 m at edge. Returns 0..1. */
    fun rangeT(dist: Double): Double =
        (ln(dist.coerceIn(0.3, 60.0) / 0.3) / ln(200.0)).coerceIn(0.0, 1.0)
}

class Dev(
    val id: String, val kind: String, var name: String, var rssi: Int,
    var freq: Int = 0, var txPower: Int? = null, var lastSeen: Long = 0,
    var extra: String = ""
) {
    val samples = mutableListOf<DoubleArray>()
    var distance = 0.0
    var bearing: Double? = null
    var confidence = 0.0
    var dispDist = 0.0
    var dispBearing = 0.0
    val isWifi get() = kind == "wifi"
    val color get() = if (isWifi) C.CYAN else C.GREEN
}

/** Icons: Lucide set downloaded from Iconify (api.iconify.design), vector drawables in res/drawable. */
class IconView(ctx: Context, kindIn: String, tintIn: Int) : ImageView(ctx) {
    var kind: String = kindIn
        set(v) { field = v; applyIcon() }
    var tint: Int = tintIn
        set(v) { field = v; setColorFilter(v) }
    init { scaleType = ScaleType.FIT_CENTER; applyIcon(); setColorFilter(tintIn) }
    private fun applyIcon() {
        setImageResource(when (kind) {
            "wifi" -> R.drawable.ic_wifi
            "ble" -> R.drawable.ic_ble
            "radar" -> R.drawable.ic_radar
            "compass" -> R.drawable.ic_compass
            "reset" -> R.drawable.ic_reset
            "north" -> R.drawable.ic_north
            "nav" -> R.drawable.ic_nav
            "crosshair" -> R.drawable.ic_crosshair
            "pin" -> R.drawable.ic_pin
            "bell" -> R.drawable.ic_bell
            "shield" -> R.drawable.ic_shield
            "chevron" -> R.drawable.ic_chevron
            "locate" -> R.drawable.ic_locate
            "tower" -> R.drawable.ic_tower
            else -> R.drawable.ic_off
        })
    }
}

/** 4-bar signal strength indicator. */
class SignalBarsView(ctx: Context) : View(ctx) {
    var frac = 0f
    var barColor = C.GREEN
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val dens = resources.displayMetrics.density
        // Bars fill the view exactly: 4 bars x 4dp + 3 gaps x 3dp = 25dp wide,
        // tallest bar = full height, all share one baseline at the bottom edge
        // so the icon lines up with the dBm text baseline beside it.
        val bw = 4f * dens; val gap = 3f * dens
        val totalW = bw * 4 + gap * 3
        val startX = (width - totalW) / 2f
        val lit = (frac * 4).roundToInt().coerceIn(if (frac > 0f) 1 else 0, 4)
        for (i in 0..3) {
            val bh = height * (0.34f + i * 0.22f)
            p.color = if (i < lit) barColor else C.LINE
            val x = startX + i * (bw + gap)
            canvas.drawRoundRect(RectF(x, height - bh, x + bw, height.toFloat()), bw / 2, bw / 2, p)
        }
    }
}

/** Signal strength bar. */
class BarView(ctx: Context) : View(ctx) {
    var frac = 0f
    var barColor = C.GREEN
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.LINE }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, bg)
        fg.color = barColor
        if (frac > 0.01f)
            canvas.drawRoundRect(RectF(0f, 0f, width * frac, height.toFloat()), r, r, fg)
    }
}

class RadarView(ctx: Context) : View(ctx) {
    var devices: List<Dev> = emptyList()
    var heading = 0.0
    var northUp = false
    var selectedId: String? = null
    var sweepDeg = 0.0
    var onBlipTap: ((Dev) -> Unit)? = null

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f; color = C.LINE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT; textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.LEFT
    }
    private val wedge = android.graphics.Path()

    private fun density() = resources.displayMetrics.density
    // Disc radius leaves room outside for the tick bezel + cardinal letters.
    private fun discRadius() = min(width, height) / 2f - 34f * density()

    private fun blipPos(d: Dev, cx: Float, cy: Float, radius: Float): Pair<Float, Float> {
        // Provisional position before direction locks: spread by id hash at estimated
        // distance, so the radar always shows every device that exists.
        val provisional = ((d.id.hashCode() % 360) + 360) % 360.0
        val bearing = if (d.bearing == null) provisional else d.dispBearing
        val rel = if (northUp) bearing else bearing - heading
        val ang = Math.toRadians(rel - 90)
        val r = 16f * density() + RadarMath.rangeT(d.dispDist) * (radius - 16f * density())
        return (cx + cos(ang) * r).toFloat() to (cy + sin(ang) * r).toFloat()
    }

    /**
     * Decluttered blip layout: true positions first, then gentle repulsion so
     * markers never stack (common for far devices clamped at the rim).
     * Deterministic per frame; selected blip stays anchored.
     */
    private fun layoutBlips(cx: Float, cy: Float, radius: Float): Map<String, Pair<Float, Float>> {
        val dens = density()
        val pos = LinkedHashMap<String, FloatArray>()
        for (d in devices) {
            val p = blipPos(d, cx, cy, radius)
            pos[d.id] = floatArrayOf(p.first, p.second)
        }
        val minGap = 27f * dens
        val maxR = radius - 13f * dens
        repeat(28) {
            var moved = false
            val ids = pos.keys.toList()
            for (i in ids.indices) for (j in i + 1 until ids.size) {
                val a = pos[ids[i]]!!; val b = pos[ids[j]]!!
                var dx = b[0] - a[0]; var dy = b[1] - a[1]
                var dist = hypot(dx, dy)
                if (dist < 0.01f) { dx = (i - j).toFloat(); dy = 1f; dist = hypot(dx, dy) }
                if (dist < minGap) {
                    val push = (minGap - dist) / 2f
                    val ux = dx / dist; val uy = dy / dist
                    if (ids[i] != selectedId) { a[0] -= ux * push; a[1] -= uy * push }
                    if (ids[j] != selectedId) { b[0] += ux * push; b[1] += uy * push }
                    moved = true
                }
            }
            for ((_, a) in pos) {
                val dx = a[0] - cx; val dy = a[1] - cy
                val r = hypot(dx, dy)
                if (r > maxR && r > 0.01f) { a[0] = cx + dx / r * maxR; a[1] = cy + dy / r * maxR }
                val r2 = hypot(a[0] - cx, a[1] - cy)
                if (r2 < 20f * dens && r2 > 0.01f) {
                    a[0] = cx + (a[0] - cx) / r2 * 20f * dens
                    a[1] = cy + (a[1] - cy) / r2 * 20f * dens
                }
            }
            if (!moved) return@repeat
        }
        return pos.mapValues { it.value[0] to it.value[1] }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) {
            val cx = width / 2f; val cy = height / 2f
            val radius = discRadius()
            val layout = layoutBlips(cx, cy, radius)
            var best: Dev? = null; var bestD = 36f * density()
            for (d in devices) {
                val p = layout[d.id] ?: continue
                val dist = hypot(p.first - e.x, p.second - e.y)
                if (dist < bestD) { bestD = dist; best = d }
            }
            if (best != null) { onBlipTap?.invoke(best); return true }
        }
        return super.onTouchEvent(e)
    }

    /** Centred text: x,y is the exact centre of the glyphs. */
    private fun drawCentred(canvas: Canvas, s: String, x: Float, y: Float,
                            sizeSp: Float, color: Int, bold: Boolean = false) {
        text.textSize = sizeSp * resources.displayMetrics.scaledDensity
        text.color = color
        text.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val fm = text.fontMetrics
        canvas.drawText(s, x, y - (fm.ascent + fm.descent) / 2f, text)
    }

    private fun drawNamePill(canvas: Canvas, name: String, bx: Float, by: Float, dens: Float) {
        labelPaint.textSize = 10.5f * resources.displayMetrics.scaledDensity
        val tw = labelPaint.measureText(name)
        val padH = 7f * dens; val h = 19f * dens
        var x = bx + 12f * dens
        if (x + tw + padH * 2 > width - 4f * dens) x = bx - 12f * dens - tw - padH * 2
        x = x.coerceAtLeast(4f * dens)
        val y = (by - h - 8f * dens).coerceAtLeast(4f * dens)
        fill.color = withAlpha(C.PANEL2, 0.92f)
        canvas.drawRoundRect(RectF(x, y, x + tw + padH * 2, y + h), h / 2, h / 2, fill)
        ring.color = C.LINE; ring.strokeWidth = 1f * dens
        canvas.drawRoundRect(RectF(x, y, x + tw + padH * 2, y + h), h / 2, h / 2, ring)
        ring.color = C.LINE
        labelPaint.color = C.TEXT
        val fm = labelPaint.fontMetrics
        canvas.drawText(name, x + padH, y + h / 2 - (fm.ascent + fm.descent) / 2f, labelPaint)
    }

    override fun onDraw(canvas: Canvas) {
        val dens = density()
        val cx = width / 2f; val cy = height / 2f
        val radius = discRadius()
        val rot = if (northUp) 0.0 else -heading
        val now = System.currentTimeMillis()

        // --- outer bezel band + soft shadow ---
        fill.color = withAlpha(Color.BLACK, 0.45f)
        canvas.drawCircle(cx, cy + 3f * dens, radius + 15f * dens, fill)
        fill.shader = android.graphics.RadialGradient(
            cx, cy, radius + 15f * dens,
            intArrayOf(Color.parseColor("#122636"), Color.parseColor("#0A1723"),
                Color.parseColor("#060F18")),
            floatArrayOf(0.78f, 0.93f, 1f), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius + 15f * dens, fill)
        fill.shader = null
        ring.color = withAlpha(C.CYAN, 0.18f); ring.strokeWidth = 1f * dens
        canvas.drawCircle(cx, cy, radius + 15f * dens, ring)
        ring.color = C.LINE

        // --- disc with radial depth ---
        fill.shader = android.graphics.RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.parseColor("#0D2030"), C.DISC, Color.parseColor("#030A11")),
            floatArrayOf(0f, 0.58f, 1f), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, fill)
        fill.shader = null
        // alternating range bands for depth (very subtle)
        val bandDists = listOf(60.0, 20.0, 6.0, 2.0)
        for ((idx, dist) in bandDists.withIndex()) {
            if (idx % 2 == 1) continue
            val rr = 16f * dens + RadarMath.rangeT(dist).toFloat() * (radius - 16f * dens)
            fill.color = withAlpha(C.CYAN, 0.022f)
            canvas.drawCircle(cx, cy, rr, fill)
        }

        // --- range rings at true log-scale distances, labels on the top axis ---
        val ringDists = listOf(2.0 to "2 m", 6.0 to "6 m", 20.0 to "20 m", 60.0 to "60 m")
        // spokes first (under rings): cardinals stronger, diagonals faint
        for (deg in 0 until 360 step 15) {
            val a = Math.toRadians(deg + rot - 90)
            val cardinal = deg % 90 == 0
            line.color = withAlpha(C.LINE,
                if (cardinal) 0.8f else if (deg % 45 == 0) 0.34f else 0.14f)
            line.strokeWidth = 1f * dens
            canvas.drawLine(cx, cy, cx + (cos(a) * radius).toFloat(),
                cy + (sin(a) * radius).toFloat(), line)
        }
        for ((dist, _) in ringDists) {
            val rr = 16f * dens + RadarMath.rangeT(dist).toFloat() * (radius - 16f * dens)
            ring.color = withAlpha(C.LINE, if (dist == 60.0) 0f else 0.9f)
            ring.strokeWidth = 1f * dens
            if (dist != 60.0) canvas.drawCircle(cx, cy, rr, ring)
        }
        ring.color = C.LINE

        // --- sweep: filled fading wedge + bright leading edge ---
        val sweepRad = Math.toRadians(sweepDeg - 90)
        val trail = Math.toRadians(68.0)
        val steps = 40
        for (i in 0 until steps) {
            val a1 = sweepRad - trail * i / steps
            val a2 = sweepRad - trail * (i + 1) / steps
            val alpha = 0.15f * (1f - i.toFloat() / steps).pow(1.9f)
            fill.color = withAlpha(C.GREEN, alpha)
            wedge.reset()
            wedge.moveTo(cx, cy)
            wedge.lineTo(cx + (cos(a1) * radius).toFloat(), cy + (sin(a1) * radius).toFloat())
            wedge.arcTo(RectF(cx - radius, cy - radius, cx + radius, cy + radius),
                Math.toDegrees(a1).toFloat(), Math.toDegrees(a2 - a1).toFloat())
            wedge.close()
            canvas.drawPath(wedge, fill)
        }
        // leading edge with soft glow
        for ((wDp, a) in listOf(5f to 0.10f, 2.6f to 0.28f, 1.5f to 0.95f)) {
            line.color = withAlpha(C.GREEN, a); line.strokeWidth = wDp * dens
            canvas.drawLine(cx, cy, cx + (cos(sweepRad) * radius).toFloat(),
                cy + (sin(sweepRad) * radius).toFloat(), line)
        }
        fill.color = withAlpha(C.GREEN, 0.22f)
        canvas.drawCircle(cx + (cos(sweepRad) * radius).toFloat(),
            cy + (sin(sweepRad) * radius).toFloat(), 6f * dens, fill)
        fill.color = C.GREEN
        canvas.drawCircle(cx + (cos(sweepRad) * radius).toFloat(),
            cy + (sin(sweepRad) * radius).toFloat(), 2.2f * dens, fill)

        // --- bezel: double ring + degree ticks outside the disc ---
        ring.color = withAlpha(C.CYAN, 0.55f); ring.strokeWidth = 1.4f * dens
        canvas.drawCircle(cx, cy, radius, ring)
        ring.color = withAlpha(C.LINE, 0.9f); ring.strokeWidth = 1f * dens
        canvas.drawCircle(cx, cy, radius + 11f * dens, ring)
        for (deg in 0 until 360 step 5) {
            val a = Math.toRadians(deg + rot - 90)
            val major = deg % 30 == 0
            val cardinal = deg % 90 == 0
            val r1 = radius + (if (major) 2f else 5.5f) * dens
            val r2 = radius + 11f * dens
            line.color = when {
                cardinal -> C.CYAN
                major -> withAlpha(C.MUTED, 0.75f)
                else -> withAlpha(C.LINE, 0.9f)
            }
            line.strokeWidth = (if (cardinal) 2f else 1f) * dens
            canvas.drawLine(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat(),
                cx + (cos(a) * r2).toFloat(), cy + (sin(a) * r2).toFloat(), line)
        }

        // --- cardinal letters outside bezel, exactly centred on their axis ---
        val cards = arrayOf("N", "E", "S", "W")
        for (i in 0..3) {
            val a = Math.toRadians(i * 90 + rot - 90)
            val px = cx + (cos(a) * (radius + 23f * dens)).toFloat()
            val py = cy + (sin(a) * (radius + 23f * dens)).toFloat()
            fill.color = if (i == 0) withAlpha(C.RED, 0.18f)
                else withAlpha(Color.parseColor("#0E1B26"), 0.92f)
            canvas.drawCircle(px, py, 10.5f * dens, fill)
            ring.color = if (i == 0) withAlpha(C.RED, 0.45f) else withAlpha(C.LINE, 0.9f)
            ring.strokeWidth = 1f * dens
            canvas.drawCircle(px, py, 10.5f * dens, ring)
            ring.color = C.LINE
            drawCentred(canvas, cards[i], px, py, 11.5f,
                if (i == 0) C.RED else C.TEXT, bold = true)
        }

        // --- ring distance labels: pill on top axis, clear of the spoke ---
        for ((dist, label) in ringDists) {
            val rr = 16f * dens + RadarMath.rangeT(dist).toFloat() * (radius - 16f * dens)
            val ly = cy - rr
            text.textSize = 9f * resources.displayMetrics.scaledDensity
            text.typeface = Typeface.DEFAULT_BOLD
            val tw = text.measureText(label)
            val lx = cx + 5f * dens
            fill.color = withAlpha(Color.parseColor("#040B12"), 0.78f)
            canvas.drawRoundRect(
                RectF(lx - 3f * dens, ly - 7.5f * dens, lx + tw + 3f * dens, ly + 7.5f * dens),
                7.5f * dens, 7.5f * dens, fill)
            ring.color = withAlpha(C.LINE, 0.65f); ring.strokeWidth = 0.8f * dens
            canvas.drawRoundRect(
                RectF(lx - 3f * dens, ly - 7.5f * dens, lx + tw + 3f * dens, ly + 7.5f * dens),
                7.5f * dens, 7.5f * dens, ring)
            ring.color = C.LINE
            labelPaint.textSize = 9f * resources.displayMetrics.scaledDensity
            labelPaint.color = C.MUTED
            val fm = labelPaint.fontMetrics
            canvas.drawText(label, lx, ly - (fm.ascent + fm.descent) / 2f, labelPaint)
        }

        // --- forward marker (heading-up) / heading needle (north-up) ---
        if (!northUp) {
            val ty = cy - radius - 11f * dens
            wedge.reset()
            wedge.moveTo(cx, ty + 7f * dens)
            wedge.lineTo(cx - 5.5f * dens, ty - 3f * dens)
            wedge.lineTo(cx + 5.5f * dens, ty - 3f * dens)
            wedge.close()
            fill.color = C.GREEN
            canvas.drawPath(wedge, fill)
        } else {
            val a = Math.toRadians(heading - 90)
            val tipX = cx + (cos(a) * 30f * dens).toFloat()
            val tipY = cy + (sin(a) * 30f * dens).toFloat()
            line.color = C.AMBER; line.strokeWidth = 2.4f * dens
            canvas.drawLine(cx, cy, tipX, tipY, line)
            val back = a + Math.PI
            wedge.reset()
            wedge.moveTo(tipX, tipY)
            wedge.lineTo(tipX + (cos(back + 0.42) * 9f * dens).toFloat(),
                tipY + (sin(back + 0.42) * 9f * dens).toFloat())
            wedge.lineTo(tipX + (cos(back - 0.42) * 9f * dens).toFloat(),
                tipY + (sin(back - 0.42) * 9f * dens).toFloat())
            wedge.close()
            fill.color = C.AMBER
            canvas.drawPath(wedge, fill)
        }

        // --- blips (decluttered layout, no stacking) ---
        val layout = layoutBlips(cx, cy, radius)
        for (d in devices) {
            val p = layout[d.id] ?: blipPos(d, cx, cy, radius)
            val fresh = now - d.lastSeen < 12000
            val sel = d.id == selectedId
            if (d.bearing == null) {
                // provisional: rotating dashed ring + centred "?" at estimated distance
                val pulse = 0.5f + 0.5f * sin(now / 280.0).toFloat()
                fill.color = withAlpha(C.AMBER, if (fresh) 0.14f + 0.08f * pulse else 0.07f)
                canvas.drawCircle(p.first, p.second, (11f + 2.5f * pulse) * dens, fill)
                ring.color = withAlpha(C.AMBER, if (fresh) 0.65f + 0.35f * pulse else 0.35f)
                ring.strokeWidth = 1.6f * dens
                ring.pathEffect = android.graphics.DashPathEffect(
                    floatArrayOf(4.5f * dens, 3.5f * dens), -(now % 4000) / 4000f * 8f * dens)
                canvas.drawCircle(p.first, p.second, 9.5f * dens, ring)
                ring.pathEffect = null; ring.color = C.LINE
                drawCentred(canvas, "?", p.first, p.second, 10.5f, C.AMBER, bold = true)
                if (sel) drawNamePill(canvas, d.name, p.first, p.second, dens)
                continue
            }
            val col = withAlpha(d.color, if (fresh) 1f else 0.35f)
            // sweep-pass flash: blip brightens as the sweep crosses it
            val blipDeg = (Math.toDegrees(atan2((p.second - cy).toDouble(),
                (p.first - cx).toDouble())) + 90 + 360) % 360
            val sinceSweep = (sweepDeg - blipDeg + 360) % 360
            val flash = if (sinceSweep < 50) (1 - sinceSweep / 50).toFloat() else 0f
            fill.color = withAlpha(col, 0.14f + 0.30f * flash)
            canvas.drawCircle(p.first, p.second, ((if (sel) 14f else 11f) + 5f * flash) * dens, fill)
            ring.color = withAlpha(col, 0.55f); ring.strokeWidth = 1.1f * dens
            canvas.drawCircle(p.first, p.second, (if (sel) 9f else 7.6f) * dens, ring)
            ring.color = C.LINE
            fill.color = col
            canvas.drawCircle(p.first, p.second, (if (sel) 6f else 4.8f) * dens, fill)
            fill.color = withAlpha(Color.WHITE, if (fresh) 0.95f else 0.4f)
            canvas.drawCircle(p.first, p.second, 1.9f * dens, fill)
            if (sel) {
                ring.color = col; ring.strokeWidth = 1.4f * dens
                canvas.drawCircle(p.first, p.second, 13f * dens, ring)
                ring.color = C.LINE
                drawNamePill(canvas, d.name, p.first, p.second, dens)
            }
        }

        // --- centre hub ---
        fill.color = withAlpha(C.GREEN, 0.16f)
        canvas.drawCircle(cx, cy, 11f * dens, fill)
        ring.color = withAlpha(C.GREEN, 0.55f); ring.strokeWidth = 1.2f * dens
        canvas.drawCircle(cx, cy, 8f * dens, ring)
        ring.color = C.LINE
        fill.color = C.TEXT
        canvas.drawCircle(cx, cy, 3.6f * dens, fill)
    }
}

class MainActivity : Activity(), SensorEventListener {
    private lateinit var wifi: WifiManager
    private var bleScanner: BluetoothLeScanner? = null
    private var heading = 0.0
    private var dispHeading = 0.0
    private var lastWifiScanAt = 0L
    private var wifiScanning = false
    private val devices = LinkedHashMap<String, Dev>()
    private var filter = "all"
    private var northUp = false
    private var selectedId: String? = null
    private var demoMode = false

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var radar: RadarView
    private lateinit var subtitle: TextView
    private lateinit var headingChip: TextView
    private lateinit var permBanner: View
    private lateinit var wifiBanner: View
    private lateinit var listBox: LinearLayout
    private lateinit var emptyBox: View
    private lateinit var summaryBox: LinearLayout
    private val chipViews = mutableMapOf<String, LinearLayout>()
    private lateinit var northChip: LinearLayout
    private var detailDialog: Dialog? = null
    private var detailRefresh: (() -> Unit)? = null
    private var sweepStart = System.currentTimeMillis()

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { wifiScanning = false; readWifiResults() }
    }
    private val bleCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: BleResult) {
            val addr = r.device.address ?: return
            val name = try { r.scanRecord?.deviceName ?: r.device.name } catch (e: SecurityException) { null }
            val tx = r.scanRecord?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }
            upsert(Dev("ble:$addr", "ble", name ?: "Bluetooth device", r.rssi, 2400, tx,
                System.currentTimeMillis(), addr))
        }
        override fun onBatchScanResults(rs: MutableList<BleResult>) { rs.forEach { onScanResult(0, it) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        demoMode = intent?.getBooleanExtra("demo", false) == true
        wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        buildUi()
        if (demoMode) seedDemo()
        // startup guarded: any optional subsystem failure must not crash launch
        try { if (!demoMode && neededPerms().any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) showPermOnboarding() } catch (e: Exception) {}
        try {
            if (Build.VERSION.SDK_INT >= 33)
                registerReceiver(wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), Context.RECEIVER_NOT_EXPORTED)
            else
                registerReceiver(wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        } catch (e: Exception) {}
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        } catch (e: Exception) {}
        handler.post(pollRunnable)
        handler.post(frameRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(wifiReceiver) } catch (e: Exception) {}
        try { bleScanner?.stopScan(bleCallback) } catch (e: Exception) {}
        try {
            (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun neededPerms(): Array<String> {
        val p = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) {
            p += Manifest.permission.NEARBY_WIFI_DEVICES
            p += Manifest.permission.POST_NOTIFICATIONS
        }
        return p.toTypedArray()
    }
    private fun hasPerms() = demoMode || neededPerms()
        .filter { it != Manifest.permission.POST_NOTIFICATIONS }
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun requestPerms() {
        val missing = neededPerms().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 42)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }


    private fun showPermOnboarding() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C.PANEL, 24, C.LINE)
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        sheet.addView(IconView(this, "shield", C.GREEN).apply { layoutParams = lp(dp(40), dp(40)) })
        sheet.addView(tv("Permissions required", 20f, C.TEXT, bold = true).apply { setPadding(0, dp(12), 0, 0) })
        sheet.addView(tv("RadarMitra detects nearby Wi-Fi and Bluetooth devices and estimates their distance and direction. The permissions below are required for scanning. All data stays on your phone.",
            13f, C.MUTED).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.45f) })
        val rows = listOf(
            Triple("pin", "Location", "Required by Android to return Wi-Fi scan results"),
            Triple("ble", "Bluetooth", "Used to discover nearby Bluetooth devices"),
            Triple("wifi", "Nearby Wi-Fi devices", "Used to scan for routers and wireless networks"),
            Triple("bell", "Notifications", "Optional alerts when a device is detected")
        )
        for ((icon, title, sub) in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, 0)
            }
            val box = FrameLayout(this).apply {
                background = rounded(withAlpha(C.GREEN, 0.12f), 12)
                layoutParams = lp(dp(40), dp(40))
            }
            box.addView(IconView(this, icon, C.GREEN).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
            row.addView(box)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp(12), 0, 0, 0)
            }
            col.addView(tv(title, 14.5f, C.TEXT, bold = true))
            col.addView(tv(sub, 12f, C.MUTED).apply { setPadding(0, dp(2), 0, 0) })
            row.addView(col)
            sheet.addView(row)
        }
        sheet.addView(tv("Allow all permissions", 15f, Color.parseColor("#04241A"), bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(C.GREEN, 14)
            setPadding(0, dp(15), 0, dp(15))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(24) }
            setOnClickListener { dialog.dismiss(); requestPerms() }
        })
        sheet.addView(tv("Not now", 13.5f, C.MUTED, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
            setOnClickListener { dialog.dismiss() }
        })
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((resources.displayMetrics.widthPixels - dp(32)),
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ROTATION_VECTOR && !demoMode) {
            val m = FloatArray(9); SensorManager.getRotationMatrixFromVector(m, e.values)
            val o = FloatArray(3); SensorManager.getOrientation(m, o)
            var deg = Math.toDegrees(o[0].toDouble()); if (deg < 0) deg += 360
            var diff = deg - heading
            while (diff > 180) diff -= 360; while (diff < -180) diff += 360
            heading = (heading + diff * 0.25 + 360) % 360
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun upsert(d: Dev) {
        val old = devices[d.id]
        if (old == null) {
            d.samples.add(doubleArrayOf(heading, d.rssi.toDouble()))
            d.distance = RadarMath.distance(d.kind, d.freq, d.rssi, d.txPower)
            d.dispDist = d.distance
            devices[d.id] = d
        } else {
            old.name = d.name; old.rssi = d.rssi; old.freq = d.freq
            if (d.txPower != null) old.txPower = d.txPower
            old.lastSeen = d.lastSeen; if (d.extra.isNotEmpty()) old.extra = d.extra
            val last = old.samples.lastOrNull()
            if (last == null || RadarMath.angDiff(last[0], heading) >= 6) {
                old.samples.add(doubleArrayOf(heading, d.rssi.toDouble()))
                if (old.samples.size > 72) old.samples.removeAt(0)
            } else if (d.rssi > last[1]) last[1] = d.rssi.toDouble()
        }
    }

    private fun readWifiResults() {
        try {
            @Suppress("DEPRECATION")
            for (r in wifi.scanResults) {
                val ssid = if (r.SSID.isNullOrBlank()) "(hidden network)" else r.SSID
                upsert(Dev("wifi:${r.BSSID}", "wifi", ssid, r.level, r.frequency, null,
                    System.currentTimeMillis(),
                    "${r.BSSID} - ch ${RadarMath.freqToChannel(r.frequency)}"))
            }
        } catch (e: SecurityException) {}
    }
    private fun startWifiScan() {
        val now = System.currentTimeMillis()
        if (wifiScanning || now - lastWifiScanAt < 8000) { readWifiResults(); return }
        lastWifiScanAt = now; wifiScanning = true
        try {
            @Suppress("DEPRECATION")
            if (!wifi.startScan()) { wifiScanning = false; readWifiResults() }
        } catch (e: Exception) { wifiScanning = false; readWifiResults() }
    }
    private fun startBle() {
        try {
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = bm.adapter ?: return
            if (!adapter.isEnabled || bleScanner != null) return
            bleScanner = adapter.bluetoothLeScanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build()
            bleScanner?.startScan(null, settings, bleCallback)
        } catch (e: SecurityException) {}
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            try { refresh() } catch (e: Exception) {}
            handler.postDelayed(this, 700)
        }
    }
    private val frameRunnable = object : Runnable {
        override fun run() {
            // smooth heading + blip interpolation each frame
            var diff = heading - dispHeading
            while (diff > 180) diff -= 360; while (diff < -180) diff += 360
            dispHeading = (dispHeading + diff * 0.08 + 360) % 360
            for (d in devices.values) {
                d.dispDist += (d.distance - d.dispDist) * 0.08
                d.bearing?.let { b ->
                    var bd = b - d.dispBearing
                    while (bd > 180) bd -= 360; while (bd < -180) bd += 360
                    d.dispBearing = (d.dispBearing + bd * 0.08 + 360) % 360
                }
            }
            radar.heading = dispHeading
            radar.sweepDeg = ((System.currentTimeMillis() - sweepStart) % 4000) / 4000.0 * 360
            radar.invalidate()
            headingChip.text = "${dispHeading.roundToInt()}°"
            handler.postDelayed(this, 33)
        }
    }

    private fun shownDevices(): List<Dev> {
        val all = devices.values.sortedByDescending { it.rssi }
        return if (filter == "all") all else all.filter { it.kind == filter }
    }

    private fun refresh() {
        if (!demoMode && hasPerms()) { startWifiScan(); startBle() }
        val now = System.currentTimeMillis()
        if (!demoMode) devices.entries.removeIf { now - it.value.lastSeen > 45000 }
        for (d in devices.values) {
            d.distance = RadarMath.distance(d.kind, d.freq, d.rssi, d.txPower)
            val (b, conf) = RadarMath.bearing(d.samples)
            if (b != null && d.bearing == null) d.dispBearing = b
            d.bearing = b; d.confidence = conf
        }
        val wifiCount = devices.values.count { it.isWifi }
        subtitle.text = "Wi-Fi $wifiCount  •  Bluetooth ${devices.size - wifiCount}  •  Live scanning"
        permBanner.visibility = if (hasPerms()) View.GONE else View.VISIBLE
        wifiBanner.visibility = if (demoMode || wifi.isWifiEnabled) View.GONE else View.VISIBLE
        radar.devices = shownDevices()
        radar.northUp = northUp
        radar.selectedId = selectedId
        rebuildList()
        detailRefresh?.invoke()
    }

    private fun seedDemo() {
        heading = 35.0; dispHeading = 35.0
        fun demo(id: String, kind: String, name: String, rssi: Int, freq: Int,
                 extra: String, trueBearing: Double, peak: Int) {
            val d = Dev(id, kind, name, rssi, freq, null, System.currentTimeMillis(), extra)
            for (h in 0 until 360 step 15) {
                val fall = RadarMath.angDiff(h.toDouble(), trueBearing)
                d.samples.add(doubleArrayOf(h.toDouble(), peak - fall / 6.0))
            }
            d.distance = RadarMath.distance(kind, freq, rssi, null)
            d.dispDist = d.distance
            val (b, conf) = RadarMath.bearing(d.samples)
            d.bearing = b; d.confidence = conf; d.dispBearing = b ?: 0.0
            devices[id] = d
        }
        demo("wifi:aa", "wifi", "HomeWiFi-5G", -48, 5180, "AA:BB:CC:DD:EE:01 - ch 36", 60.0, -44)
        demo("wifi:bb", "wifi", "NeighbourNet", -71, 2437, "AA:BB:CC:DD:EE:02 - ch 6", 210.0, -66)
        demo("ble:cc", "ble", "Galaxy Buds", -58, 2400, "11:22:33:44:55:66", 320.0, -52)
        demo("ble:dd", "ble", "Bluetooth device", -82, 2400, "11:22:33:44:55:77", 140.0, -78)
        val unknown = Dev("wifi:ee", "wifi", "CafeWiFi", -76, 2412, null,
            System.currentTimeMillis(), "AA:BB:CC:DD:EE:03 - ch 1")
        unknown.distance = RadarMath.distance("wifi", 2412, -76, null)
        unknown.dispDist = unknown.distance
        devices[unknown.id] = unknown
    }

    // ---------- UI helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(bg: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(bg)
            if (stroke != null) setStroke(dp(1), stroke)
        }
    private fun tv(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    private fun lp(w: Int, h: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight)

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            setPadding(0, dp(24), 0, 0)
        }
        // header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val iconBox = FrameLayout(this).apply {
            background = rounded(C.PANEL2, 11, C.LINE)
            layoutParams = lp(dp(38), dp(38))
        }
        iconBox.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
        })
        header.addView(iconBox)
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), 0, 0, 0)
        }
        titleBox.addView(tv("RadarMitra", 19f, C.TEXT, bold = true))
        subtitle = tv("Wi-Fi 0  •  Bluetooth 0  •  Live scanning", 11.5f, C.MUTED)
        titleBox.addView(subtitle)
        header.addView(titleBox)
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.PANEL, 20, C.LINE)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        chip.addView(IconView(this, "compass", C.CYAN).apply { layoutParams = lp(dp(15), dp(15)) })
        headingChip = tv("0°", 12.5f, C.TEXT, bold = true).apply { setPadding(dp(5), 0, 0, 0) }
        chip.addView(headingChip)
        header.addView(chip)
        header.addView(IconView(this, "reset", C.MUTED).apply {
            layoutParams = lp(dp(40), dp(40)).apply { leftMargin = dp(4) }
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "Reset direction calibration"
            setOnClickListener { devices.values.forEach { it.samples.clear() }; refresh() }
        })
        root.addView(header)

        permBanner = banner(
            bg = Color.parseColor("#2A1D08"), stroke = withAlpha(C.AMBER, 0.5f),
            iconKind = "off", iconTint = C.AMBER,
            text = "Location and Bluetooth permissions are required to scan for nearby devices.",
            action = "Allow" to { requestPerms() }
        )
        root.addView(permBanner)
        wifiBanner = banner(
            bg = C.PANEL, stroke = C.LINE, iconKind = "off", iconTint = C.RED,
            text = "Wi-Fi is turned off. Turn it on to detect routers and networks.", action = null
        )
        root.addView(wifiBanner)

        val radarSize = min(resources.displayMetrics.widthPixels - dp(32), dp(360))
        radar = RadarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(radarSize, radarSize).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4); bottomMargin = dp(12)
            }
            onBlipTap = { d -> selectedId = d.id; refresh(); showDetail(d) }
        }
        root.addView(radar)
        root.addView(controlsRow())
        summaryBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        root.addView(summaryBox)

        val scroll = ScrollView(this).apply {
            layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        val scrollInner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        emptyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(36), 0, dp(36))
        }
        (emptyBox as LinearLayout).addView(IconView(this, "radar", C.LINE).apply {
            layoutParams = lp(dp(44), dp(44))
        })
        (emptyBox as LinearLayout).addView(tv("Scanning for nearby devices…", 13f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        (emptyBox as LinearLayout).addView(tv("Rotate your phone slowly to estimate direction.", 11.5f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0)
        })
        scrollInner.addView(emptyBox)
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        scrollInner.addView(listBox)
        scroll.addView(scrollInner)
        root.addView(scroll)
        setContentView(root)
    }

    private fun banner(bg: Int, stroke: Int, iconKind: String, iconTint: Int,
                       text: String, action: Pair<String, () -> Unit>?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(bg, 12, stroke)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), dp(6), dp(16), 0) }
            visibility = View.GONE
        }
        row.addView(IconView(this, iconKind, iconTint).apply { layoutParams = lp(dp(20), dp(20)) })
        row.addView(tv(text, 12.5f, C.TEXT).apply {
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), 0, 0, 0)
        })
        if (action != null) {
            row.addView(tv(action.first, 13f, C.AMBER, bold = true).apply {
                setPadding(dp(12), dp(6), dp(4), dp(6))
                setOnClickListener { action.second() }
            })
        }
        return row
    }

    private fun filterChip(value: String, label: String, iconKind: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(8), dp(13), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) }
            setOnClickListener { filter = value; refresh() }
        }
        row.addView(IconView(this, iconKind, C.MUTED).apply { layoutParams = lp(dp(15), dp(15)) })
        row.addView(tv(label, 12.5f, C.MUTED, bold = true).apply { setPadding(dp(6), 0, 0, 0) })
        chipViews[value] = row
        return row
    }

    private fun styleChips() {
        for ((value, row) in chipViews) {
            val active = filter == value
            row.background = rounded(if (active) withAlpha(C.GREEN, 0.16f) else C.PANEL, 20,
                if (active) C.GREEN else C.LINE)
            (row.getChildAt(0) as IconView).apply { tint = if (active) C.GREEN else C.MUTED; invalidate() }
            (row.getChildAt(1) as TextView).setTextColor(if (active) C.GREEN else C.MUTED)
        }
        val northLabel = northChip.getChildAt(1) as TextView
        northLabel.text = if (northUp) "North up" else "Heading up"
        (northChip.getChildAt(0) as IconView).apply {
            kind = if (northUp) "north" else "nav"; invalidate()
        }
    }

    private fun controlsRow(): View {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(16), 0, dp(16), dp(12))
            clipToPadding = false
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(filterChip("all", "All", "radar"))
        row.addView(filterChip("wifi", "Wi-Fi", "wifi"))
        row.addView(filterChip("ble", "Bluetooth", "ble"))
        northChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.PANEL, 20, C.LINE)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            setOnClickListener { northUp = !northUp; refresh() }
        }
        northChip.addView(IconView(this, "nav", C.CYAN).apply { layoutParams = lp(dp(14), dp(14)) })
        northChip.addView(tv("Heading up", 12f, C.MUTED, bold = true).apply { setPadding(dp(5), 0, 0, 0) })
        row.addView(northChip)
        scroll.addView(row)
        return scroll
    }

    private fun strengthOf(d: Dev) = ((d.rssi + 95) / 65f).coerceIn(0f, 1f)
    private fun strengthColor(s: Float) = if (s > 0.55f) C.GREEN else if (s > 0.3f) C.AMBER else C.RED

    private fun rebuildList() {
        styleChips()
        summaryBox.removeAllViews()
        val all = devices.values
        val nearest = all.minByOrNull { it.distance }
        val strongest = all.maxByOrNull { it.rssi }
        fun stat(icon: String, tint: Int, value: String, label: String): View {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(C.PANEL, 16, C.LINE)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
            }
            box.addView(IconView(this, icon, tint).apply { layoutParams = lp(dp(18), dp(18)) })
            box.addView(tv(value, 15f, C.TEXT, bold = true).apply {
                setPadding(0, dp(8), 0, 0); maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            box.addView(tv(label, 10.5f, C.MUTED).apply { setPadding(0, dp(2), 0, 0) })
            return box
        }
        summaryBox.addView(stat("radar", C.GREEN, "${all.size}", "Devices detected"))
        summaryBox.addView(stat("locate", C.CYAN,
            nearest?.let { RadarMath.distLabel(it.distance) } ?: "—", "Nearest device"))
        summaryBox.addView(stat("tower", C.AMBER,
            strongest?.let { "${it.rssi} dBm" } ?: "—", "Strongest signal"))
        val shown = shownDevices()
        emptyBox.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        listBox.removeAllViews()
        for (d in shown) listBox.addView(deviceCard(d))
    }

    private fun deviceCard(d: Dev): View {
        val selected = d.id == selectedId
        val s = strengthOf(d)
        val sColor = strengthColor(s)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(if (selected) C.PANEL2 else C.PANEL, 18,
                if (selected) d.color else C.LINE)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { selectedId = d.id; refresh(); showDetail(d) }
        }
        // top row: icon + name/meta + distance
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        val iconBox = FrameLayout(this).apply {
            background = rounded(withAlpha(d.color, 0.13f), 14)
            layoutParams = lp(dp(48), dp(48))
        }
        iconBox.addView(IconView(this, if (d.isWifi) "wifi" else "ble", d.color).apply {
            layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
        })
        top.addView(iconBox)
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), 0, dp(8), 0)
        }
        mid.addView(tv(d.name, 16f, C.TEXT, bold = true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        mid.addView(tv(
            if (d.isWifi) "Wi-Fi • ${String.format("%.1f GHz", d.freq / 1000.0)} • ch ${RadarMath.freqToChannel(d.freq)}"
            else "Bluetooth LE",
            11.5f, C.MUTED
        ).apply { setPadding(0, dp(3), 0, 0) })
        top.addView(mid)
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
        }
        right.addView(tv(RadarMath.distLabel(d.distance), 20f, d.color, bold = true))
        right.addView(tv("Estimated distance", 10f, C.MUTED).apply { setPadding(0, dp(2), 0, 0) })
        top.addView(right)
        card.addView(top)

        // signal row: bars + dBm + percentage + bar
        val sigRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        sigRow.addView(SignalBarsView(this).apply {
            frac = s; barColor = sColor
            layoutParams = lp(dp(25), dp(16))
        })
        sigRow.addView(tv("${d.rssi} dBm", 13f, C.TEXT, bold = true).apply {
            setPadding(dp(10), 0, 0, 0)
        })
        sigRow.addView(tv("• ${(s * 100).roundToInt()}% signal", 12f, C.MUTED).apply {
            setPadding(dp(6), 0, 0, 0)
        })
        sigRow.addView(BarView(this).apply {
            frac = s; barColor = sColor
            layoutParams = lp(0, dp(6), 1f).apply { leftMargin = dp(14) }
        })
        card.addView(sigRow)

        // direction row: arrow + bearing/compass + confidence, or rotate state; hunt pill
        val dirRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(withAlpha(if (d.bearing == null) C.AMBER else C.GREEN, 0.08f), 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        dirRow.addView(IconView(this, "nav", if (d.bearing == null) C.AMBER else C.GREEN).apply {
            layoutParams = lp(dp(18), dp(18))
            if (d.bearing != null) rotation = (d.bearing!! - dispHeading).toFloat()
        })
        dirRow.addView(tv(
            if (d.bearing == null) "Direction unavailable — rotate phone"
            else "${RadarMath.dirLabel(d.bearing)} • Confidence ${(d.confidence * 100).roundToInt()}%",
            12.5f, if (d.bearing == null) C.AMBER else C.TEXT, bold = true
        ).apply {
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(8), 0, 0, 0)
        })
        val hunt = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(withAlpha(d.color, 0.14f), 20)
            setPadding(dp(10), dp(6), dp(6), dp(6))
        }
        hunt.addView(IconView(this, "crosshair", d.color).apply { layoutParams = lp(dp(14), dp(14)) })
        hunt.addView(tv("Track", 11.5f, d.color, bold = true).apply { setPadding(dp(5), 0, 0, 0) })
        hunt.addView(IconView(this, "chevron", d.color).apply { layoutParams = lp(dp(14), dp(14)) })
        dirRow.addView(hunt)
        card.addView(dirRow)
        return card
    }

    private fun detailStat(label: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(C.PANEL2, 12, C.LINE)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
        }
        val value = tv("-", 13.5f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        box.addView(value)
        box.addView(tv(label, 10.5f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0)
        })
        return box to value
    }

    private fun showDetail(initial: Dev) {
        detailDialog?.dismiss()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(),
                    dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
                setColor(C.PANEL)
            }
            setPadding(dp(20), dp(14), dp(20), dp(28))
        }
        sheet.addView(View(this).apply {
            background = rounded(C.LINE, 2)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, 0)
        }
        val iconBox = FrameLayout(this).apply {
            layoutParams = lp(dp(48), dp(48))
        }
        val iconView = IconView(this, if (initial.isWifi) "wifi" else "ble", initial.color).apply {
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
        }
        iconBox.addView(iconView)
        head.addView(iconBox)
        val nameBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), 0, 0, 0)
        }
        val nameTv = tv(initial.name, 17f, C.TEXT, bold = true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val extraTv = tv(initial.extra, 11.5f, C.MUTED)
        nameBox.addView(nameTv); nameBox.addView(extraTv)
        head.addView(nameBox)
        val distTv = tv("", 22f, initial.color, bold = true)
        head.addView(distTv)
        sheet.addView(head)

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(18), 0, 0)
        }
        val (sigBox, sigVal) = detailStat("Signal")
        val (dirBox, dirVal) = detailStat("Direction")
        val (confBox, confVal) = detailStat("Confidence")
        stats.addView(sigBox); stats.addView(dirBox); stats.addView(confBox)
        sheet.addView(stats)

        val bar = BarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(16) }
        }
        sheet.addView(bar)
        val hint = tv("", 12f, C.MUTED).apply {
            setPadding(0, dp(12), 0, 0); setLineSpacing(0f, 1.45f)
        }
        sheet.addView(hint)

        fun update() {
            val d = devices[selectedId] ?: initial
            iconBox.background = rounded(withAlpha(d.color, 0.13f), 14)
            nameTv.text = d.name
            extraTv.text = d.extra
            distTv.text = RadarMath.distLabel(d.distance)
            distTv.setTextColor(d.color)
            sigVal.text = "${d.rssi} dBm"
            dirVal.text = RadarMath.dirLabel(d.bearing)
            confVal.text = "${(d.confidence * 100).roundToInt()}%"
            val s = strengthOf(d)
            bar.frac = s; bar.barColor = strengthColor(s); bar.invalidate()
            hint.text = if (d.bearing == null)
                "To estimate direction, rotate your phone slowly through a full 360°. The strongest signal indicates the direction of the device."
            else
                "Move in the direction of the arrow and watch the signal strength. A rising signal means you are getting closer. Distance is estimated from signal strength and may be less accurate through walls."
        }
        update()
        detailRefresh = { if (dialog.isShowing) update() }
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
        dialog.setOnDismissListener { detailRefresh = null }
        detailDialog = dialog
        dialog.show()
    }
}

package com.github.trunone.drive_guard.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.github.trunone.drive_guard.opendata.LatLon
import com.github.trunone.drive_guard.opendata.OpenDataHttp
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

enum class MarkerKind {
    CAMERA, AVERAGE_SPEED, ACCIDENT, JAM, ROADWORKS, CLOSURE, OBSTRUCTION, TEMP_SPEED,
    SHOULDER, REROUTING, OTHER_EVENT, SPEED_SIGN, PARKING, EV
}

data class MapMarker(
    val lat: Double,
    val lon: Double,
    val kind: MarkerKind,
    val label: String = ""
)

/**
 * Lightweight OpenStreetMap raster tile map with Web Mercator projection, pan/pinch-zoom,
 * user marker with heading, route polyline and coloured POI/event markers. Tiles come from
 * tile.openstreetmap.org and are cached in memory and on disk (© OpenStreetMap contributors, ODbL).
 */
class OsmMapView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private var centerLat = 52.0907
    private var centerLon = 5.1214
    private var zoom = 14.5f

    private var userLat: Double? = null
    private var userLon: Double? = null
    private var userBearing: Float? = null
    var followUser: Boolean = true
        private set

    private var markers: List<MapMarker> = emptyList()
    private var route: List<LatLon> = emptyList()
    private var destination: LatLon? = null

    private val tileCache: TileCache = SharedTileCache.get(context.applicationContext) { postInvalidate() }

    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint().apply { color = Color.parseColor("#0B1220") }
    private val gridPaint = Paint().apply {
        color = Color.parseColor("#162033")
        strokeWidth = 1f * density
    }
    private val routeOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#CC0B1220")
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#38BDF8")
    }
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }
    private val markerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val signRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#DC2626")
    }
    private val userFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
    private val userStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.WHITE
    }
    private val destFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F43F5E") }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    // ---------------------------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------------------------

    fun setUserLocation(lat: Double, lon: Double, bearingDeg: Float?) {
        userLat = lat
        userLon = lon
        userBearing = bearingDeg
        if (followUser) {
            centerLat = lat
            centerLon = lon
        }
        invalidate()
    }

    fun setOverlay(newMarkers: List<MapMarker>, newRoute: List<LatLon>, dest: LatLon?) {
        markers = newMarkers
        route = newRoute
        destination = dest
        invalidate()
    }

    fun recenterOnUser() {
        followUser = true
        userLat?.let { centerLat = it }
        userLon?.let { centerLon = it }
        invalidate()
    }

    fun zoomIn() {
        zoom = (zoom + 1f).coerceAtMost(19f)
        invalidate()
    }

    fun zoomOut() {
        zoom = (zoom - 1f).coerceAtLeast(4f)
        invalidate()
    }

    fun focusOn(lat: Double, lon: Double, zoomLevel: Float = 15f) {
        followUser = false
        centerLat = lat
        centerLon = lon
        zoom = zoomLevel.coerceIn(4f, 19f)
        invalidate()
    }

    fun getZoomLevel(): Float = zoom

    fun release() {
        // Tile cache is shared for the process lifetime; nothing to release per view instance.
    }

    // ---------------------------------------------------------------------------------------------
    // Projection helpers (Web Mercator, world pixels at fractional zoom)
    // ---------------------------------------------------------------------------------------------

    private fun worldSize(z: Float): Double = 256.0 * Math.pow(2.0, z.toDouble())

    private fun lonToWorldX(lon: Double, z: Float): Double = (lon + 180.0) / 360.0 * worldSize(z)

    private fun latToWorldY(lat: Double, z: Float): Double {
        val clamped = lat.coerceIn(-85.0511, 85.0511)
        val rad = Math.toRadians(clamped)
        val y = ln(tan(rad) + 1.0 / cos(rad))
        return (1.0 - y / PI) / 2.0 * worldSize(z)
    }

    private fun worldXToLon(x: Double, z: Float): Double = x / worldSize(z) * 360.0 - 180.0

    private fun worldYToLat(y: Double, z: Float): Double {
        val n = PI - 2.0 * PI * y / worldSize(z)
        return Math.toDegrees(atan(sinh(n)))
    }

    // ---------------------------------------------------------------------------------------------
    // Drawing
    // ---------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w == 0 || h == 0) return
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val z = zoom
        val tileZ = z.toInt().coerceIn(2, 19)
        val scale = Math.pow(2.0, (z - tileZ).toDouble()).toFloat()
        val tilePx = 256f * scale

        val centerWorldX = lonToWorldX(centerLon, z)
        val centerWorldY = latToWorldY(centerLat, z)

        // Tiles covering the viewport
        val n = 1 shl tileZ
        val leftTile = floor((centerWorldX - w / 2.0) / tilePx).toInt() - 1
        val rightTile = floor((centerWorldX + w / 2.0) / tilePx).toInt() + 1
        val topTile = floor((centerWorldY - h / 2.0) / tilePx).toInt() - 1
        val bottomTile = floor((centerWorldY + h / 2.0) / tilePx).toInt() + 1
        var drewAny = false
        for (tx in leftTile..rightTile) {
            val wrappedX = ((tx % n) + n) % n
            for (ty in topTile..bottomTile) {
                if (ty < 0 || ty >= n) continue
                val screenX = (w / 2.0 + (tx * tilePx - centerWorldX)).toFloat()
                val screenY = (h / 2.0 + (ty * tilePx - centerWorldY)).toFloat()
                val bmp = tileCache.getTile(tileZ, wrappedX, ty)
                if (bmp != null) {
                    drewAny = true
                    canvas.drawBitmap(bmp, null, android.graphics.RectF(screenX, screenY, screenX + tilePx + 0.5f, screenY + tilePx + 0.5f), tilePaint)
                } else {
                    canvas.drawRect(screenX, screenY, screenX + tilePx, screenY + tilePx, gridPaint)
                }
            }
        }
        if (!drewAny) {
            // Subtle placeholder grid while tiles are loading/offline
            val step = 64f * density
            var x = (w / 2f) % step
            while (x < w) { canvas.drawLine(x, 0f, x, h.toFloat(), gridPaint); x += step }
            var y = (h / 2f) % step
            while (y < h) { canvas.drawLine(0f, y, w.toFloat(), y, gridPaint); y += step }
        }

        fun sx(lon: Double): Float = (w / 2.0 + lonToWorldX(lon, z) - centerWorldX).toFloat()
        fun sy(lat: Double): Float = (h / 2.0 + latToWorldY(lat, z) - centerWorldY).toFloat()

        // Route polyline
        if (route.size >= 2) {
            val path = Path()
            val first = route[0]
            path.moveTo(sx(first.lon), sy(first.lat))
            for (i in 1 until route.size) {
                path.lineTo(sx(route[i].lon), sy(route[i].lat))
            }
            canvas.drawPath(path, routeOutlinePaint)
            canvas.drawPath(path, routePaint)
        }

        // Destination pin
        destination?.let { d ->
            val x = sx(d.lon)
            val y = sy(d.lat)
            canvas.drawCircle(x, y - 14f * density, 11f * density, destFill)
            canvas.drawCircle(x, y - 14f * density, 11f * density, markerStroke)
            val tri = Path()
            tri.moveTo(x - 7f * density, y - 5f * density)
            tri.lineTo(x + 7f * density, y - 5f * density)
            tri.lineTo(x, y + 6f * density)
            tri.close()
            canvas.drawPath(tri, destFill)
        }

        // Markers (skip ones far outside the viewport)
        val margin = 60f * density
        for (m in markers) {
            val x = sx(m.lon)
            val y = sy(m.lat)
            if (x < -margin || x > w + margin || y < -margin || y > h + margin) continue
            drawMarker(canvas, x, y, m)
        }

        // User marker with heading
        val ulat = userLat
        val ulon = userLon
        if (ulat != null && ulon != null) {
            val x = sx(ulon)
            val y = sy(ulat)
            val bearing = userBearing
            if (bearing != null) {
                canvas.save()
                canvas.rotate(bearing, x, y)
                val cone = Path()
                cone.moveTo(x, y - 30f * density)
                cone.lineTo(x - 10f * density, y - 8f * density)
                cone.lineTo(x + 10f * density, y - 8f * density)
                cone.close()
                canvas.drawPath(cone, userFill)
                canvas.restore()
            }
            canvas.drawCircle(x, y, 10f * density, userFill)
            canvas.drawCircle(x, y, 10f * density, userStroke)
            canvas.drawCircle(x, y, 4f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        }
    }

    private fun drawMarker(canvas: Canvas, x: Float, y: Float, m: MapMarker) {
        if (m.kind == MarkerKind.SPEED_SIGN) {
            val radius = 12f * density
            canvas.drawCircle(x, y, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            signRingPaint.strokeWidth = 3.5f * density
            canvas.drawCircle(x, y, radius - 1.5f * density, signRingPaint)
            markerText.color = Color.BLACK
            markerText.textSize = 12f * density
            val baseline = y - (markerText.descent() + markerText.ascent()) / 2f
            canvas.drawText(m.label.take(3), x, baseline, markerText)
            return
        }
        val radius = 13f * density
        val (color, glyph) = when (m.kind) {
            MarkerKind.CAMERA -> Color.parseColor("#EC4899") to "📷"
            MarkerKind.AVERAGE_SPEED -> Color.parseColor("#A855F7") to "📷"
            MarkerKind.ACCIDENT -> Color.parseColor("#EF4444") to "💥"
            MarkerKind.JAM -> Color.parseColor("#F97316") to "🚗"
            MarkerKind.ROADWORKS -> Color.parseColor("#F59E0B") to "🚧"
            MarkerKind.CLOSURE -> Color.parseColor("#DC2626") to "⛔"
            MarkerKind.OBSTRUCTION -> Color.parseColor("#EAB308") to "⚠️"
            MarkerKind.TEMP_SPEED -> Color.parseColor("#8B5CF6") to "🔢"
            MarkerKind.SHOULDER -> Color.parseColor("#06B6D4") to "➡️"
            MarkerKind.REROUTING -> Color.parseColor("#3B82F6") to "↪️"
            MarkerKind.PARKING -> Color.parseColor("#2563EB") to "🅿️"
            MarkerKind.EV -> Color.parseColor("#10B981") to "⚡"
            else -> Color.parseColor("#64748B") to "ℹ️"
        }
        markerFill.color = color
        canvas.drawCircle(x, y, radius, markerFill)
        canvas.drawCircle(x, y, radius, markerStroke)
        markerText.color = Color.WHITE
        markerText.textSize = 12.5f * density
        val baseline = y - (markerText.descent() + markerText.ascent()) / 2f
        canvas.drawText(glyph, x, baseline, markerText)
    }

    // ---------------------------------------------------------------------------------------------
    // Gestures
    // ---------------------------------------------------------------------------------------------

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (detector.scaleFactor > 0f) {
                zoom = (zoom + log2(detector.scaleFactor)).coerceIn(4f, 19f)
                followUser = false
                invalidate()
            }
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            val cx = lonToWorldX(centerLon, zoom) + distanceX
            val cy = latToWorldY(centerLat, zoom) + distanceY
            centerLon = worldXToLon(cx, zoom).coerceIn(-180.0, 180.0)
            centerLat = worldYToLat(cy, zoom).coerceIn(-85.0, 85.0)
            followUser = false
            invalidate()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoom = (zoom + 1f).coerceAtMost(19f)
            followUser = false
            invalidate()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val scaleHandled = scaleDetector.onTouchEvent(event)
        val gestureHandled = gestureDetector.onTouchEvent(event)
        return scaleHandled || gestureHandled || super.onTouchEvent(event)
    }

    // ---------------------------------------------------------------------------------------------
    // Tile cache
    // ---------------------------------------------------------------------------------------------

    private object SharedTileCache {
        private var cache: TileCache? = null
        @Synchronized
        fun get(context: Context, onTileReady: () -> Unit): TileCache {
            val c = cache ?: TileCache(context, onTileReady).also { cache = it }
            c.onTileReady = onTileReady
            return c
        }
    }

    private class TileCache(private val context: Context, @Volatile var onTileReady: () -> Unit) {
        private val memory = object : LruCache<String, Bitmap>(64 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
        private val diskDir = File(context.cacheDir, "osm_tiles").apply { mkdirs() }
        private val executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "osm-tiles").apply { isDaemon = true } }
        private val inFlight: MutableSet<String> = Collections.synchronizedSet(HashSet())
        private val failedAt = ConcurrentHashMap<String, Long>()
        @Volatile private var released = false

        fun getTile(z: Int, x: Int, y: Int): Bitmap? {
            val key = "$z/$x/$y"
            memory.get(key)?.let { return it }
            val file = File(diskDir, "${z}_${x}_${y}.png")
            if (file.exists() && file.length() > 0) {
                val bmp = try { BitmapFactory.decodeFile(file.absolutePath) } catch (e: Exception) { null }
                if (bmp != null) {
                    memory.put(key, bmp)
                    return bmp
                }
            }
            if (released) return null
            val lastFail = failedAt[key]
            if (lastFail != null && System.currentTimeMillis() - lastFail < 20_000L) return null
            if (inFlight.add(key)) {
                executor.execute {
                    try {
                        val url = "https://tile.openstreetmap.org/$z/$x/$y.png"
                        val bytes = OpenDataHttp.openStream(url, 12000, mapOf("Accept" to "image/png")).use { it.readBytes() }
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) {
                            memory.put(key, bmp)
                            try {
                                val tmp = File(diskDir, "${z}_${x}_${y}.png.tmp")
                                tmp.writeBytes(bytes)
                                val target = File(diskDir, "${z}_${x}_${y}.png")
                                if (target.exists()) target.delete()
                                tmp.renameTo(target)
                            } catch (_: Exception) {}
                            failedAt.remove(key)
                            onTileReady()
                        } else {
                            failedAt[key] = System.currentTimeMillis()
                        }
                    } catch (e: Exception) {
                        failedAt[key] = System.currentTimeMillis()
                    } finally {
                        inFlight.remove(key)
                    }
                }
            }
            return null
        }

        fun shutdown() {
            released = true
            executor.shutdownNow()
        }
    }
}

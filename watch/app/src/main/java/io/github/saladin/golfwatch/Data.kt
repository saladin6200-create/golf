package io.github.saladin.golfwatch

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

class Green(val poly: List<P>, val c: P)
class Hole(val ref: String, val par: Int, val line: List<P>, val green: Green)
class Course(val name: String, val holes: List<Hole>, val greens: List<Green>)

private fun download(url: String, post: String? = null, timeout: Int = 20000): ByteArray? = try {
    val con = URL(url).openConnection() as HttpURLConnection
    con.connectTimeout = 15000
    con.readTimeout = timeout
    con.setRequestProperty("User-Agent", "GolfWatch/1.0 (Wear OS)")
    if (post != null) {
        con.requestMethod = "POST"
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        con.outputStream.use { it.write(post.toByteArray()) }
    }
    if (con.responseCode == 200) con.inputStream.use { it.readBytes() } else null
} catch (e: Exception) {
    null
}

/** Golf holes and greens from OpenStreetMap around a point */
object Osm {
    private val servers = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

    fun load(center: P): Course? {
        val r = 0.018
        val bb = listOf(center.lat - r, center.lon - r * 1.25, center.lat + r, center.lon + r * 1.25)
            .joinToString(",") { "%.5f".format(java.util.Locale.US, it) }
        val q = "[out:json][timeout:25];(way[\"golf\"]($bb);relation[\"golf\"]($bb);" +
            "way[\"leisure\"=\"golf_course\"]($bb);relation[\"leisure\"=\"golf_course\"]($bb););out geom;"
        for (s in servers) {
            val bytes = download(s, "data=" + URLEncoder.encode(q, "UTF-8"), 40000) ?: continue
            return try { parse(JSONObject(String(bytes)), center) } catch (e: Exception) { null }
        }
        return null
    }

    private fun pts(a: JSONArray): List<P> = (0 until a.length()).map { val o = a.getJSONObject(it); P(o.getDouble("lat"), o.getDouble("lon")) }

    private fun geom(el: JSONObject): List<P>? {
        el.optJSONArray("geometry")?.let { return pts(it) }
        val m = el.optJSONArray("members") ?: return null
        var any: List<P>? = null
        for (i in 0 until m.length()) {
            val mem = m.getJSONObject(i)
            val g = mem.optJSONArray("geometry") ?: continue
            if (mem.optString("role") == "outer") return pts(g)
            if (any == null) any = pts(g)
        }
        return any
    }

    private fun parse(js: JSONObject, center: P): Course? {
        val els = js.getJSONArray("elements")
        val greens = ArrayList<Green>()
        val raw = ArrayList<Triple<List<P>, String, Int>>()
        var name: String? = null
        var best = Double.MAX_VALUE
        for (i in 0 until els.length()) {
            val el = els.getJSONObject(i)
            val t = el.optJSONObject("tags") ?: continue
            val g = geom(el) ?: continue
            if (g.size < 2) continue
            if (t.optString("leisure") == "golf_course") {
                val d = if (Geo.inPoly(center, g)) 0.0 else Geo.dist(center, Geo.centroid(g))
                if (d < best) { best = d; name = t.optString("name:ko").ifEmpty { t.optString("name") }.ifEmpty { null } }
                continue
            }
            when (t.optString("golf")) {
                "green" -> if (g.size > 2) greens.add(Green(g, Geo.centroid(g)))
                "hole" -> raw.add(Triple(g, t.optString("ref"), t.optString("par").toIntOrNull() ?: 4))
            }
        }
        if (greens.isEmpty() && raw.isEmpty()) return null
        val holes = raw.sortedBy { it.second.toIntOrNull() ?: 99 }.mapIndexed { i, (line, ref, par) ->
            val end = line.last()
            val gr = greens.minByOrNull { if (Geo.inPoly(end, it.poly)) 0.0 else Geo.dist(end, it.c) }
                ?.takeIf { Geo.inPoly(end, it.poly) || Geo.dist(end, it.c) < 70 }
                ?: Green(listOf(end), end)
            Hole(ref.ifEmpty { (i + 1).toString() }, par, line, gr)
        }
        return Course(name ?: "주변 골프장", holes, greens)
    }
}

/** Satellite map tiles, kept in a small memory cache */
object Tiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 48
    }
    private val loading = HashSet<String>()

    fun get(z: Int, x: Int, y: Int, onLoaded: () -> Unit): ImageBitmap? {
        val k = "$z/$x/$y"
        synchronized(this) {
            cache[k]?.let { return it }
            if (!loading.add(k)) return null
        }
        scope.launch {
            val url = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
            val bm = download(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
            synchronized(this@Tiles) {
                loading.remove(k)
                if (bm != null) cache[k] = bm
            }
            if (bm != null) main.post(onLoaded)
        }
        return null
    }
}

/** Ground height from free terrain tiles (Terrarium encoding) */
object Elev {
    private val tiles = HashMap<String, Bitmap>()

    suspend fun get(p: P): Double? = withContext(Dispatchers.IO) {
        try {
            val n = 2.0.pow(15)
            val x = (p.lon + 180) / 360 * n
            val lr = p.lat * PI / 180
            val y = (1 - ln(tan(lr) + 1 / cos(lr)) / PI) / 2 * n
            val tx = floor(x).toInt(); val ty = floor(y).toInt()
            val key = "$tx/$ty"
            val bm = synchronized(tiles) { tiles[key] } ?: run {
                val bytes = download("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/15/$tx/$ty.png") ?: return@withContext null
                val opt = BitmapFactory.Options().apply { inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
                val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt) ?: return@withContext null
                synchronized(tiles) { if (tiles.size > 30) tiles.clear(); tiles[key] = b }
                b
            }
            val px = ((x - tx) * 256).toInt().coerceIn(0, 255)
            val py = ((y - ty) * 256).toInt().coerceIn(0, 255)
            val c = bm.getPixel(px, py)
            ((c shr 16) and 0xff) * 256.0 + ((c shr 8) and 0xff) + (c and 0xff) / 256.0 - 32768
        } catch (e: Exception) {
            null
        }
    }
}

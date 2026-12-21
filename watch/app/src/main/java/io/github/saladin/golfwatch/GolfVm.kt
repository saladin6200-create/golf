package io.github.saladin.golfwatch

import android.annotation.SuppressLint
import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

class GolfVm(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("golf", 0)

    var me by mutableStateOf<P?>(null)
    var course by mutableStateOf<Course?>(null)
    var holeIdx by mutableIntStateOf(0)
    var pickedGreen by mutableStateOf<Green?>(null)
    var target by mutableStateOf<P?>(null)
    var eMe by mutableStateOf<Double?>(null)
    var eGreen by mutableStateOf<Double?>(null)
    var eTarget by mutableStateOf<Double?>(null)
    var yd by mutableStateOf(prefs.getBoolean("yd", true))
    var status by mutableStateOf("GPS 찾는 중…")
    var tick by mutableIntStateOf(0)
    var phoneLabel by mutableStateOf<String?>(null)
    var elevMissing by mutableStateOf(false)

    private var started = false
    private var loading = false
    private var loadedAt: P? = null
    private var lastElev: P? = null
    private var manualUntil = 0L

    val hole: Hole? get() = course?.holes?.getOrNull(holeIdx)
    val green: Green? get() = pickedGreen ?: hole?.green

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            r.lastLocation?.let { onFix(P(it.latitude, it.longitude), it.accuracy) }
        }
    }

    /* pin and green chosen on the phone app arrive through the Wear Data Layer */
    private val dataListener = DataClient.OnDataChangedListener { events ->
        try {
            for (i in 0 until events.count) {
                val e = events.get(i)
                if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == "/golf/state") {
                    DataMapItem.fromDataItem(e.dataItem).dataMap.getString("s")?.let { applyPhone(it) }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun applyPhone(json: String) {
        try {
            val o = JSONObject(json)
            target = o.optJSONArray("t")?.let { P(it.getDouble(0), it.getDouble(1)) }
            val g = o.optJSONObject("g")
            if (g != null) {
                val c = g.getJSONArray("c")
                val cp = P(c.getDouble(0), c.getDouble(1))
                val pa = g.optJSONArray("p")
                val poly = if (pa != null && pa.length() > 2)
                    (0 until pa.length()).map { val q = pa.getJSONArray(it); P(q.getDouble(0), q.getDouble(1)) }
                else listOf(cp)
                pickedGreen = Green(poly, cp)
            } else pickedGreen = null
            phoneLabel = o.optString("n").ifEmpty { null }
            updElev()
        } catch (e: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        started = true
        try {
            val dc = Wearable.getDataClient(getApplication<Application>())
            dc.addListener(dataListener)
            dc.dataItems.addOnSuccessListener { buf ->
                try {
                    val items = ArrayList<String>()
                    for (i in 0 until buf.count) {
                        val it = buf.get(i)
                        if (it.uri.path == "/golf/state") DataMapItem.fromDataItem(it).dataMap.getString("s")?.let { s -> items.add(s) }
                    }
                    buf.release()
                    items.lastOrNull()?.let { applyPhone(it) }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
        try {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L).setMinUpdateIntervalMillis(1000L).build()
        LocationServices.getFusedLocationProviderClient(getApplication<Application>())
            .requestLocationUpdates(req, callback, Looper.getMainLooper())
        } catch (e: Throwable) {
            status = "위치를 켤 수 없어요"
        }
    }

    override fun onCleared() {
        try { Wearable.getDataClient(getApplication<Application>()).removeListener(dataListener) } catch (_: Throwable) {}
        LocationServices.getFusedLocationProviderClient(getApplication<Application>()).removeLocationUpdates(callback)
    }

    private fun onFix(p: P, acc: Float) {
        me = p
        if (course != null || !loading) status = "GPS ±${acc.roundToInt()}m"
        val la = loadedAt
        if (la == null || Geo.dist(la, p) > 1500) loadCourse(p)
        autoHole()
        val le = lastElev
        if (le == null || Geo.dist(le, p) > 4) { lastElev = p; updElev() }
    }

    fun loadCourse(p: P? = me) {
        if (p == null || loading) return
        loading = true
        status = "골프장 정보 찾는 중…"
        viewModelScope.launch {
            val c = withContext(Dispatchers.IO) { Osm.load(p) }
            loading = false
            loadedAt = p
            if (c != null) {
                course = c; holeIdx = 0; pickedGreen = null; target = null
                status = if (c.holes.isNotEmpty()) "${c.name} · ${c.holes.size}개 홀" else "${c.name} · 지도에서 그린을 탭하세요"
                autoHole(force = true)
                updElev()
            } else status = "홀 정보 없음 · 지도에서 그린을 탭하세요"
        }
    }

    /** switch to the hole the player is standing on */
    private fun autoHole(force: Boolean = false) {
        val c = course ?: return
        val p = me ?: return
        if (c.holes.isEmpty() || (!force && System.currentTimeMillis() < manualUntil) || pickedGreen != null) return
        var best = -1; var bd = Double.MAX_VALUE
        c.holes.forEachIndexed { i, h -> val d = Geo.lineDist(p, h.line); if (d < bd) { bd = d; best = i } }
        if (best < 0 || best == holeIdx || bd > 45) return
        val cur = c.holes.getOrNull(holeIdx)
        if (!force && cur != null && Geo.lineDist(p, cur.line) < bd + 15) return
        holeIdx = best; target = null
        updElev()
    }

    fun step(d: Int) {
        val n = course?.holes?.size ?: 0
        if (n == 0) return
        holeIdx = (holeIdx + d + n) % n
        pickedGreen = null; target = null; phoneLabel = null
        manualUntil = System.currentTimeMillis() + 180_000
        updElev()
    }

    fun tap(p: P) {
        val g = course?.greens?.firstOrNull { Geo.inPoly(p, it.poly) }
        if (g != null && g !== hole?.green) { pickedGreen = g; target = null }
        else if (g != null) { pickedGreen = null; target = null }
        else target = p
        updElev()
    }

    fun clearTarget() { target = null }

    fun toggleUnit() { yd = !yd; prefs.edit().putBoolean("yd", yd).apply() }

    private fun updElev() {
        val m = me; val g = green; val t = target
        viewModelScope.launch {
            eMe = m?.let { Elev.get(it) }
            eGreen = g?.let { Elev.get(it.c) }
            eTarget = t?.let { Elev.get(it) }
            elevMissing = m != null && (eMe == null || (g != null && eGreen == null))
        }
    }

    /* ---- numbers for the screens ---- */
    fun unit() = if (yd) "yd" else "m"
    fun fmt(m: Double?) = if (m == null) "—" else (if (yd) m * 1.09361 else m).roundToInt().toString()

    data class GreenDist(val front: Double?, val center: Double?, val back: Double?)

    fun greenDist(): GreenDist {
        val m = me ?: return GreenDist(null, null, null)
        val g = green ?: return GreenDist(null, null, null)
        val c = Geo.dist(m, g.c)
        if (g.poly.size > 2 && !Geo.inPoly(m, g.poly)) {
            val (f, b) = Geo.frontBack(m, g.poly, g.c)
            return GreenDist(f, c, b)
        }
        return GreenDist(null, c, null)
    }

    /** "공략 158 ↑5" : straight distance plus height difference */
    fun playsLike(d: Double?, to: Double?): String? {
        val from = eMe
        if (d == null || from == null || to == null) return null
        val dh = to - from
        val slope = when {
            abs(dh) < 1 -> "평지"
            dh > 0 -> "↑" + fmt(dh)
            else -> "↓" + fmt(-dh)
        }
        return "공략 ${fmt(d + dh)} $slope"
    }

    fun holeLabel(): String {
        val h = hole
        return when {
            phoneLabel != null && pickedGreen != null -> "휴대폰 · $phoneLabel"
            pickedGreen != null -> "선택한 그린"
            h != null -> "${h.ref}번 홀 · 파${h.par}"
            course != null -> course!!.name
            else -> "골프거리"
        }
    }

    fun redraw() { tick++ }

    /** text under the big number: plays-like distance, or why it is missing */
    fun playsLine(d: Double?, to: Double?): String = playsLike(d, to) ?: when {
        d == null -> ""
        elevMissing -> "고저차 정보 없음 (인터넷 확인)"
        else -> "고저차 계산 중…"
    }
}

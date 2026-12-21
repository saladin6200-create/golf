package io.github.saladin.golfwatch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class P(val lat: Double, val lon: Double)

object Geo {
    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI

    fun dist(a: P, b: P): Double {
        val dLa = rad(b.lat - a.lat)
        val dLo = rad(b.lon - a.lon)
        val h = sin(dLa / 2).pow(2) + cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLo / 2).pow(2)
        return 2 * 6371000 * asin(sqrt(h))
    }

    fun bearing(a: P, b: P): Double {
        val y = sin(rad(b.lon - a.lon)) * cos(rad(b.lat))
        val x = cos(rad(a.lat)) * sin(rad(b.lat)) - sin(rad(a.lat)) * cos(rad(b.lat)) * cos(rad(b.lon - a.lon))
        return (deg(atan2(y, x)) + 360) % 360
    }

    fun mid(a: P, b: P) = P((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)

    /** local metres east / north of origin */
    private fun xy(p: P, o: P) = doubleArrayOf((p.lon - o.lon) * cos(rad(o.lat)) * 111320, (p.lat - o.lat) * 110540)

    fun centroid(poly: List<P>): P {
        val o = poly[0]
        val pts = poly.map { xy(it, o) }
        var a = 0.0; var x = 0.0; var y = 0.0
        for (i in pts.indices) {
            val p1 = pts[i]; val p2 = pts[(i + 1) % pts.size]
            val c = p1[0] * p2[1] - p2[0] * p1[1]
            a += c; x += (p1[0] + p2[0]) * c; y += (p1[1] + p2[1]) * c
        }
        if (abs(a) < 1e-6) return P(poly.sumOf { it.lat } / poly.size, poly.sumOf { it.lon } / poly.size)
        x /= 3 * a; y /= 3 * a
        return P(o.lat + y / 110540, o.lon + x / (cos(rad(o.lat)) * 111320))
    }

    fun inPoly(p: P, poly: List<P>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) &&
                p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
            j = i
        }
        return inside
    }

    fun lineDist(p: P, line: List<P>): Double {
        val pts = line.map { xy(it, p) }
        if (pts.size == 1) return hypot(pts[0][0], pts[0][1])
        var m = Double.MAX_VALUE
        for (i in 0 until pts.size - 1) {
            val ax = pts[i][0]; val ay = pts[i][1]; val bx = pts[i + 1][0]; val by = pts[i + 1][1]
            val dx = bx - ax; val dy = by - ay; val l = dx * dx + dy * dy
            val t = if (l == 0.0) 0.0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / l))
            m = min(m, hypot(ax + t * dx, ay + t * dy))
        }
        return m
    }

    /** where the line from [from] toward [toward] enters and leaves the green */
    fun frontBack(from: P, poly: List<P>, toward: P): Pair<Double, Double> {
        val pts = poly.map { xy(it, from) }
        val t = xy(toward, from)
        val len = hypot(t[0], t[1]).takeIf { it > 0 } ?: 1.0
        val d = doubleArrayOf(t[0] / len, t[1] / len)
        val hits = ArrayList<Double>()
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val e = doubleArrayOf(b[0] - a[0], b[1] - a[1])
            val den = d[0] * e[1] - d[1] * e[0]
            if (abs(den) < 1e-9) continue
            val tt = (a[0] * e[1] - a[1] * e[0]) / den
            val u = (a[0] * d[1] - a[1] * d[0]) / den
            if (u in 0.0..1.0 && tt > 0) hits.add(tt)
        }
        if (hits.size >= 2) return Pair(hits.min(), hits.max())
        val ds = pts.map { hypot(it[0], it[1]) }
        return Pair(ds.min(), ds.max())
    }

    /* Web Mercator pixel coordinates (256 px tiles) */
    fun worldX(p: P, z: Int) = (p.lon + 180) / 360 * 256 * 2.0.pow(z)
    fun worldY(p: P, z: Int): Double {
        val lr = rad(p.lat)
        return (1 - ln(tan(lr) + 1 / cos(lr)) / PI) / 2 * 256 * 2.0.pow(z)
    }
    fun fromWorld(x: Double, y: Double, z: Int): P {
        val n = 256 * 2.0.pow(z)
        return P(deg(atan(sinh(PI * (1 - 2 * y / n)))), x / n * 360 - 180)
    }
}

package io.github.saladin.golfwatch

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private val Ink = Color.White
private val Soft = Color(0xFFB9D4C6)
private val Accent = Color(0xFFFFD23F)
private val GreenC = Color(0xFF7CFC9A)
private val Panel = Color(0xFF0F3D2E)

class MainActivity : ComponentActivity() {
    private val vm by viewModels<GolfVm>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val crash = getSharedPreferences("crash", 0).getString("last", null)
        if (crash != null) {
            setContent { CrashScreen(crash) { getSharedPreferences("crash", 0).edit().remove("last").commit(); recreate() } }
            return
        }
        setContent { App(vm) }
    }
}

/** shows the last error so it can be photographed and sent */
@Composable
fun CrashScreen(text: String, clear: () -> Unit) {
    MaterialTheme {
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 22.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item { Text("오류가 났어요. 이 화면을 찍어 보내 주세요", color = Accent, fontSize = 13.sp, textAlign = TextAlign.Center) }
            item { Spacer(Modifier.height(6.dp)) }
            item { Pill("지우고 다시 켜기", onClick = clear) }
            item { Spacer(Modifier.height(6.dp)) }
            item { Text(text, color = Ink, fontSize = 9.sp) }
        }
    }
}

@Composable
fun App(vm: GolfVm) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res.values.any { it }
    }
    LaunchedEffect(granted) {
        if (granted) vm.start()
        else launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    var showMap by remember { mutableStateOf(false) }
    MaterialTheme {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (!granted) Text("위치 권한을 허용해 주세요", color = Ink, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(24.dp))
            else if (showMap) MapScreen(vm) { showMap = false }
            else MainScreen(vm) { showMap = true }
        }
    }
}

@Composable
private fun Pill(text: String, bg: Color = Panel, fg: Color = Ink, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun RoundBtn(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(40.dp).clip(CircleShape).background(Color(0xCC0B2A20)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun MainScreen(vm: GolfVm, openMap: () -> Unit) {
    val g = vm.greenDist()
    val t = vm.target
    val me = vm.me
    Column(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("‹", color = Soft, fontSize = 22.sp, modifier = Modifier.clickable { vm.step(-1) }.padding(horizontal = 10.dp))
            Text(vm.holeLabel(), color = Soft, fontSize = 13.sp, maxLines = 1)
            Text("›", color = Soft, fontSize = 22.sp, modifier = Modifier.clickable { vm.step(1) }.padding(horizontal = 10.dp))
        }
        if (t != null) {
            val dt = me?.let { Geo.dist(it, t) }
            val left = vm.green?.let { Geo.dist(t, it.c) }
            Text(if (vm.phoneLabel != null) "휴대폰 핀까지" else "찍은 지점까지", color = Accent, fontSize = 12.sp)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable { vm.toggleUnit() }) {
                Text(vm.fmt(dt), color = Accent, fontSize = 52.sp, fontWeight = FontWeight.Bold)
                Text(vm.unit(), color = Soft, fontSize = 14.sp, modifier = Modifier.padding(start = 3.dp, bottom = 10.dp))
            }
            Text("거기서 그린까지 ${vm.fmt(left)} · 그린 ${vm.fmt(g.center)}", color = Soft, fontSize = 13.sp)
            Text(vm.playsLine(dt, vm.eTarget), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row {
                Pill("지도", bg = Accent, fg = Color(0xFF1D1A00), onClick = openMap)
                Spacer(Modifier.size(6.dp))
                Pill("그린 보기") { vm.clearTarget() }
            }
        } else {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable { vm.toggleUnit() }) {
                Text(vm.fmt(g.center), color = Ink, fontSize = 54.sp, fontWeight = FontWeight.Bold)
                Text(vm.unit(), color = Soft, fontSize = 14.sp, modifier = Modifier.padding(start = 3.dp, bottom = 10.dp))
            }
            Text("앞 ${vm.fmt(g.front)} · 뒤 ${vm.fmt(g.back)}", color = Soft, fontSize = 14.sp)
            Text(vm.playsLine(g.center, vm.eGreen), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Pill("지도", bg = Accent, fg = Color(0xFF1D1A00), onClick = openMap)
        }
        Spacer(Modifier.height(6.dp))
        Text(vm.status, color = Color(0xFF8AA79A), fontSize = 10.sp, maxLines = 1,
            modifier = Modifier.clickable { if (vm.course == null) vm.loadCourse() })
    }
}

@Composable
fun MapScreen(vm: GolfVm, close: () -> Unit) {
    BackHandler(onBack = close)
    var zoomAdj by remember { mutableDoubleStateOf(0.0) }
    var panE by remember { mutableDoubleStateOf(0.0) } // metres the map was dragged east
    var panN by remember { mutableDoubleStateOf(0.0) } // and north
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    @Suppress("UNUSED_VARIABLE") val tick = vm.tick // redraw when a tile arrives

    val me = vm.me
    val green = vm.green
    val target = vm.target

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onRotaryScrollEvent { zoomAdj = (zoomAdj - it.verticalScrollPixels / 120.0).coerceIn(-4.0, 4.0); true }
            .focusRequester(focus).focusable()
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val base = when {
            me != null && green != null -> Geo.mid(me, green.c)
            me != null -> me
            green != null -> green.c
            else -> null
        }
        val center = base?.let { P(it.lat + panN / 110540, it.lon + panE / (111320 * cos(it.lat * PI / 180))) }
        val rot = if (me != null && green != null) Geo.bearing(me, green.c) else 0.0
        val span = if (me != null && green != null) max(Geo.dist(me, green.c), 40.0) else 300.0
        val lat = center?.lat ?: 37.0
        val z = (ln(156543.03 * cos(lat * PI / 180) * 0.62 * min(w, h) / span) / ln(2.0) + zoomAdj).coerceIn(12.0, 19.8)
        val tz = floor(z).toInt().coerceAtMost(19)
        val sc = 2.0.pow(z - tz)

        if (center == null) {
            Text("위치를 찾는 중…", color = Ink, modifier = Modifier.align(Alignment.Center))
        } else {
            val cx = Geo.worldX(center, tz)
            val cy = Geo.worldY(center, tz)
            val r = rot * PI / 180
            // latest view values, read by the gesture handlers without restarting them
            val view = rememberUpdatedState(doubleArrayOf(cx, cy, sc, tz.toDouble(), r, center.lat))
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { o ->
                            val v = view.value
                            val dx = o.x - w / 2; val dy = o.y - h / 2
                            val lx = dx * cos(v[4]) - dy * sin(v[4])
                            val ly = dx * sin(v[4]) + dy * cos(v[4])
                            vm.tap(Geo.fromWorld(v[0] + lx / v[2], v[1] + ly / v[2], v[3].toInt()))
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, d ->
                            change.consume()
                            val v = view.value
                            val lx = d.x * cos(v[4]) - d.y * sin(v[4])
                            val ly = d.x * sin(v[4]) + d.y * cos(v[4])
                            val mpp = 156543.03 * cos(v[5] * PI / 180) / 2.0.pow(v[3]) / v[2]
                            panE -= lx * mpp
                            panN += ly * mpp
                        }
                    }
            ) {
                fun scr(p: P) = Offset((w / 2 + (Geo.worldX(p, tz) - cx) * sc).toFloat(), (h / 2 + (Geo.worldY(p, tz) - cy) * sc).toFloat())
                rotate(-rot.toFloat(), pivot = Offset(w / 2, h / 2)) {
                    val rad = hypot(w.toDouble(), h.toDouble()) / 2 / sc
                    val size = (256 * sc).toInt() + 1
                    for (tx in floor((cx - rad) / 256).toInt()..floor((cx + rad) / 256).toInt()) {
                        for (ty in floor((cy - rad) / 256).toInt()..floor((cy + rad) / 256).toInt()) {
                            val img = Tiles.get(tz, tx, ty) { vm.redraw() } ?: continue
                            val ox = (w / 2 + (tx * 256 - cx) * sc).toInt()
                            val oy = (h / 2 + (ty * 256 - cy) * sc).toInt()
                            drawImage(img, dstOffset = IntOffset(ox, oy), dstSize = IntSize(size, size))
                        }
                    }
                    vm.course?.greens?.forEach { g ->
                        val path = Path()
                        g.poly.forEachIndexed { i, p -> val s = scr(p); if (i == 0) path.moveTo(s.x, s.y) else path.lineTo(s.x, s.y) }
                        path.close()
                        val cur = g === green
                        drawPath(path, GreenC.copy(alpha = if (cur) .3f else .12f))
                        drawPath(path, GreenC, style = Stroke(if (cur) 3f else 1.5f))
                    }
                    if (me != null && green != null && target == null) drawLine(Ink, scr(me), scr(green.c), 3f)
                    if (target != null) {
                        val t = scr(target)
                        if (me != null) drawLine(Accent, scr(me), t, 3f)
                        if (green != null) drawLine(Accent, t, scr(green.c), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                        drawCircle(Accent, 9f, t, style = Stroke(3f))
                    }
                    green?.let {
                        val s = scr(it.c)
                        drawCircle(Color.White, 7f, s)
                        drawCircle(Color(0xFFFF3B30), 4.5f, s)
                    }
                    me?.let {
                        val s = scr(it)
                        drawCircle(Color.White, 10f, s)
                        drawCircle(Color(0xFF2F8CFF), 7f, s)
                    }
                }
            }
        }

        // information panel at the bottom of the round screen
        val info: Pair<String, String?> = if (target != null) {
            val dt = me?.let { Geo.dist(it, target) }
            val left = green?.let { Geo.dist(target, it.c) }
            Pair("목표 ${vm.fmt(dt)} · 남은 ${vm.fmt(left)}", vm.playsLike(dt, vm.eTarget))
        } else {
            val c = vm.greenDist().center
            Pair(if (c != null) "그린 ${vm.fmt(c)}${vm.unit()}" else "그린을 탭하세요", vm.playsLike(c, vm.eGreen))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0xD90B2A20)).clickable { vm.clearTarget() }.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(info.first, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            info.second?.let { Text(it, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        Row(Modifier.align(Alignment.TopCenter).padding(top = 10.dp)) {
            if (panE != 0.0 || panN != 0.0) {
                RoundBtn("◎") { panE = 0.0; panN = 0.0 }
                Spacer(Modifier.size(6.dp))
            }
            RoundBtn("✕", onClick = close)
        }
        RoundBtn("+", Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) { zoomAdj = (zoomAdj + 0.7).coerceAtMost(4.0) }
        RoundBtn("−", Modifier.align(Alignment.CenterStart).padding(start = 6.dp)) { zoomAdj = (zoomAdj - 0.7).coerceAtLeast(-4.0) }
    }
}

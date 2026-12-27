package org.openride.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private fun kilometre(metres: Double) = String.format(Locale.getDefault(), "%.2f", metres / 1000)
private fun duration(seconds: Long): String = if (seconds >= 3600) "${seconds / 3600} 时 ${seconds % 3600 / 60} 分" else "${seconds / 60} 分 ${seconds % 60} 秒"
private fun localDate(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
private fun clock(time: Long): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

@Composable
internal fun AdditionSettingsPanel() {
    val context = LocalContext.current
    val additions = context.rideAdditions
    val settings by additions.settings.collectAsState()
    val issue by additions.trackingIssue.collectAsState()
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> additions.connectionEnabled(granted) }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    Text("实时通知与骑行", style = MaterialTheme.typography.titleLarge)
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("连接实时胶囊", style = MaterialTheme.typography.titleMedium)
                    Text("连接车辆后显示实时通知，可直接鸣笛寻车。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(settings.liveConnection, onCheckedChange = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else additions.connectionEnabled(enabled)
                })
            }
            TextButton(onClick = {
                val intent = LiveNotificationCompat.settings(context)
                runCatching { context.startActivity(intent) }.onFailure { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
            }) { Text("打开系统实时通知设置") }
            CapsuleCompatibilityPanel(settings.vendorCapsule)
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("上电后自动记录骑行", style = MaterialTheme.typography.titleMedium)
                    Text("车辆上电后使用手机 GPS 自动记录。需要开启定位并始终允许定位。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(settings.automaticJourney, onCheckedChange = { enabled ->
                    additions.automaticEnabled(enabled)
                    if (enabled && (!RideAdditions.locationGranted(context) || !RideAdditions.notificationsGranted(context))) {
                        val requested = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= 33) requested.add(Manifest.permission.POST_NOTIFICATIONS)
                        location.launch(requested.toTypedArray())
                    }
                })
            }
            if (settings.automaticJourney) {
                Text("首次设置后，请在下一次车辆上电时验证自动记录。GPS 数据缺失时只保留实际取得的轨迹。", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("定位权限 → 始终允许") }
            }
            issue?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun CapsuleCompatibilityPanel(extensions: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val family = remember { LiveNotificationCompat.family() }
    var report by remember { mutableStateOf(LiveNotificationCompat.status(context)) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    fun sendTest() {
        testMessage = if (LiveNotificationCompat.test(context)) "已发送测试通知，20 秒后自动关闭。请展开通知栏检查。"
            else "请先允许通知，并在车辆与骑行通知结束后测试。"
        report = LiveNotificationCompat.status(context)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) sendTest() else testMessage = "请在系统设置中允许通知后再测试。"
    }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) report = LiveNotificationCompat.status(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Text("多品牌通知 · 兼容测试版", style = MaterialTheme.typography.titleMedium)
    Text("当前设备：${family.label} · Android ${Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodyMedium)
    val explanation = when (family) {
        LiveNotificationCompat.Family.SAMSUNG -> "继续使用现有 Android 实时通知接口，由三星显示为 Now Bar。"
        LiveNotificationCompat.Family.XIAOMI -> "尝试超级岛／焦点通知扩展；需系统授予本应用相应权限。未获准时保留普通通知。"
        LiveNotificationCompat.Family.VIVO -> "尝试车机状态原子通知扩展；原子岛需厂商场景授权。未获准时保留普通通知。"
        LiveNotificationCompat.Family.OPPO -> "Android 16 及以上使用标准实时进度模板。旧版 ColorOS 的私有流体云通道尚未接入。"
        LiveNotificationCompat.Family.ANDROID -> "Android 16 及以上申请实时展示，其余系统使用普通通知。"
    }
    Text(explanation, style = MaterialTheme.typography.bodySmall)
    if (family in setOf(LiveNotificationCompat.Family.XIAOMI, LiveNotificationCompat.Family.VIVO)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("厂商胶囊扩展（测试）")
                Text("如通知显示异常，可关闭后使用标准通知。", style = MaterialTheme.typography.bodySmall)
            }
            Switch(extensions, onCheckedChange = { LiveNotificationCompat.setExtensions(context, it) })
        }
    }
    Text(report, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else sendTest()
        }) { Text("发送测试通知") }
        TextButton(onClick = { report = LiveNotificationCompat.status(context) }) { Text("刷新检测") }
    }
    testMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun JourneyPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val additions = context.rideAdditions
    val ride by context.rideRepository.settings.collectAsState()
    val revision by additions.store.revision.collectAsState()
    val active by additions.recording.collectAsState()
    val issue by additions.trackingIssue.collectAsState()
    val scope = rememberCoroutineScope()
    var day by remember { mutableStateOf(LocalDate.now()) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var opened by remember { mutableStateOf<Long?>(null) }
    var editingCharge by remember { mutableStateOf<ChargeRecord?>(null) }
    var chargeDialog by remember { mutableStateOf(false) }
    var removeJourney by remember { mutableStateOf<Journey?>(null) }
    var removeCharge by remember { mutableStateOf<ChargeRecord?>(null) }
    var pendingStart by remember { mutableStateOf(false) }
    val summary by produceState(JourneySummary(), revision, ride.selected) {
        value = withContext(Dispatchers.IO) { additions.store.summary(ride.selected) }
    }
    fun startManual() {
        JourneyRecordingService.start(context, ride.selected, false)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (pendingStart && RideAdditions.locationGranted(context) && RideAdditions.notificationsGranted(context)) startManual()
        else additions.trackingIssue.value = "骑行记录需要精确定位和通知权限"
        pendingStart = false
    }
    val points by produceState(emptyList<JourneyPoint>(), opened, revision) {
        value = opened?.let { id -> withContext(Dispatchers.IO) { additions.store.points(id) } } ?: emptyList()
    }
    if (chargeDialog) ChargeDialog(editingCharge, onDismiss = { chargeDialog = false }) { time, full ->
        chargeDialog = false
        scope.launch(Dispatchers.IO) { additions.store.charge(ride.selected, time, full, editingCharge?.id) }
    }
    removeJourney?.let { journey ->
        AlertDialog(onDismissRequest = { removeJourney = null }, title = { Text("删除这次行程？") },
            text = { Text("轨迹和对应里程会一起删除，充满后的累计里程也会重新计算。") },
            confirmButton = { TextButton(onClick = { removeJourney = null; opened = null; scope.launch(Dispatchers.IO) { additions.store.deleteJourney(journey.id) } }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { removeJourney = null }) { Text("取消") } })
    }
    removeCharge?.let { charge ->
        AlertDialog(onDismissRequest = { removeCharge = null }, title = { Text("删除这次充电？") },
            text = { Text("充满后的累计里程将使用上一条充满记录重新计算。") },
            confirmButton = { TextButton(onClick = { removeCharge = null; scope.launch(Dispatchers.IO) { additions.store.deleteCharge(charge.id) } }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { removeCharge = null }) { Text("取消") } })
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (ride.selected.isEmpty()) {
            Text("请先在车辆页面选择车辆，骑行和充电记录按车辆分别保存。")
            return@Column
        }
        val today = summary.journeys.filter { localDate(it.start) == LocalDate.now() }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("今日骑行", style = MaterialTheme.typography.titleMedium)
                Text("${kilometre(today.sumOf { it.metres })} 公里", style = MaterialTheme.typography.headlineLarge)
                Text("${today.size} 次记录 · ${duration(today.sumOf { it.durationSeconds })}")
                HorizontalDivider()
                Text("上次充满后已记录", style = MaterialTheme.typography.titleMedium)
                Text(summary.sinceFullMetres?.let { "${kilometre(it)} 公里" } ?: "尚未记录充满电", style = MaterialTheme.typography.headlineSmall)
                Text("手机定位累计，未携带手机或未开启记录的路程无法计入。", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (active != null) {
            Text("正在记录 ${active!!.name} · ${kilometre(active!!.metres)} 公里", style = MaterialTheme.typography.titleMedium)
            FilledTonalButton(onClick = { JourneyRecordingService.stop(context) }, modifier = Modifier.fillMaxWidth()) { Text("结束记录") }
        } else Button(onClick = {
            pendingStart = true
            val requests = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) requests.add(Manifest.permission.POST_NOTIFICATIONS)
            if (RideAdditions.locationGranted(context) && RideAdditions.notificationsGranted(context)) { pendingStart = false; startManual() }
            else permission.launch(requests.toTypedArray())
        }, modifier = Modifier.fillMaxWidth()) { Text("开始骑行记录") }
        issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = { editingCharge = null; chargeDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("记录充电") }
        JourneyCalendar(month, day, summary, { month = it }, { day = it; opened = null })
        Text(day.format(DateTimeFormatter.ofPattern("M 月 d 日")), style = MaterialTheme.typography.titleLarge)
        val journeys = summary.journeys.filter { localDate(it.start) == day }
        val charges = summary.charges.filter { localDate(it.time) == day }
        if (journeys.isEmpty() && charges.isEmpty()) Text("当天暂无骑行或充电记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
        journeys.forEach { journey ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { opened = if (opened == journey.id) null else journey.id }, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("${clock(journey.start)} — ${journey.end?.let(::clock) ?: "记录中"}", style = MaterialTheme.typography.titleMedium)
                            Text("${kilometre(journey.metres)} 公里 · ${duration(journey.durationSeconds)}")
                        }
                        Text(if (opened == journey.id) "收起" else "详情", color = MaterialTheme.colorScheme.primary)
                    }
                    if (opened == journey.id) {
                        Text("离线轨迹", style = MaterialTheme.typography.titleMedium)
                        RoutePlot(points)
                        Text("北向朝上 · 圆点为起终点 · 定位中断处分段显示", style = MaterialTheme.typography.bodySmall)
                        Text("速度曲线", style = MaterialTheme.typography.titleMedium)
                        SpeedPlot(points)
                        Text("移动 ${duration(journey.movingSeconds.toLong())} · 最高 ${journey.maxKmh.roundToInt()} km/h")
                        if (journey.movingSeconds > 0) Text("移动均速 ${String.format(locale, "%.1f", journey.metres / journey.movingSeconds * 3.6)} km/h")
                        Text("距离与速度经过定位漂移过滤，属于手机定位估算值。", style = MaterialTheme.typography.bodySmall)
                        if (journey.note.isNotEmpty()) Text(journey.note, style = MaterialTheme.typography.bodySmall)
                        if (journey.end != null) TextButton(onClick = { removeJourney = journey }) { Text("删除行程") }
                    }
                }
            }
        }
        charges.forEach { charge ->
            OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${clock(charge.time)} · ${if (charge.full) "已充满电" else "部分充电"}", style = MaterialTheme.typography.titleMedium)
                    Text(if (charge.full) "从此时间重新累计已记录里程" else "保留上一次充满的里程基准", style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { editingCharge = charge; chargeDialog = true }) { Text("修改") }
                        TextButton(onClick = { removeCharge = charge }) { Text("删除") }
                    }
                }
            }
        }
    }
}

@Composable
private fun JourneyCalendar(month: YearMonth, selected: LocalDate, summary: JourneySummary, onMonth: (YearMonth) -> Unit, onDay: (LocalDate) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { onMonth(month.minusMonths(1)) }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
                Text("${month.year} 年 ${month.monthValue} 月", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { onMonth(month.plusMonths(1)) }) { Text("›", style = MaterialTheme.typography.headlineSmall) }
            }
            Row { listOf("一", "二", "三", "四", "五", "六", "日").forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(it) } } }
            val offset = month.atDay(1).dayOfWeek.value - 1
            repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { column ->
                        val number = week * 7 + column - offset + 1
                        if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(58.dp))
                        else {
                            val date = month.atDay(number)
                            val distance = summary.journeys.filter { localDate(it.start) == date }.sumOf { it.metres }
                            val charged = summary.charges.any { localDate(it.time) == date }
                            Surface(onClick = { onDay(date) }, modifier = Modifier.weight(1f).heightIn(min = 58.dp), shape = RoundedCornerShape(12.dp),
                                color = if (date == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent) {
                                Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(number.toString(), fontWeight = if (date == LocalDate.now()) FontWeight.Bold else FontWeight.Normal)
                                    if (distance > 0) Text(String.format(locale, "%.1f", distance / 1000), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    if (charged) Text("充", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
            Text("日期下方显示公里数，「充」表示充电记录", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun RoutePlot(points: List<JourneyPoint>) {
    val ink = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.surfaceContainerHigh
    if (points.size < 2) { Text("等待足够的有效定位点"); return }
    Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = "本次骑行的离线轨迹图，北向朝上" }) {
        drawRoundRect(background, cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()))
        val latitude = points.map { it.latitude }.average()
        val scaleLongitude = cos(Math.toRadians(latitude))
        val xs = points.map { it.longitude * scaleLongitude }
        val ys = points.map { -it.latitude }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        val pad = 24.dp.toPx()
        val scale = min((size.width - 2 * pad) / (maxX - minX).coerceAtLeast(0.00001), (size.height - 2 * pad) / (maxY - minY).coerceAtLeast(0.00001))
        fun position(i: Int) = Offset((size.width / 2 + (xs[i] - (minX + maxX) / 2) * scale).toFloat(), (size.height / 2 + (ys[i] - (minY + maxY) / 2) * scale).toFloat())
        val path = Path()
        points.indices.forEach { i -> val p = position(i); if (i == 0 || points[i].segment) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        drawPath(path, ink, style = Stroke(3.dp.toPx()))
        drawCircle(ink.copy(alpha = 0.45f), 6.dp.toPx(), position(0))
        drawCircle(ink, 6.dp.toPx(), position(points.lastIndex))
    }
}

@Composable
private fun SpeedPlot(points: List<JourneyPoint>) {
    val ink = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    if (points.size < 2) { Text("暂无速度数据"); return }
    val maximum = max(10.0, ceil(points.maxOf { it.speedKmh } / 10) * 10)
    Text("0 — ${maximum.roundToInt()} km/h · ${clock(points.first().time)} — ${clock(points.last().time)}", style = MaterialTheme.typography.bodySmall)
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = "速度随时间变化曲线，单位公里每小时" }) {
        repeat(4) { i -> val y = size.height * i / 3; drawLine(grid, Offset(0f, y), Offset(size.width, y)) }
        val time = (points.last().time - points.first().time).coerceAtLeast(1)
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = ((p.time - points.first().time).toDouble() / time * size.width).toFloat()
            val y = (size.height * (1 - p.speedKmh / maximum)).toFloat()
            if (i == 0 || p.segment) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, ink, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun ChargeDialog(record: ChargeRecord?, onDismiss: () -> Unit, onSave: (Long, Boolean) -> Unit) {
    val initial = Instant.ofEpochMilli(record?.time ?: System.currentTimeMillis()).atZone(ZoneId.systemDefault())
    var date by remember { mutableStateOf(initial.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))) }
    var time by remember { mutableStateOf(initial.format(DateTimeFormatter.ofPattern("HH:mm"))) }
    var full by remember { mutableStateOf(record?.full ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (record == null) "记录充电" else "修改充电记录") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(date, { date = it }, label = { Text("日期 yyyy-MM-dd") }, singleLine = true)
            OutlinedTextField(time, { time = it }, label = { Text("时间 HH:mm") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(full, { full = it }); Text("这次已经充满电") }
            Text(if (full) "从此时间开始累计已记录的行驶距离。" else "记录部分充电，沿用上次充满的基准。", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(onClick = {
            val timestamp = runCatching { LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            if (timestamp == null || timestamp !in 1..System.currentTimeMillis()) error = "请输入有效的日期和时间，且不能晚于现在"
            else onSave(timestamp, full)
        }) { Text("保存") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

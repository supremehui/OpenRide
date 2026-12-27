package org.openride.app

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class AdditionSettings(val liveConnection: Boolean = false, val automaticJourney: Boolean = false, val vendorCapsule: Boolean = true)
internal val Context.rideAdditions get() = (applicationContext as RideApplication).additions

/** Observes published states only. Does not connect, scan or refresh the vehicle. */
internal class RideAdditions(private val context: Context) {
    private val preferences = context.getSharedPreferences("ride_additions", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
        android.util.Log.e("OpenRideAdditions", "Additional feature failed", error)
        trackingIssue.value = "附加功能暂时不可用，请重新打开应用"
    })
    val settings = MutableStateFlow(readSettings())
    val trackingIssue = MutableStateFlow<String?>(null)
    val recording = MutableStateFlow<Journey?>(null)
    @Volatile private var recordingNoticeOwner: JourneyRecordingService? = null
    val store = JourneyStore(context)
    private var previousPowered = false
    private var previousAddress = ""
    private var disconnectJob: Job? = null
    private var automaticStartJob: Job? = null
    private var message: String? = null
    private var messageJob: Job? = null
    private var started = false
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> settings.value = readSettings() }

    private fun readSettings() = AdditionSettings(preferences.getBoolean("live_connection", false), preferences.getBoolean("automatic_journey", false), preferences.getBoolean("vendor_capsule", true))
    fun connectionEnabled(value: Boolean) { preferences.edit().putBoolean("live_connection", value).apply() }
    fun automaticEnabled(value: Boolean) { preferences.edit().putBoolean("automatic_journey", value).apply() }
    fun start() {
        if (started) return
        started = true
        context.getSystemService(NotificationManager::class.java).cancel(5201)
        preferences.registerOnSharedPreferenceChangeListener(listener)
        scope.launch {
            withContext(Dispatchers.IO) { store.recoverInterrupted() }
            context.rideRepository.ready.filter { it }.first()
            combine(context.vehicleControl.state, context.rideRepository.settings, settings) { control, ride, extra -> Triple(control, ride, extra) }
                .collect { (control, ride, extra) ->
                    val connected = control.address == ride.selected && control.connected && ride.selected.isNotEmpty()
                    showConnection(control, connected && extra.liveConnection)
                    val active = recording.value
                    if (active?.automatic == true) {
                        if (control.address == active.address && connected) {
                            disconnectJob?.cancel(); disconnectJob = null
                            if (control.powered == false) JourneyRecordingService.stop(context, "车辆已下电")
                        } else if (disconnectJob == null) {
                            disconnectJob = scope.launch {
                                delay(120000)
                                if (recording.value?.automatic == true) JourneyRecordingService.stop(context, "蓝牙持续断开，已结束记录")
                            }
                        }
                        if (!extra.automaticJourney) JourneyRecordingService.stop(context, "已关闭自动记录")
                    }
                    val powered = connected && control.powered == true && control.error == null
                    if (powered && (!previousPowered || previousAddress != control.address) && extra.automaticJourney && active == null) {
                        automaticStartJob?.cancel()
                        automaticStartJob = scope.launch {
                            val deadline = android.os.SystemClock.elapsedRealtime() + 20000
                            while (context.vehicleControl.operating && android.os.SystemClock.elapsedRealtime() < deadline) delay(200)
                            val latest = context.vehicleControl.state.value
                            if (context.vehicleControl.operating || !latest.connected || latest.address != control.address ||
                                latest.powered != true || latest.error != null || !settings.value.automaticJourney || recording.value != null) return@launch
                            if (locationGranted(context) && notificationsGranted(context) && (Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)) {
                                JourneyRecordingService.start(context, latest.address, true)
                            } else trackingIssue.value = "自动记录需要通知、精确定位和“始终允许”定位权限。也可以在骑行页面手动开始。"
                        }
                    }
                    previousPowered = powered
                    previousAddress = control.address
                }
        }
    }
    fun result(text: String) {
        message = text
        showConnection(context.vehicleControl.state.value, settings.value.liveConnection)
        messageJob?.cancel()
        messageJob = scope.launch { delay(5000); message = null; showConnection(context.vehicleControl.state.value, settings.value.liveConnection) }
    }
    fun claimRecordingNotice(owner: JourneyRecordingService) { recordingNoticeOwner = owner }
    fun releaseRecordingNotice(owner: JourneyRecordingService) {
        if (recordingNoticeOwner !== owner) return
        recordingNoticeOwner = null
        refreshConnectionNotice()
    }
    fun refreshConnectionNotice() {
        showConnection(context.vehicleControl.state.value, settings.value.liveConnection)
    }
    private fun showConnection(control: ControlSnapshot, enabled: Boolean) {
        if (recordingNoticeOwner != null) return
        if (!enabled || !control.connected || control.address != context.rideRepository.settings.value.selected || !notificationsGranted(context)) {
            LiveNotificationCompat.cancel(context, CONNECTION_ID)
            return
        }
        val name = context.rideRepository.vehicles.value.firstOrNull { it.address == control.address }?.name ?: "爱玛车辆"
        val state = when (control.powered) { true -> "已上电"; false -> "未上电"; null -> "正在确认车辆状态" }
        val powered = control.powered == true
        val action = Intent(context, ConnectionFindService::class.java).putExtra("vehicleAddress", control.address)
            .setAction(if (powered) ConnectionFindService.POWER_OFF else ConnectionFindService.FIND)
        val button = PendingIntent.getForegroundService(context, 501, action, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = liveBuilder(context, CONNECTION_CHANNEL, "车辆连接", if (powered) "车辆已上电" else "已连接车辆", message ?: "$name · $state")
        if (!control.busy) builder.addAction(if (powered) android.R.drawable.ic_lock_power_off else android.R.drawable.ic_lock_silent_mode_off,
            if (powered) "下电" else "鸣笛寻车", button)
        LiveNotificationCompat.notify(context, CONNECTION_ID, LiveNotificationCompat.decorate(context, builder.build()))
    }
    companion object {
        const val CONNECTION_ID = 5101
        const val CONNECTION_CHANNEL = "vehicle_connection"
        fun recordingNotification(context: Context, current: Journey?, status: String, powered: Boolean): Notification {
            val distance = "%.2f".format((current?.metres ?: 0.0) / 1000)
            val title = "${if (powered) "已上电，" else ""}骑行记录中 · $distance 公里"
            val notification = liveBuilder(context, CONNECTION_CHANNEL, "车辆连接", title, status).apply {
                if (Build.VERSION.SDK_INT >= 36) setShortCriticalText("骑行中")
                current?.let { journey ->
                    setWhen(journey.start); setUsesChronometer(true); setShowWhen(true)
                    fun command(action: String, code: Int): PendingIntent {
                        val intent = Intent(context, JourneyRecordingService::class.java).setAction(action)
                            .setData(android.net.Uri.parse("openride://journey/${journey.id}/${journey.start}/$code"))
                            .putExtra("journeyId", journey.id).putExtra("journeyStart", journey.start).putExtra("address", journey.address)
                        return PendingIntent.getService(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    }
                    addAction(android.R.drawable.ic_media_pause, "结束记录", command(JourneyRecordingService.STOP, 510))
                    if (powered) addAction(android.R.drawable.ic_lock_power_off, "下电", command(JourneyRecordingService.POWER_OFF, 511))
                }
            }.build()
            return LiveNotificationCompat.decorate(context, notification)
        }
        fun locationGranted(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        fun notificationsGranted(context: Context) = (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        fun liveBuilder(context: Context, channel: String, channelName: String, title: String, text: String): Notification.Builder {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(channel, channelName, NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 500, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).apply {
                    LiveNotificationCompat.configureStyle(this, text)
                    if (Build.VERSION.SDK_INT >= 36) {
                        setShortCriticalText("已连接")
                        if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) setRequestPromotedOngoing(true)
                        else addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                    }
                }
        }
    }
}

/** Notification actions use the original serialized vehicle control entry point. */
class ConnectionFindService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
        android.util.Log.w("OpenRideAdditions", "Notification action failed", error)
        rideAdditions.result("车辆操作未完成，请查看连接状态")
        stopForeground(STOP_FOREGROUND_DETACH); rideAdditions.refreshConnectionNotice(); stopSelf()
    })
    private var running = false
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val powerOff = intent?.action == POWER_OFF
        val title = if (powerOff) "正在下电" else "鸣笛寻车"
        try { LiveNotificationCompat.startForeground(this, RideAdditions.CONNECTION_ID, LiveNotificationCompat.decorate(this,
            RideAdditions.liveBuilder(this, RideAdditions.CONNECTION_CHANNEL, "车辆连接", title, "正在发送车辆指令").build())) }
        catch (_: SecurityException) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        val address = intent?.getStringExtra("vehicleAddress")
        if (address == null || address != rideRepository.settings.value.selected || !vehicleControl.state.value.connected || vehicleControl.operating) {
            rideAdditions.result("车辆未连接或正在操作，请稍后重试")
            stopForeground(STOP_FOREGROUND_DETACH); rideAdditions.refreshConnectionNotice(); stopSelf()
            return START_NOT_STICKY
        }
        running = true
        scope.launch {
            try {
                vehicleControl.action(if (powerOff) VehicleAction.POWER_OFF else VehicleAction.FIND)
                withTimeout(17000) {
                    vehicleControl.state.filter { it.busy }.first()
                    val result = vehicleControl.state.filter { !it.busy }.first()
                    rideAdditions.result(result.error ?: result.message ?: if (powerOff) "下电操作已完成" else "寻车操作已完成")
                    if (powerOff && result.error == null && result.powered == false && rideAdditions.recording.value?.address == address)
                        JourneyRecordingService.stop(this@ConnectionFindService, "车辆已下电")
                }
            } catch (_: TimeoutCancellationException) { rideAdditions.result("车辆操作结果待确认，请查看车辆") }
            finally { running = false; stopForeground(STOP_FOREGROUND_DETACH); rideAdditions.refreshConnectionNotice(); stopSelf() }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        const val FIND = "org.openride.app.NOTIFICATION_FIND"
        const val POWER_OFF = "org.openride.app.NOTIFICATION_POWER_OFF"
    }
}

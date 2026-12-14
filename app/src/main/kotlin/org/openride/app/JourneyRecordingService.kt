package org.openride.app

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.location.*
import android.os.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import org.openride.core.JourneyFix
import org.openride.core.JourneyMotion

class JourneyRecordingService : Service(), LocationListener {
    @Volatile private var journey: Journey? = null
    private var starting = false
    @Volatile private var finishing = false
    private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var powerOffJob: Job? = null
    private var motion = JourneyMotion()
    private lateinit var locations: LocationManager
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    @Volatile private var latestStatus = "等待 GPS 定位"
    @Volatile private var lastNotice = 0L
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        locations = getSystemService(LocationManager::class.java)
        thread = HandlerThread("OpenRideJourney").apply { start() }
        worker = Handler(thread.looper)
    }
    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.hasExtra("journeyId") == true && (intent.getLongExtra("journeyId", -1) != journey?.id ||
                intent.getLongExtra("journeyStart", -1) != journey?.start || intent.getStringExtra("address") != journey?.address)) {
            if (journey == null) stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == POWER_OFF) {
            powerOff()
            return START_NOT_STICKY
        }
        if (intent?.action == STOP) {
            finish(intent.getStringExtra("reason") ?: "")
            return START_NOT_STICKY
        }
        rideAdditions.claimRecordingNotice(this)
        try { startForeground(NOTICE, notification("正在准备 GPS")) }
        catch (_: SecurityException) {
            rideAdditions.trackingIssue.value = "定位服务权限不足，请打开骑行页面重新授权"
            stopNotice()
            return START_NOT_STICKY
        }
        if (journey != null || starting) return START_NOT_STICKY
        val address = intent?.getStringExtra("address")
        if (address.isNullOrEmpty() || address != rideRepository.settings.value.selected || !RideAdditions.locationGranted(this)) {
            rideAdditions.trackingIssue.value = "请先选择车辆并授予精确定位权限"
            stopNotice()
            return START_NOT_STICKY
        }
        if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            rideAdditions.trackingIssue.value = "请开启手机定位后开始记录"
            stopNotice()
            return START_NOT_STICKY
        }
        val automatic = intent.getBooleanExtra("automatic", false)
        val name = rideRepository.vehicles.value.firstOrNull { it.address == address }?.name ?: "车辆"
        starting = true
        worker.post {
            try {
                val id = rideAdditions.store.start(address, name, automatic)
                journey = rideAdditions.store.active()?.takeIf { it.id == id }
                rideAdditions.recording.value = journey
                rideAdditions.trackingIssue.value = null
                getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
                locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this, thread.looper)
            } catch (_: Exception) {
                rideAdditions.trackingIssue.value = "无法启动定位记录，请检查定位权限"
                Handler(Looper.getMainLooper()).post { finish("定位启动失败") }
            }
        }
        return START_NOT_STICKY
    }
    override fun onLocationChanged(location: Location) {
        if (finishing) return
        val current = journey ?: return
        val elapsed = SystemClock.elapsedRealtime()
        val measured = location.elapsedRealtimeNanos / 1000000
        if (measured > elapsed || elapsed - measured > 10000 || location.isMock) return
        val fix = JourneyFix(location.latitude, location.longitude, location.time, measured,
            location.accuracy, if (location.hasSpeed()) location.speed else null)
        val sample = motion.accept(fix)
        if (sample != null) {
            try { rideAdditions.store.append(current.id, sample) }
            catch (_: Exception) {
                rideAdditions.trackingIssue.value = "无法保存轨迹，请检查手机剩余空间"
                finish("轨迹保存失败")
                return
            }
            latestStatus = if (sample.speedKmh >= 3) "正在骑行" else "等待移动"
        } else if (location.accuracy > 30) latestStatus = "定位精度较低，等待有效轨迹"
        if (elapsed - lastNotice >= 5000) {
            lastNotice = elapsed
            rideAdditions.recording.value = rideAdditions.store.active()
            getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
        }
    }
    override fun onProviderDisabled(provider: String) {
        if (finishing) return
        latestStatus = "GPS 已关闭，轨迹暂停采集"
        getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
    }
    override fun onProviderEnabled(provider: String) = Unit
    private fun notification(status: String): Notification {
        val current = rideAdditions.recording.value
        val control = vehicleControl.state.value
        return RideAdditions.recordingNotification(this, current, status, current?.address == control.address && control.powered == true)
    }
    private fun powerOff() {
        val current = journey
        if (current == null) { stopSelf(); return }
        if (finishing || powerOffJob?.isActive == true) return
        val control = vehicleControl.state.value
        if (current.address != rideRepository.settings.value.selected || control.address != current.address || !control.connected || vehicleControl.operating) {
            latestStatus = "车辆未连接或正在操作，请稍后重试"
            getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
            return
        }
        powerOffJob = actionScope.launch {
            try {
                latestStatus = "正在发送下电指令"
                getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
                vehicleControl.action(VehicleAction.POWER_OFF)
                val result = withTimeout(17000) {
                    vehicleControl.state.filter { it.busy }.first()
                    vehicleControl.state.filter { !it.busy }.first()
                }
                if (result.address == current.address && result.error == null && result.powered == false) finish("车辆已下电")
                else latestStatus = result.error ?: result.message ?: "下电结果待确认，请查看车辆"
            } catch (_: TimeoutCancellationException) { latestStatus = "下电结果待确认，请查看车辆" }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                latestStatus = "下电未完成，请检查车辆连接"
            } finally {
                if (!finishing) getSystemService(NotificationManager::class.java).notify(NOTICE, notification(latestStatus))
            }
        }
    }
    private fun stopNotice() {
        stopForeground(STOP_FOREGROUND_DETACH)
        rideAdditions.releaseRecordingNotice(this)
        stopSelf()
    }
    private fun finish(reason: String) {
        if (finishing) return
        finishing = true
        worker.post {
            runCatching { locations.removeUpdates(this) }
            runCatching { journey?.let { rideAdditions.store.finish(it.id, reason) } }
            val previous = journey
            journey = null
            if (rideAdditions.recording.value?.id == previous?.id) rideAdditions.recording.value = null
            Handler(Looper.getMainLooper()).post { stopNotice() }
        }
    }
    override fun onDestroy() {
        finishing = true
        actionScope.cancel()
        runCatching { locations.removeUpdates(this) }
        worker.post {
            runCatching { journey?.let { rideAdditions.store.finish(it.id, "定位服务已停止") } }
            val previous = journey
            journey = null
            if (rideAdditions.recording.value?.id == previous?.id) rideAdditions.recording.value = null
            Handler(Looper.getMainLooper()).post { rideAdditions.releaseRecordingNotice(this) }
        }
        thread.quitSafely()
        super.onDestroy()
    }
    companion object {
        internal const val STOP = "org.openride.app.STOP_JOURNEY"
        internal const val POWER_OFF = "org.openride.app.POWER_OFF_JOURNEY"
        private const val NOTICE = RideAdditions.CONNECTION_ID
        fun start(context: Context, address: String, automatic: Boolean) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, JourneyRecordingService::class.java)
                    .putExtra("address", address).putExtra("automatic", automatic))
            } catch (_: Exception) { context.rideAdditions.trackingIssue.value = "后台定位服务未启动，请打开骑行页面手动开始记录" }
        }
        fun stop(context: Context, reason: String = "") {
            if (context.rideAdditions.recording.value != null) context.startService(Intent(context, JourneyRecordingService::class.java).setAction(STOP).putExtra("reason", reason))
        }
    }
}

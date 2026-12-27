package org.openride.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.util.Locale

/** Local notification adapters only. No cloud SDK, credentials or vehicle operations. */
internal object LiveNotificationCompat {
    enum class Family(val label: String) {
        SAMSUNG("三星 Now Bar"), XIAOMI("小米／REDMI 超级岛"),
        VIVO("vivo／iQOO 原子岛"), OPPO("OPPO／一加／realme 流体云"), ANDROID("Android 实时通知")
    }
    const val TEST_ID = 5102
    private const val TEST_CHANNEL = "live_compatibility_test"
    private const val VIVO_PREFIX = "notification.superx."
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var testEnd: Runnable? = null

    fun family(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): Family {
        val names = setOf(manufacturer.lowercase(Locale.ROOT), brand.lowercase(Locale.ROOT))
        return when {
            names.any { it in setOf("samsung") } -> Family.SAMSUNG
            names.any { it in setOf("xiaomi", "redmi", "poco") } -> Family.XIAOMI
            names.any { it in setOf("vivo", "iqoo") } -> Family.VIVO
            names.any { it in setOf("oppo", "oneplus", "realme") } -> Family.OPPO
            else -> Family.ANDROID
        }
    }

    fun extensionsEnabled(context: Context) =
        context.getSharedPreferences("ride_additions", Context.MODE_PRIVATE).getBoolean("vendor_capsule", true)

    fun setExtensions(context: Context, enabled: Boolean) {
        context.getSharedPreferences("ride_additions", Context.MODE_PRIVATE).edit().putBoolean("vendor_capsule", enabled).apply()
    }

    /** Keep Samsung's existing BigTextStyle. ColorOS gets the standard Android 16 progress template. */
    fun configureStyle(builder: Notification.Builder, text: String, target: Family = family()) {
        if (target == Family.OPPO && Build.VERSION.SDK_INT >= 36) {
            builder.setStyle(Notification.ProgressStyle().setProgressIndeterminate(true).setStyledByProgress(false))
        } else builder.setStyle(Notification.BigTextStyle().bigText(text))
    }

    /** Enrich the final notification, after the original actions and chronometer have been attached. */
    fun decorate(context: Context, source: Notification, id: Int = RideAdditions.CONNECTION_ID,
                 target: Family = family(), enabled: Boolean = extensionsEnabled(context)): Notification {
        if (!enabled || target !in setOf(Family.XIAOMI, Family.VIVO)) return source
        val notification = source.clone()
        return try {
            val title = source.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = source.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            when (target) {
                Family.XIAOMI -> xiaomi(context, notification, title, text)
                Family.VIVO -> vivo(context, notification, id, title, text)
                else -> Unit
            }
            notification
        } catch (_: RuntimeException) {
            // OEM payload construction must never interfere with the standard notification.
            source
        }
    }

    private fun xiaomi(context: Context, notification: Notification, title: String, text: String) {
        val iconKey = "miui.focus.pic_openride"
        val pic = JSONObject().put("type", 1).put("pic", iconKey)
        val words = JSONObject().put("title", title).put("content", text).put("useHighLight", false)
        val island = JSONObject().put("islandProperty", 1)
            .put("bigIslandArea", JSONObject().put("imageTextInfoLeft", JSONObject()
                .put("type", 1).put("picInfo", pic).put("textInfo", words)))
            .put("smallIslandArea", JSONObject().put("picInfo", pic))
        val params = JSONObject().put("protocol", 1).put("business", "vehicle_state")
            .put("enableFloat", false).put("islandFirstFloat", false).put("updatable", true)
            .put("filterWhenNoPermission", false).put("ticker", title).put("aodTitle", title)
            .put("tickerPic", iconKey).put("aodPic", iconKey).put("param_island", island)
            .put("baseInfo", JSONObject().put("type", 2).put("title", title).put("content", text))
        val actions = notification.actions.orEmpty()
        val actionExtras = Bundle()
        actions.forEachIndexed { index, action -> actionExtras.putParcelable("miui.focus.action_openride_$index", action) }
        actions.firstOrNull()?.let { action ->
            params.put("hintInfo", JSONObject().put("type", 1).put("title", action.title)
                .put("actionInfo", JSONObject().put("action", "miui.focus.action_openride_0")))
        }
        notification.extras.putString("miui.focus.param", JSONObject().put("param_v2", params).toString())
        notification.extras.putBundle("miui.focus.pics", Bundle().apply {
            putParcelable(iconKey, Icon.createWithResource(context, R.drawable.ic_notification))
        })
        notification.extras.putBundle("miui.focus.actions", actionExtras)
    }

    private fun vivo(context: Context, notification: Notification, id: Int, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val existing = manager.activeNotifications.any { it.id == id && it.tag == null }
        notification.extras.apply {
            putInt(VIVO_PREFIX + "operation", if (existing) 1 else 0)
            putBoolean(VIVO_PREFIX + "showNotify", true)
            putInt(VIVO_PREFIX + "template", 1)
            putString(VIVO_PREFIX + "scene", "CAR_STATE")
            putParcelable(VIVO_PREFIX + "clickResp", notification.contentIntent)
            putBundle(VIVO_PREFIX + "baseInfos", Bundle().apply {
                putParcelable(VIVO_PREFIX + "baseInfos.icon", Icon.createWithResource(context, R.drawable.ic_notification))
                putCharSequence(VIVO_PREFIX + "baseInfos.title", title)
                putCharSequence(VIVO_PREFIX + "baseInfos.content", text)
            })
        }
        // Native Notification.actions remain intact for the full notification drawer.
        // CAR_STATE rendering requires vivo's own scene authorization; no other app's identity is used.
    }

    private fun hasVendorExtras(notification: Notification) = notification.extras.keySet().any {
        it.startsWith("miui.focus.") || it.startsWith(VIVO_PREFIX)
    }

    internal fun standardFallback(notification: Notification): Notification = notification.clone().apply {
        extras.keySet().filter { it.startsWith("miui.focus.") || it.startsWith(VIVO_PREFIX) }.forEach(extras::remove)
    }

    /** A rejected OEM extension must not take away the ordinary actionable notification. */
    fun notify(context: Context, id: Int, notification: Notification) {
        if (id == RideAdditions.CONNECTION_ID) stopPreview(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        try { manager.notify(id, notification) }
        catch (error: RuntimeException) {
            if (!hasVendorExtras(notification)) throw error
            manager.notify(id, standardFallback(notification))
        }
    }

    fun startForeground(service: Service, id: Int, notification: Notification) {
        if (id == RideAdditions.CONNECTION_ID) stopPreview(service)
        try { service.startForeground(id, notification) }
        catch (error: RuntimeException) {
            if (!hasVendorExtras(notification)) throw error
            service.startForeground(id, standardFallback(notification))
        }
    }

    private fun stopPreview(context: Context) {
        testEnd?.let { main.removeCallbacks(it) }
        testEnd = null
        cancel(context, TEST_ID)
    }

    fun cancel(context: Context, id: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (family() == Family.VIVO) {
            val active = runCatching { manager.activeNotifications.firstOrNull { it.id == id && it.tag == null }?.notification }.getOrNull()
            if (active?.extras?.containsKey(VIVO_PREFIX + "operation") == true) {
                runCatching {
                    val end = active.clone()
                    end.extras.putInt(VIVO_PREFIX + "operation", 2)
                    end.extras.putBoolean(VIVO_PREFIX + "showNotify", false)
                    manager.notify(id, end)
                }
            }
        }
        manager.cancel(id)
    }

    fun test(context: Context): Boolean {
        if (!RideAdditions.notificationsGranted(context)) return false
        // Never add a second Live Update alongside an active vehicle/recording notification.
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.activeNotifications.any { it.id == RideAdditions.CONNECTION_ID }) return false
        manager.createNotificationChannel(NotificationChannel(TEST_CHANNEL, "实时通知兼容性测试", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(context, TEST_ID, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = RideAdditions.liveBuilder(context, TEST_CHANNEL, "实时通知兼容性测试",
            "OpenRide 实时通知测试", "20 秒后自动关闭，不执行车辆操作")
            .setTimeoutAfter(20000).addAction(android.R.drawable.ic_menu_view, "打开应用", open)
        if (Build.VERSION.SDK_INT >= 36) builder.setShortCriticalText("测试")
        notify(context, TEST_ID, decorate(context, builder.build(), TEST_ID))
        testEnd?.let { main.removeCallbacks(it) }
        val application = context.applicationContext
        testEnd = Runnable { testEnd = null; cancel(application, TEST_ID) }.also { main.postDelayed(it, 20000) }
        return true
    }

    fun settings(context: Context): Intent {
        val promoted = Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS")
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        return when {
            Build.VERSION.SDK_INT >= 36 && promoted.resolveActivity(context.packageManager) != null -> promoted
            notifications.resolveActivity(context.packageManager) != null -> notifications
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
        }
    }

    fun status(context: Context): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val permission = if (RideAdditions.notificationsGranted(context)) "通知已允许" else "通知未允许"
        val standard = if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
            if (manager.canPostPromotedNotifications()) "系统允许原生实时通知" else "系统尚未允许原生实时通知"
        } else if (Build.VERSION.SDK_INT >= 36) "Android 16，实时展示由系统决定" else "Android 16 以下，使用厂商扩展或普通通知"
        val active = manager.activeNotifications.filter { it.id in setOf(RideAdditions.CONNECTION_ID, TEST_ID) }
        val promoted = if (Build.VERSION.SDK_INT >= 36) active.any { it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0 } else false
        val shown = when {
            promoted -> "检测到系统已提升实时展示"
            active.isNotEmpty() -> "已发布通知；厂商胶囊展示需实际查看"
            else -> "当前没有车辆或测试通知"
        }
        return "$permission · $standard\n$shown"
    }
}

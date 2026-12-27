package org.openride.app

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Builds OEM payloads without invoking the vehicle, spoofing brands or requiring vendor privileges. */
@RunWith(AndroidJUnit4::class)
class LiveNotificationCompatTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun source(): Notification = RideAdditions.liveBuilder(context, "compat_regression", "Compat test", "已上电，骑行记录中 · 1.23 公里", "等待移动")
        .setWhen(1700000000000L).setUsesChronometer(true)
        .addAction(android.R.drawable.ic_media_pause, "结束记录", PendingIntent.getService(context, 9001,
            Intent(context, JourneyRecordingService::class.java).setAction(JourneyRecordingService.STOP), PendingIntent.FLAG_IMMUTABLE))
        .addAction(android.R.drawable.ic_lock_power_off, "下电", PendingIntent.getService(context, 9002,
            Intent(context, JourneyRecordingService::class.java).setAction(JourneyRecordingService.POWER_OFF), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun preservesActionsAndTimer(before: Notification, after: Notification) {
        assertEquals(before.channelId, after.channelId)
        assertEquals(before.`when`, after.`when`)
        assertEquals(before.contentIntent, after.contentIntent)
        assertTrue(after.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(listOf("结束记录", "下电"), after.actions.map { it.title.toString() })
        assertEquals(before.actions.map { it.actionIntent }, after.actions.map { it.actionIntent })
        assertTrue(after.actions.all { it.actionIntent.creatorPackage == context.packageName })
    }

    @Test fun samsungAndStandardKeepTheExistingNotification() {
        val original = source()
        for (target in listOf(LiveNotificationCompat.Family.SAMSUNG, LiveNotificationCompat.Family.ANDROID, LiveNotificationCompat.Family.OPPO))
            assertSame(original, LiveNotificationCompat.decorate(context, original, target = target, enabled = true))
        assertFalse(original.extras.containsKey("miui.focus.param"))
        assertFalse(original.extras.containsKey("notification.superx.operation"))
    }

    @Test fun xiaomiUsesOwnActionsAndAllowsRegularFallback() {
        val original = source()
        val decorated = LiveNotificationCompat.decorate(context, original, target = LiveNotificationCompat.Family.XIAOMI, enabled = true)
        preservesActionsAndTimer(original, decorated)
        assertFalse(original.extras.containsKey("miui.focus.param"))
        val payload = JSONObject(decorated.extras.getString("miui.focus.param")!!).getJSONObject("param_v2")
        assertFalse(payload.getBoolean("filterWhenNoPermission"))
        assertFalse(payload.getBoolean("enableFloat"))
        assertTrue(payload.getBoolean("updatable"))
        assertEquals("vehicle_state", payload.getString("business"))
        val pictures = decorated.extras.getBundle("miui.focus.pics")!!
        assertTrue(pictures.containsKey(payload.getString("tickerPic")))
        val actions = decorated.extras.getBundle("miui.focus.actions")!!
        assertEquals(2, actions.keySet().size)
        assertTrue(actions.containsKey(payload.getJSONObject("hintInfo").getJSONObject("actionInfo").getString("action")))
    }

    @Test fun vivoUsesVehicleSceneAndRetainsNativeControls() {
        val original = source()
        val decorated = LiveNotificationCompat.decorate(context, original, id = 23991, target = LiveNotificationCompat.Family.VIVO, enabled = true)
        preservesActionsAndTimer(original, decorated)
        assertFalse(original.extras.containsKey("notification.superx.operation"))
        assertEquals(0, decorated.extras.getInt("notification.superx.operation"))
        assertEquals("CAR_STATE", decorated.extras.getString("notification.superx.scene"))
        assertTrue(decorated.extras.getBoolean("notification.superx.showNotify"))
        val base = decorated.extras.getBundle("notification.superx.baseInfos")!!
        assertEquals(original.extras.getCharSequence(Notification.EXTRA_TITLE), base.getCharSequence("notification.superx.baseInfos.title"))
    }

    @Test fun extensionSwitchFallsBackWithoutModifyingSource() {
        val original = source()
        for (target in listOf(LiveNotificationCompat.Family.XIAOMI, LiveNotificationCompat.Family.VIVO))
            assertSame(original, LiveNotificationCompat.decorate(context, original, target = target, enabled = false))
    }

    @Test fun rejectedVendorPayloadCanBeStrippedWithoutRemovingControls() {
        val original = source()
        for (target in listOf(LiveNotificationCompat.Family.XIAOMI, LiveNotificationCompat.Family.VIVO)) {
            val decorated = LiveNotificationCompat.decorate(context, original, id = 23991, target = target, enabled = true)
            val fallback = LiveNotificationCompat.standardFallback(decorated)
            preservesActionsAndTimer(original, fallback)
            assertFalse(fallback.extras.keySet().any { it.startsWith("miui.focus.") || it.startsWith("notification.superx.") })
        }
    }

    @Test fun oppoTemplateAndSamsungTemplateAreIsolated() {
        val builder = RideAdditions.liveBuilder(context, "compat_regression", "Compat test", "骑行记录中", "等待移动")
        LiveNotificationCompat.configureStyle(builder, "等待移动", LiveNotificationCompat.Family.SAMSUNG)
        assertEquals(Notification.BigTextStyle::class.java.name, builder.build().extras.getString(Notification.EXTRA_TEMPLATE))
        LiveNotificationCompat.configureStyle(builder, "等待移动", LiveNotificationCompat.Family.OPPO)
        if (Build.VERSION.SDK_INT >= 36) {
            val notification = builder.build()
            assertEquals(Notification.ProgressStyle::class.java.name, notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertTrue(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        } else assertEquals(Notification.BigTextStyle::class.java.name, builder.build().extras.getString(Notification.EXTRA_TEMPLATE))
    }
}

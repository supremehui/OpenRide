// Custom fork tests. Coordinates and device addresses below are synthetic fixtures.
package org.openride.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.openride.core.JourneyFix
import org.openride.core.JourneySample
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class JourneyStoreTest {
    @Test fun poweredRideNotificationKeepsTimerAndReplacesFindWithStopAndPowerOff() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val start = System.currentTimeMillis() - 60000
        val journey = Journey(42, "AA:BB:CC:DD:EE:FF", "Test", start, null, 1230.0, 50.0, 20.0, true, "")
        val notification = RideAdditions.recordingNotification(context, journey, "等待移动", true)
        assertEquals(RideAdditions.CONNECTION_CHANNEL, notification.channelId)
        assertTrue(notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString().startsWith("已上电，骑行记录中"))
        assertEquals("等待移动", notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
        assertEquals(start, notification.`when`)
        assertTrue(notification.extras.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(listOf("结束记录", "下电"), notification.actions.map { it.title.toString() })
        val unpowered = RideAdditions.recordingNotification(context, journey, "等待移动", false)
        assertEquals(listOf("结束记录"), unpowered.actions.map { it.title.toString() })
    }
    @Test fun nativeLiveNotificationMeetsSystemCharacteristics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val channel = "journey_test_live"
        try {
            val notification = RideAdditions.liveBuilder(context, channel, "Test", "已连接车辆", "未上电").build()
            assertTrue(notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
            if (android.os.Build.VERSION.SDK_INT >= 36 && android.os.Build.VERSION.SDK_INT_FULL >= android.os.Build.VERSION_CODES_FULL.BAKLAVA_1) {
                assertTrue(notification.hasPromotableCharacteristics())
                android.util.Log.i("OpenRideAddonQA", "promotedAllowed=" + context.getSystemService(android.app.NotificationManager::class.java).canPostPromotedNotifications())
            }
        } finally { context.getSystemService(android.app.NotificationManager::class.java).deleteNotificationChannel(channel) }
    }
    @Test fun chargeBaselineAndVehicleIsolationAndCascadeDeletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "journey-test-${UUID.randomUUID()}.db"
        val store = JourneyStore(context, file)
        try {
            val now = System.currentTimeMillis()
            val id = store.start("A", "Test A", false)
            fun sample(at: Long, metres: Double) = JourneySample(JourneyFix(31.0, 121.0, at, at, 5f, 5f), metres, 2.0, 18.0, false)
            store.append(id, sample(now - 20000, 10.0))
            store.append(id, sample(now - 5000, 20.0))
            store.finish(id)
            store.charge("A", now - 10000, true)
            store.charge("A", now - 2000, false)
            assertEquals(20.0, store.summary("A").sinceFullMetres!!, 0.001)
            assertEquals(30.0, store.summary("A").journeys.single().metres, 0.001)
            assertTrue(store.summary("B").journeys.isEmpty())
            assertNull(store.summary("B").sinceFullMetres)
            val full = store.summary("A").charges.first { it.full }
            store.charge("A", now - 30000, true, full.id)
            assertEquals(30.0, store.summary("A").sinceFullMetres!!, 0.001)
            store.deleteJourney(id)
            assertTrue(store.points(id).isEmpty())
            assertEquals(0.0, store.summary("A").sinceFullMetres!!, 0.001)
            store.deleteCharge(full.id)
            assertNull(store.summary("A").sinceFullMetres)
        } finally { store.close(); context.deleteDatabase(file) }
    }
    @Test fun interruptedSessionIsFinalizedAndClosedSessionRejectsPoints() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "journey-test-${UUID.randomUUID()}.db"
        var store = JourneyStore(context, file)
        try {
            val id = store.start("A", "Test A", true)
            assertEquals(id, store.start("B", "Test B", false))
            store.close()
            store = JourneyStore(context, file)
            store.recoverInterrupted()
            assertNull(store.active())
            assertNotNull(store.summary("A").journeys.single().end)
            val fix = JourneyFix(31.0, 121.0, System.currentTimeMillis(), 1000, 5f, 5f)
            store.append(id, JourneySample(fix, 20.0, 2.0, 36.0, false))
            assertTrue(store.points(id).isEmpty())
            assertEquals(0.0, store.summary("A").journeys.single().metres, 0.0)
        } finally { store.close(); context.deleteDatabase(file) }
    }
}

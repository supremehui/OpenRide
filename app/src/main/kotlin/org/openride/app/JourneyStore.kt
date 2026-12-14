package org.openride.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.openride.core.JourneySample

internal data class Journey(val id: Long, val address: String, val name: String,
    val start: Long, val end: Long?, val metres: Double, val movingSeconds: Double,
    val maxKmh: Double, val automatic: Boolean, val note: String) {
    val durationSeconds get() = ((end ?: System.currentTimeMillis()) - start).coerceAtLeast(0) / 1000
}
internal data class JourneyPoint(val time: Long, val latitude: Double, val longitude: Double,
    val speedKmh: Double, val segment: Boolean)
internal data class ChargeRecord(val id: Long, val address: String, val time: Long, val full: Boolean)
internal data class JourneySummary(val journeys: List<Journey> = emptyList(),
    val charges: List<ChargeRecord> = emptyList(), val sinceFullMetres: Double? = null)

internal class JourneyStore(context: Context, databaseName: String = "journeys.db") : SQLiteOpenHelper(context, databaseName, null, 1) {
    val revision = MutableStateFlow(0L)
    private var recovered = false
    init { setWriteAheadLoggingEnabled(true) }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE journey(id INTEGER PRIMARY KEY, address TEXT NOT NULL, name TEXT NOT NULL, started INTEGER NOT NULL, ended INTEGER, metres REAL NOT NULL DEFAULT 0, moving REAL NOT NULL DEFAULT 0, max_speed REAL NOT NULL DEFAULT 0, automatic INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE point(id INTEGER PRIMARY KEY, journey INTEGER NOT NULL REFERENCES journey(id) ON DELETE CASCADE, time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, metres REAL NOT NULL, speed REAL NOT NULL, segment INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX point_journey ON point(journey,time)")
        db.execSQL("CREATE INDEX journey_vehicle ON journey(address,started)")
        db.execSQL("CREATE UNIQUE INDEX one_active_journey ON journey((1)) WHERE ended IS NULL")
        db.execSQL("CREATE TABLE charge(id INTEGER PRIMARY KEY, address TEXT NOT NULL, time INTEGER NOT NULL, full INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    @Synchronized fun start(address: String, name: String, automatic: Boolean): Long {
        recoverInterrupted()
        active()?.let { return it.id }
        val values = ContentValues().apply {
            put("address", address); put("name", name); put("started", System.currentTimeMillis())
            put("automatic", if (automatic) 1 else 0)
        }
        val id = writableDatabase.insertOrThrow("journey", null, values)
        revision.update { it + 1 }
        return id
    }
    @Synchronized fun append(id: Long, sample: JourneySample) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val open = db.rawQuery("SELECT 1 FROM journey WHERE id=? AND ended IS NULL", arrayOf(id.toString())).use { it.moveToFirst() }
            if (!open) return
            val values = ContentValues().apply {
                put("journey", id); put("time", sample.fix.time); put("lat", sample.fix.latitude)
                put("lon", sample.fix.longitude); put("metres", sample.metres); put("speed", sample.speedKmh)
                put("segment", if (sample.segment) 1 else 0)
            }
            db.insertOrThrow("point", null, values)
            db.execSQL("UPDATE journey SET metres=metres+?,moving=moving+?,max_speed=MAX(max_speed,?) WHERE id=?",
                arrayOf<Any>(sample.metres, sample.seconds, sample.speedKmh, id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        revision.update { it + 1 }
    }
    @Synchronized fun finish(id: Long, note: String = "", at: Long = System.currentTimeMillis()) {
        writableDatabase.execSQL("UPDATE journey SET ended=MAX(started,?),note=? WHERE id=? AND ended IS NULL", arrayOf<Any>(at, note, id))
        revision.update { it + 1 }
    }
    @Synchronized fun recoverInterrupted() {
        if (recovered) return
        val open = active()
        if (open != null) {
            val last = readableDatabase.rawQuery("SELECT MAX(time) FROM point WHERE journey=?", arrayOf(open.id.toString())).use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else open.start
            }
            finish(open.id, "记录进程中断，已保留取得的轨迹", last)
        }
        recovered = true
    }
    @Synchronized fun active(): Journey? = readJourneys("ended IS NULL", emptyArray()).firstOrNull()
    @Synchronized fun summary(address: String): JourneySummary {
        val journeys = readJourneys("address=?", arrayOf(address))
        val charges = readableDatabase.rawQuery("SELECT id,address,time,full FROM charge WHERE address=? ORDER BY time DESC,id DESC", arrayOf(address)).use { c ->
            buildList { while (c.moveToNext()) add(ChargeRecord(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) != 0)) }
        }
        val full = charges.firstOrNull { it.full }
        val metres = full?.let {
            readableDatabase.rawQuery("SELECT COALESCE(SUM(p.metres),0) FROM point p JOIN journey j ON j.id=p.journey WHERE j.address=? AND p.time>=?", arrayOf(address, it.time.toString())).use { c -> c.moveToFirst(); c.getDouble(0) }
        }
        return JourneySummary(journeys, charges, metres)
    }
    @Synchronized fun points(id: Long): List<JourneyPoint> = readableDatabase.rawQuery("SELECT time,lat,lon,speed,segment FROM point WHERE journey=? ORDER BY id", arrayOf(id.toString())).use { c ->
        buildList { while (c.moveToNext()) add(JourneyPoint(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getInt(4) != 0)) }
    }
    @Synchronized fun charge(address: String, time: Long, full: Boolean, id: Long? = null) {
        require(address.isNotEmpty() && time in 1..System.currentTimeMillis())
        val values = ContentValues().apply { put("address", address); put("time", time); put("full", if (full) 1 else 0) }
        if (id == null) writableDatabase.insertOrThrow("charge", null, values)
        else writableDatabase.update("charge", values, "id=? AND address=?", arrayOf(id.toString(), address))
        revision.update { it + 1 }
    }
    @Synchronized fun deleteCharge(id: Long) { writableDatabase.delete("charge", "id=?", arrayOf(id.toString())); revision.update { it + 1 } }
    @Synchronized fun deleteJourney(id: Long) {
        writableDatabase.delete("journey", "id=? AND ended IS NOT NULL", arrayOf(id.toString()))
        revision.update { it + 1 }
    }
    private fun readJourneys(where: String, args: Array<String>): List<Journey> = readableDatabase.rawQuery("SELECT id,address,name,started,ended,metres,moving,max_speed,automatic,note FROM journey WHERE $where ORDER BY started DESC", args).use { c ->
        buildList { while (c.moveToNext()) add(Journey(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3),
            if (c.isNull(4)) null else c.getLong(4), c.getDouble(5), c.getDouble(6), c.getDouble(7), c.getInt(8) != 0, c.getString(9))) }
    }
}

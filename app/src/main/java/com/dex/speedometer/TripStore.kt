package com.dex.speedometer

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

internal data class TripDetails(val summary: TripSummary, val samples: List<TripSample>)

// 一条行程始终使用同一主键。即使进程被终止，下次启动仍能看到最近一次完整写入的记录。
internal class TripStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, File(context.noBackupFilesDir, "trips.db").absolutePath, null, 1,
) {
    private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val version = MutableStateFlow(0L)
    val updates = version.asStateFlow()
    private val failed = MutableStateFlow(false)
    val writeFailed = failed.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE trips (
                id TEXT PRIMARY KEY, started INTEGER NOT NULL, ended INTEGER NOT NULL,
                distance REAL NOT NULL, elapsed INTEGER NOT NULL, top_speed REAL NOT NULL,
                lean REAL, pitch REAL, accel REAL, decel REAL
            )
        """)
        db.execSQL("CREATE INDEX trips_by_start ON trips(started DESC)")
        db.execSQL("""
            CREATE TABLE samples (
                trip_id TEXT NOT NULL, offset_ms INTEGER NOT NULL, speed REAL NOT NULL,
                lean REAL, pitch REAL, accel REAL, wind TEXT NOT NULL, wind_speed REAL,
                wind_from REAL, heading REAL, accuracy REAL, PRIMARY KEY(trip_id, offset_ms)
            )
        """)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("无法迁移行程数据库 $oldVersion → $newVersion")
    }

    // 写入和读取共用同一后台队列，手动结束后立即打开历史也能读到最后一笔。
    fun save(snapshot: TripSnapshot) {
        scope.launch {
            try {
                write(snapshot)
                failed.value = false
                version.value++
            } catch (e: Exception) {
                Log.e("TripStore", "行程写入失败", e)
                failed.value = true
            }
        }
    }

    private fun write(snapshot: TripSnapshot) {
        val (t, p) = snapshot
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO trips VALUES(?,?,?,?,?,?,?,?,?,?)",
                arrayOf<Any?>(t.id, t.startMs, t.endMs, t.distanceKm, t.elapsedMs, t.maxSpeedKmh,
                    t.maxLean, t.maxPitch, t.maxAccel, t.maxDecel),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO samples VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf<Any?>(t.id, p.offsetMs, p.speedKmh, p.lean, p.pitch, p.acceleration, p.windStatus.name,
                    p.windKmh, p.windFrom, p.heading, p.accuracy),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun history(): List<TripSummary> = withContext(io) {
        readableDatabase.rawQuery("SELECT * FROM trips ORDER BY started DESC", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.summary()) }
        }
    }

    suspend fun details(id: String): TripDetails = withContext(io) {
        val db = readableDatabase
        val trip = db.rawQuery("SELECT * FROM trips WHERE id=?", arrayOf(id)).use {
            check(it.moveToFirst())
            it.summary()
        }
        val samples = db.rawQuery(
            "SELECT * FROM samples WHERE trip_id=? ORDER BY offset_ms", arrayOf(id),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(TripSample(
                        c.getLong(1), c.getFloat(2), c.number(3), c.number(4), c.number(5),
                        WindStatus.valueOf(c.getString(6)), c.number(7), c.number(8), c.number(9), c.number(10),
                    ))
                }
            }
        }
        TripDetails(trip, samples)
    }

    private fun Cursor.number(index: Int) = if (isNull(index)) null else getFloat(index)
    private fun Cursor.summary() = TripSummary(
        getString(0), getLong(1), getLong(2), getDouble(3), getLong(4), getFloat(5),
        number(6), number(7), number(8), number(9),
    )
}

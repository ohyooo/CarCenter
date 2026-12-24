package com.ohyooo.my16ada.preview

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

internal const val MILLIS_PER_DAY = 86_400_000L

internal data class RecordedFix(
    val latitude: Double, val longitude: Double, val timeMillis: Long, val offsetMillis: Long, val newSegment: Boolean,
) {
    fun valid(): Boolean = latitude.isFinite() && latitude in -90.0..90.0 &&
        longitude.isFinite() && longitude in -180.0..180.0 && timeMillis > 0 && offsetMillis >= 0
}

internal data class DrivingRecord(
    val id: Long,
    val beganAt: Long,
    val endedAt: Long,
    val durationMillis: Long,
    val gearReports: Int,
    val lastGear: String?,
    val lastGearAt: Long?,
    val pointCount: Int,
)

internal class DrivingRecordStore(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val db = object : SQLiteOpenHelper(app, "car_center_driving_records.db", null, 1) {
        override fun onCreate(connection: SQLiteDatabase) {
            connection.execSQL(
                "CREATE TABLE records (id INTEGER PRIMARY KEY AUTOINCREMENT, began INTEGER NOT NULL, " +
                    "ended INTEGER NOT NULL, duration INTEGER NOT NULL, gear_count INTEGER NOT NULL, " +
                    "last_gear TEXT, last_gear_at INTEGER, point_count INTEGER NOT NULL, points TEXT NOT NULL)"
            )
            connection.execSQL("CREATE INDEX records_time ON records(ended)")
        }

        override fun onUpgrade(connection: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("No migration defined from $oldVersion to $newVersion")
        }
    }

    fun pruneExpired(days: Int, result: (Result<Unit>) -> Unit) = run(result) {
        prune(db.writableDatabase, days, System.currentTimeMillis())
    }

    data class History(val items: List<DrivingRecord>, val more: Boolean, val selected: DrivingRecord?)

    fun history(
        retentionDays: Int, limit: Int?, selected: Long?, before: Long?, result: (Result<History>) -> Unit,
    ) = run(result) {
        val connection = db.writableDatabase
        prune(connection, retentionDays, System.currentTimeMillis())
        val items = ArrayList<DrivingRecord>()
        val more = connection.query("records", SUMMARY, before?.let { "id < ?" },
            before?.let { arrayOf(it.toString()) }, null, null, "id DESC",
            limit?.let { (it + 1).toString() }).use { cursor ->
            while (cursor.moveToNext()) {
                if (items.size == limit) return@use true
                items.add(cursor.summary())
            }
            false
        }
        History(items, more, selected?.let { id ->
            items.firstOrNull { it.id == id } ?: if (more || before != null) connection.summary(id) else null
        })
    }

    private fun SQLiteDatabase.summary(id: Long): DrivingRecord? =
        query("records", SUMMARY, "id = ?", arrayOf(id.toString()), null, null, null).use {
            if (it.moveToFirst()) it.summary() else null
        }


    class Trip {
        var id: Long? = null
        var elapsed: Long = 0
        var gap = false
    }

    fun save(
        trip: Trip, record: DrivingRecord, fixes: List<RecordedFix>, retentionDays: Int,
        canKeepPoints: () -> Boolean, result: (Result<Long?>) -> Unit,
    ) = run(result) {
        val offset = trip.elapsed
        trip.elapsed += record.durationMillis
        val gap = trip.gap
        trip.gap = true
        if (fixes.isEmpty() && record.gearReports == 0) return@run null
        val connection = db.writableDatabase
        prune(connection, retentionDays, record.endedAt)

        val previous = trip.id?.let { connection.summary(it) }
        val base = if (previous == null) 0L else offset
        trip.elapsed = base + record.durationMillis
        val points = JSONArray()
        if (fixes.isNotEmpty() && canKeepPoints()) {
            for (fix in fixes) if (fix.valid()) points.put(JSONArray().put(fix.latitude).put(fix.longitude)
                .put(fix.timeMillis).put(base + fix.offsetMillis).put(fix.newSegment || (gap && points.length() == 0)))
        }
        val json = points.toString()
        val keepPoints = points.length() != 0 && canKeepPoints()
        if (!keepPoints && record.gearReports == 0) return@run null
        val values = ContentValues().apply {
            put("began", previous?.beganAt ?: record.beganAt)
            put("ended", record.endedAt)
            put("duration", trip.elapsed)
            put("gear_count", ((previous?.gearReports ?: 0).toLong() + record.gearReports).coerceAtMost(Int.MAX_VALUE.toLong()))
            put("last_gear", record.lastGear ?: previous?.lastGear)
            put("last_gear_at", record.lastGearAt ?: previous?.lastGearAt)
            if (previous == null) {
                put("point_count", if (keepPoints) points.length() else 0)
                put("points", if (keepPoints) json else "[]")
            }
        }
        if (previous == null) {
            trip.id = connection.insertOrThrow("records", null, values)
        } else {
            connection.beginTransaction()
            try {
                check(connection.update("records", values, "id = ?", arrayOf(previous.id.toString())) == 1)

                if (keepPoints) connection.execSQL(
                    """UPDATE records SET points = CASE WHEN point_count = 0 THEN ?
                       ELSE substr(points, 1, length(points) - 1) || ',' || substr(?, 2) END,
                       point_count = point_count + ? WHERE id = ?""",
                    arrayOf<Any>(json, json, points.length(), previous.id),
                )
                connection.setTransactionSuccessful()
            } finally {
                connection.endTransaction()
            }
        }
        trip.gap = !keepPoints
        trip.id
    }

    fun points(id: Long, retentionDays: Int, result: (Result<List<RecordedFix>>) -> Unit) =
        run(result) { readPoints(id, retentionDays) }

    fun delete(ids: Set<Long>, result: (Result<Int>) -> Unit) = run(result) {
        val connection = db.writableDatabase
        connection.beginTransaction()
        try {
            var deleted = 0
            connection.compileStatement("DELETE FROM records WHERE id = ?").use { statement ->
                for (id in ids) {
                    statement.bindLong(1, id)
                    deleted += statement.executeUpdateDelete()
                }
            }
            connection.setTransactionSuccessful()
            deleted
        } finally {
            connection.endTransaction()
        }
    }

    fun exportDirectory(): File = File(app.filesDir, "driving-exports")

    fun export(id: Long, retentionDays: Int, expectedPoints: Int, canExport: () -> Boolean, result: (Result<File>) -> Unit) = run(result) {
        check(canExport()) { "Route export is no longer authorized" }
        val fixes = readPoints(id, retentionDays)
        check(fixes.isNotEmpty() && fixes.size == expectedPoints) { "Recorded route changed" }
        check(canExport()) { "Route export is no longer authorized" }
        val directory = exportDirectory()
        check(directory.isDirectory || directory.mkdirs())

        val target = File.createTempFile("car-center-$id-", ".gpx", directory)
        try {
            FileOutputStream(target).use { stream ->
                val out = BufferedWriter(OutputStreamWriter(stream, Charsets.UTF_8))
                writeDrivingGpx(out, fixes)
                out.flush()
                stream.fd.sync()
            }
            check(canExport()) { "Route export is no longer authorized" }
            target
        } catch (failure: Exception) {
            val discarded = target.delete()
            check(discarded || !target.exists()) { "Incomplete local export could not be removed" }
            throw failure
        }
    }

    fun close() = IO.execute(db::close)

    private fun readPoints(id: Long, retentionDays: Int): List<RecordedFix> {
        val connection = db.writableDatabase
        prune(connection, retentionDays, System.currentTimeMillis())
        return connection.query("records", arrayOf("points"), "id = ?", arrayOf(id.toString()),
            null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return@use emptyList()
            val data = JSONArray(cursor.getString(0))
            require(data.length() <= MAX_RECORDED_FIXES)
            buildList {
                for (i in 0 until data.length()) {
                    val row = data.getJSONArray(i)
                    val gap = row.getBoolean(4)
                    val fix = RecordedFix(row.getDouble(0), row.getDouble(1), row.getLong(2), row.getLong(3), gap)
                    require(fix.valid() && (lastOrNull()?.let { fix.offsetMillis > it.offsetMillis } ?: true))
                    add(fix)
                }
            }
        }
    }

    private fun Cursor.summary() = DrivingRecord(getLong(0), getLong(1), getLong(2), getLong(3), getInt(4),
        getString(5), if (isNull(6)) null else getLong(6), getInt(7))

    private fun prune(connection: SQLiteDatabase, days: Int, now: Long) {
        if (days > 0 && now > 0) {
            val cutoff = now - days * MILLIS_PER_DAY
            connection.delete("records", "ended < ?", arrayOf(cutoff.toString()))
        }
    }

    private fun <T> run(callback: (Result<T>) -> Unit, operation: () -> T) {
        IO.execute {
            val result = try { Result.success(operation()) } catch (failure: Exception) { Result.failure(failure) }
            main.post { callback(result) }
        }
    }

    private companion object {
        val IO = Executors.newSingleThreadExecutor()
        val SUMMARY = arrayOf("id", "began", "ended", "duration", "gear_count", "last_gear", "last_gear_at", "point_count")
    }
}


internal fun writeDrivingGpx(writer: Writer, fixes: List<RecordedFix>) {
    val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    writer.write("<gpx version=\"1.1\" creator=\"Car Center\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>Car Center</name>")
    var open = false
    for (fix in fixes) {
        require(fix.valid())
        if (!open || fix.newSegment) {
            if (open) writer.write("</trkseg>")
            writer.write("<trkseg>")
            open = true
        }

        val lat = java.math.BigDecimal.valueOf(fix.latitude).toPlainString()
        val lon = java.math.BigDecimal.valueOf(fix.longitude).toPlainString()
        writer.write("<trkpt lat=\"$lat\" lon=\"$lon\"><time>${utc.format(Date(fix.timeMillis))}</time></trkpt>")
    }
    if (open) writer.write("</trkseg>")
    writer.write("</trk></gpx>\n")
}

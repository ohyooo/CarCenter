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

    fun all(retentionDays: Int, result: (Result<List<DrivingRecord>>) -> Unit) = run(result) {
        val connection = db.writableDatabase
        prune(connection, retentionDays, System.currentTimeMillis())
        connection.query("records", SUMMARY, null, null, null, null, "id DESC").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.summary()) }
        }
    }

    fun save(
        record: DrivingRecord, fixes: List<RecordedFix>, retentionDays: Int,
        canKeepPoints: () -> Boolean, result: (Result<Long?>) -> Unit,
    ) = run(result) {
        val points = JSONArray()
        if (fixes.isNotEmpty() && canKeepPoints()) {
            for (fix in fixes) if (fix.valid()) points.put(JSONArray().put(fix.latitude).put(fix.longitude)
                .put(fix.timeMillis).put(fix.offsetMillis).put(fix.newSegment))
        }
        val connection = db.writableDatabase
        val keepPoints = points.length() != 0 && canKeepPoints()
        if (!keepPoints && record.gearReports == 0) return@run null
        val values = ContentValues().apply {
            put("began", record.beganAt)
            put("ended", record.endedAt)
            put("duration", record.durationMillis)
            put("gear_count", record.gearReports)
            put("last_gear", record.lastGear)
            put("last_gear_at", record.lastGearAt)
            put("point_count", if (keepPoints) points.length() else 0)
            put("points", if (keepPoints) points.toString() else "[]")
        }
        prune(connection, retentionDays, record.endedAt)
        connection.insertOrThrow("records", null, values)
    }

    fun points(id: Long, retentionDays: Int, result: (Result<List<RecordedFix>>) -> Unit) =
        run(result) { readPoints(id, retentionDays) }

    fun delete(ids: Set<Long>, result: (Result<Int>) -> Unit) = run(result) {
        val connection = db.writableDatabase
        connection.beginTransaction()
        try {
            var deleted = 0
            for (id in ids) deleted += connection.delete("records", "id = ?", arrayOf(id.toString()))
            connection.setTransactionSuccessful()
            deleted
        } finally {
            connection.endTransaction()
        }
    }

    fun exportDirectory(): File = File(app.filesDir, "driving-exports")

    fun export(id: Long, retentionDays: Int, canExport: () -> Boolean, result: (Result<File>) -> Unit) = run(result) {
        check(canExport()) { "Location permission is no longer granted" }
        val fixes = readPoints(id, retentionDays)
        check(fixes.isNotEmpty()) { "No recorded route" }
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
            check(canExport()) { "Location permission is no longer granted" }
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

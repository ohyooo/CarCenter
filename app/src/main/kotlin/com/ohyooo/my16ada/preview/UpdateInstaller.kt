package com.ohyooo.my16ada.preview

import android.content.ClipData
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object UpdateInstaller {
    private const val AUTHORITY_SUFFIX = ".updates"
    private const val PREFIX = "cc-update-"
    private const val SUFFIX = ".apk"
    private const val EXPIRY_MS = 30 * 60_000L
    private val expiryTasks = mutableMapOf<File, ScheduledFuture<*>>()
    private val expiry = ScheduledThreadPoolExecutor(1) {
        Thread(it, "CarCenter-UpdateExpiry").apply { isDaemon = true }
    }
    val usesLegacyFileUri: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.N

    fun create(context: Context): File = File.createTempFile(PREFIX, SUFFIX, context.filesDir).also { file ->
        if (!file.setReadable(false, false) || !file.setReadable(true, true) ||
            !file.setWritable(false, false) || !file.setWritable(true, true)) {
            remove(context, file)
            throw UpdateException(UpdateIssue.STORAGE)
        }
    }

    fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

    private fun uri(context: Context, file: File): Uri = Uri.Builder()
        .scheme("content").authority(authority(context)).appendPath(file.name).build()

    private fun isUpdateName(name: String): Boolean =
        name.startsWith(PREFIX) && name.endsWith(SUFFIX) && name.length < 80 &&
            name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }

    fun remainingLifetime(file: File): Long {
        val age = System.currentTimeMillis() - file.lastModified()
        return if (age in 0L until EXPIRY_MS) EXPIRY_MS - age else 0L
    }

    private fun isFresh(file: File): Boolean = remainingLifetime(file) > 0L

    fun resolveFile(context: Context, uri: Uri): File {
        val name = uri.pathSegments.singleOrNull()
        if (uri.scheme != "content" || uri.authority != authority(context) ||
            uri.query != null || uri.fragment != null || name == null || !isUpdateName(name)) throw FileNotFoundException()
        val directory = context.filesDir.canonicalFile
        val file = File(directory, name).canonicalFile
        if (file.parentFile != directory || file.name != name || !file.isFile || !isFresh(file) ||
            file.canWrite() || file.length() <= 0) throw FileNotFoundException()
        return file
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("SetWorldReadable")
    fun intent(context: Context, file: File, bytes: Long): Intent? {
        if (!file.isFile || !isFresh(file) || file.canWrite() || file.length() != bytes) throw FileNotFoundException()
        val path = if (usesLegacyFileUri) Uri.fromFile(file) else uri(context, file)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(path, UPDATE_APK_MIME)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        val system = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        val manager = context.packageManager
        fun android.content.pm.ActivityInfo.trusted() = exported && enabled && applicationInfo.enabled &&
            applicationInfo.flags and system != 0
        val selected = if (usesLegacyFileUri) {

            val original = ComponentName("com.android.packageinstaller", "com.android.packageinstaller.PackageInstallerActivity")
            try { manager.getActivityInfo(original, 0).takeIf { it.trusted() } }
            catch (_: PackageManager.NameNotFoundException) { null }
        } else {
            val activities = manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo }.filter { it.trusted() }
            activities.firstOrNull { it.packageName == "com.android.packageinstaller" } ?: activities.singleOrNull()
        } ?: return null
        intent.component = ComponentName(selected.packageName, selected.name)
        if (usesLegacyFileUri) {

            if (!file.setReadable(true, false)) return null
        } else {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri("Car Center update", path)
        }
        return intent
    }

    fun restoreFile(context: Context, name: String): File? {
        if (!isUpdateName(name)) return null
        val dir = context.filesDir.canonicalFile
        return File(dir, name).canonicalFile.takeIf { it.parentFile == dir && it.name == name && it.isFile && !it.canWrite() }
    }

    fun revokeRead(context: Context, file: File) {
        if (usesLegacyFileUri) {
            if (file.exists() && (!file.setReadable(false, false) || !file.setReadable(true, true)))
                Log.w("CarCenterUpdate", "Could not reset staged APK readability")
        } else context.revokeUriPermission(uri(context, file), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun keepUntilExpiry(context: Context, file: File): Long {
        val remaining = remainingLifetime(file)
        synchronized(expiryTasks) {
            if (file !in expiryTasks) expiryTasks[file] = expiry.schedule(Runnable {
                remove(context, file)
            }, remaining, TimeUnit.MILLISECONDS)
        }
        return remaining
    }

    fun remove(context: Context, file: File) {
        if (synchronized(expiryTasks) { expiryTasks.remove(file)?.cancel(false) } == true) expiry.purge()
        try { revokeRead(context, file) } catch (e: RuntimeException) {
            Log.w("CarCenterUpdate", "Could not revoke staged APK URI", e)
        } finally {
            if (file.exists() && !file.delete()) Log.w("CarCenterUpdate", "Could not remove staged APK")
        }
    }

    fun purgeExpired(context: Context) {
        for (file in context.filesDir.listFiles().orEmpty()) {
            if (file.isFile && isUpdateName(file.name) && !isFresh(file)) remove(context, file)
        }
    }
}


public class UpdateApkProvider : ContentProvider() {
    public override fun onCreate(): Boolean = true
    public override fun getType(uri: Uri): String = UPDATE_APK_MIME

    public override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    public override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val file = try { resolve(uri) } catch (_: IOException) { return null }
        val requested = projection?.filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
            ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(requested.toTypedArray(), 1).apply {
            val row = newRow()
            for (key in requested) row.add(if (key == OpenableColumns.DISPLAY_NAME) file.name else file.length())
        }
    }

    public override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    public override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    public override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    private fun resolve(uri: Uri): File = UpdateInstaller.resolveFile(requireNotNull(context), uri)
}

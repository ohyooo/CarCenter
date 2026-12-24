package com.ohyooo.my16ada.preview.driving

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ohyooo.my16ada.R
import java.io.File

internal fun shareRoute(activity: Activity, file: File) {
    try {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.routes", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, activity.getText(R.string.record_share)))
    } catch (_: RuntimeException) {
        Toast.makeText(activity, R.string.record_share_unavailable, Toast.LENGTH_SHORT).show()
    }
}

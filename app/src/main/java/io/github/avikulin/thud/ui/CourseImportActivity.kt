package io.github.avikulin.thud.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import io.github.avikulin.thud.HUDService

/**
 * Transparent activity that opens the system document picker for a local .gpx file.
 * Overlay windows cannot host ACTION_OPEN_DOCUMENT themselves.
 */
class CourseImportActivity : Activity() {

    companion object {
        private const val TAG = "CourseImport"
        private const val REQUEST_OPEN_GPX = 2101

        @Volatile
        var onGpxPicked: ((xml: String, displayName: String) -> Unit)? = null

        fun launch(context: Context) {
            val intent = Intent(context, CourseImportActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(picker, REQUEST_OPEN_GPX)
    }

    override fun onResume() {
        super.onResume()
        HUDService.notifyActivityForeground(this)
    }

    override fun onPause() {
        super.onPause()
        HUDService.notifyActivityBackground(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_OPEN_GPX) {
            finish()
            return
        }
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            readAndDeliver(uri)
        }
        finish()
    }

    override fun onDestroy() {
        HUDService.notifyActivityClosed(this)
        super.onDestroy()
    }

    private fun readAndDeliver(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some providers do not offer persistable grants; a one-shot read still works.
        }
        try {
            val xml = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (xml.isNullOrBlank()) {
                Log.w(TAG, "Empty GPX from $uri")
                return
            }
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported course"
            onGpxPicked?.invoke(xml, name.removeSuffix(".gpx").removeSuffix(".GPX"))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read GPX: ${e.message}", e)
        }
    }
}

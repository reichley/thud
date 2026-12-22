package io.github.avikulin.thud.ui.editor

import android.app.Dialog
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.avikulin.thud.R
import io.github.avikulin.thud.service.garmin.GarminFetchResult
import io.github.avikulin.thud.service.garmin.GarminWorkoutClient
import io.github.avikulin.thud.service.garmin.GarminWorkoutConverter
import io.github.avikulin.thud.util.PaceConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Touch-friendly dialog listing Garmin Connect scheduled and library running workouts.
 */
class GarminImportDialog(
    private val activity: AppCompatActivity,
    private val client: GarminWorkoutClient,
    private val convertProfile: () -> GarminWorkoutConverter.Profile,
    private val onImported: suspend (GarminWorkoutConverter.ConvertedWorkout) -> Long
) {
    private var dialog: Dialog? = null

    fun show() {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_garmin_import)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.7).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
        this.dialog = dialog

        val btnRefresh = dialog.findViewById<Button>(R.id.btnGarminRefresh)
        val btnClose = dialog.findViewById<Button>(R.id.btnGarminClose)
        btnClose.setOnClickListener { dialog.dismiss() }
        btnRefresh.setOnClickListener { loadLists(dialog) }

        val scheduledAdapter = GarminImportAdapter { row -> importWorkout(dialog, row) }
        val libraryAdapter = GarminImportAdapter { row -> importWorkout(dialog, row) }
        dialog.findViewById<RecyclerView>(R.id.rvGarminScheduled).apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = scheduledAdapter
        }
        dialog.findViewById<RecyclerView>(R.id.rvGarminLibrary).apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = libraryAdapter
        }

        dialog.show()
        loadLists(dialog)
    }

    private fun loadLists(dialog: Dialog) {
        val status = dialog.findViewById<TextView>(R.id.tvGarminStatus)
        val scheduledEmpty = dialog.findViewById<TextView>(R.id.tvGarminScheduledEmpty)
        val libraryEmpty = dialog.findViewById<TextView>(R.id.tvGarminLibraryEmpty)
        val rvScheduled = dialog.findViewById<RecyclerView>(R.id.rvGarminScheduled)
        val rvLibrary = dialog.findViewById<RecyclerView>(R.id.rvGarminLibrary)
        val scheduledAdapter = rvScheduled.adapter as GarminImportAdapter
        val libraryAdapter = rvLibrary.adapter as GarminImportAdapter

        status.visibility = View.VISIBLE
        status.text = activity.getString(R.string.garmin_import_loading)
        scheduledEmpty.visibility = View.GONE
        libraryEmpty.visibility = View.GONE

        activity.lifecycleScope.launch {
            if (!client.isAuthenticated()) {
                status.text = activity.getString(R.string.garmin_import_not_signed_in)
                scheduledAdapter.submitList(emptyList())
                libraryAdapter.submitList(emptyList())
                rvScheduled.visibility = View.GONE
                rvLibrary.visibility = View.GONE
                return@launch
            }

            val scheduledResult = withContext(Dispatchers.IO) { client.fetchUpcomingScheduled() }
            val libraryResult = withContext(Dispatchers.IO) { client.fetchRunningLibrary() }

            if (scheduledResult is GarminFetchResult.NotSignedIn ||
                libraryResult is GarminFetchResult.NotSignedIn
            ) {
                status.text = activity.getString(R.string.garmin_import_not_signed_in)
                scheduledAdapter.submitList(emptyList())
                libraryAdapter.submitList(emptyList())
                rvScheduled.visibility = View.GONE
                rvLibrary.visibility = View.GONE
                return@launch
            }

            val scheduledRows = (scheduledResult as? GarminFetchResult.Success)?.data.orEmpty().map { item ->
                GarminImportRow(
                    workoutId = item.workoutId,
                    name = item.name,
                    subtitle = item.date,
                    scheduledDate = item.date
                )
            }
            val libraryRows = (libraryResult as? GarminFetchResult.Success)?.data.orEmpty().map { item ->
                val subtitle = buildLibrarySubtitle(item.estimatedDurationSeconds, item.estimatedDistanceMeters)
                GarminImportRow(
                    workoutId = item.workoutId,
                    name = item.name,
                    subtitle = subtitle
                )
            }

            scheduledAdapter.submitList(scheduledRows)
            libraryAdapter.submitList(libraryRows)
            scheduledEmpty.visibility = if (scheduledRows.isEmpty()) View.VISIBLE else View.GONE
            libraryEmpty.visibility = if (libraryRows.isEmpty()) View.VISIBLE else View.GONE
            rvScheduled.visibility = if (scheduledRows.isEmpty()) View.GONE else View.VISIBLE
            rvLibrary.visibility = if (libraryRows.isEmpty()) View.GONE else View.VISIBLE

            val errorMessage = listOf(scheduledResult, libraryResult)
                .filterIsInstance<GarminFetchResult.Error>()
                .firstOrNull()?.message
            if (errorMessage != null && scheduledRows.isEmpty() && libraryRows.isEmpty()) {
                status.visibility = View.VISIBLE
                status.text = activity.getString(R.string.garmin_import_failed)
            } else {
                status.visibility = View.GONE
            }
        }
    }

    private fun importWorkout(dialog: Dialog, row: GarminImportRow) {
        val status = dialog.findViewById<TextView>(R.id.tvGarminStatus)
        status.visibility = View.VISIBLE
        status.text = activity.getString(R.string.garmin_import_importing)

        activity.lifecycleScope.launch {
            val detail = withContext(Dispatchers.IO) { client.fetchWorkoutDetail(row.workoutId) }
            when (detail) {
                is GarminFetchResult.NotSignedIn -> {
                    status.text = activity.getString(R.string.garmin_import_not_signed_in)
                }
                is GarminFetchResult.Error -> {
                    status.text = activity.getString(R.string.garmin_import_detail_failed)
                }
                is GarminFetchResult.Success -> {
                    val converted = GarminWorkoutConverter.convert(
                        json = detail.data,
                        profile = convertProfile(),
                        scheduledDate = row.scheduledDate
                    )
                    if (converted == null) {
                        status.text = activity.getString(R.string.garmin_import_not_running)
                        return@launch
                    }
                    val id = onImported(converted)
                    if (id > 0L) {
                        dialog.dismiss()
                    } else {
                        status.text = activity.getString(R.string.garmin_import_detail_failed)
                    }
                }
            }
        }
    }

    private fun buildLibrarySubtitle(durationSeconds: Int?, distanceMeters: Int?): String {
        val parts = mutableListOf<String>()
        if (durationSeconds != null && durationSeconds > 0) {
            parts.add(PaceConverter.formatDuration(durationSeconds))
        }
        if (distanceMeters != null && distanceMeters > 0) {
            parts.add(PaceConverter.formatDistance(distanceMeters))
        }
        return parts.joinToString("  ")
    }
}

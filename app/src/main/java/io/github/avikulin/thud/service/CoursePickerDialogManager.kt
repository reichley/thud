package io.github.avikulin.thud.service

import android.app.Service
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.service.garmin.GarminCourseClient
import io.github.avikulin.thud.service.garmin.GarminCourseSummary
import io.github.avikulin.thud.service.garmin.GarminFetchResult
import io.github.avikulin.thud.ui.CourseImportActivity
import io.github.avikulin.thud.util.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Overlay dialog for picking a saved course, importing Garmin Connect courses,
 * or opening a local GPX file.
 */
class CoursePickerDialogManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder,
    private val scope: CoroutineScope,
    private val courseMode: CourseModeManager,
    private val garminClient: GarminCourseClient
) {
    private var dialogView: View? = null
    private var confirmView: View? = null

    val isShowing: Boolean get() = dialogView != null

    fun show() {
        if (dialogView != null) return
        val container = OverlayHelper.createDialogContainer(service)
        container.addView(OverlayHelper.createDialogTitle(service, service.getString(R.string.course_picker_title)))

        val status = OverlayHelper.createDialogMessage(service, service.getString(R.string.course_picker_loading))
        container.addView(status)

        val listHost = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(service).apply {
            addView(listHost)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (state.screenHeight * 0.45f).toInt()
            )
        }
        container.addView(scroll)

        val buttons = OverlayHelper.createDialogButtonRow(service)
        buttons.addView(
            OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.course_btn_import_gpx),
                R.color.button_success
            ) {
                dismiss()
                CourseImportActivity.launch(service)
            }
        )
        buttons.addView(
            OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.course_btn_import_garmin)
            ) {
                loadGarmin(status, listHost)
            }
        )
        buttons.addView(
            OverlayHelper.createStyledButton(service, service.getString(R.string.btn_cancel)) {
                dismiss()
            }
        )
        container.addView(buttons)

        val width = OverlayHelper.calculateWidth(state.screenWidth, 0.55f)
        val params = OverlayHelper.createOverlayParams(
            width = width,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.CENTER,
            focusable = true,
            touchModal = true
        )
        windowManager.addView(container, params)
        dialogView = container
        loadSaved(status, listHost)
    }

    fun dismiss() {
        dismissConfirm()
        dialogView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        dialogView = null
    }

    private fun dismissConfirm() {
        confirmView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        confirmView = null
    }

    private fun loadSaved(status: TextView, listHost: LinearLayout) {
        scope.launch {
            val courses = withContext(Dispatchers.IO) { courseMode.listSavedCourses() }
            withContext(Dispatchers.Main) {
                if (dialogView == null) return@withContext
                listHost.removeAllViews()
                listHost.addView(noCourseRow())
                if (courses.isEmpty()) {
                    status.text = service.getString(R.string.course_picker_empty)
                } else {
                    status.text = service.getString(R.string.course_picker_saved)
                    courses.forEach { course -> listHost.addView(savedRow(course, status, listHost)) }
                }
            }
        }
    }

    private fun loadGarmin(status: TextView, listHost: LinearLayout) {
        status.text = service.getString(R.string.course_picker_garmin_loading)
        scope.launch {
            val result = withContext(Dispatchers.IO) { garminClient.fetchCourseList() }
            withContext(Dispatchers.Main) {
                if (dialogView == null) return@withContext
                when (result) {
                    is GarminFetchResult.NotSignedIn -> {
                        status.text = service.getString(R.string.garmin_import_not_signed_in)
                    }
                    is GarminFetchResult.Error -> {
                        status.text = result.message
                    }
                    is GarminFetchResult.Success -> {
                        if (result.data.isEmpty()) {
                            status.text = service.getString(R.string.course_picker_garmin_empty)
                        } else {
                            status.text = service.getString(R.string.course_picker_garmin)
                            listHost.removeAllViews()
                            result.data.forEach { summary -> listHost.addView(garminRow(summary, status)) }
                        }
                    }
                }
            }
        }
    }

    private fun noCourseRow(): View {
        return courseRow(
            title = service.getString(R.string.course_picker_none),
            subtitle = service.getString(R.string.course_picker_none_subtitle)
        ) {
            courseMode.unloadCourse()
            dismiss()
        }
    }

    private fun savedRow(course: Course, status: TextView, listHost: LinearLayout): View {
        val pad = service.resources.getDimensionPixelSize(R.dimen.course_picker_row_padding)
        val minHeight = service.resources.getDimensionPixelSize(R.dimen.course_picker_row_min_height)
        return LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = minHeight
            setBackgroundColor(ContextCompat.getColor(service, R.color.workout_list_item_selected))
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.bottomMargin = pad / 2
            layoutParams = params

            val info = courseInfoColumn(
                title = course.name,
                subtitle = Units.formatDistance(course.distanceMeters.toInt())
            ) {
                scope.launch {
                    withContext(Dispatchers.IO) { courseMode.selectCourse(course.id) }
                    withContext(Dispatchers.Main) { dismiss() }
                }
            }
            addView(
                info,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            val deleteButton = OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.btn_delete),
                R.color.delete_button_bg
            ) {
                showDeleteConfirm(course, status, listHost)
            }
            val deleteParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                service.resources.getDimensionPixelSize(R.dimen.course_picker_delete_min_height)
            )
            deleteParams.marginEnd = pad
            deleteButton.minWidth = service.resources.getDimensionPixelSize(R.dimen.course_picker_delete_min_width)
            deleteButton.minimumHeight = service.resources.getDimensionPixelSize(R.dimen.course_picker_delete_min_height)
            addView(deleteButton, deleteParams)
        }
    }

    private fun showDeleteConfirm(course: Course, status: TextView, listHost: LinearLayout) {
        if (confirmView != null) return
        val container = OverlayHelper.createDialogContainer(service)
        container.addView(OverlayHelper.createDialogTitle(service, service.getString(R.string.course_delete_title)))
        container.addView(
            OverlayHelper.createDialogMessage(
                service,
                service.getString(R.string.course_delete_message, course.name)
            )
        )
        val buttons = OverlayHelper.createDialogButtonRow(service)
        buttons.addView(
            OverlayHelper.createStyledButton(service, service.getString(R.string.btn_cancel)) {
                dismissConfirm()
            }
        )
        buttons.addView(
            OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.btn_delete),
                R.color.delete_button_bg
            ) {
                dismissConfirm()
                scope.launch {
                    withContext(Dispatchers.IO) { courseMode.deleteCourse(course.id) }
                    withContext(Dispatchers.Main) {
                        if (dialogView != null) loadSaved(status, listHost)
                    }
                }
            }
        )
        container.addView(buttons)

        val width = OverlayHelper.calculateWidth(state.screenWidth, 0.45f)
        val params = OverlayHelper.createOverlayParams(
            width = width,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.CENTER,
            focusable = true,
            touchModal = true
        )
        windowManager.addView(container, params)
        confirmView = container
    }

    private fun garminRow(summary: GarminCourseSummary, status: TextView): View {
        val subtitle = summary.distanceMeters?.let { Units.formatDistance(it.toInt()) } ?: ""
        return courseRow(summary.name, subtitle) {
            status.text = service.getString(R.string.course_picker_garmin_importing, summary.name)
            scope.launch {
                val result = withContext(Dispatchers.IO) { garminClient.fetchCourseTrack(summary.courseId) }
                when (result) {
                    is GarminFetchResult.NotSignedIn -> withContext(Dispatchers.Main) {
                        status.text = service.getString(R.string.garmin_import_not_signed_in)
                    }
                    is GarminFetchResult.Error -> withContext(Dispatchers.Main) {
                        status.text = result.message
                    }
                    is GarminFetchResult.Success -> {
                        try {
                            withContext(Dispatchers.IO) {
                                courseMode.importAndSelectGarmin(
                                    garminCourseId = summary.courseId,
                                    name = result.data.name ?: summary.name,
                                    gpxXml = result.data.gpxXml,
                                    points = result.data.points
                                )
                            }
                            withContext(Dispatchers.Main) { dismiss() }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(service, e.message ?: "Import failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun courseRow(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): View {
        val pad = service.resources.getDimensionPixelSize(R.dimen.course_picker_row_padding)
        val minHeight = service.resources.getDimensionPixelSize(R.dimen.course_picker_row_min_height)
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = minHeight
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(ContextCompat.getColor(service, R.color.workout_list_item_selected))
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.bottomMargin = pad / 2
            layoutParams = params
            addView(courseTitleView(title))
            if (subtitle.isNotBlank()) {
                addView(courseSubtitleView(subtitle))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun courseInfoColumn(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): View {
        val pad = service.resources.getDimensionPixelSize(R.dimen.course_picker_row_padding)
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(courseTitleView(title))
            if (subtitle.isNotBlank()) {
                addView(courseSubtitleView(subtitle))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun courseTitleView(title: String): TextView {
        return TextView(service).apply {
            text = title
            setTextColor(ContextCompat.getColor(service, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.course_title_text_size))
            typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun courseSubtitleView(subtitle: String): TextView {
        return TextView(service).apply {
            text = subtitle
            setTextColor(ContextCompat.getColor(service, R.color.text_label))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.course_stats_text_size))
        }
    }
}

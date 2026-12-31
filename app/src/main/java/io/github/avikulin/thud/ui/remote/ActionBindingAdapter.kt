package io.github.avikulin.thud.ui.remote

import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.github.avikulin.thud.R
import io.github.avikulin.thud.domain.model.RemoteAction
import io.github.avikulin.thud.service.RemoteControlManager.ActionBinding
import io.github.avikulin.thud.ui.components.TypedEntryField
import io.github.avikulin.thud.util.Units
import io.github.avikulin.thud.util.WorkoutStepInput

/**
 * Adapter for the right-pane action bindings list.
 * Shows ALL RemoteAction values, each with optional key assignment and value field.
 */
class ActionBindingAdapter(
    private val onAssignKey: (RemoteAction) -> Unit,
    private val onValueChanged: (RemoteAction, Double) -> Unit
) : RecyclerView.Adapter<ActionBindingAdapter.ViewHolder>() {

    /** Map from action → current binding (null = not assigned). */
    var bindingMap: Map<RemoteAction, ActionBinding> = emptyMap()
        set(value) {
            commitPendingEdits()
            field = value
            notifyDataSetChanged()
        }

    private val allActions = RemoteAction.entries.filter { it != RemoteAction.TOGGLE_MODE }
    private val boundHolders = mutableSetOf<ViewHolder>()

    fun commitPendingEdits() {
        boundHolders.toList().forEach { it.commitPending() }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvActionLabel: TextView = view.findViewById(R.id.tvActionLabel)
        val btnAssignKey: Button = view.findViewById(R.id.btnAssignKey)
        val spinnerContainer: FrameLayout = view.findViewById(R.id.spinnerContainer)
        var valueField: TypedEntryField? = null
        var boundAction: RemoteAction? = null
        var storedValue: Double = 0.0

        fun commitPending() {
            val field = valueField ?: return
            if (!field.commit()) {
                field.restoreCommitted()
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_action_binding, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        boundHolders.add(holder)
        val action = allActions[position]
        val binding = bindingMap[action]
        val context = holder.itemView.context

        holder.tvActionLabel.text = context.getString(action.labelResId)

        val keyLabel = binding?.keyLabel
        holder.btnAssignKey.text = keyLabel ?: context.getString(R.string.remote_key_not_assigned)
        holder.btnAssignKey.setOnClickListener {
            commitPendingEdits()
            onAssignKey(action)
        }

        holder.boundAction = action
        if (action.hasValue) {
            holder.spinnerContainer.visibility = View.VISIBLE
            val isSpeed = action == RemoteAction.SPEED_UP || action == RemoteAction.SPEED_DOWN
            val stored = binding?.value ?: if (isSpeed) Units.displaySpeedToKph(0.5) else 0.5
            val field = holder.valueField ?: TypedEntryField(context).also { created ->
                created.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                created.layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                holder.spinnerContainer.removeAllViews()
                holder.spinnerContainer.addView(created)
                holder.valueField = created
            }
            if (field.editText.hasFocus() && field.hasUncommittedText()) {
                return
            }
            holder.storedValue = stored
            if (isSpeed) {
                field.bind(
                    WorkoutStepInput.formatSpeedIncrement(stored, Units.current),
                    Units.speedUnitLabel()
                )
                field.onCommit = { typed ->
                    when (val parsed = WorkoutStepInput.parseSpeedIncrementKph(typed, Units.current, holder.storedValue)) {
                        is WorkoutStepInput.Parse.Ok -> {
                            val previous = holder.storedValue
                            holder.storedValue = parsed.value
                            if (parsed.value != previous) {
                                onValueChanged(action, parsed.value)
                            }
                            field.bind(
                                WorkoutStepInput.formatSpeedIncrement(parsed.value, Units.current),
                                Units.speedUnitLabel()
                            )
                            TypedEntryField.CommitOutcome.Accepted
                        }
                        is WorkoutStepInput.Parse.Rejected -> TypedEntryField.CommitOutcome.Rejected(
                            context.getString(
                                when (parsed.reason) {
                                    WorkoutStepInput.Reason.BLANK -> R.string.typed_entry_blank
                                    WorkoutStepInput.Reason.OUT_OF_RANGE -> R.string.typed_entry_speed_increment_range
                                    else -> R.string.typed_entry_invalid
                                }
                            )
                        )
                    }
                }
            } else {
                field.bind(
                    WorkoutStepInput.formatInclineIncrement(stored),
                    "%"
                )
                field.onCommit = { typed ->
                    when (val parsed = WorkoutStepInput.parseInclineIncrement(typed, holder.storedValue)) {
                        is WorkoutStepInput.Parse.Ok -> {
                            val previous = holder.storedValue
                            holder.storedValue = parsed.value
                            if (parsed.value != previous) {
                                onValueChanged(action, parsed.value)
                            }
                            field.bind(
                                WorkoutStepInput.formatInclineIncrement(parsed.value),
                                "%"
                            )
                            TypedEntryField.CommitOutcome.Accepted
                        }
                        is WorkoutStepInput.Parse.Rejected -> TypedEntryField.CommitOutcome.Rejected(
                            context.getString(
                                when (parsed.reason) {
                                    WorkoutStepInput.Reason.BLANK -> R.string.typed_entry_blank
                                    WorkoutStepInput.Reason.OUT_OF_RANGE -> R.string.typed_entry_incline_increment_range
                                    else -> R.string.typed_entry_invalid
                                }
                            )
                        )
                    }
                }
            }
        } else {
            holder.spinnerContainer.removeAllViews()
            holder.valueField = null
            holder.spinnerContainer.visibility = View.GONE
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.commitPending()
        boundHolders.remove(holder)
        super.onViewRecycled(holder)
    }

    override fun getItemCount() = allActions.size
}

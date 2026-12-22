package io.github.avikulin.thud.ui.editor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.github.avikulin.thud.R

/**
 * Simple two-line adapter for Garmin scheduled / library workout rows.
 */
class GarminImportAdapter(
    private val onClick: (GarminImportRow) -> Unit
) : RecyclerView.Adapter<GarminImportAdapter.Holder>() {

    private val items = mutableListOf<GarminImportRow>()

    fun submitList(rows: List<GarminImportRow>) {
        items.clear()
        items.addAll(rows)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_garmin_workout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvGarminWorkoutName)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvGarminWorkoutSubtitle)

        fun bind(row: GarminImportRow) {
            tvName.text = row.name
            tvSubtitle.text = row.subtitle
            itemView.setOnClickListener { onClick(row) }
        }
    }
}

data class GarminImportRow(
    val workoutId: Long,
    val name: String,
    val subtitle: String,
    val scheduledDate: String? = null
)

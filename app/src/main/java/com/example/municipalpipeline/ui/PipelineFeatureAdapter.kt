package com.example.municipalpipeline.ui

import android.graphics.Color
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.municipalpipeline.data.PipelineFeature

class PipelineFeatureAdapter(
    private val onFeatureSelected: (PipelineFeature) -> Unit,
) : RecyclerView.Adapter<PipelineFeatureAdapter.ViewHolder>() {
    private val features = mutableListOf<PipelineFeature>()
    private var selectedFeatureId: String? = null

    fun submitList(nextFeatures: List<PipelineFeature>) {
        features.clear()
        features.addAll(nextFeatures)
        notifyDataSetChanged()
    }

    fun selectFeature(featureId: String?) {
        selectedFeatureId = featureId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = TextView(parent.context).apply {
            setPadding(28, 22, 28, 22)
            textSize = 16f
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val feature = features[position]
        val selected = feature.id == selectedFeatureId
        holder.textView.text = "[${feature.geometryKind.displayName}] ${feature.name}\n${feature.category}"
        holder.textView.setTextColor(if (selected) Color.rgb(18, 89, 65) else Color.rgb(35, 43, 40))
        holder.textView.setBackgroundColor(if (selected) Color.rgb(225, 241, 234) else Color.TRANSPARENT)
        holder.textView.setOnClickListener { onFeatureSelected(feature) }
    }

    override fun getItemCount(): Int = features.size

    class ViewHolder(val textView: TextView) : RecyclerView.ViewHolder(textView)
}

package com.aurora.launcher

import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class AppAdapter(
    private val apps: List<ResolveInfo>,
    private val onAppFocused: (String) -> Unit,
    private val onAppClicked: (ResolveInfo, View) -> Unit,
    private val onAddAppClicked: () -> Unit,
    private val includeAddTile: Boolean = false
) : RecyclerView.Adapter<AppAdapter.AppVH>() {

    class AppVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val imgBanner: ImageView = itemView.findViewById(R.id.imgBanner)
        val appName: TextView = itemView.findViewById(R.id.tvAppName)
        val addApp: TextView = itemView.findViewById(R.id.tvAddApp)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_card, parent, false)
        return AppVH(view)
    }

    override fun onBindViewHolder(holder: AppVH, position: Int) {
        if (includeAddTile && position == apps.size) {
            holder.imgBanner.visibility = View.GONE
            holder.appName.visibility = View.GONE
            holder.addApp.visibility = View.VISIBLE
            holder.itemView.background = GradientDrawable().apply {
                cornerRadius = 20f * holder.itemView.resources.displayMetrics.density
                setColor(0x553C5670)
                setStroke(
                    holder.itemView.resources.displayMetrics.density.toInt().coerceAtLeast(1),
                    0x88FFFFFF.toInt()
                )
            }
            holder.itemView.setOnFocusChangeListener { view, focused ->
                view.applyTvOSFocus(focused, 1.12f)
                if (focused) view.playSoundEffect(SoundEffectConstants.CLICK)
            }
            holder.itemView.setOnClickListener { onAddAppClicked() }
            return
        }

        val context = holder.itemView.context
        val pm = context.packageManager
        val info = apps[position]
        val preferences = context.getSharedPreferences("aurora_app_preferences", 0)
        val label = preferences.getString("name_${info.activityInfo.packageName}", null)
            ?: info.loadLabel(pm).toString()

        holder.addApp.visibility = View.GONE
        holder.imgBanner.visibility = View.VISIBLE
        holder.appName.visibility = View.VISIBLE
        holder.imgBanner.setImageDrawable(info.activityInfo.loadBanner(pm) ?: info.loadIcon(pm))
        holder.appName.text = label

        val tint = preferences.getString("color_${info.activityInfo.packageName}", null)
        val bgColor = try {
            Color.parseColor(tint ?: "#26FFFFFF")
        } catch (_: IllegalArgumentException) {
            Color.parseColor("#26FFFFFF")
        }
        holder.itemView.background = GradientDrawable().apply {
            cornerRadius = 20f * context.resources.displayMetrics.density
            setColor(bgColor)
            setStroke(
                context.resources.displayMetrics.density.toInt().coerceAtLeast(1),
                0x55FFFFFF
            )
        }

        holder.itemView.setOnFocusChangeListener { view, hasFocus ->
            view.applyTvOSFocus(hasFocus, 1.12f)
            if (hasFocus) {
                view.playSoundEffect(SoundEffectConstants.CLICK)
                onAppFocused(label)
            }
        }
        holder.itemView.setOnClickListener { onAppClicked(info, holder.itemView) }
    }

    override fun getItemCount(): Int = apps.size + if (includeAddTile) 1 else 0
}

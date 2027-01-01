package com.aurora.launcher

import android.content.pm.ResolveInfo
import android.view.LayoutInflater
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.ExecutorService
import android.os.Handler
import android.os.Looper

class AppAdapter(
    private val apps: List<ResolveInfo>,
    private val appExecutor: ExecutorService,
    private val presentationCache: AppPresentationCache,
    private val onAppFocused: (String) -> Unit,
    private val onAppClicked: (ResolveInfo, View) -> Unit,
    private val onAddAppClicked: () -> Unit,
    private val onAppLongPressed: (ResolveInfo) -> Unit,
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
        holder.itemView.setOnKeyListener { view, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == android.view.KeyEvent.KEYCODE_ENTER
            ) {
                when (event.action) {
                    android.view.KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) AppTileAnimator.press(view, true)
                    }
                    android.view.KeyEvent.ACTION_UP -> AppTileAnimator.press(view, false)
                }
            }
            false
        }
        if (includeAddTile && position == apps.size) {
            holder.itemView.tag = "add-app-tile"
            holder.itemView.setOnLongClickListener(null)
            holder.imgBanner.visibility = View.GONE
            holder.appName.visibility = View.GONE
            holder.addApp.visibility = View.VISIBLE
            holder.itemView.setOnFocusChangeListener { view, focused ->
                view.applyTvOSFocus(focused, 1.12f)
                if (focused) view.playSoundEffect(SoundEffectConstants.CLICK)
            }
            holder.itemView.setOnClickListener { onAddAppClicked() }
            return
        }

        val context = holder.itemView.context
        val info = apps[position]
        val packageName = info.activityInfo.packageName
        holder.itemView.tag = packageName

        holder.addApp.visibility = View.GONE
        holder.imgBanner.visibility = View.VISIBLE
        holder.appName.visibility = View.VISIBLE
        val cached = presentationCache.get(packageName)
        holder.imgBanner.setImageBitmap(cached?.icon)
        holder.appName.text = cached?.label.orEmpty()
        if (cached == null) {
            val applicationContext = context.applicationContext
            appExecutor.execute {
                val presentation = presentationCache.load(applicationContext, info)
                mainHandler.post {
                    if (holder.itemView.tag == packageName) {
                        holder.imgBanner.setImageBitmap(presentation.icon)
                        holder.appName.text = presentation.label
                        if (holder.itemView.hasFocus()) onAppFocused(presentation.label)
                    }
                }
            }
        }

        holder.itemView.setOnFocusChangeListener { view, hasFocus ->
            view.applyTvOSFocus(hasFocus, 1.12f)
            if (hasFocus) {
                view.playSoundEffect(SoundEffectConstants.CLICK)
                val label = presentationCache.get(packageName)?.label
                if (label != null) onAppFocused(label)
            }
        }
        holder.itemView.setOnClickListener { onAppClicked(info, holder.itemView) }
        holder.itemView.setOnLongClickListener {
            onAppLongPressed(info)
            true
        }
    }

    override fun getItemCount(): Int = apps.size + if (includeAddTile) 1 else 0

    private companion object {
        val mainHandler = Handler(Looper.getMainLooper())
    }
}

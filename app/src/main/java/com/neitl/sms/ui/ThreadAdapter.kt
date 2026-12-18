package com.neitl.sms.ui

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.neitl.sms.data.SmsThread
import com.neitl.sms.util.SmsUtils

class ThreadAdapter(
    private var palette: ThemePalette,
    private val density: Float,
    private val onClick: (SmsThread) -> Unit
) : RecyclerView.Adapter<ThreadAdapter.ThreadViewHolder>() {

    private val items = ArrayList<SmsThread>()
    private var paletteVersion = 0
    private var fontScale: Float = 1.0f
    private var boldText: Boolean = false

    fun applyTypography(scale: Float, bold: Boolean) {
        if (fontScale == scale && boldText == bold) return
        fontScale = scale
        boldText = bold
        notifyDataSetChanged()
    }

    fun submitList(newItems: List<SmsThread>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun updatePalette(newPalette: ThemePalette) {
        if (palette.id == newPalette.id) return
        palette = newPalette
        paletteVersion++
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThreadViewHolder {
        val ctx = parent.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(64)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ThemeManager.rowRippleDrawable(palette)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val unreadDot = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "● "
        }

        val titleView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val timeView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(8), 0, 0, 0)
        }

        topRow.addView(unreadDot)
        topRow.addView(titleView)
        topRow.addView(timeView)

        val bottomRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val snippetView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val badgeView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(8), 0, 0, 0)
        }

        bottomRow.addView(snippetView)
        bottomRow.addView(badgeView)

        content.addView(topRow)
        content.addView(bottomRow)

        val divider = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            )
        }

        root.addView(content)
        root.addView(divider)

        return ThreadViewHolder(root, content, unreadDot, titleView, timeView, snippetView, badgeView, divider, paletteVersion)
    }

    override fun onBindViewHolder(holder: ThreadViewHolder, position: Int) {
        val item = items[position]
        val p = palette
        val hasUnread = item.unreadCount > 0

        if (holder.appliedPaletteVersion != paletteVersion) {
            holder.content.background = ThemeManager.rowRippleDrawable(p)
            holder.appliedPaletteVersion = paletteVersion
        }
        holder.divider.setBackgroundColor(p.border)

        holder.unreadDot.visibility = if (hasUnread) View.VISIBLE else View.GONE
        holder.unreadDot.setTextColor(p.accent)

        val displayTitle = item.contactName?.takeIf { it.isNotBlank() }
            ?: SmsUtils.formatPhone(item.address)
        holder.titleView.text = displayTitle
        holder.titleView.setTextColor(p.textPrimary)
        holder.titleView.setTypeface(Typeface.MONOSPACE, if (hasUnread) Typeface.BOLD else Typeface.NORMAL)

        holder.timeView.text = SmsUtils.formatRelativeTime(item.lastTimestamp, System.currentTimeMillis())
        holder.timeView.setTextColor(if (hasUnread) p.accent else p.textMuted)

        holder.snippetView.text = item.snippet.ifBlank { "(пусто)" }
        holder.snippetView.setTextColor(if (hasUnread) p.textPrimary else p.textSecondary)

        if (hasUnread) {
            holder.badgeView.visibility = View.VISIBLE
            holder.badgeView.text = "[${item.unreadCount}]"
            holder.badgeView.setTextColor(p.accent)
        } else {
            holder.badgeView.visibility = View.GONE
        }

        holder.content.setOnClickListener { onClick(item) }
        ThemeManager.applyTypography(holder.itemView, fontScale, boldText)
        if (hasUnread) {
            holder.titleView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    class ThreadViewHolder(
        root: View,
        val content: LinearLayout,
        val unreadDot: TextView,
        val titleView: TextView,
        val timeView: TextView,
        val snippetView: TextView,
        val badgeView: TextView,
        val divider: View,
        var appliedPaletteVersion: Int
    ) : RecyclerView.ViewHolder(root)
}

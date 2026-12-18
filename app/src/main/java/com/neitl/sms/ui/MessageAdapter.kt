package com.neitl.sms.ui

import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.neitl.sms.data.SmsMessage
import com.neitl.sms.util.SmsUtils

class MessageAdapter(
    private var palette: ThemePalette,
    private val density: Float,
    private val onLongClick: (SmsMessage) -> Unit
) : RecyclerView.Adapter<MessageAdapter.MessageViewHolder>() {

    private val items = ArrayList<SmsMessage>()
    private var paletteVersion = 0
    private var fontScale: Float = 1.0f
    private var boldText: Boolean = false

    fun applyTypography(scale: Float, bold: Boolean) {
        if (fontScale == scale && boldText == bold) return
        fontScale = scale
        boldText = bold
        notifyDataSetChanged()
    }

    fun submitList(newItems: List<SmsMessage>) {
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

    override fun getItemViewType(position: Int): Int {
        val msg = items[position]
        return when {
            msg.isIncoming -> VIEW_INCOMING
            msg.isFailed -> VIEW_OUTGOING_FAILED
            else -> VIEW_OUTGOING
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val ctx = parent.context
        val outgoing = viewType != VIEW_INCOMING
        val failed = viewType == VIEW_OUTGOING_FAILED

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (outgoing) Gravity.END else Gravity.START
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val bubble = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isLongClickable = true
            background = ThemeManager.bubbleDrawable(palette, density, outgoing = outgoing, failed = failed)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (outgoing) {
                    marginStart = dp(44)
                    marginEnd = 0
                } else {
                    marginStart = 0
                    marginEnd = dp(44)
                }
            }
        }

        val bodyView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val metaView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            gravity = if (outgoing) Gravity.END else Gravity.START
            setPadding(0, dp(4), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        bubble.addView(bodyView)
        bubble.addView(metaView)
        row.addView(bubble)

        return MessageViewHolder(row, bubble, bodyView, metaView, viewType, paletteVersion)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = items[position]
        val p = palette
        val outgoing = !msg.isIncoming

        if (holder.appliedPaletteVersion != paletteVersion) {
            holder.bubble.background = ThemeManager.bubbleDrawable(
                p,
                density,
                outgoing = outgoing,
                failed = holder.viewType == VIEW_OUTGOING_FAILED
            )
            holder.appliedPaletteVersion = paletteVersion
        }

        holder.bodyView.text = msg.body
        holder.bodyView.setTextColor(p.textPrimary)

        val timeText = SmsUtils.formatMessageTime(msg.timestamp, System.currentTimeMillis())
        val statusSuffix = when {
            msg.isIncoming -> ""
            msg.isFailed -> " ✕ ошибка"
            msg.isSending -> " ..."
            msg.status == SmsMessage.STATUS_COMPLETE -> " ✓✓"
            else -> " ✓"
        }
        holder.metaView.text = "$timeText$statusSuffix"
        holder.metaView.setTextColor(
            when {
                msg.isFailed -> p.danger
                outgoing && msg.status == SmsMessage.STATUS_COMPLETE -> p.accent
                else -> p.textMuted
            }
        )

        holder.bubble.setOnLongClickListener {
            onLongClick(msg)
            true
        }
        ThemeManager.applyTypography(holder.itemView, fontScale, boldText)
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    class MessageViewHolder(
        val row: LinearLayout,
        val bubble: LinearLayout,
        val bodyView: TextView,
        val metaView: TextView,
        val viewType: Int,
        var appliedPaletteVersion: Int
    ) : RecyclerView.ViewHolder(row)

    companion object {
        private const val VIEW_INCOMING = 0
        private const val VIEW_OUTGOING = 1
        private const val VIEW_OUTGOING_FAILED = 2
    }
}

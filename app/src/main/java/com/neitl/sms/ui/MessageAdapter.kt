package com.neitl.sms.ui

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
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

    fun submitList(newItems: List<SmsMessage>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun updatePalette(newPalette: ThemePalette) {
        palette = newPalette
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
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
            setPadding(0, dp(4), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        bubble.addView(bodyView)
        bubble.addView(metaView)
        row.addView(bubble)

        return MessageViewHolder(row, bubble, bodyView, metaView)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = items[position]
        val p = palette
        val outgoing = !msg.isIncoming

        holder.row.gravity = if (outgoing) Gravity.END else Gravity.START
        val lp = holder.bubble.layoutParams as LinearLayout.LayoutParams
        if (outgoing) {
            lp.marginStart = dp(44)
            lp.marginEnd = 0
        } else {
            lp.marginStart = 0
            lp.marginEnd = dp(44)
        }
        holder.bubble.layoutParams = lp
        holder.bubble.background = ThemeManager.bubbleDrawable(p, density, outgoing = outgoing, failed = msg.isFailed)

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
        holder.metaView.gravity = if (outgoing) Gravity.END else Gravity.START

        holder.bubble.setOnLongClickListener {
            onLongClick(msg)
            true
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    class MessageViewHolder(
        val row: LinearLayout,
        val bubble: LinearLayout,
        val bodyView: TextView,
        val metaView: TextView
    ) : RecyclerView.ViewHolder(row)
}

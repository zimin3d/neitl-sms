package com.neitl.sms.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.app.Activity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neitl.sms.data.ContactInfo
import com.neitl.sms.data.Prefs
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.util.SmsUtils
import java.util.Locale
import java.util.concurrent.Executors

class ComposeSmsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var palette: ThemePalette
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var allContacts: List<ContactInfo> = emptyList()
    private var prefilledBody: String = ""

    private lateinit var rootLayout: LinearLayout
    private lateinit var recipientInput: EditText
    private lateinit var emptyView: TextView
    private lateinit var contactsRecycler: RecyclerView
    private lateinit var contactsAdapter: ContactPickerAdapter

    private val debouncedFilter = Runnable {
        renderContacts(recipientInput.text?.toString().orEmpty())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        prefs.adoptExternalThemeIfNotOverridden(intent?.getStringExtra(Prefs.EXTRA_THEME))
        prefs.adoptSyncedTypography(intent)
        palette = ThemeManager.palette(prefs.themeId)
        ThemeManager.applySystemBars(this, palette)

        val (recipient, body) = extractIntentData(intent)
        prefilledBody = SmsUtils.sanitizeBody(body)

        if (!recipient.isNullOrBlank()) {
            openConversation(recipient, prefilledBody)
            return
        }

        buildPickerUi()
        ThemeManager.applyTypography(window.decorView, prefs.getFontScale(), prefs.isBoldText())
        loadContactsAsync()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdown()
        super.onDestroy()
    }

    private fun extractIntentData(intent: Intent?): Pair<String?, String?> {
        if (intent == null) return null to null
        val parsed = SmsUtils.parseSmsUri(intent.dataString)
        val recipients = SmsUtils.capRecipients(parsed.recipients)
        val recipient = recipients.firstOrNull()
            ?: intent.getStringExtra("address")?.let { SmsUtils.normalizePhone(it) }?.takeIf { it.isNotBlank() }
        val body = intent.getStringExtra("sms_body")?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?: parsed.body
        return recipient to body
    }

    private fun openConversation(address: String, draftBody: String) {
        val convIntent = Intent(this, ConversationActivity::class.java).apply {
            putExtra(ConversationActivity.EXTRA_ADDRESS, address)
            if (draftBody.isNotBlank()) {
                putExtra(ConversationActivity.EXTRA_DRAFT_BODY, draftBody)
            }
        }
        startActivity(convIntent)
        finish()
    }

    private fun buildPickerUi() {
        val density = resources.displayMetrics.density
        val baseH = dp(16)
        val baseV = dp(12)

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(baseH, baseV, baseH, baseV)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(
                baseH + bars.left,
                baseV + bars.top,
                baseH + bars.right,
                baseV + bars.bottom
            )
            insets
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val backBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            text = "[←]"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(palette.textPrimary)
            background = ThemeManager.chipDrawable(palette, density)
            ThemeManager.attachPressScale(this)
            setOnClickListener { finish() }
        }

        val title = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            text = "  НОВОЕ СООБЩЕНИЕ"
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        header.addView(backBtn)
        header.addView(title)
        rootLayout.addView(header)

        if (prefilledBody.isNotBlank()) {
            val preview = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "ТЕКСТ: ${SmsUtils.truncateSnippet(prefilledBody, 80)}"
                setTextColor(palette.textSecondary)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = ThemeManager.cardDrawable(palette, density)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            rootLayout.addView(preview)
        }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        recipientInput = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            hint = "Номер или имя контакта..."
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textMuted)
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ThemeManager.inputDrawable(palette, density)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        val openBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = "[ЧАТ]"
            gravity = Gravity.CENTER
            minWidth = dp(64)
            minHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            setTextColor(palette.accent)
            background = ThemeManager.chipDrawable(palette, density, accentBorder = true)
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                val raw = recipientInput.text.toString().trim()
                val norm = SmsUtils.normalizePhone(raw)
                if (norm.isEmpty()) {
                    Toast.makeText(this@ComposeSmsActivity, "Введите номер получателя", Toast.LENGTH_SHORT).show()
                } else {
                    openConversation(norm, prefilledBody)
                }
            }
        }

        inputRow.addView(recipientInput)
        inputRow.addView(openBtn)
        rootLayout.addView(inputRow)

        emptyView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(palette.textMuted)
            setPadding(dp(4), dp(12), dp(4), dp(12))
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        contactsAdapter = ContactPickerAdapter(palette, density) { contact ->
            openConversation(contact.normalizedNumber, prefilledBody)
        }

        contactsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ComposeSmsActivity)
            adapter = contactsAdapter
            itemAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        rootLayout.addView(contactsRecycler)

        recipientInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                mainHandler.removeCallbacks(debouncedFilter)
                mainHandler.postDelayed(debouncedFilter, SEARCH_DEBOUNCE_MS)
            }
        })

        setContentView(rootLayout)
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun loadContactsAsync() {
        if (executor.isShutdown) return
        try {
            executor.execute {
                val loaded = SmsRepository.loadContacts(this)
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    allContacts = loaded
                    renderContacts(recipientInput.text?.toString().orEmpty())
                }
            }
        } catch (_: Exception) {
            // Executor shutting down
        }
    }

    private fun renderContacts(query: String) {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) {
            allContacts.take(100)
        } else {
            val qDigits = SmsUtils.digitsOnly(q)
            allContacts.filter { c ->
                c.name.lowercase(Locale.ROOT).contains(q) ||
                    (qDigits.isNotEmpty() && SmsUtils.digitsOnly(c.normalizedNumber).contains(qDigits))
            }.take(100)
        }

        contactsAdapter.submitList(filtered)
        if (filtered.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            emptyView.text = if (allContacts.isEmpty()) {
                "Нет контактов (или введите номер выше)"
            } else {
                "Ничего не найдено"
            }
        } else {
            emptyView.visibility = View.GONE
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class ContactPickerAdapter(
        private val palette: ThemePalette,
        private val density: Float,
        private val onClick: (ContactInfo) -> Unit
    ) : RecyclerView.Adapter<ContactPickerAdapter.VH>() {

        private val items = ArrayList<ContactInfo>()

        fun submitList(newItems: List<ContactInfo>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(52)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = ThemeManager.rowRippleDrawable(palette)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val nameTv = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13.5f
                setTextColor(palette.textPrimary)
            }
            val numTv = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                setTextColor(palette.textSecondary)
            }
            val div = View(ctx).apply {
                setBackgroundColor(palette.border)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1)
                )
            }
            row.addView(nameTv)
            row.addView(numTv)
            root.addView(row)
            root.addView(div)
            return VH(root, row, nameTv, numTv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = items[position]
            holder.nameTv.text = c.name
            holder.numTv.text = SmsUtils.formatPhone(c.normalizedNumber)
            holder.row.setOnClickListener { onClick(c) }
        }

        private fun dp(value: Int): Int = (value * density).toInt()

        class VH(
            root: View,
            val row: LinearLayout,
            val nameTv: TextView,
            val numTv: TextView
        ) : RecyclerView.ViewHolder(root)
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 120L
    }
}

package com.neitl.sms.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neitl.sms.R
import com.neitl.sms.data.Prefs
import com.neitl.sms.data.SmsMessage
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.notification.SmsNotifier
import com.neitl.sms.util.SmsUtils
import java.util.concurrent.Executors

class ConversationActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var palette: ThemePalette
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var threadId: Long = -1L
    private var address: String = ""
    private var contactName: String? = null
    private var pendingSendText: String? = null
    private var receiverRegistered = false
    private var observerRegistered = false

    private lateinit var rootLayout: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var inputEdit: EditText
    private lateinit var sendBtn: TextView
    private lateinit var adapter: MessageAdapter

    private val sendPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val text = pendingSendText
            pendingSendText = null
            if (!text.isNullOrBlank()) {
                performSend(text)
            }
        } else {
            pendingSendText = null
            Toast.makeText(this, "Нет разрешения на отправку SMS", Toast.LENGTH_SHORT).show()
        }
    }

    private val smsUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == SmsRepository.ACTION_SMS_UPDATED) {
                refreshMessages()
            }
        }
    }

    private val smsContentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshMessages()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        palette = ThemeManager.palette(prefs.themeId)
        ThemeManager.applySystemBars(this, palette)

        threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1L)
        address = intent.getStringExtra(EXTRA_ADDRESS).orEmpty().trim()
        contactName = intent.getStringExtra(EXTRA_CONTACT_NAME)
        val draftBody = intent.getStringExtra(EXTRA_DRAFT_BODY)

        if (address.isEmpty() && threadId <= 0L) {
            finish()
            return
        }

        buildUi()
        if (!draftBody.isNullOrBlank()) {
            inputEdit.setText(draftBody)
            inputEdit.setSelection(draftBody.length)
        }

        SmsNotifier.cancelThreadNotification(this, address)
        resolveMetadataAndLoad()
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                smsUpdatedReceiver,
                IntentFilter(SmsRepository.ACTION_SMS_UPDATED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        if (!observerRegistered && SmsRepository.hasReadSmsPermission(this)) {
            try {
                contentResolver.registerContentObserver(
                    Telephony.Sms.CONTENT_URI,
                    true,
                    smsContentObserver
                )
                observerRegistered = true
            } catch (_: Exception) {
                // Ignored
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SmsNotifier.cancelThreadNotification(this, address)
        refreshMessages()
    }

    override fun onStop() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(smsUpdatedReceiver)
            } catch (_: Exception) {
                // Ignored
            }
            receiverRegistered = false
        }
        if (observerRegistered) {
            try {
                contentResolver.unregisterContentObserver(smsContentObserver)
            } catch (_: Exception) {
                // Ignored
            }
            observerRegistered = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val density = resources.displayMetrics.density
        val p = palette
        val baseH = dp(10)
        val baseV = dp(8)

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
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

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }

        val backBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            text = "[←]"
            contentDescription = "Назад"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(p.textPrimary)
            background = ThemeManager.chipDrawable(p, density)
            ThemeManager.attachPressScale(this)
            setOnClickListener { finish() }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(p.textPrimary)
        }

        subtitleView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(p.textSecondary)
        }

        titleCol.addView(titleView)
        titleCol.addView(subtitleView)
        updateHeaderText()

        val callBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            text = "[☎]"
            contentDescription = "Позвонить"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(p.accent)
            background = ThemeManager.chipDrawable(p, density)
            ThemeManager.attachPressScale(this)
            setOnClickListener { dialRecipient() }
        }

        topBar.addView(backBtn)
        topBar.addView(titleCol)
        topBar.addView(callBtn)
        rootLayout.addView(topBar)

        val topDivider = View(this).apply {
            setBackgroundColor(p.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            )
        }
        rootLayout.addView(topDivider)

        emptyView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = "Сообщений пока нет"
            gravity = Gravity.CENTER
            setTextColor(p.textMuted)
            setPadding(dp(16), dp(24), dp(16), dp(16))
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        adapter = MessageAdapter(p, density) { msg ->
            copyMessage(msg)
        }

        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ConversationActivity).apply {
                stackFromEnd = true
            }
            this.adapter = this@ConversationActivity.adapter
            itemAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        rootLayout.addView(recyclerView)

        val bottomDivider = View(this).apply {
            setBackgroundColor(p.border)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply { topMargin = dp(4); bottomMargin = dp(8) }
        }
        rootLayout.addView(bottomDivider)

        // Bottom compose bar
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        inputEdit = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            hint = "> сообщение..."
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 4
            minHeight = dp(48)
            setTextColor(p.textPrimary)
            setHintTextColor(p.textMuted)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = ThemeManager.inputDrawable(p, density)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        sendBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[ОТПРАВИТЬ]"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            setTextColor(p.accent)
            background = ThemeManager.chipDrawable(p, density, accentBorder = true)
            ThemeManager.attachPressScale(this)
            setOnClickListener { onSendClicked() }
        }

        inputRow.addView(inputEdit)
        inputRow.addView(sendBtn)
        rootLayout.addView(inputRow)

        setContentView(rootLayout)
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun updateHeaderText() {
        val formatted = SmsUtils.formatPhone(address)
        val name = contactName?.takeIf { it.isNotBlank() }
        if (name != null) {
            titleView.text = name
            subtitleView.text = formatted
            subtitleView.visibility = View.VISIBLE
        } else {
            titleView.text = formatted
            subtitleView.visibility = View.GONE
        }
    }

    private fun resolveMetadataAndLoad() {
        executor.execute {
            if (contactName.isNullOrBlank() && address.isNotBlank()) {
                contactName = SmsRepository.resolveContactName(this, address)
            }
            if (threadId <= 0L && address.isNotBlank()) {
                threadId = SmsRepository.resolveThreadId(this, address)
            }
            SmsRepository.markThreadRead(this, threadId, address)
            val messages = SmsRepository.loadMessages(this, threadId, address)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updateHeaderText()
                renderMessages(messages)
            }
        }
    }

    private fun refreshMessages() {
        if (!SmsRepository.hasReadSmsPermission(this)) return
        executor.execute {
            if (threadId <= 0L && address.isNotBlank()) {
                threadId = SmsRepository.resolveThreadId(this, address)
            }
            SmsRepository.markThreadRead(this, threadId, address)
            val messages = SmsRepository.loadMessages(this, threadId, address)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                renderMessages(messages)
            }
        }
    }

    private fun renderMessages(messages: List<SmsMessage>) {
        adapter.submitList(messages)
        emptyView.visibility = if (messages.isEmpty()) View.VISIBLE else View.GONE
        if (messages.isNotEmpty()) {
            recyclerView.scrollToPosition(messages.size - 1)
        }
    }

    private fun onSendClicked() {
        val text = inputEdit.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        if (!SmsRepository.hasSendSmsPermission(this)) {
            pendingSendText = text
            sendPermissionLauncher.launch(Manifest.permission.SEND_SMS)
            return
        }
        performSend(text)
    }

    private fun performSend(text: String) {
        inputEdit.setText("")
        sendBtn.isEnabled = false
        executor.execute {
            val result = SmsRepository.sendSms(this, address, text)
            if (threadId <= 0L && address.isNotBlank()) {
                threadId = SmsRepository.resolveThreadId(this, address)
            }
            val messages = SmsRepository.loadMessages(this, threadId, address)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sendBtn.isEnabled = true
                if (result.isFailure) {
                    Toast.makeText(
                        this,
                        "Ошибка отправки: ${result.exceptionOrNull()?.localizedMessage ?: "неизвестно"}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                renderMessages(messages)
            }
        }
    }

    private fun dialRecipient() {
        val clean = SmsUtils.normalizePhone(address)
        if (clean.isEmpty() || clean.any { it.isLetter() }) {
            Toast.makeText(this, "Невозможно позвонить на этот адрес", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Нет приложения для звонков", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyMessage(msg: SmsMessage) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("sms", msg.body))
        Toast.makeText(this, getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_THREAD_ID = "extra_thread_id"
        const val EXTRA_ADDRESS = "extra_address"
        const val EXTRA_CONTACT_NAME = "extra_contact_name"
        const val EXTRA_DRAFT_BODY = "extra_draft_body"
    }
}

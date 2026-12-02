package com.neitl.sms.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neitl.sms.data.DefaultSmsHelper
import com.neitl.sms.data.Prefs
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.data.SmsThread
import com.neitl.sms.notification.SmsNotifier
import com.neitl.sms.util.SmsUtils
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var palette: ThemePalette
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var allThreads: List<SmsThread> = emptyList()
    private var currentQuery: String = ""
    private var receiverRegistered = false
    private var observerRegistered = false

    private lateinit var rootLayout: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var themeBtn: TextView
    private lateinit var newBtn: TextView
    private lateinit var defaultSmsBanner: LinearLayout
    private lateinit var defaultSmsText: TextView
    private lateinit var defaultSmsBtn: TextView
    private lateinit var permBanner: LinearLayout
    private lateinit var permText: TextView
    private lateinit var permBtn: TextView
    private lateinit var searchInput: EditText
    private lateinit var dividerView: View
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var adapter: ThreadAdapter

    private val defaultSmsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateBanners()
        refreshThreads()
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateBanners()
        refreshThreads()
    }

    private val smsUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == SmsRepository.ACTION_SMS_UPDATED) {
                refreshThreads()
            }
        }
    }

    private val smsContentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshThreads()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        palette = ThemeManager.palette(prefs.themeId)
        ThemeManager.applySystemBars(this, palette)
        SmsNotifier.ensureChannel(this)

        buildUi()
        applyTheme()
        requestMissingPermissionsIfNeeded()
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
        val latestTheme = ThemeManager.palette(prefs.themeId)
        if (latestTheme.id != palette.id) {
            palette = latestTheme
            ThemeManager.applySystemBars(this, palette)
            applyTheme()
        }
        updateBanners()
        refreshThreads()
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
        val baseH = dp(12)
        val baseV = dp(10)

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(baseH, baseV, baseH, baseV)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                baseH + bars.left,
                baseV + bars.top,
                baseH + bars.right,
                baseV + bars.bottom
            )
            insets
        }

        // Top header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        titleView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            letterSpacing = 0.06f
            text = "NEITL // SMS"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        themeBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[ТЕМА]"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            ThemeManager.attachPressScale(this)
            setOnClickListener { showThemeDialog() }
        }

        newBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[+ НОВЫЙ]"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ComposeSmsActivity::class.java))
            }
        }

        header.addView(titleView)
        header.addView(themeBtn)
        header.addView(newBtn)
        rootLayout.addView(header)

        // Default SMS app banner
        defaultSmsBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        defaultSmsText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "NEITL SMS не выбран приложением SMS по умолчанию"
            setPadding(0, 0, 0, dp(8))
        }
        defaultSmsBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = "[СДЕЛАТЬ ОСНОВНЫМ SMS]"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            ThemeManager.attachPressScale(this)
            setOnClickListener { requestDefaultSmsRole() }
        }
        defaultSmsBanner.addView(defaultSmsText)
        defaultSmsBanner.addView(defaultSmsBtn)
        rootLayout.addView(defaultSmsBanner)

        // Runtime permissions banner
        permBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        permText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "Требуется доступ к SMS и контактам для чтения диалогов"
            setPadding(0, 0, 0, dp(8))
        }
        permBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = "[РАЗРЕШИТЬ ДОСТУП К SMS]"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            ThemeManager.attachPressScale(this)
            setOnClickListener { requestAllRuntimePermissions() }
        }
        permBanner.addView(permText)
        permBanner.addView(permBtn)
        rootLayout.addView(permBanner)

        // Search input
        searchInput = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            hint = "> поиск диалогов..."
            isSingleLine = true
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    currentQuery = s?.toString().orEmpty()
                    applyFilter()
                }
            })
        }
        rootLayout.addView(searchInput)

        dividerView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            )
        }
        rootLayout.addView(dividerView)

        emptyView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(32), dp(16), dp(16))
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        adapter = ThreadAdapter(palette, density) { thread ->
            openThread(thread)
        }

        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.adapter
            itemAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        rootLayout.addView(recyclerView)

        setContentView(rootLayout)
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun applyTheme() {
        val density = resources.displayMetrics.density
        val p = palette

        rootLayout.setBackgroundColor(p.bg)
        titleView.setTextColor(p.textPrimary)

        themeBtn.setTextColor(p.textSecondary)
        themeBtn.background = ThemeManager.chipDrawable(p, density)

        newBtn.setTextColor(p.accent)
        newBtn.background = ThemeManager.chipDrawable(p, density, accentBorder = true)

        defaultSmsBanner.background = ThemeManager.cardDrawable(p, density, strokeColor = p.warn)
        defaultSmsText.setTextColor(p.warn)
        defaultSmsBtn.setTextColor(p.textPrimary)
        defaultSmsBtn.background = ThemeManager.chipDrawable(p, density, accentBorder = true)

        permBanner.background = ThemeManager.cardDrawable(p, density, strokeColor = p.danger)
        permText.setTextColor(p.danger)
        permBtn.setTextColor(p.textPrimary)
        permBtn.background = ThemeManager.chipDrawable(p, density)

        searchInput.setTextColor(p.textPrimary)
        searchInput.setHintTextColor(p.textMuted)
        searchInput.background = ThemeManager.inputDrawable(p, density)

        dividerView.setBackgroundColor(p.border)
        emptyView.setTextColor(p.textMuted)
        adapter.updatePalette(p)
    }

    private fun updateBanners() {
        val isDefault = DefaultSmsHelper.isDefaultSmsApp(this)
        defaultSmsBanner.visibility = if (isDefault) View.GONE else View.VISIBLE

        val hasSms = SmsRepository.hasReadSmsPermission(this)
        permBanner.visibility = if (hasSms) View.GONE else View.VISIBLE
    }

    private fun requestDefaultSmsRole() {
        val intent = DefaultSmsHelper.createRequestDefaultSmsIntent(this)
        if (intent != null) {
            try {
                defaultSmsLauncher.launch(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Не удалось открыть выбор SMS по умолчанию", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "Роль SMS недоступна на этом устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requiredRuntimePermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun requestMissingPermissionsIfNeeded() {
        val missing = requiredRuntimePermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestAllRuntimePermissions() {
        permissionLauncher.launch(requiredRuntimePermissions())
    }

    private fun refreshThreads() {
        if (!SmsRepository.hasReadSmsPermission(this)) {
            allThreads = emptyList()
            applyFilter()
            return
        }
        executor.execute {
            val loaded = SmsRepository.loadThreads(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allThreads = loaded
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val q = currentQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) {
            allThreads
        } else {
            val qDigits = SmsUtils.digitsOnly(q)
            allThreads.filter { t ->
                t.displayName.lowercase(Locale.ROOT).contains(q) ||
                    t.address.lowercase(Locale.ROOT).contains(q) ||
                    t.snippet.lowercase(Locale.ROOT).contains(q) ||
                    (qDigits.isNotEmpty() && SmsUtils.digitsOnly(t.normalizedAddress).contains(qDigits))
            }
        }
        adapter.submitList(filtered)

        if (filtered.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            emptyView.text = when {
                !SmsRepository.hasReadSmsPermission(this) -> "Нет доступа к SMS"
                q.isNotEmpty() -> "Ничего не найдено по «$currentQuery»"
                else -> "Диалогов пока нет.\nНажмите [+ НОВЫЙ], чтобы написать."
            }
        } else {
            emptyView.visibility = View.GONE
        }
    }

    private fun openThread(thread: SmsThread) {
        val intent = Intent(this, ConversationActivity::class.java).apply {
            putExtra(ConversationActivity.EXTRA_THREAD_ID, thread.threadId)
            putExtra(ConversationActivity.EXTRA_ADDRESS, thread.address)
            putExtra(ConversationActivity.EXTRA_CONTACT_NAME, thread.contactName)
        }
        startActivity(intent)
    }

    private fun showThemeDialog() {
        val themes = ThemeId.entries.toTypedArray()
        val labels = themes.map { t ->
            if (t == prefs.themeId) "● ${t.label}" else "  ${t.label}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Тема NEITL")
            .setItems(labels) { _, which ->
                val chosen = themes[which]
                prefs.themeId = chosen
                palette = ThemeManager.palette(chosen)
                ThemeManager.applySystemBars(this, palette)
                applyTheme()
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

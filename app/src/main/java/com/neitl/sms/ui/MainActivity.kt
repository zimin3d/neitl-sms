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
import android.app.AlertDialog
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private lateinit var palette: ThemePalette
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var allThreads: List<SmsThread> = emptyList()
    private var currentQuery: String = ""
    private var receiverRegistered = false
    private var observerRegistered = false
    private var permissionDialogPending = false

    private lateinit var rootLayout: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var themeBtn: TextView
    private lateinit var newBtn: TextView
    private lateinit var defaultSmsBtn: TextView
    private lateinit var permBanner: LinearLayout
    private lateinit var permText: TextView
    private lateinit var permBtn: TextView
    private lateinit var searchInput: EditText
    private lateinit var dividerView: View
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var adapter: ThreadAdapter

    private val debouncedRefresh = Runnable {
        refreshThreads()
    }

    private val defaultSmsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateBanners()
        refreshThreads()
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionDialogPending = false
        SmsRepository.invalidateContactsCache()
        updateBanners()
        refreshThreads()
    }

    private val smsUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == SmsRepository.ACTION_SMS_UPDATED) {
                scheduleRefreshThreads()
            }
        }
    }

    private val smsContentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            scheduleRefreshThreads()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        prefs.adoptExternalThemeIfNotOverridden(intent?.getStringExtra(Prefs.EXTRA_THEME))
        prefs.adoptSyncedTypography(intent)
        palette = ThemeManager.palette(prefs.themeId)
        ThemeManager.applySystemBars(this, palette)
        SmsNotifier.ensureChannel(this)

        buildUi()
        applyTheme()
        applyTypography()
        requestMissingPermissionsIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val themeChanged = prefs.adoptExternalThemeIfNotOverridden(intent.getStringExtra(Prefs.EXTRA_THEME))
        val typoChanged = prefs.adoptSyncedTypography(intent)
        if (themeChanged) {
            palette = ThemeManager.palette(prefs.themeId)
            ThemeManager.applySystemBars(this, palette)
            applyTheme()
        }
        if (typoChanged) {
            applyTypography()
        }
    }

    private fun applyTypography() {
        val scale = prefs.getFontScale()
        val bold = prefs.isBoldText()
        ThemeManager.applyTypography(rootLayout, scale, bold)
        adapter.applyTypography(scale, bold)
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
        mainHandler.removeCallbacks(debouncedRefresh)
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
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val density = resources.displayMetrics.density
        val compact = resources.configuration.screenWidthDp <= 340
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
            ).apply { bottomMargin = dp(8) }
        }

        titleView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compact) 14f else 15f
            letterSpacing = 0.05f
            text = "NEITL // SMS"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        themeBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compact) 15f else 12f
            text = if (compact) "◐" else "[ТЕМА]"
            contentDescription = "Выбрать тему"
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(44)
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
            minHeight = dp(44)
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

        // Compact 1-line Default SMS app banner matching NEITL Phone
        defaultSmsBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[→ СДЕЛАТЬ ОСНОВНЫМ SMS]"
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            ThemeManager.attachPressScale(this)
            setOnClickListener { requestDefaultSmsRole() }
        }
        rootLayout.addView(defaultSmsBtn)

        // Runtime permissions banner (hidden while system permission modal is pending)
        permBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        permText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "Требуется доступ к SMS и контактам"
            setPadding(0, 0, 0, dp(6))
        }
        permBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[РАЗРЕШИТЬ ДОСТУП К SMS]"
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(10), dp(4), dp(10), dp(4))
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

        defaultSmsBtn.setTextColor(p.warn)
        defaultSmsBtn.background = ThemeManager.cardDrawable(p, density, strokeColor = p.warn, fillColor = p.chip)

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
        defaultSmsBtn.visibility = if (isDefault) View.GONE else View.VISIBLE

        val hasSms = SmsRepository.hasReadSmsPermission(this)
        permBanner.visibility = if (hasSms || permissionDialogPending) View.GONE else View.VISIBLE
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
            permissionDialogPending = true
            updateBanners()
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestAllRuntimePermissions() {
        permissionDialogPending = true
        updateBanners()
        permissionLauncher.launch(requiredRuntimePermissions())
    }

    private fun scheduleRefreshThreads() {
        mainHandler.removeCallbacks(debouncedRefresh)
        mainHandler.postDelayed(debouncedRefresh, REFRESH_DEBOUNCE_MS)
    }

    private fun refreshThreads() {
        if (!SmsRepository.hasReadSmsPermission(this)) {
            allThreads = emptyList()
            applyFilter()
            return
        }
        if (executor.isShutdown) return
        try {
            executor.execute {
                val loaded = SmsRepository.loadThreads(this)
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    allThreads = loaded
                    applyFilter()
                }
            }
        } catch (_: Exception) {
            // Executor shutting down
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

    companion object {
        private const val REFRESH_DEBOUNCE_MS = 250L
    }
}

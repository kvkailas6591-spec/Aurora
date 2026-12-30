package com.aurora.launcher

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_PREFS = "aurora_app_preferences"
        private const val PROFILE_PREFS = "aurora_profile_preferences"
        private const val IDLE_AMBIENT_MS = 5 * 60 * 1000L
        private const val WALLPAPER_ROTATE_MS = 30 * 60 * 1000L
        private const val KEY_HIDDEN_APPS = "hidden_packages"
        private const val KEY_PINNED_APPS = "pinned_packages"
        private const val KEY_APP_ORDER = "app_order"
        private const val KEY_SLEEP_MINUTES = "sleep_minutes"
        private const val KEY_SLEEP_DEADLINE = "sleep_deadline"
        private const val KEY_PIN_ENABLED = "pin_enabled"
        private const val KEY_PIN = "parent_pin"
        private const val KEY_PROFILE_IDS = "profile_ids"
        private const val KEY_ACTIVE_PROFILE = "active_profile"
        private val DEFAULT_PROFILES = listOf("kailash", "family", "guest")
        private val DEFAULT_PROFILE_NAMES = mapOf(
            "kailash" to "Kailash",
            "family" to "Family",
            "guest" to "Guest"
        )
    }

    private lateinit var bgImage: ImageView
    private lateinit var bgVideo: VideoView
    private lateinit var bgAurora: AnimatedAuroraView
    private lateinit var uiOverlay: View
    private lateinit var sleepOverlay: View
    private lateinit var controlScrim: View
    private lateinit var controlPanel: ScrollView
    private lateinit var controlPanelContent: LinearLayout
    private lateinit var welcomeCard: View
    private lateinit var welcomeOverlay: View
    private lateinit var welcomeOverlayText: TextView
    private lateinit var welcomeOverlayName: TextView
    private lateinit var tvGreeting: TextView
    private lateinit var tvWelcomeGreeting: TextView
    private lateinit var tvWelcomeName: TextView
    private lateinit var tvFocusedApp: TextView
    private lateinit var btnProfile: TextView
    private lateinit var rvDock: RecyclerView
    private lateinit var gridApps: RecyclerView

    private val handler = Handler(Looper.getMainLooper())
    private var ambientRunnable: Runnable? = null
    private var sleepRunnable: Runnable? = null
    private var rotationRunnable: Runnable? = null
    private var welcomeRunnable: Runnable? = null
    private var welcomeOverlayRunnable: Runnable? = null
    private var sleepTimerButton: TextView? = null
    private var permissionRequestStarted = false
    private var activityResumed = false
    private var controlPanelOpen = false
    private var ambientMode = false
    private var screenReceiverRegistered = false
    private var activeProfileId = "kailash"
    private var allApps: List<ResolveInfo> = emptyList()
    private var lastInteractionAtMillis = 0L
    private var consumeAppConfirmKeyUp = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                wakeFromAmbientOrSleep()
                resetIdleTimers()
                showWelcome()
                showWelcomeOverlay()
            }
        }
    }

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                persistUriPermission(uri)
                WallpaperManagerHelper.saveStaticWallpaper(this, uri, activeProfileId)
                applyStaticWallpaper(uri)
            }
        }

    private val videoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            permissionRequestStarted = false
            if (results.values.any { it } || hasVideoPermission()) {
                loadWallpaperFromPreferences()
                scheduleWallpaperRotation()
            } else {
                showWallpaperFallback()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        bgImage = findViewById(R.id.bgImage)
        bgVideo = findViewById(R.id.bgVideoView)
        bgAurora = findViewById(R.id.bgAurora)
        uiOverlay = findViewById(R.id.uiOverlay)
        sleepOverlay = findViewById(R.id.sleepOverlay)
        controlScrim = findViewById(R.id.controlScrim)
        controlPanel = findViewById(R.id.controlPanel)
        controlPanelContent = findViewById(R.id.controlPanelContent)
        welcomeCard = findViewById(R.id.welcomeCard)
        welcomeOverlay = findViewById(R.id.welcomeOverlay)
        welcomeOverlayText = findViewById(R.id.welcomeOverlayText)
        welcomeOverlayName = findViewById(R.id.welcomeOverlayName)
        tvGreeting = findViewById(R.id.tvGreeting)
        tvWelcomeGreeting = findViewById(R.id.tvWelcomeGreeting)
        tvWelcomeName = findViewById(R.id.tvWelcomeName)
        tvFocusedApp = findViewById(R.id.tvFocusedApp)
        btnProfile = findViewById(R.id.btnProfile)
        rvDock = findViewById(R.id.rvDock)
        gridApps = findViewById(R.id.gridApps)
        initializeProfilesAndApps()
        configureAppRows()
        updateGreeting()
        buildControlCenter()

        btnProfile.apply {
            setOnClickListener { showProfileManager() }
            setOnFocusChangeListener { view, focused -> view.applyTvOSFocus(focused, 1.05f) }
        }
        findViewById<View>(R.id.btnMenu).apply {
            setOnClickListener { toggleControlPanel() }
            setOnFocusChangeListener { view, hasFocus -> view.applyTvOSFocus(hasFocus, 1.08f) }
        }
        controlScrim.setOnClickListener { closeControlPanel(restoreDockFocus = true) }
        controlPanel.setOnClickListener { }
        welcomeOverlay.setOnClickListener { dismissWelcomeOverlay() }
        registerScreenReceiver()
        showWelcome()
        rvDock.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        updateGreeting()
        wakeFromAmbientOrSleep()
        resetIdleTimers()
        loadWallpaperFromPreferences()
        scheduleWallpaperRotation()
        showWelcomeOverlay()
    }

    override fun onPause() {
        activityResumed = false
        cancelIdleTimers()
        cancelWallpaperRotation()
        stopVideo()
        super.onPause()
    }

    override fun onDestroy() {
        cancelIdleTimers()
        cancelWallpaperRotation()
        welcomeRunnable?.let(handler::removeCallbacks)
        welcomeOverlayRunnable?.let(handler::removeCallbacks)
        welcomeOverlay.animate().cancel()
        sleepTimerButton = null
        if (screenReceiverRegistered) unregisterReceiver(screenOnReceiver)
        stopVideo()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && consumeAppConfirmKeyUp &&
            event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)
        ) {
            consumeAppConfirmKeyUp = false
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastInteractionAtMillis = System.currentTimeMillis()
            if (welcomeOverlay.visibility == View.VISIBLE) {
                dismissWelcomeOverlay()
                resetIdleTimers()
                return true
            }
            dismissWelcome()
            wakeFromAmbientOrSleep()
            resetIdleTimers()
            val focusedApp = currentFocus?.tag as? ResolveInfo
            if (!consumeAppConfirmKeyUp && event.isLongPress &&
                event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER) &&
                focusedApp != null
            ) {
                showQuickAppMenu(focusedApp)
                consumeAppConfirmKeyUp = true
                return true
            }
            if (event.repeatCount == 0 &&
                (event.keyCode == KeyEvent.KEYCODE_MENU ||
                    event.keyCode == KeyEvent.KEYCODE_SETTINGS)
            ) {
                if (event.keyCode == KeyEvent.KEYCODE_MENU && focusedApp != null) {
                    showQuickAppMenu(focusedApp)
                    return true
                }
                toggleControlPanel()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteractionAtMillis = System.currentTimeMillis()
        dismissWelcome()
        wakeFromAmbientOrSleep()
        resetIdleTimers()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (welcomeOverlay.visibility == View.VISIBLE) {
            dismissWelcomeOverlay()
        } else if (controlPanelOpen) {
            closeControlPanel(restoreDockFocus = true)
        } else if (uiOverlay.visibility != View.VISIBLE || ambientMode) {
            wakeFromAmbientOrSleep()
            rvDock.requestFocus()
        } else {
            rvDock.requestFocus()
        }
    }

    private fun initializeProfilesAndApps() {
        val preferences = profilePreferences()
        val savedIds = preferences.getStringSet(KEY_PROFILE_IDS, null)
        val ids = savedIds?.toMutableSet() ?: DEFAULT_PROFILES.toMutableSet()
        DEFAULT_PROFILES.forEach { id ->
            ids.add(id)
            if (!preferences.contains(profileNameKey(id))) {
                preferences.edit().putString(profileNameKey(id), DEFAULT_PROFILE_NAMES[id]).apply()
            }
        }
        preferences.edit().putStringSet(KEY_PROFILE_IDS, ids).apply()
        activeProfileId = preferences.getString(KEY_ACTIVE_PROFILE, "kailash")
            ?.takeIf { it in ids } ?: "kailash"

        allApps = discoverApps()
        val appPreferences = appPreferences()
        if (!appPreferences.contains(KEY_APP_ORDER)) {
            appPreferences.edit()
                .putString(KEY_APP_ORDER, allApps.joinToString("|") { it.activityInfo.packageName })
                .apply()
        }
        val oldPinned = appPreferences.getStringSet(KEY_PINNED_APPS, null)
        val defaultPinned = oldPinned?.toSet()
            ?: allApps.take(8).mapTo(mutableSetOf()) { it.activityInfo.packageName }
        val profileEditor = preferences.edit()
        ids.forEach { id ->
            val pinnedKey = profilePinnedKey(id)
            if (!preferences.contains(pinnedKey)) {
                profileEditor.putStringSet(pinnedKey, defaultPinned)
            }
        }
        profileEditor.apply()
    }

    private fun configureAppRows() {
        rvDock.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        gridApps.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        refreshAppRows()
    }

    private fun refreshAppRows() {
        allApps = sortApps(discoverApps())
        val hidden = appPreferences().getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
        val pinned = profilePreferences().getStringSet(profilePinnedKey(activeProfileId), emptySet())
            .orEmpty()
        val shown = allApps.filter { it.activityInfo.packageName !in hidden }
        val dockApps = shown.filter { it.activityInfo.packageName in pinned }
        val otherApps = shown.filterNot { it.activityInfo.packageName in pinned }
        rvDock.adapter = createAppAdapter(dockApps, includeAddTile = true)
        gridApps.adapter = createAppAdapter(otherApps)
    }

    private fun createAppAdapter(
        apps: List<ResolveInfo>,
        includeAddTile: Boolean = false
    ): AppAdapter = AppAdapter(
        apps,
        { label -> tvFocusedApp.smoothTitleChange(label) },
        ::animateAndLaunchApp,
        ::showAppsManager,
        ::showQuickAppMenu,
        includeAddTile
    )

    @Suppress("DEPRECATION")
    private fun discoverApps(): List<ResolveInfo> {
        val apps = mutableListOf<ResolveInfo>()
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).forEach { category ->
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (info in packageManager.queryIntentActivities(intent, 0)) {
                if (info.activityInfo.packageName != packageName &&
                    apps.none { it.activityInfo.packageName == info.activityInfo.packageName }
                ) {
                    apps.add(info)
                }
            }
        }
        return apps
    }

    private fun sortApps(apps: List<ResolveInfo>): List<ResolveInfo> {
        val order = appPreferences().getString(KEY_APP_ORDER, null)
            ?.split("|")
            ?.withIndex()
            ?.associate { it.value to it.index }
            .orEmpty()
        return apps.sortedWith(
            compareBy<ResolveInfo> { order[it.activityInfo.packageName] ?: Int.MAX_VALUE }
                .thenBy { it.loadLabel(packageManager).toString().lowercase() }
        )
    }

    private fun animateAndLaunchApp(info: ResolveInfo, tile: View) {
        val density = resources.displayMetrics.density
        tile.cameraDistance = 8_000 * density
        tile.animate().cancel()
        tile.animate()
            .scaleX(0.94f)
            .scaleY(0.94f)
            .rotationY(-7f)
            .setDuration(65)
            .withEndAction {
                tile.animate()
                    .scaleX(1.23f)
                    .scaleY(1.23f)
                    .rotationY(12f)
                    .alpha(0f)
                    .setDuration(230)
                    .withEndAction {
                        tile.animate().cancel()
                        tile.alpha = 1f
                        tile.rotationY = 0f
                        tile.scaleX = 1f
                        tile.scaleY = 1f
                        launchApp(info)
                    }
                    .start()
            }
            .start()
    }

    @Suppress("DEPRECATION")
    private fun launchApp(info: ResolveInfo) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            setClassName(info.activityInfo.packageName, info.activityInfo.name)
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        try {
            startActivity(intent)
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        } catch (_: ActivityNotFoundException) {
            showToast("Unable to open ${info.loadLabel(packageManager)}")
        } catch (_: SecurityException) {
            showToast("Unable to open ${info.loadLabel(packageManager)}")
        }
    }

    private fun buildControlCenter() {
        controlPanelContent.removeAllViews()
        sleepTimerButton = null
        val title = TextView(this).apply {
            text = "CONTROL CENTER"
            textSize = 14f
            letterSpacing = 0.12f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(6), dp(2), dp(6), dp(12))
        }
        controlPanelContent.addView(title)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
        }
        val wifiButton = panelButton("Wi-Fi", minHeight = 66) {
            closeControlPanel(restoreDockFocus = false)
            openWifiSettings()
        }
        val dndButton = panelButton(dndLabel(), active = isDndEnabled(), minHeight = 66) {
            toggleDoNotDisturb()
        }
        val sleepButton = panelButton(
            sleepTimerLabel(),
            active = sleepTimerRemainingMillis() > 0,
            minHeight = 66
        ) { showSleepTimerOptions() }
        sleepTimerButton = sleepButton
        val screenButton = panelButton("Screen Off / Sleep", minHeight = 66) {
            closeControlPanel(restoreDockFocus = false)
            enterSleepMode()
        }
        val wallpaperButton = panelButton(
            wallpaperModeLabel(),
            active = WallpaperManagerHelper.mode(this, activeProfileId) ==
                WallpaperManagerHelper.MODE_VIDEO,
            minHeight = 66
        ) {
            toggleWallpaperMode()
        }
        val settingsButton = panelButton("Settings", minHeight = 66) {
            closeControlPanel(restoreDockFocus = false)
            showLauncherPreferences()
        }
        val defaultHomeButton = panelButton("Set as Default Launcher", minHeight = 66) {
            closeControlPanel(restoreDockFocus = false)
            openHomeAppSettings()
        }
        listOf(wifiButton, dndButton, sleepButton, screenButton, wallpaperButton,
            settingsButton, defaultHomeButton).forEachIndexed { index, button ->
            controls.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(66)
            ).apply {
                if (index > 0) topMargin = dp(8)
            })
        }
        controlPanelContent.addView(controls)
    }

    private fun panelButton(
        label: String,
        active: Boolean = false,
        minHeight: Int = 72,
        action: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setTextColor(Color.WHITE)
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(7), dp(5), dp(7), dp(5))
        background = glassBackground(active)
        isFocusable = true
        isClickable = true
        this.minHeight = dp(minHeight)
        setOnFocusChangeListener { view, focused ->
            view.applyTvOSFocus(focused, 1.05f)
            background = glassBackground(active, focused)
            if (focused) view.playSoundEffect(SoundEffectConstants.CLICK)
        }
        setOnClickListener { action() }
    }

    private fun glassBackground(
        active: Boolean,
        focused: Boolean = false,
        circular: Boolean = false
    ) = GradientDrawable().apply {
        shape = if (circular) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
        cornerRadius = if (circular) dp(25).toFloat() else dp(18).toFloat()
        setColor(if (active) 0x66585858 else 0x80141418.toInt())
        setStroke(
            if (focused) dp(2) else dp(1),
            if (focused) Color.WHITE else if (active) 0xAAFFFFFF.toInt() else 0x55FFFFFF
        )
    }

    private fun toggleControlPanel() {
        if (controlPanelOpen) closeControlPanel(restoreDockFocus = true) else openControlPanel()
    }

    private fun openControlPanel() {
        buildControlCenter()
        controlPanelOpen = true
        controlScrim.visibility = View.VISIBLE
        controlPanel.visibility = View.VISIBLE
        controlScrim.alpha = 0f
        controlPanel.alpha = 0f
        controlPanel.scaleX = 0.94f
        controlPanel.scaleY = 0.94f
        controlScrim.animate().alpha(1f).setDuration(180).start()
        controlPanel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
        focusFirstPanelTile()
    }

    private fun closeControlPanel(restoreDockFocus: Boolean) {
        if (!controlPanelOpen) {
            if (restoreDockFocus) rvDock.requestFocus()
            return
        }
        controlPanelOpen = false
        controlPanel.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(160)
            .withEndAction { controlPanel.visibility = View.GONE }
            .start()
        controlScrim.animate().alpha(0f).setDuration(160)
            .withEndAction { controlScrim.visibility = View.GONE }
            .start()
        if (restoreDockFocus) rvDock.requestFocus()
    }

    private fun togglePinLock() {
        if (pinLockEnabled()) {
            showPinPad("Enter PIN to disable lock") { entered ->
                if (entered == savedPin()) {
                    appPreferences().edit().putBoolean(KEY_PIN_ENABLED, false).apply()
                    buildControlCenter()
                    showToast("PIN lock disabled")
                } else {
                    showToast("Incorrect PIN")
                }
            }
        } else if (savedPin() == null) {
            requestNewPin {
                appPreferences().edit().putBoolean(KEY_PIN_ENABLED, true).apply()
                buildControlCenter()
                showToast("PIN lock enabled")
            }
        } else {
            showPinPad("Enter PIN to enable lock") { entered ->
                if (entered == savedPin()) {
                    appPreferences().edit().putBoolean(KEY_PIN_ENABLED, true).apply()
                    buildControlCenter()
                    showToast("PIN lock enabled")
                } else {
                    showToast("Incorrect PIN")
                }
            }
        }
    }

    private fun requirePinIfLocked(onAuthorized: () -> Unit) {
        if (!pinLockEnabled()) {
            onAuthorized()
            return
        }
        showPinPad("Enter PIN to continue") { entered ->
            if (entered == savedPin()) onAuthorized() else showToast("Incorrect PIN")
        }
    }

    private fun showPinPad(title: String, onComplete: (String) -> Unit) {
        val entered = StringBuilder()
        val value = TextView(this).apply {
            text = " "
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(12))
        }
        val keypad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val dialogContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
            addView(value)
            addView(keypad)
        }
        lateinit var dialog: AlertDialog
        fun updateValue() {
            value.text = "●".repeat(entered.length)
        }
        fun addKeyRow(keys: List<String>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            keys.forEach { key ->
                val button = panelButton(key, active = false, minHeight = 56) {
                    when (key) {
                        "Clear" -> entered.clear()
                        "⌫" -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.lastIndex)
                        else -> if (entered.length < 4) entered.append(key)
                    }
                    updateValue()
                }
                val params = LinearLayout.LayoutParams(dp(76), dp(56)).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                row.addView(button, params)
            }
            keypad.addView(row)
        }
        addKeyRow(listOf("1", "2", "3"))
        addKeyRow(listOf("4", "5", "6"))
        addKeyRow(listOf("7", "8", "9"))
        addKeyRow(listOf("Clear", "0", "⌫"))

        dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(dialogContent)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.control_panel_bg)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (entered.length == 4) {
                    val pin = entered.toString()
                    dialog.dismiss()
                    onComplete(pin)
                } else {
                    showToast("Enter all 4 digits")
                }
            }
            (keypad.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
        dialog.show()
    }

    private fun requestNewPin(onSaved: () -> Unit) {
        showPinPad("Create a 4-digit PIN") { first ->
            showPinPad("Confirm your PIN") { confirm ->
                if (first == confirm) {
                    appPreferences().edit().putString(KEY_PIN, first).apply()
                    onSaved()
                } else {
                    showToast("PINs did not match; try again from Launcher Prefs")
                }
            }
        }
    }

    private fun showLauncherPreferences() {
        val items = arrayOf(
            "Manage Profiles",
            "Edit Display Name",
            "Wallpapers",
            "Set as Default Launcher",
            "Change 4-Digit PIN"
        )
        AlertDialog.Builder(this)
            .setTitle("Launcher Preferences")
            .setItems(items) { _, selected ->
                when (selected) {
                    0 -> showProfileManager()
                    1 -> renameProfile(activeProfileId)
                    2 -> showWallpaperSwitcher()
                    3 -> openHomeAppSettings()
                    4 -> changePin()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun changePin() {
        if (savedPin() == null) {
            requestNewPin { showToast("PIN saved") }
            return
        }
        showPinPad("Enter current PIN") { current ->
            if (current == savedPin()) requestNewPin { showToast("PIN changed") }
            else showToast("Incorrect PIN")
        }
    }

    private fun showProfileManager() {
        val ids = profileIds()
        val names = ids.map { profileName(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Profiles")
            .setItems(names) { _, selected -> showProfileActions(ids[selected]) }
            .setNeutralButton("Add Profile") { _, _ -> createProfile() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showProfileActions(profileId: String) {
        val actions = if (profileId in DEFAULT_PROFILES) {
            arrayOf("Switch to Profile", "Rename Profile")
        } else {
            arrayOf("Switch to Profile", "Rename Profile", "Delete Profile")
        }
        AlertDialog.Builder(this)
            .setTitle(profileName(profileId))
            .setItems(actions) { _, selected ->
                when (selected) {
                    0 -> switchProfile(profileId)
                    1 -> renameProfile(profileId)
                    2 -> deleteProfile(profileId)
                }
            }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun createProfile() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            hint = "Profile name"
        }
        AlertDialog.Builder(this)
            .setTitle("Add Profile")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    showToast("Profile name cannot be empty")
                } else {
                    val id = "custom_${System.currentTimeMillis()}"
                    val ids = profileIds().toMutableSet().apply { add(id) }
                    profilePreferences().edit()
                        .putStringSet(KEY_PROFILE_IDS, ids)
                        .putString(profileNameKey(id), name)
                        .putStringSet(profilePinnedKey(id), profilePreferences()
                            .getStringSet(profilePinnedKey(activeProfileId), emptySet()).orEmpty())
                        .putBoolean(profileRotateKey(id), autoRotateEnabled())
                        .apply()
                    refreshControlCenter()
                    showToast("$name profile created")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renameProfile(profileId: String) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(profileName(profileId))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Edit Display Name")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    showToast("Display name cannot be empty")
                } else {
                    profilePreferences().edit().putString(profileNameKey(profileId), name).apply()
                    updateGreeting()
                    refreshControlCenter()
                    showToast("Profile name saved")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteProfile(profileId: String) {
        if (profileId == activeProfileId) {
            showToast("Switch profiles before deleting this one")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Delete ${profileName(profileId)}?")
            .setMessage("Its profile-specific Dock and wallpaper settings will be removed.")
            .setPositiveButton("Delete") { _, _ ->
                val ids = profileIds().toMutableSet().apply { remove(profileId) }
                profilePreferences().edit()
                    .putStringSet(KEY_PROFILE_IDS, ids)
                    .remove(profileNameKey(profileId))
                    .remove(profilePinnedKey(profileId))
                    .remove(profileRotateKey(profileId))
                    .apply()
                showProfileManager()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun cycleProfile() {
        val ids = profileIds()
        val index = ids.indexOf(activeProfileId)
        switchProfile(ids[(index + 1).mod(ids.size)])
    }

    private fun switchProfile(profileId: String) {
        if (profileId == activeProfileId) return
        val action = {
            activeProfileId = profileId
            profilePreferences().edit().putString(KEY_ACTIVE_PROFILE, profileId).apply()
            refreshAppRows()
            updateGreeting()
            loadWallpaperFromPreferences()
            scheduleWallpaperRotation()
            showWelcome()
            refreshControlCenter()
        }
        if (profileId == "kailash" &&
            activeProfileId in listOf("family", "guest") &&
            pinLockEnabled()
        ) {
            requirePinIfLocked(action)
        } else {
            action()
        }
    }

    private fun profileIds(): List<String> {
        val ids = profilePreferences().getStringSet(KEY_PROFILE_IDS, DEFAULT_PROFILES.toSet())
            .orEmpty()
        return DEFAULT_PROFILES.filter { it in ids } + ids.filterNot { it in DEFAULT_PROFILES }.sorted()
    }

    private fun profileName(profileId: String): String =
        profilePreferences().getString(profileNameKey(profileId), DEFAULT_PROFILE_NAMES[profileId])
            ?: "Profile"

    private fun updateGreeting() {
        val period = greetingPeriod(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        val name = profileName(activeProfileId)
        tvGreeting.text = "$period, $name"
        tvWelcomeGreeting.text = period
        tvWelcomeName.text = "Welcome back, $name"
        welcomeOverlayName.text = "Welcome back $name"
        btnProfile.text = name
    }

    private fun showWelcome() {
        updateGreeting()
        welcomeRunnable?.let(handler::removeCallbacks)
        welcomeCard.animate().cancel()
        welcomeCard.visibility = View.VISIBLE
        welcomeCard.alpha = 0f
        welcomeCard.scaleX = 0.97f
        welcomeCard.scaleY = 0.97f
        welcomeCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).start()
        welcomeRunnable = Runnable {
            welcomeCard.animate().alpha(0f).setDuration(420)
                .withEndAction { welcomeCard.visibility = View.GONE }
                .start()
        }
        handler.postDelayed(welcomeRunnable!!, 2_500L)
    }

    private fun dismissWelcome() {
        welcomeRunnable?.let(handler::removeCallbacks)
        welcomeRunnable = null
        if (welcomeCard.visibility == View.VISIBLE) {
            welcomeCard.animate().cancel()
            welcomeCard.animate().alpha(0f).setDuration(160)
                .withEndAction { welcomeCard.visibility = View.GONE }
                .start()
        }
    }

    private fun showWelcomeOverlay() {
        updateGreeting()
        welcomeOverlayRunnable?.let(handler::removeCallbacks)
        welcomeOverlay.animate().cancel()
        welcomeOverlay.alpha = 1f
        welcomeOverlay.visibility = View.VISIBLE
        welcomeOverlayText.animate().cancel()
        welcomeOverlayText.alpha = 0f
        welcomeOverlayText.scaleX = 0.95f
        welcomeOverlayText.scaleY = 0.95f
        welcomeOverlayText.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(350L).start()
        welcomeOverlayRunnable = Runnable { dismissWelcomeOverlay() }
        handler.postDelayed(welcomeOverlayRunnable!!, 4_000L)
    }

    private fun dismissWelcomeOverlay() {
        welcomeOverlayRunnable?.let(handler::removeCallbacks)
        welcomeOverlayRunnable = null
        welcomeOverlayText.animate().cancel()
        welcomeOverlay.animate().cancel()
        welcomeOverlay.animate().alpha(0f).setDuration(600L)
            .withEndAction {
                welcomeOverlay.visibility = View.GONE
                welcomeOverlay.alpha = 1f
                welcomeOverlayText.alpha = 1f
                focusFirstApp()
            }
            .start()
    }

    private fun focusFirstApp() {
        rvDock.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            ?: rvDock.requestFocus()
    }

    private fun registerScreenReceiver() {
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        ContextCompat.registerReceiver(
            this,
            screenOnReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        screenReceiverRegistered = true
    }

    private fun showWallpaperSwitcher() {
        val videos = discoverVideoPlaylist()
        val entries = videos.map { it.first } + listOf("Animated Aurora", "Static Wallpaper")
        AlertDialog.Builder(this)
            .setTitle("Choose Wallpaper")
            .setItems(entries.toTypedArray()) { _, selected ->
                when {
                    selected < videos.size -> selectVideoWallpaper(videos[selected].second)
                    selected == videos.size -> selectAnimatedWallpaper()
                    else -> launchImagePicker()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun selectVideoWallpaper(uri: Uri? = null) {
        val selected = uri ?: discoverVideoPlaylist().firstOrNull()?.second
        if (selected == null) {
            showWallpaperFallback()
            return
        }
        WallpaperManagerHelper.saveLiveWallpaper(this, selected, activeProfileId)
        loadVideo(selected, "Live wallpaper loaded")
        scheduleWallpaperRotation()
    }

    private fun selectAnimatedWallpaper() {
        WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_ANIMATED, activeProfileId)
        showAnimatedBackground()
        showToast("Animated Aurora wallpaper enabled")
        scheduleWallpaperRotation()
    }

    private fun wallpaperModeLabel(): String {
        val mode = WallpaperManagerHelper.mode(this, activeProfileId)
        val label = if (mode == WallpaperManagerHelper.MODE_VIDEO) "Live" else "Static"
        return "Wallpapers\n$label"
    }

    private fun toggleWallpaperMode() {
        val mode = WallpaperManagerHelper.mode(this, activeProfileId)
        if (mode == WallpaperManagerHelper.MODE_VIDEO && !hasVideoPermission()) {
            requestVideoPermissionIfNeeded()
            return
        }
        if (mode == WallpaperManagerHelper.MODE_VIDEO) {
            WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_STATIC, activeProfileId)
            val staticUri = WallpaperManagerHelper.staticWallpaperUri(this, activeProfileId)
            if (staticUri != null) applyStaticWallpaper(staticUri) else showAnimatedBackground()
            cancelWallpaperRotation()
        } else {
            WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_VIDEO, activeProfileId)
            if (hasVideoPermission()) {
                loadWallpaperFromPreferences()
                scheduleWallpaperRotation()
            } else {
                showWallpaperFallback()
                requestVideoPermissionIfNeeded()
            }
        }
        refreshControlCenter()
    }

    private fun refreshWallpaper() {
        val selected = WallpaperManagerHelper.savedVideoUri(this, activeProfileId)
            ?: discoverVideoPlaylist().firstOrNull()?.second
        if (selected == null) {
            showWallpaperFallback()
            return
        }
        WallpaperManagerHelper.saveLiveWallpaper(this, selected, activeProfileId)
        loadVideo(selected, "Wallpaper playlist refreshed")
        scheduleWallpaperRotation()
    }

    private fun loadWallpaperFromPreferences() {
        when (WallpaperManagerHelper.mode(this, activeProfileId)) {
            WallpaperManagerHelper.MODE_STATIC -> {
                val uri = WallpaperManagerHelper.staticWallpaperUri(this, activeProfileId)
                if (uri != null) applyStaticWallpaper(uri) else showAnimatedBackground()
            }
            WallpaperManagerHelper.MODE_VIDEO -> {
                if (!hasVideoPermission()) {
                    showWallpaperFallback()
                    return
                }
                val playlist = discoverVideoPlaylist()
                val savedUri = WallpaperManagerHelper.savedVideoUri(this, activeProfileId)
                val selected = playlist.firstOrNull { it.second == savedUri }?.second
                    ?: playlist.firstOrNull()?.second
                if (selected != null) {
                    WallpaperManagerHelper.saveLiveWallpaper(this, selected, activeProfileId)
                    loadVideo(selected)
                } else {
                    showWallpaperFallback()
                }
            }
            else -> showAnimatedBackground()
        }
    }

    private fun loadVideo(uri: Uri, successMessage: String? = null) {
        stopVideo()
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.GONE
        bgVideo.alpha = 0f
        bgVideo.visibility = View.VISIBLE
        bgVideo.setOnPreparedListener { player: MediaPlayer ->
            try {
                player.isLooping = true
                player.setVolume(0f, 0f)
                player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                if (activityResumed) {
                    bgVideo.start()
                    bgVideo.animate().alpha(1f).setDuration(550).start()
                }
                if (successMessage != null) showToast(successMessage)
            } catch (_: IllegalStateException) {
                showWallpaperFallback()
            } catch (_: SecurityException) {
                showWallpaperFallback()
            }
        }
        bgVideo.setOnErrorListener { _, _, _ ->
            stopVideo()
            showWallpaperFallback()
            true
        }
        try {
            bgVideo.setVideoURI(uri)
        } catch (_: SecurityException) {
            stopVideo()
            showWallpaperFallback()
        } catch (_: IllegalArgumentException) {
            stopVideo()
            showWallpaperFallback()
        } catch (_: IllegalStateException) {
            stopVideo()
            showWallpaperFallback()
        }
    }

    private fun discoverVideoPlaylist(): List<Pair<String, Uri>> {
        if (!hasVideoPermission()) return emptyList()
        val videos = linkedMapOf<String, Pair<String, Uri>>()
        val fileDirectory = File("/sdcard/Download")
        try {
            fileDirectory.listFiles()
                ?.filter {
                    it.isFile && it.canRead() &&
                        it.name.matches(Regex("aurora_bg_.*\\.mp4", RegexOption.IGNORE_CASE))
                }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { file -> videos[file.name] = file.name to Uri.fromFile(file) }
        } catch (_: SecurityException) {
            Unit
        }

        val pathColumn = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            MediaStore.Video.Media.DATA
        }
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            pathColumn
        )
        try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                columns,
                null,
                null,
                "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE ASC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                val nameIndex = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val pathIndex = cursor.getColumnIndex(pathColumn)
                while (cursor.moveToNext()) {
                    val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                    val path = if (pathIndex >= 0) cursor.getString(pathIndex).orEmpty() else ""
                    if (name.isNullOrBlank() ||
                        !name.matches(Regex("aurora_bg_.*\\.mp4", RegexOption.IGNORE_CASE))
                    ) continue
                    val isDownload = if (Build.VERSION.SDK_INT >= 29) {
                        path.startsWith("Download/", true)
                    } else {
                        File(path).parentFile?.name.equals("Download", true)
                    }
                    if (!isDownload) continue
                    if (idIndex < 0) continue
                    val id = cursor.getLong(idIndex)
                    val uri = Uri.withAppendedPath(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id.toString()
                    )
                    videos[name] = name to uri
                }
            }
        } catch (_: SecurityException) {
            Unit
        } catch (_: IllegalArgumentException) {
            Unit
        }
        return videos.values.sortedBy { it.first.lowercase() }
    }

    private fun applyStaticWallpaper(uri: Uri) {
        stopVideo()
        bgAurora.visibility = View.GONE
        bgImage.visibility = View.VISIBLE
        try {
            bgImage.setImageURI(uri)
        } catch (_: SecurityException) {
            showAnimatedBackground()
            showToast("Static wallpaper permission expired")
        } catch (_: IllegalArgumentException) {
            showAnimatedBackground()
            showToast("Unable to load static wallpaper")
        }
    }

    private fun showWallpaperFallback() {
        showAnimatedBackground()
    }

    private fun showAnimatedBackground() {
        stopVideo()
        bgVideo.visibility = View.GONE
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.VISIBLE
    }

    private fun stopVideo() {
        bgVideo.setOnPreparedListener(null)
        bgVideo.setOnErrorListener(null)
        bgVideo.animate().cancel()
        try {
            bgVideo.stopPlayback()
        } catch (_: IllegalStateException) {
            Unit
        }
        bgVideo.visibility = View.GONE
        bgVideo.alpha = 1f
    }

    private fun launchImagePicker() {
        try {
            pickImageLauncher.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            showToast("Image picker is unavailable")
        } catch (_: SecurityException) {
            showToast("Image picker access is restricted")
        }
    }

    private fun hasVideoPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 34 &&
            checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
            PackageManager.PERMISSION_GRANTED
        ) return true
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestVideoPermissionIfNeeded() {
        if (hasVideoPermission() || permissionRequestStarted) return
        permissionRequestStarted = true
        val permissions = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        videoPermissionLauncher.launch(permissions)
    }

    private fun scheduleWallpaperRotation() {
        cancelWallpaperRotation()
        if (!activityResumed || !hasVideoPermission() ||
            WallpaperManagerHelper.mode(this, activeProfileId) != WallpaperManagerHelper.MODE_VIDEO
        ) return
        rotationRunnable = Runnable {
            val playlist = discoverVideoPlaylist()
            if (playlist.isEmpty()) {
                scheduleWallpaperRotation()
                return@Runnable
            }
            val current = WallpaperManagerHelper.savedVideoUri(this, activeProfileId)
            val index = playlist.indexOfFirst { it.second == current }
            val next = playlist[(index + 1).mod(playlist.size)]
            WallpaperManagerHelper.saveLiveWallpaper(this, next.second, activeProfileId)
            loadVideo(next.second, "Wallpaper: ${next.first}")
            scheduleWallpaperRotation()
        }
        handler.postDelayed(rotationRunnable!!, WALLPAPER_ROTATE_MS)
    }

    private fun cancelWallpaperRotation() {
        rotationRunnable?.let(handler::removeCallbacks)
        rotationRunnable = null
    }

    private fun setAutoRotateEnabled(enabled: Boolean) {
        profilePreferences().edit().putBoolean(profileRotateKey(activeProfileId), enabled).apply()
        buildControlCenter()
        scheduleWallpaperRotation()
        showToast(if (enabled) "Wallpaper auto-rotate enabled (30 min)" else "Auto-rotate disabled")
    }

    private fun autoRotateEnabled(): Boolean =
        profilePreferences().getBoolean(profileRotateKey(activeProfileId), true)

    private fun showAppsManager() {
        requirePinIfLocked { showAppsManagerUnlocked() }
    }

    private fun showAppsManagerUnlocked() {
        val apps = sortApps(discoverApps())
        if (apps.isEmpty()) {
            showToast("No launchable apps were found")
            return
        }
        val hidden = appPreferences().getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
        val pinned = profilePreferences().getStringSet(profilePinnedKey(activeProfileId), emptySet())
            .orEmpty()
        val labels = apps.map { app ->
            val packageName = app.activityInfo.packageName
            val name = appLabel(app)
            "$name  ·  ${if (packageName in hidden) "Hidden" else "Shown"}" +
                if (packageName in pinned) "  ·  Dock" else ""
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Add / Manage Apps")
            .setItems(labels) { _, which -> showAppActions(apps[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAppActions(app: ResolveInfo) {
        val packageName = app.activityInfo.packageName
        val preferences = appPreferences()
        val hidden = preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty().toMutableSet()
        val pinned = profilePreferences().getStringSet(profilePinnedKey(activeProfileId), emptySet())
            .orEmpty().toMutableSet()
        val isHidden = packageName in hidden
        val isPinned = packageName in pinned
        val actions = arrayOf(
            if (isPinned) "Unpin from Dock" else "Pin to Dock",
            if (isHidden) "Unhide" else "Hide",
            "Rename App",
            "Move Left",
            "Move Right"
        )
        AlertDialog.Builder(this)
            .setTitle(appLabel(app))
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        if (isPinned) pinned.remove(packageName) else pinned.add(packageName)
                        profilePreferences().edit()
                            .putStringSet(profilePinnedKey(activeProfileId), pinned)
                            .apply()
                        refreshAppRows()
                        showToast(if (isPinned) "App unpinned" else "App pinned to Dock")
                    }
                    1 -> {
                        if (isHidden) hidden.remove(packageName) else hidden.add(packageName)
                        preferences.edit().putStringSet(KEY_HIDDEN_APPS, hidden).apply()
                        refreshAppRows()
                        showToast(if (isHidden) "App added to Home" else "App hidden from Home")
                    }
                    2 -> renameApp(app)
                    3 -> moveApp(app, -1)
                    4 -> moveApp(app, 1)
                }
            }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun showQuickAppMenu(app: ResolveInfo) {
        showAppActions(app)
    }

    private fun renameApp(app: ResolveInfo) {
        val packageName = app.activityInfo.packageName
        val preferences = appPreferences()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(preferences.getString("name_$packageName", appLabel(app)))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename App")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    showToast("App name cannot be empty")
                } else {
                    preferences.edit().putString("name_$packageName", name).apply()
                    refreshAppRows()
                    showToast("App name saved")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun moveApp(app: ResolveInfo, direction: Int) {
        val ordered = sortApps(discoverApps()).map { it.activityInfo.packageName }.toMutableList()
        val index = ordered.indexOf(app.activityInfo.packageName)
        val target = index + direction
        if (index < 0 || target !in ordered.indices) {
            showToast("App is already at that end of the list")
            return
        }
        val displaced = ordered[target]
        ordered[target] = app.activityInfo.packageName
        ordered[index] = displaced
        appPreferences().edit().putString(KEY_APP_ORDER, ordered.joinToString("|")).apply()
        refreshAppRows()
        showToast("App order updated")
    }

    private fun openAppInfo(packageName: String) {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: ActivityNotFoundException) {
            showToast("App Info is unavailable")
        } catch (_: SecurityException) {
            showToast("App Info is unavailable")
        }
    }

    private fun uninstallApp(packageName: String) {
        try {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            showToast("Uninstall screen is unavailable")
        } catch (_: SecurityException) {
            showToast("Uninstall is blocked by the system")
        }
    }

    private fun showSleepTimerOptions() {
        val options = intArrayOf(15, 30, 60, 0)
        AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setItems(arrayOf("15 minutes", "30 minutes", "60 minutes", "Off")) { _, index ->
                setSleepTimer(options[index])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setSleepTimer(minutes: Int) {
        val editor = appPreferences().edit().putInt(KEY_SLEEP_MINUTES, minutes)
        if (minutes == 0) {
            editor.remove(KEY_SLEEP_DEADLINE)
        } else {
            editor.putLong(KEY_SLEEP_DEADLINE, System.currentTimeMillis() + minutes * 60_000L)
        }
        editor.apply()
        scheduleSleepTimer()
        updateSleepTimerDisplay()
        showToast(if (minutes == 0) "Sleep timer off" else "Sleep in $minutes minutes")
    }

    private fun resetIdleTimers() {
        lastInteractionAtMillis = System.currentTimeMillis()
        cancelIdleTimers()
        if (!activityResumed || ambientMode) return
        ambientRunnable = Runnable {
            ambientMode = true
            if (controlPanelOpen) closeControlPanel(restoreDockFocus = false)
            controlScrim.visibility = View.GONE
            controlPanel.visibility = View.GONE
            uiOverlay.animate().alpha(0f).setDuration(1_000L).withEndAction {
                if (uiOverlay.alpha == 0f) uiOverlay.visibility = View.INVISIBLE
            }
                .start()
        }
        val idleRemaining = (IDLE_AMBIENT_MS -
            (System.currentTimeMillis() - lastInteractionAtMillis)).coerceAtLeast(0L)
        handler.postDelayed(ambientRunnable!!, idleRemaining)
        scheduleSleepTimer()
    }

    private fun scheduleSleepTimer() {
        sleepRunnable?.let(handler::removeCallbacks)
        sleepRunnable = null
        if (!activityResumed) return
        val preferences = appPreferences()
        var deadline = preferences.getLong(KEY_SLEEP_DEADLINE, 0L)
        if (deadline <= 0L) {
            val legacyMinutes = preferences.getInt(KEY_SLEEP_MINUTES, 0)
            if (legacyMinutes <= 0) return
            deadline = System.currentTimeMillis() + legacyMinutes * 60_000L
            preferences.edit().putLong(KEY_SLEEP_DEADLINE, deadline).apply()
        }
        sleepRunnable = Runnable {
            val remaining = sleepTimerRemainingMillis()
            if (remaining <= 0L) {
                appPreferences().edit()
                    .putInt(KEY_SLEEP_MINUTES, 0)
                    .remove(KEY_SLEEP_DEADLINE)
                    .apply()
                sleepRunnable = null
                updateSleepTimerDisplay()
                enterSleepMode()
            } else {
                updateSleepTimerDisplay()
                handler.postDelayed(sleepRunnable!!, minOf(1_000L, remaining))
            }
        }
        handler.post(sleepRunnable!!)
    }

    private fun updateSleepTimerDisplay() {
        val remaining = sleepTimerRemainingMillis()
        sleepTimerButton?.apply {
            text = sleepTimerLabel()
            background = glassBackground(active = remaining > 0, focused = hasFocus())
        }
    }

    private fun sleepTimerRemainingMillis(): Long =
        (appPreferences().getLong(KEY_SLEEP_DEADLINE, 0L) - System.currentTimeMillis())
            .coerceAtLeast(0L)

    private fun sleepTimerLabel(): String {
        val remaining = sleepTimerRemainingMillis()
        val minutes = if (remaining == 0L) 0 else ((remaining + 59_999L) / 60_000L).toInt()
        return if (minutes == 0) "Sleep Timer\nOff" else "Sleep Timer\n${minutes}m remaining"
    }

    private fun enterSleepMode() {
        cancelIdleTimers()
        ambientMode = true
        uiOverlay.animate().cancel()
        uiOverlay.visibility = View.INVISIBLE
        sleepOverlay.visibility = View.VISIBLE
        sleepOverlay.alpha = 0f
        sleepOverlay.animate().alpha(1f).setDuration(700L).start()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun cancelIdleTimers() {
        ambientRunnable?.let(handler::removeCallbacks)
        sleepRunnable?.let(handler::removeCallbacks)
        ambientRunnable = null
        sleepRunnable = null
    }

    private fun wakeFromAmbientOrSleep() {
        ambientMode = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (sleepOverlay.visibility == View.VISIBLE) {
            sleepOverlay.animate().cancel()
            sleepOverlay.visibility = View.GONE
        }
        if (uiOverlay.visibility != View.VISIBLE || uiOverlay.alpha < 1f) {
            uiOverlay.visibility = View.VISIBLE
            uiOverlay.animate().alpha(1f).setDuration(420L).start()
        }
    }

    private fun startAmbientMode() {
        ambientMode = true
        cancelIdleTimers()
        uiOverlay.animate().alpha(0f).setDuration(850L).withEndAction {
            uiOverlay.visibility = View.INVISIBLE
        }.start()
    }

    private fun openWifiSettings() {
        if (!openSystemSetting(Settings.ACTION_WIFI_SETTINGS)) {
            showToast("Wi-Fi settings are unavailable")
        }
    }

    private fun isDndEnabled(): Boolean = try {
        val manager = getSystemService(NotificationManager::class.java)
        manager.isNotificationPolicyAccessGranted &&
            manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: SecurityException) {
        false
    }

    private fun dndLabel(): String =
        "Do Not Disturb\n${if (isDndEnabled()) "ON" else "OFF"}"

    private fun toggleDoNotDisturb() {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) {
            if (!openSystemSetting(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) {
                showToast("Do Not Disturb access settings are unavailable")
            }
            return
        }
        try {
            manager.setInterruptionFilter(
                if (isDndEnabled()) NotificationManager.INTERRUPTION_FILTER_ALL
                else NotificationManager.INTERRUPTION_FILTER_NONE
            )
            refreshControlCenter()
        } catch (_: SecurityException) {
            if (!openSystemSetting(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) {
                showToast("Do Not Disturb access is restricted")
            }
        }
    }

    private fun openHomeAppSettings() {
        if (!openSystemSetting("android.settings.HOME_SETTINGS") &&
            !openSystemSetting(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) &&
            !openSystemSetting(Settings.ACTION_SETTINGS)
        ) {
            showToast("Home settings are unavailable")
        }
    }

    private fun openSystemSetting(action: String): Boolean =
        startIntentSafely(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun startIntentSafely(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun persistUriPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            showToast("Wallpaper access could not be saved")
        }
    }

    private fun pinLockEnabled(): Boolean =
        appPreferences().getBoolean(KEY_PIN_ENABLED, false)

    private fun savedPin(): String? = appPreferences().getString(KEY_PIN, null)

    private fun profilePreferences() = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
    private fun appPreferences() = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
    private fun profileNameKey(id: String) = "profile_${id}_name"
    private fun profilePinnedKey(id: String) = "profile_${id}_pinned_apps"
    private fun profileRotateKey(id: String) = "profile_${id}_auto_rotate"

    private fun appLabel(info: ResolveInfo): String =
        appPreferences().getString(
            "name_${info.activityInfo.packageName}",
            info.loadLabel(packageManager).toString()
        ) ?: info.loadLabel(packageManager).toString()

    private fun refreshControlCenter() {
        if (controlPanelOpen) {
            buildControlCenter()
            focusFirstPanelTile()
        }
    }

    private fun focusFirstPanelTile() {
        val columns = controlPanelContent.getChildAt(1) as? ViewGroup ?: return
        val leftColumn = columns.getChildAt(0) as? ViewGroup ?: return
        leftColumn.getChildAt(0)?.requestFocus()
    }

    private fun greetingPeriod(hour: Int): String = when (hour) {
        in 5..11 -> "Good Morning"
        in 12..17 -> "Good Afternoon"
        in 18..21 -> "Good Evening"
        else -> "Good Night"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

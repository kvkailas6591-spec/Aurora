package com.aurora.launcher

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.MediaPlayer
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    companion object {
        private const val VIDEO_PATH = "/sdcard/Download/aurora_bg.mp4"
        private const val APP_PREFS = "aurora_app_preferences"
        private const val IDLE_AMBIENT_MS = 5 * 60 * 1000L
        private const val KEY_HIDDEN_APPS = "hidden_packages"
        private const val KEY_PINNED_APPS = "pinned_packages"
        private const val KEY_APP_ORDER = "app_order"
        private const val KEY_SLEEP_MINUTES = "sleep_minutes"
    }

    private lateinit var bgImage: ImageView
    private lateinit var bgVideo: VideoView
    private lateinit var bgAurora: AnimatedAuroraView
    private lateinit var uiOverlay: View
    private lateinit var sleepOverlay: View
    private lateinit var tvGreeting: TextView
    private lateinit var tvFocusedApp: TextView
    private lateinit var btnWifi: TextView
    private lateinit var rvDock: RecyclerView
    private lateinit var gridApps: RecyclerView

    private val handler = Handler(Looper.getMainLooper())
    private var ambientRunnable: Runnable? = null
    private var sleepRunnable: Runnable? = null
    private var permissionRequestStarted = false
    private var permissionPromptedThisSession = false
    private var activityResumed = false
    private var refreshFeedbackPending = false
    private var allApps: List<ResolveInfo> = emptyList()

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionRequestStarted = false
            if (granted) {
                loadWallpaperFromPreferences()
            } else {
                showWallpaperFallback()
                if (WallpaperManagerHelper.mode(this) == WallpaperManagerHelper.MODE_VIDEO) {
                    showToast("Grant storage permission in TV Settings")
                }
            }
        }

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                persistUriPermission(uri)
                WallpaperManagerHelper.saveStaticWallpaper(this, uri)
                applyStaticWallpaper(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bgImage = findViewById(R.id.bgImage)
        bgVideo = findViewById(R.id.bgVideoView)
        bgAurora = findViewById(R.id.bgAurora)
        uiOverlay = findViewById(R.id.uiOverlay)
        sleepOverlay = findViewById(R.id.sleepOverlay)
        tvGreeting = findViewById(R.id.tvGreeting)
        tvFocusedApp = findViewById(R.id.tvFocusedApp)
        btnWifi = findViewById(R.id.btnWifi)
        rvDock = findViewById(R.id.rvDock)
        gridApps = findViewById(R.id.gridApps)

        tvGreeting.text = greetingForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        updateWifiLabel()
        initializeAppPreferences()
        configureAppRows()

        findViewById<TextView>(R.id.btnInputs).setOnClickListener {
            openSystemSetting(Settings.ACTION_INPUT_METHOD_SETTINGS)
        }
        findViewById<TextView>(R.id.btnVoiceAssistant).setOnClickListener { openVoiceAssistant() }
        btnWifi.setOnClickListener { openWifiPanel() }
        findViewById<TextView>(R.id.btnHome).setOnClickListener { openHomeAppSettings() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showControlCenter() }
        listOf(
            R.id.btnInputs,
            R.id.btnVoiceAssistant,
            R.id.btnWifi,
            R.id.btnHome,
            R.id.btnSettings
        ).forEach { id ->
            findViewById<View>(id).setOnFocusChangeListener { view, hasFocus ->
                view.applyTvOSFocus(hasFocus)
                if (hasFocus) view.playSoundEffect(SoundEffectConstants.CLICK)
            }
        }

        rvDock.requestFocus()
        resetIdleTimers()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        tvGreeting.text = greetingForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        updateWifiLabel()
        resetIdleTimers()
        if (hasVideoPermission()) {
            loadWallpaperFromPreferences()
        } else {
            showWallpaperFallback()
            requestVideoPermissionIfNeeded()
        }
    }

    override fun onPause() {
        activityResumed = false
        cancelIdleTimers()
        if (bgVideo.isPlaying) bgVideo.pause()
        super.onPause()
    }

    override fun onDestroy() {
        cancelIdleTimers()
        bgVideo.stopPlayback()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            wakeFromAmbientOrSleep()
            resetIdleTimers()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        wakeFromAmbientOrSleep()
        resetIdleTimers()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        showControlCenter()
    }

    private fun initializeAppPreferences() {
        allApps = discoverApps()
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        if (!preferences.contains(KEY_PINNED_APPS)) {
            preferences.edit()
                .putStringSet(KEY_PINNED_APPS, allApps.take(8).mapTo(mutableSetOf()) {
                    it.activityInfo.packageName
                })
                .apply()
        }
        if (!preferences.contains(KEY_APP_ORDER)) {
            preferences.edit()
                .putString(KEY_APP_ORDER, allApps.joinToString("|") { it.activityInfo.packageName })
                .apply()
        }
    }

    private fun configureAppRows() {
        rvDock.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        gridApps.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        refreshAppRows()
    }

    private fun refreshAppRows() {
        allApps = sortApps(discoverApps())
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val hidden = preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
        val pinned = preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()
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
        ::launchApp,
        ::showAppsManager,
        includeAddTile
    )

    private fun discoverApps(): List<ResolveInfo> {
        val pm = packageManager
        val apps = mutableListOf<ResolveInfo>()
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).forEach { category ->
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (info in pm.queryIntentActivities(intent, 0)) {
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
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val order = preferences.getString(KEY_APP_ORDER, null)
            ?.split("|")
            ?.withIndex()
            ?.associate { it.value to it.index }
            .orEmpty()
        return apps.sortedWith(
            compareBy<ResolveInfo> { order[it.activityInfo.packageName] ?: Int.MAX_VALUE }
                .thenBy { it.loadLabel(packageManager).toString().lowercase() }
        )
    }

    private fun launchApp(info: ResolveInfo) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            setClassName(info.activityInfo.packageName, info.activityInfo.name)
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showToast("Unable to open ${info.loadLabel(packageManager)}")
        } catch (_: SecurityException) {
            showToast("Unable to open ${info.loadLabel(packageManager)}")
        }
    }

    private fun showSettingsMenu() {
        val items = arrayOf(
            "Refresh Wallpaper",
            "Live Video Wallpaper",
            "Animated Aurora Background",
            "Choose Static Wallpaper",
            "Add / Manage Apps",
            "Sleep / Auto Screen-Off Timer",
            "Android TV Settings"
        )
        AlertDialog.Builder(this)
            .setTitle("Aurora Settings")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> refreshWallpaper()
                    1 -> selectVideoWallpaper()
                    2 -> selectAnimatedWallpaper()
                    3 -> pickImageLauncher.launch(arrayOf("image/*"))
                    4 -> showAppsManager()
                    5 -> showSleepTimerOptions()
                    6 -> openSystemSetting(Settings.ACTION_SETTINGS)
                }
            }
            .show()
    }

    private fun showControlCenter() {
        val adGuardEnabled = AdGuardHelper.isAdGuardEnabled(this)
        val items = arrayOf(
            "Default Launcher Setup",
            "Aurora Settings",
            "Google Voice Assistant",
            "AdGuard Private DNS: ${if (adGuardEnabled) "On" else "Off"}",
            "Copy AdGuard DNS Hostname",
            "TV Settings",
            "Display & Screen Saver Settings",
            "Wallpaper Switcher",
            "Refresh Wallpaper",
            "Sleep / Auto Screen-Off",
            "Ambient Mode Now",
            "Add / Manage Apps"
        )
        AlertDialog.Builder(this)
            .setTitle("Control Center")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openHomeAppSettings()
                    1 -> showSettingsMenu()
                    2 -> openVoiceAssistant()
                    3 -> openPrivateDnsSettings()
                    4 -> copyPrivateDnsHostname()
                    5 -> openSystemSetting(Settings.ACTION_SETTINGS)
                    6 -> openDisplaySettings()
                    7 -> showWallpaperSwitcher()
                    8 -> refreshWallpaper()
                    9 -> showSleepTimerOptions()
                    10 -> startAmbientMode()
                    11 -> showAppsManager()
                }
            }
            .show()
    }

    private fun showWallpaperSwitcher() {
        val items = arrayOf(
            "Live Video",
            "Animated Aurora",
            "Static Wallpaper",
            "Refresh Wallpaper"
        )
        AlertDialog.Builder(this)
            .setTitle("Wallpaper")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> selectVideoWallpaper()
                    1 -> selectAnimatedWallpaper()
                    2 -> pickImageLauncher.launch(arrayOf("image/*"))
                    3 -> refreshWallpaper()
                }
            }
            .show()
    }

    private fun selectVideoWallpaper() {
        WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_VIDEO)
        refreshWallpaper()
    }

    private fun selectAnimatedWallpaper() {
        refreshFeedbackPending = false
        WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_ANIMATED)
        stopVideo()
        showAnimatedBackground()
        showToast("Animated Aurora wallpaper enabled")
    }

    private fun refreshWallpaper() {
        WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_VIDEO)
        refreshFeedbackPending = true
        if (!hasVideoPermission()) {
            permissionPromptedThisSession = false
            permissionRequestStarted = false
            requestVideoPermissionIfNeeded()
            return
        }
        loadVideoFile()
    }

    private fun loadWallpaperFromPreferences() {
        when (WallpaperManagerHelper.mode(this)) {
            WallpaperManagerHelper.MODE_STATIC -> {
                val uri = WallpaperManagerHelper.staticWallpaperUri(this)
                if (uri != null) applyStaticWallpaper(uri) else showAnimatedBackground()
            }
            WallpaperManagerHelper.MODE_VIDEO -> loadVideoFile()
            else -> showAnimatedBackground()
        }
    }

    private fun loadVideoFile() {
        val videoFile = File(VIDEO_PATH)
        if (!videoFile.isFile || videoFile.length() == 0L) {
            refreshFeedbackPending = false
            stopVideo()
            showWallpaperFallback()
            showToast("File missing at $VIDEO_PATH")
            return
        }
        if (!videoFile.canRead()) {
            refreshFeedbackPending = false
            stopVideo()
            showWallpaperFallback()
            showToast("Grant storage permission in TV Settings")
            return
        }

        stopVideo()
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.GONE
        bgVideo.visibility = View.VISIBLE
        bgVideo.setOnPreparedListener { player: MediaPlayer ->
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
            if (activityResumed) bgVideo.start()
            if (refreshFeedbackPending) showToast("Live wallpaper loaded")
            refreshFeedbackPending = false
        }
        bgVideo.setOnErrorListener { _, _, _ ->
            refreshFeedbackPending = false
            stopVideo()
            showWallpaperFallback()
            showToast("Unable to play live wallpaper; using fallback")
            true
        }
        bgVideo.setVideoURI(Uri.fromFile(videoFile))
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
        val staticUri = WallpaperManagerHelper.staticWallpaperUri(this)
        if (staticUri != null) {
            applyStaticWallpaper(staticUri)
        } else {
            showAnimatedBackground()
        }
    }

    private fun showAnimatedBackground() {
        bgVideo.visibility = View.GONE
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.VISIBLE
    }

    private fun stopVideo() {
        bgVideo.setOnPreparedListener(null)
        bgVideo.setOnErrorListener(null)
        bgVideo.stopPlayback()
        bgVideo.visibility = View.GONE
    }

    private fun hasVideoPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestVideoPermissionIfNeeded() {
        if (hasVideoPermission() || permissionRequestStarted || permissionPromptedThisSession) return
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        permissionRequestStarted = true
        permissionPromptedThisSession = true
        storagePermissionLauncher.launch(permission)
    }

    private fun showAppsManager() {
        val apps = sortApps(discoverApps())
        if (apps.isEmpty()) {
            showToast("No launchable apps were found")
            return
        }
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val hidden = preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
        val pinned = preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()
        val labels = apps.map { app ->
            val packageName = app.activityInfo.packageName
            val name = preferences.getString("name_$packageName", null)
                ?: app.loadLabel(packageManager).toString()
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
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val hidden = preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty().toMutableSet()
        val pinned = preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty().toMutableSet()
        val isHidden = packageName in hidden
        val isPinned = packageName in pinned
        val actions = arrayOf(
            if (isHidden) "Show on Home" else "Hide from Home",
            if (isPinned) "Unpin from Dock" else "Pin to Dock",
            "Rename App",
            "Customize Tile Color",
            "Move Left / Up",
            "Move Right / Down",
            "Launch App",
            "Open App Info",
            "Uninstall"
        )
        AlertDialog.Builder(this)
            .setTitle(preferences.getString("name_$packageName", null)
                ?: app.loadLabel(packageManager).toString())
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        if (isHidden) hidden.remove(packageName) else hidden.add(packageName)
                        preferences.edit().putStringSet(KEY_HIDDEN_APPS, hidden).apply()
                        refreshAppRows()
                        showToast(if (isHidden) "App added to Home" else "App hidden from Home")
                    }
                    1 -> {
                        if (isPinned) pinned.remove(packageName) else pinned.add(packageName)
                        preferences.edit().putStringSet(KEY_PINNED_APPS, pinned).apply()
                        refreshAppRows()
                        showToast(if (isPinned) "App unpinned" else "App pinned to Dock")
                    }
                    2 -> renameApp(app)
                    3 -> chooseTileColor(app)
                    4 -> moveApp(app, -1)
                    5 -> moveApp(app, 1)
                    6 -> launchApp(app)
                    7 -> openAppInfo(packageName)
                    8 -> uninstallApp(packageName)
                }
            }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun renameApp(app: ResolveInfo) {
        val packageName = app.activityInfo.packageName
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(preferences.getString("name_$packageName", null)
                ?: app.loadLabel(packageManager).toString())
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

    private fun chooseTileColor(app: ResolveInfo) {
        val colors = arrayOf(
            "Glass" to "#26FFFFFF",
            "Ocean Blue" to "#553C8DFF",
            "Aurora Violet" to "#557D55C7",
            "Teal" to "#5535B9A6"
        )
        AlertDialog.Builder(this)
            .setTitle("Tile Glass Style")
            .setItems(colors.map { it.first }.toTypedArray()) { _, which ->
                getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit()
                    .putString("color_${app.activityInfo.packageName}", colors[which].second)
                    .apply()
                refreshAppRows()
                showToast("${colors[which].first} style applied")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun moveApp(app: ResolveInfo, direction: Int) {
        val packageName = app.activityInfo.packageName
        val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
        val ordered = sortApps(discoverApps()).map { it.activityInfo.packageName }.toMutableList()
        val index = ordered.indexOf(packageName)
        val target = index + direction
        if (index < 0 || target !in ordered.indices) {
            showToast("App is already at that end of the list")
            return
        }
        val displaced = ordered[target]
        ordered[target] = packageName
        ordered[index] = displaced
        preferences.edit().putString(KEY_APP_ORDER, ordered.joinToString("|")).apply()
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
        val minutes = intArrayOf(0, 5, 15, 30, 60)
        val labels = arrayOf("Off", "5 minutes", "15 minutes", "30 minutes", "60 minutes")
        val selected = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
            .getInt(KEY_SLEEP_MINUTES, 0)
        AlertDialog.Builder(this)
            .setTitle("Sleep / Auto Screen-Off")
            .setSingleChoiceItems(labels, minutes.indexOf(selected)) { dialog, which ->
                getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit()
                    .putInt(KEY_SLEEP_MINUTES, minutes[which])
                    .apply()
                dialog.dismiss()
                scheduleSleepTimer()
                showToast(if (minutes[which] == 0) "Sleep timer off" else "Screen dim timer set")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resetIdleTimers() {
        cancelIdleTimers()
        if (!activityResumed) return
        ambientRunnable = Runnable {
            uiOverlay.animate().alpha(0f).setDuration(1100L).withEndAction {
                if (uiOverlay.alpha == 0f) uiOverlay.visibility = View.INVISIBLE
            }.start()
        }
        handler.postDelayed(ambientRunnable!!, IDLE_AMBIENT_MS)
        scheduleSleepTimer()
    }

    private fun scheduleSleepTimer() {
        sleepRunnable?.let(handler::removeCallbacks)
        sleepRunnable = null
        if (!activityResumed) return
        val minutes = getSharedPreferences(APP_PREFS, MODE_PRIVATE).getInt(KEY_SLEEP_MINUTES, 0)
        if (minutes <= 0) return
        sleepRunnable = Runnable {
            sleepOverlay.visibility = View.VISIBLE
            sleepOverlay.alpha = 0f
            sleepOverlay.animate().alpha(1f).setDuration(900L).start()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        handler.postDelayed(sleepRunnable!!, minutes * 60_000L)
    }

    private fun cancelIdleTimers() {
        ambientRunnable?.let(handler::removeCallbacks)
        sleepRunnable?.let(handler::removeCallbacks)
        ambientRunnable = null
        sleepRunnable = null
    }

    private fun wakeFromAmbientOrSleep() {
        if (sleepOverlay.visibility == View.VISIBLE) {
            sleepOverlay.animate().cancel()
            sleepOverlay.visibility = View.GONE
        }
        if (uiOverlay.visibility != View.VISIBLE || uiOverlay.alpha < 1f) {
            uiOverlay.visibility = View.VISIBLE
            uiOverlay.animate().alpha(1f).setDuration(450L).start()
        }
    }

    private fun startAmbientMode() {
        cancelIdleTimers()
        uiOverlay.animate().alpha(0f).setDuration(900L).withEndAction {
            uiOverlay.visibility = View.INVISIBLE
        }.start()
    }

    private fun openVoiceAssistant() {
        val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND)
        try {
            if (voiceIntent.resolveActivity(packageManager) != null) {
                startActivity(voiceIntent)
                return
            }
            val searchIntent = Intent(Intent.ACTION_SEARCH)
            if (searchIntent.resolveActivity(packageManager) != null) {
                startActivity(searchIntent)
            } else {
                showToast("Voice Assistant is unavailable")
            }
        } catch (_: ActivityNotFoundException) {
            showToast("Voice Assistant is unavailable")
        } catch (_: SecurityException) {
            showToast("Voice Assistant is unavailable")
        }
    }

    private fun openHomeAppSettings() {
        if (!openSystemSetting("android.settings.HOME_SETTINGS")) {
            openSystemSetting(Settings.ACTION_SETTINGS)
        }
    }

    private fun openDisplaySettings() {
        if (!openSystemSetting("android.settings.DISPLAY_SETTINGS")) {
            openSystemSetting(Settings.ACTION_SETTINGS)
        }
    }

    private fun openPrivateDnsSettings() {
        val opened = openSystemSetting("android.settings.PRIVATE_DNS_SETTINGS") ||
            openSystemSetting(Settings.ACTION_WIRELESS_SETTINGS)
        showToast(
            if (opened) "Private DNS hostname: dns.adguard-dns.com"
            else "Set dns.adguard-dns.com in Network & Internet settings"
        )
    }

    private fun copyPrivateDnsHostname() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Private DNS hostname", "dns.adguard-dns.com"))
        showToast("Copied dns.adguard-dns.com")
    }

    private fun openWifiPanel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startActivity(Intent(Settings.Panel.ACTION_WIFI))
            } else {
                openSystemSetting(Settings.ACTION_WIFI_SETTINGS)
            }
        } catch (_: ActivityNotFoundException) {
            openSystemSetting(Settings.ACTION_WIFI_SETTINGS)
        } catch (_: SecurityException) {
            openSystemSetting(Settings.ACTION_WIFI_SETTINGS)
        }
    }

    private fun openSystemSetting(action: String): Boolean {
        return try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun updateWifiLabel() {
        val wifiName = try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiManager.connectionInfo?.ssid
                ?.takeUnless { it.isNullOrBlank() || it == "<unknown ssid>" }
                ?.trim('"')
        } catch (_: SecurityException) {
            null
        }
        val dns = if (AdGuardHelper.isAdGuardEnabled(this)) "AdGuard DNS" else "Private DNS"
        btnWifi.text = "${wifiName ?: "Wi-Fi"} · $dns"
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

    private fun greetingForHour(hour: Int): String = when (hour) {
        in 5..11 -> "GOOD MORNING"
        in 12..17 -> "GOOD AFTERNOON"
        in 18..21 -> "GOOD EVENING"
        else -> "GOOD NIGHT"
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

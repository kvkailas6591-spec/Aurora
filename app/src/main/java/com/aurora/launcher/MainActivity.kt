package com.aurora.launcher

import android.Manifest
import android.app.AlertDialog
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Environment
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
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Calendar
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_PREFS = "aurora_app_preferences"
        private const val PROFILE_PREFS = "aurora_profile_preferences"
        private const val KEY_PINNED_APPS = "pinned_packages"
        private const val KEY_HIDDEN_APPS = "hidden_packages"
        private const val KEY_APP_ORDER = "app_order"
        private const val KEY_AMBIENT_TIMEOUT = "ambient_timeout_ms"
        private const val KEY_WALLPAPER_CATEGORY = "wallpaper_category"
        private const val KEY_RECENT_APPS = "recent_apps"
    }

    private lateinit var bgImage: ImageView
    private lateinit var bgVideo: VideoView
    private lateinit var bgShader: android.opengl.GLSurfaceView
    private lateinit var bgAurora: AnimatedAuroraView
    private lateinit var uiOverlay: View
    private lateinit var headerLeft: View
    private lateinit var controlScrim: View
    private lateinit var controlPanel: ScrollView
    private lateinit var controlPanelContent: LinearLayout
    private lateinit var tvFocusedApp: TextView
    private lateinit var tvGreeting: TextView
    private lateinit var btnProfile: TextView
    private lateinit var rvDock: RecyclerView
    private lateinit var shaderEngine: LiveWallpaperShaderEngine
    private lateinit var myPageDrawer: MyPageGlassDrawer
    private lateinit var quickOverlay: FloatingQuickOverlay
    private lateinit var profiles: LauncherProfiles

    private val handler = Handler(Looper.getMainLooper())
    private val appExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val presentationCache = AppPresentationCache()
    private var ambientRunnable: Runnable? = null
    private var autoTimeRunnable: Runnable? = null
    private var greetingRunnable: Runnable? = null
    private var permissionRequestStarted = false
    private var activityResumed = false
    private var controlPanelOpen = false
    private var ambientMode = false
    private var screenReceiverRegistered = false
    private var allApps: List<ResolveInfo> = emptyList()
    @Volatile private var nativeCoreHealth = "aurora_core/unavailable"
    @Volatile private var nativeWallpaperIndex: Set<String> = emptySet()
    @Volatile private var ambientTimeoutMillis = 300_000L
    @Volatile private var pictureAdjustments = PictureAdjustments()
    @Volatile private var selectedPicturePreset = "Original"
    @Volatile private var autoTimeEnabled = false

    private data class WallpaperLoadPlan(
        val uri: Uri? = null,
        val message: String? = null,
        val requestPermission: Boolean = false,
        val static: Boolean = false
    )
    private var lastInteractionAtMillis = 0L

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                wakeFromAmbient()
                resetIdleTimer()
            }
        }
    }

    private val videoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            permissionRequestStarted = false
            if (hasVideoPermission()) {
                loadWallpaperFromPreferences()
            } else {
                showWallpaperFallback()
                showToast("Allow video access to load wallpapers from Download/")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RustBridge.init()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        hideSystemBars()

        bgImage = findViewById(R.id.bgImage)
        bgVideo = findViewById(R.id.bgVideoView)
        bgShader = findViewById(R.id.bgShaderView)
        bgAurora = findViewById(R.id.bgAurora)
        uiOverlay = findViewById(R.id.uiOverlay)
        headerLeft = findViewById(R.id.headerLeft)
        controlScrim = findViewById(R.id.controlScrim)
        controlPanel = findViewById(R.id.controlPanel)
        controlPanelContent = findViewById(R.id.controlPanelContent)
        tvFocusedApp = findViewById(R.id.tvFocusedApp)
        tvGreeting = findViewById(R.id.tvGreeting)
        btnProfile = findViewById(R.id.btnProfile)
        rvDock = findViewById(R.id.rvDock)

        bgShader.setZOrderMediaOverlay(true)
        shaderEngine = LiveWallpaperShaderEngine(
            this,
            bgShader,
            bgVideo,
            { uri ->
                AdaptiveColorExtractor.extract(this, uri) { accent ->
                    if (isFinishing || isDestroyed) return@extract
                    headerLeft.background = glassSurface(accent, dp(26))
                    refreshControlCenter()
                    rvDock.adapter?.notifyDataSetChanged()
                }
            },
            {
                showWallpaperFallback()
                showToast("Unable to play the selected wallpaper")
            }
        )
        appExecutor.execute {
            val adjustments = PictureSettingsStore.load(this)
            pictureAdjustments = adjustments
            selectedPicturePreset = PictureSettingsStore.preset(this)
            handler.post {
                if (!isFinishing && !isDestroyed) shaderEngine.setAdjustments(adjustments)
            }
        }
        myPageDrawer = MyPageGlassDrawer(findViewById(R.id.rootLayout), ::handleMyPageAction)
        quickOverlay = FloatingQuickOverlay(findViewById(R.id.rootLayout), ::handleQuickAction)

        profiles = LauncherProfiles(this)
        initializeNativeCore()
        updateGreeting()
        getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit()
            .remove("pin_enabled")
            .remove("parent_pin")
            .apply()
        setupAppRows()
        buildControlCenter()
        btnProfile.text = profiles.name()
        btnProfile.setOnClickListener { profiles.showManager(::onProfileChanged) }
        btnProfile.setOnFocusChangeListener { view, focused -> view.applyTvOSFocus(focused, 1.05f) }
        findViewById<View>(R.id.btnMenu).apply {
            setOnClickListener { toggleControlPanel() }
            setOnFocusChangeListener { view, focused -> view.applyTvOSFocus(focused, 1.08f) }
        }
        controlScrim.setOnClickListener { closeControlPanel(restoreDockFocus = true) }
        controlPanel.setOnClickListener { }
        registerScreenReceiver()
        rvDock.requestFocus()
        window.decorView.post {
            if (!isFinishing && !isDestroyed) promptForDefaultHomeIfNeeded()
        }
    }

    override fun onResume() {
        super.onResume()
        RustBridge.setForeground(true)
        activityResumed = true
        hideSystemBars()
        wakeFromAmbient()
        resetIdleTimer()
        settleTileGrid()
        loadWallpaperFromPreferences()
        shaderEngine.resume()
        scheduleGreetingUpdate()
        scheduleAutoTimeMode()
    }

    override fun onPause() {
        RustBridge.setForeground(false)
        activityResumed = false
        cancelIdleTimer()
        autoTimeRunnable?.let(handler::removeCallbacks)
        greetingRunnable?.let(handler::removeCallbacks)
        if (::rvDock.isInitialized) {
            for (index in 0 until rvDock.childCount) {
                AppTileAnimator.cancel(rvDock.getChildAt(index))
            }
        }
        shaderEngine.pause()
        super.onPause()
    }

    private fun promptForDefaultHomeIfNeeded() {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val currentHome = packageManager.resolveActivity(
            homeIntent,
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
        if (!RustBridge.evaluateHomeApp(currentHome)) return

        try {
            if (PlatformCompat.supportsHomeRole()) {
                val roleManager = getSystemService(RoleManager::class.java)
                if (roleManager?.isRoleAvailable(RoleManager.ROLE_HOME) == true) {
                    if (!roleManager.isRoleHeld(RoleManager.ROLE_HOME)) {
                        startActivity(roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    }
                    return
                }
            }
            startActivity(Intent.createChooser(homeIntent, "Choose Aurora as your Home app"))
        } catch (exception: ActivityNotFoundException) {
            android.util.Log.w("AuroraHome", "Android TV has no available Home chooser", exception)
        } catch (exception: SecurityException) {
            android.util.Log.w("AuroraHome", "Android TV blocked the Home chooser", exception)
        } catch (exception: IllegalStateException) {
            android.util.Log.w("AuroraHome", "Android TV cannot show the Home chooser now", exception)
        }
    }

    override fun onDestroy() {
        cancelIdleTimer()
        autoTimeRunnable?.let(handler::removeCallbacks)
        greetingRunnable?.let(handler::removeCallbacks)
        if (screenReceiverRegistered) unregisterReceiver(screenOnReceiver)
        shaderEngine.release()
        presentationCache.clear()
        appExecutor.shutdown()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        RustBridge.onMemoryTrim(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            presentationCache.clear()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastInteractionAtMillis = System.currentTimeMillis()
            val restoringOverlays = ambientMode || uiOverlay.visibility != View.VISIBLE
            wakeFromAmbient()
            resetIdleTimer()
            if (restoringOverlays) return true

            if (event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_SEARCH) {
                if (quickOverlay.isOpen()) quickOverlay.hide() else quickOverlay.show()
                return true
            }
            if (event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_MENU) {
                startAmbientMode()
                return true
            }
            if (event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_SETTINGS) {
                toggleControlPanel()
                return true
            }
            if (event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                isLastAppRowFocused()
            ) {
                myPageDrawer.show()
                return true
            }
            if ((quickOverlay.isOpen() || myPageDrawer.isOpen()) &&
                event.keyCode == KeyEvent.KEYCODE_BACK
            ) {
                quickOverlay.hide()
                myPageDrawer.hide()
                rvDock.requestFocus()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteractionAtMillis = System.currentTimeMillis()
        wakeFromAmbient()
        resetIdleTimer()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            quickOverlay.isOpen() || myPageDrawer.isOpen() -> {
                quickOverlay.hide()
                myPageDrawer.hide()
                rvDock.requestFocus()
            }
            controlPanelOpen -> closeControlPanel(restoreDockFocus = true)
            ambientMode || uiOverlay.visibility != View.VISIBLE -> {
                wakeFromAmbient()
                rvDock.requestFocus()
            }
            else -> rvDock.requestFocus()
        }
    }

    private fun setupAppRows() {
        rvDock.layoutManager = GridLayoutManager(this, 5)
        refreshAppRows()
    }

    private fun initializeNativeCore() {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        appExecutor.execute {
            nativeCoreHealth = RustCore.health()
            nativeWallpaperIndex = RustCore.scanWallpapers(downloads).map { File(it).name }.toSet()
            val preferences = getSharedPreferences(APP_PREFS, MODE_PRIVATE)
            ambientTimeoutMillis = preferences.getLong(KEY_AMBIENT_TIMEOUT, 300_000L)
                .takeIf { it in setOf(0L, 300_000L, 900_000L) } ?: 300_000L
            autoTimeEnabled = AutoTimeMode.isEnabled(this)
            val saved = RustCore.loadPackageLists(File(filesDir, "app-package-lists.json"))
            if (!preferences.contains(KEY_PINNED_APPS) && saved.pinned.isNotEmpty()) {
                preferences.edit().putStringSet(KEY_PINNED_APPS, saved.pinned.toSet()).apply()
            }
            if (!preferences.contains(KEY_HIDDEN_APPS) && saved.hidden.isNotEmpty()) {
                preferences.edit().putStringSet(KEY_HIDDEN_APPS, saved.hidden.toSet()).apply()
            }
            val profilePreferences = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            val pinned = profilePreferences.getStringSet(profiles.pinnedKey(), null)
                ?: preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()
            RustCore.savePackageLists(
                File(filesDir, "app-package-lists.json"),
                pinned,
                preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
            )
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (activityResumed) {
                    resetIdleTimer()
                    scheduleAutoTimeMode()
                }
                if (controlPanelOpen) buildControlCenter()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun discoverApps(): List<ResolveInfo> {
        val apps = mutableListOf<ResolveInfo>()
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).forEach { category ->
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            packageManager.queryIntentActivities(query, 0).forEach { info ->
                if (info.activityInfo.packageName != packageName &&
                    apps.none { it.activityInfo.packageName == info.activityInfo.packageName }
                ) apps.add(info)
            }
        }
        return apps
    }

    private fun refreshAppRows() {
        appExecutor.execute {
            val apps = sortApps(discoverApps())
            val preferences = appPreferences()
            val hidden = preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
            val profilePreferences = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            val pinned = profilePreferences.getStringSet(profiles.pinnedKey(), null)
                ?: preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()
            val visible = apps.filter { it.activityInfo.packageName !in hidden }
            val dockApps = visible.filter { it.activityInfo.packageName in pinned }
            val otherApps = visible.filterNot { it.activityInfo.packageName in pinned }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                allApps = apps
                rvDock.adapter = createAppAdapter(dockApps + otherApps, true)
            }
        }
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

    private fun createAppAdapter(apps: List<ResolveInfo>, includeAddTile: Boolean = false) =
        AppAdapter(
            apps,
            appExecutor,
            presentationCache,
            { tvFocusedApp.smoothTitleChange(it) },
            ::launchApp,
            ::showAppsManager,
            ::showQuickAppMenu,
            includeAddTile
        )

    private fun launchApp(info: ResolveInfo, tile: View) {
        AppTileAnimator.launch(tile) {
            val packageName = info.activityInfo.packageName
            val intent = Intent(Intent.ACTION_MAIN).apply {
                setClassName(packageName, info.activityInfo.name)
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            try {
                val options = ActivityOptions.makeScaleUpAnimation(
                    tile, 0, 0, tile.width.coerceAtLeast(1), tile.height.coerceAtLeast(1)
                )
                startActivity(intent, options.toBundle())
                appExecutor.execute {
                    val history = appPreferences().getString(KEY_RECENT_APPS, "")
                        .orEmpty().split("|").filter(String::isNotBlank).toMutableList()
                    history.remove(packageName)
                    history.add(0, packageName)
                    appPreferences().edit()
                        .putString(KEY_RECENT_APPS, history.take(8).joinToString("|"))
                        .apply()
                }
            } catch (_: ActivityNotFoundException) {
                showToast("Unable to open ${presentationCache.get(packageName)?.label ?: packageName}")
                if (!isFinishing) resetTileAnimations()
            } catch (_: SecurityException) {
                showToast("Unable to open ${presentationCache.get(packageName)?.label ?: packageName}")
                if (!isFinishing) resetTileAnimations()
            }
        }
    }

    private fun showAppsManager() {
        appExecutor.execute {
            val apps = sortApps(discoverApps())
            val hidden = appPreferences().getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
            val labels = apps.map { presentationCache.label(applicationContext, it) }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (apps.isEmpty()) {
                    showToast("No launchable apps were found")
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("Manage Apps")
                    .setItems(apps.mapIndexed { index, info ->
                        "${labels[index]}${if (info.activityInfo.packageName in hidden) " (Hidden)" else ""}"
                    }.toTypedArray()) { _, index ->
                        showQuickAppMenu(apps[index])
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    private fun showWallpaperSettings() {
        val options = arrayOf(
            "Wallpaper 1",
            "Wallpaper 2",
            "Wallpaper 3",
            "Next Wallpaper",
            "Browse Categories",
            "More Wallpapers"
        )
        AlertDialog.Builder(this)
            .setTitle("Wallpaper")
            .setItems(options) { _, selected ->
                when (selected) {
                    0, 1, 2 -> selectLocalWallpaper(selected + 1)
                    3 -> selectNextLocalWallpaper()
                    4 -> showWallpaperCategories()
                    5 -> showWallpaperSwitcher()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showQuickAppMenu(info: ResolveInfo) {
        appExecutor.execute {
            val hidden = appPreferences().getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty().toSet()
            val profilePrefs = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            val pinned = (profilePrefs.getStringSet(profiles.pinnedKey(), null)
                ?: appPreferences().getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()).toSet()
            handler.post {
                if (!isFinishing && !isDestroyed) showQuickAppMenu(info, hidden, pinned)
            }
        }
    }

    private fun showQuickAppMenu(info: ResolveInfo, hidden: Set<String>, pinned: Set<String>) {
        val packageName = info.activityInfo.packageName
        val profilePrefs = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
        val isHidden = packageName in hidden
        val isPinned = packageName in pinned
        AlertDialog.Builder(this)
            .setTitle(presentationCache.get(packageName)?.label ?: packageName)
            .setItems(
                arrayOf(
                    "Open",
                    if (isHidden) "Show on Home" else "Hide from Home",
                    if (isPinned) "Unpin from Dock" else "Pin to Dock",
                    "Rename App",
                    "Move Left",
                    "Move Right",
                    "App Info"
                )
            ) { _, index ->
                when (index) {
                    0 -> launchApp(info, currentFocus ?: rvDock)
                    1 -> {
                        val updated = hidden.toMutableSet()
                        if (isHidden) updated.remove(packageName) else updated.add(packageName)
                        appPreferences().edit().putStringSet(KEY_HIDDEN_APPS, updated).apply()
                        persistPackageLists()
                        refreshAppRows()
                    }
                    2 -> {
                        val updated = pinned.toMutableSet()
                        if (isPinned) updated.remove(packageName) else updated.add(packageName)
                        profilePrefs.edit().putStringSet(profiles.pinnedKey(), updated).apply()
                        persistPackageLists()
                        refreshAppRows()
                    }
                    3 -> renameApp(info)
                    4 -> moveApp(info, -1)
                    5 -> moveApp(info, 1)
                    6 -> startIntentSafely(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    )
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renameApp(info: ResolveInfo) {
        val packageName = info.activityInfo.packageName
        appExecutor.execute {
            val savedName = appPreferences().getString("name_$packageName", null)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                showRenameAppDialog(info, savedName)
            }
        }
    }

    private fun showRenameAppDialog(info: ResolveInfo, savedName: String?) {
        val packageName = info.activityInfo.packageName
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(savedName ?: presentationCache.get(packageName)?.label ?: packageName)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename App")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    appPreferences().edit().putString("name_$packageName", name).apply()
                    presentationCache.remove(packageName)
                    refreshAppRows()
                } else {
                    showToast("App name cannot be empty")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun moveApp(info: ResolveInfo, direction: Int) {
        appExecutor.execute {
            val order = sortApps(discoverApps()).map { it.activityInfo.packageName }.toMutableList()
            val index = order.indexOf(info.activityInfo.packageName)
            val target = index + direction
            if (index !in order.indices || target !in order.indices) {
                handler.post { showToast("App is already at that end of the list") }
                return@execute
            }
            val displaced = order[target]
            order[target] = order[index]
            order[index] = displaced
            appPreferences().edit().putString(KEY_APP_ORDER, order.joinToString("|")).apply()
            refreshAppRows()
        }
    }

    private fun buildControlCenter() {
        controlPanelContent.removeAllViews()
        controlPanelContent.addView(TextView(this).apply {
            text = "CONTROL CENTER"
            textSize = 14f
            letterSpacing = 0.12f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(6), dp(2), dp(6), dp(10))
        })

        controlPanelContent.addView(TextView(this).apply {
            text = "4K WALLPAPER CLARITY"
            textSize = 12f
            letterSpacing = 0.08f
            setTextColor(0xD9FFFFFF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(6), dp(8), dp(6), dp(2))
        })
        val currentPreset = selectedPicturePreset
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        PictureSettingsStore.presets.forEach { preset ->
            val button = panelButton(preset, active = preset == currentPreset, minHeight = 50) {
                applyPicturePreset(preset)
                buildControlCenter()
            }
            presetRow.addView(button, LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                setMargins(dp(3), dp(2), dp(3), dp(8))
            })
        }
        controlPanelContent.addView(presetRow)

        val settings = pictureAdjustments
        addPictureSlider("Brightness", settings.brightness, 50, 150)
        addPictureSlider("Contrast", settings.contrast, 50, 150)
        addPictureSlider("Saturation", settings.saturation, 0, 200)
        addPictureSlider("Sharpness", settings.sharpness, 0, 100)
        addPictureSlider("Blur", settings.blur, 0, 40)

        controlPanelContent.addView(TextView(this).apply {
            text = "WALLPAPER"
            textSize = 12f
            letterSpacing = 0.08f
            setTextColor(0xD9FFFFFF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(6), dp(8), dp(6), dp(2))
        })
        val localWallpaperRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val selectedLocal = WallpaperManagerHelper.localWallpaperIndex(this, profiles.activeId)
        (1..3).forEach { index ->
            localWallpaperRow.addView(
                panelButton(
                    "Wallpaper $index",
                    active = selectedLocal == index,
                    minHeight = 50
                ) { selectLocalWallpaper(index) },
                LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                    setMargins(dp(3), dp(2), dp(3), dp(4))
                }
            )
        }
        controlPanelContent.addView(localWallpaperRow)
        addPanelButton("Next Wallpaper") { selectNextLocalWallpaper() }
        val category = selectedWallpaperCategory()
        addPanelButton("Wallpaper Category\n$category") { showWallpaperSettings() }
        addPanelButton("Wallpaper Source\n${wallpaperModeLabel()}") { toggleWallpaperMode() }
        addPanelButton("Ambient Timer\n${ambientTimeoutLabel()}") { showAmbientTimeoutOptions() }
        addPanelButton("Auto Time Mode\n${if (autoTimeEnabled) "ON" else "OFF"}") {
            val enabled = !autoTimeEnabled
            autoTimeEnabled = enabled
            appExecutor.execute { AutoTimeMode.setEnabled(this, enabled) }
            if (enabled) applyAutoTimeMood()
            scheduleAutoTimeMode()
            buildControlCenter()
        }
        addPanelButton("TV Picture Settings") {
            closeControlPanel(false)
            if (!openSystemSetting(Settings.ACTION_DISPLAY_SETTINGS)) {
                showToast("TV picture settings are unavailable")
            }
        }
        addPanelButton("Wi-Fi") {
            closeControlPanel(false)
            if (!openSystemSetting(Settings.ACTION_WIFI_SETTINGS)) showToast("Wi-Fi settings are unavailable")
        }
        addPanelButton("Do Not Disturb\n${if (isDndEnabled()) "ON" else "OFF"}") {
            toggleDoNotDisturb()
        }
        addPanelButton("Launcher Settings") {
            closeControlPanel(false)
            showLauncherPreferences()
        }
        addPanelButton("Set as Default Launcher") {
            closeControlPanel(false)
            openHomeAppSettings()
        }
    }

    private fun addPictureSlider(
        label: String,
        value: Float,
        minimum: Int,
        maximum: Int
    ) {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(3), dp(6), dp(4))
        }
        val display = TextView(this).apply {
            text = "$label  ${"%.2f".format(value)}"
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        val seek = SeekBar(this).apply {
            this.max = maximum - minimum
            progress = ((value * 100f) - minimum).toInt().coerceIn(0, max)
            isFocusable = true
            isClickable = true
            setDefaultFocusHighlightEnabled(false)
            progressTintList = android.content.res.ColorStateList.valueOf(AdaptiveColorExtractor.currentColor(this@MainActivity))
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val adjusted = ((progress + minimum) / 100f).coerceIn(0f, 2f)
                    display.text = "$label  ${"%.2f".format(adjusted)}"
                    if (fromUser) {
                        updatePictureAdjustment(label, adjusted)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            })
        }
        group.addView(display)
        group.addView(seek)
        controlPanelContent.addView(group)
    }

    private fun addPanelButton(label: String, action: () -> Unit) {
        controlPanelContent.addView(
            panelButton(label, minHeight = 52, action = action),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                topMargin = dp(6)
            }
        )
    }

    private fun panelButton(
        label: String,
        active: Boolean = false,
        minHeight: Int = 58,
        action: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setTextColor(Color.WHITE)
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(8), dp(5), dp(8), dp(5))
        background = glassBackground(active)
        isFocusable = true
        isClickable = true
        setDefaultFocusHighlightEnabled(false)
        this.minHeight = dp(minHeight)
        setOnFocusChangeListener { view, focused ->
            view.applyTvOSFocus(focused, 1.05f)
            background = glassBackground(active, focused)
            if (focused) view.playSoundEffect(SoundEffectConstants.CLICK)
        }
        setOnClickListener { action() }
        setOnKeyListener { view, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
            ) {
                view.performClick()
                true
            } else {
                false
            }
        }
    }

    private fun glassBackground(active: Boolean, focused: Boolean = false) =
        GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            val accent = AdaptiveColorExtractor.currentColor(this@MainActivity)
            setColor(if (active) blend(accent, 0x55405060) else 0x7710141A)
            setStroke(
                if (focused) dp(2) else dp(1),
                if (focused || active) accent else 0x66FFFFFF
            )
        }

    private fun glassSurface(accent: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(blend(accent, 0xB0141A24.toInt()))
        setStroke(dp(1), 0x80FFFFFF.toInt())
    }

    private fun blend(accent: Int, surface: Int): Int {
        val ratio = 0.22f
        return Color.argb(
            Color.alpha(surface),
            (Color.red(accent) * ratio + Color.red(surface) * (1f - ratio)).toInt(),
            (Color.green(accent) * ratio + Color.green(surface) * (1f - ratio)).toInt(),
            (Color.blue(accent) * ratio + Color.blue(surface) * (1f - ratio)).toInt()
        )
    }

    private fun toggleControlPanel() {
        if (controlPanelOpen) closeControlPanel(true) else openControlPanel()
    }

    private fun openControlPanel() {
        buildControlCenter()
        controlPanelOpen = true
        controlScrim.visibility = View.VISIBLE
        controlPanel.visibility = View.VISIBLE
        controlScrim.alpha = 0f
        controlPanel.alpha = 0f
        controlScrim.animate().alpha(1f).setDuration(180L).start()
        controlPanel.animate().alpha(1f).setDuration(220L).start()
        controlPanelContent.getChildAt(2)?.let { row ->
            (row as? ViewGroup)?.getChildAt(0)?.requestFocus()
        }
    }

    private fun closeControlPanel(restoreDockFocus: Boolean) {
        if (!controlPanelOpen) return
        controlPanelOpen = false
        controlPanel.animate().alpha(0f).setDuration(160L)
            .withEndAction { controlPanel.visibility = View.GONE }
            .start()
        controlScrim.animate().alpha(0f).setDuration(160L)
            .withEndAction { controlScrim.visibility = View.GONE }
            .start()
        if (restoreDockFocus) rvDock.requestFocus()
    }

    private fun refreshControlCenter() {
        if (controlPanelOpen) buildControlCenter()
    }

    private fun showLauncherPreferences() {
        val options = arrayOf("Wallpapers", "Manage Apps", "Picture Presets", "Settings")
        AlertDialog.Builder(this)
            .setTitle("Aurora Launcher")
            .setItems(options) { _, selected ->
                when (selected) {
                    0 -> showWallpaperSettings()
                    1 -> showAppsManager()
                    2 -> showPicturePresets()
                    else -> openHomeAppSettings()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun onProfileChanged(id: String) {
        btnProfile.text = profiles.name(id)
        updateGreeting()
        refreshAppRows()
        persistPackageLists()
        loadWallpaperFromPreferences()
        refreshControlCenter()
    }

    private fun showPicturePresets() {
        val active = selectedPicturePreset
        AlertDialog.Builder(this)
            .setTitle("Picture Preset · $active")
            .setItems(PictureSettingsStore.presets.toTypedArray()) { _, index ->
                applyPicturePreset(PictureSettingsStore.presets[index])
                refreshControlCenter()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWallpaperSwitcher() {
        if (!hasVideoPermission()) {
            showToast("Video access is required to read wallpapers from Download/")
            requestVideoPermissionIfNeeded()
            return
        }
        appExecutor.execute {
            val result = try {
                val local = scanLocalWallpapers()
                val localVideos = WallpaperLibrary.localDownloadNames.mapNotNull { name ->
                    local[name]?.let { name to it }
                }
                val category = selectedWallpaperCategory()
                val library = WallpaperLibrary.scan(this).filter {
                    category == "All" || it.category == category
                }
                localVideos to library
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (result == null) {
                    showToast("Unable to scan Download/ for wallpapers")
                    return@post
                }
                showWallpaperChoices(result.first, result.second)
            }
        }
    }

    private fun showWallpaperChoices(
        localVideos: List<Pair<String, WallpaperVideo>>,
        libraryVideos: List<WallpaperVideo>
    ) {
        if (localVideos.isEmpty() && libraryVideos.isEmpty()) {
            showToast("No readable wallpapers found in Download/ or Pictures/wallpapers")
            requestVideoPermissionIfNeeded()
            return
        }
        val labels = localVideos.map { (name, _) ->
            when (name) {
                "aurora_bg_1.mp4" -> "Wallpaper 1"
                "aurora_bg_2.mp4" -> "Wallpaper 2"
                "aurora_bg_3.mp4" -> "Wallpaper 3"
                "aurora_bg_4.mp4" -> "Wallpaper 4"
                else -> "aurora_bg.mp4"
            }
        } + libraryVideos.map { it.title }
        AlertDialog.Builder(this)
            .setTitle("Choose Wallpaper")
            .setItems(labels.toTypedArray()) { _, selected ->
                if (selected < localVideos.size) {
                    val (name, video) = localVideos[selected]
                    val index = name.removePrefix("aurora_bg_").removeSuffix(".mp4").toIntOrNull()
                    if (index != null && index in 1..3) {
                        selectLocalWallpaper(index)
                    } else {
                        selectVideoWallpaper(video.uri, name)
                    }
                } else {
                    val video = libraryVideos[selected - localVideos.size]
                    selectVideoWallpaper(video.uri, video.title)
                }
            }
            .setNeutralButton("Categories") { _, _ -> showWallpaperCategories() }
            .setNegativeButton("Animated Aurora") { _, _ -> selectAnimatedWallpaper() }
            .show()
    }

    private fun showWallpaperCategories() {
        AlertDialog.Builder(this)
            .setTitle("Wallpaper Categories")
            .setItems(WallpaperLibrary.categories.toTypedArray()) { _, selected ->
                val category = WallpaperLibrary.categories[selected]
                appPreferences().edit().putString(KEY_WALLPAPER_CATEGORY, category).apply()
                refreshControlCenter()
                applyWallpaperCategory(category)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyWallpaperCategory(category: String) {
        if (!hasVideoPermission()) {
            showToast("Allow video access to load wallpapers from Download/")
            requestVideoPermissionIfNeeded()
            return
        }
        appExecutor.execute {
            val videos = discoverVideoPlaylist(category)
            val current = WallpaperManagerHelper.savedVideoUri(this, profiles.activeId)
            val selected = if (category == "All") {
                videos.firstOrNull { it.uri != current } ?: videos.firstOrNull()
            } else {
                videos.firstOrNull()
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (selected == null) {
                    showToast("No wallpapers assigned to $category; keeping the current wallpaper")
                } else {
                    selectVideoWallpaper(selected.uri, selected.title)
                }
            }
        }
    }

    private fun selectedWallpaperCategory(): String =
        appPreferences().getString(KEY_WALLPAPER_CATEGORY, "All") ?: "All"

    private fun discoverVideoPlaylist(category: String = selectedWallpaperCategory()): List<WallpaperVideo> {
        if (!hasVideoPermission()) return emptyList()
        val videos = try {
            val local = WallpaperLibrary.scanLocalDownloads(this).values
            val library = WallpaperLibrary.scan(this)
            (local + library).distinctBy { it.uri }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
        return if (category == "All") videos else videos.filter { it.category == category }
    }

    private fun selectVideoWallpaper(uri: Uri, title: String? = null) {
        WallpaperManagerHelper.saveLiveWallpaper(this, uri, profiles.activeId)
        loadVideo(uri, title?.let { "Wallpaper: $it" })
    }

    private fun selectLocalWallpaper(index: Int) {
        if (index !in 1..3) return
        if (!hasVideoPermission()) {
            requestVideoPermissionIfNeeded()
            return
        }
        appExecutor.execute {
            val local = try {
                scanLocalWallpapers()
            } catch (_: SecurityException) {
                null
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (local == null) {
                    showToast("Video access is required to read Download/aurora_bg_$index.mp4")
                    requestVideoPermissionIfNeeded()
                    return@post
                }
                val name = "aurora_bg_$index.mp4"
                val selected = local[name]
                val wallpaper = selected ?: local["aurora_bg.mp4"]
                if (wallpaper == null) {
                    showToast("$name missing in Download/")
                    return@post
                }
                WallpaperManagerHelper.saveLocalWallpaper(this, wallpaper.uri, index, profiles.activeId)
                if (selected == null) {
                    loadVideo(wallpaper.uri)
                    showToast("$name missing in Download/; using aurora_bg.mp4")
                } else {
                    loadVideo(wallpaper.uri, "Wallpaper $index selected")
                }
                refreshControlCenter()
            }
        }
    }

    private fun selectNextLocalWallpaper() {
        if (!hasVideoPermission()) {
            requestVideoPermissionIfNeeded()
            return
        }
        appExecutor.execute {
            val local = try {
                scanLocalWallpapers()
            } catch (_: SecurityException) {
                null
            }
            val current = WallpaperManagerHelper.localWallpaperIndex(this, profiles.activeId)
            val available = local?.let { map -> (1..3).filter { "aurora_bg_$it.mp4" in map } }.orEmpty()
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (local == null) {
                    showToast("Video access is required to read wallpapers from Download/")
                    requestVideoPermissionIfNeeded()
                    return@post
                }
                if (available.isEmpty()) {
                    val default = local["aurora_bg.mp4"]
                    if (default != null) {
                        WallpaperManagerHelper.saveLiveWallpaper(this, default.uri, profiles.activeId)
                        loadVideo(default.uri, "aurora_bg.mp4 selected")
                        refreshControlCenter()
                    } else {
                        showToast("No aurora_bg_1.mp4, aurora_bg_2.mp4, aurora_bg_3.mp4, aurora_bg_4.mp4, or aurora_bg.mp4 in Download/")
                    }
                    return@post
                }
                val next = available.firstOrNull { it > (current ?: 0) } ?: available.first()
                selectLocalWallpaper(next)
            }
        }
    }

    private fun selectAnimatedWallpaper() {
        WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_ANIMATED, profiles.activeId)
        showAnimatedBackground()
    }

    private fun toggleWallpaperMode() {
        val mode = WallpaperManagerHelper.mode(this, profiles.activeId)
        if (mode == WallpaperManagerHelper.MODE_VIDEO) {
            WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_STATIC, profiles.activeId)
            val uri = WallpaperManagerHelper.staticWallpaperUri(this, profiles.activeId)
            if (uri != null) applyStaticWallpaper(uri) else showAnimatedBackground()
        } else {
            WallpaperManagerHelper.setMode(this, WallpaperManagerHelper.MODE_VIDEO, profiles.activeId)
            loadWallpaperFromPreferences()
        }
        refreshControlCenter()
    }

    private fun wallpaperModeLabel(): String =
        if (WallpaperManagerHelper.mode(this, profiles.activeId) == WallpaperManagerHelper.MODE_VIDEO) {
            "Live"
        } else {
            "Static"
        }

    private fun loadWallpaperFromPreferences() {
        appExecutor.execute {
            val plan = resolveWallpaperLoadPlan()
            handler.post {
                if (isFinishing || isDestroyed) return@post
                when {
                    plan.requestPermission -> {
                        showWallpaperFallback()
                        requestVideoPermissionIfNeeded()
                    }
                    plan.static -> plan.uri?.let(::applyStaticWallpaper) ?: showAnimatedBackground()
                    plan.uri != null -> loadVideo(plan.uri)
                    else -> showWallpaperFallback()
                }
                plan.message?.let(::showToast)
            }
        }
    }

    private fun resolveWallpaperLoadPlan(): WallpaperLoadPlan {
        when (WallpaperManagerHelper.mode(this, profiles.activeId)) {
            WallpaperManagerHelper.MODE_STATIC -> {
                val uri = WallpaperManagerHelper.staticWallpaperUri(this, profiles.activeId)
                return WallpaperLoadPlan(uri = uri, static = true)
            }
            WallpaperManagerHelper.MODE_VIDEO -> {
                if (!hasVideoPermission()) {
                    return WallpaperLoadPlan(requestPermission = true)
                }
                val localIndex = WallpaperManagerHelper.localWallpaperIndex(this, profiles.activeId)
                val local = try {
                    scanLocalWallpapers()
                } catch (_: SecurityException) {
                    return WallpaperLoadPlan(
                        message = "Video access is required to read wallpapers from Download/",
                        requestPermission = true
                    )
                }
                if (localIndex != null) {
                    val selectedLocal = local["aurora_bg_$localIndex.mp4"]
                    val selected = selectedLocal ?: local["aurora_bg.mp4"]
                    if (selected != null) {
                        WallpaperManagerHelper.saveLocalWallpaper(
                            this,
                            selected.uri,
                            localIndex,
                            profiles.activeId
                        )
                        val message = if (selectedLocal == null) {
                            "aurora_bg_$localIndex.mp4 missing in Download/; using aurora_bg.mp4"
                        } else {
                            null
                        }
                        return WallpaperLoadPlan(selected.uri, message)
                    }
                }
                val savedUri = WallpaperManagerHelper.savedVideoUri(this, profiles.activeId)
                if (savedUri == null) {
                    val firstLocal = (1..3).firstNotNullOfOrNull { index ->
                        local["aurora_bg_$index.mp4"]?.let { index to it }
                    }
                    if (firstLocal != null) {
                        WallpaperManagerHelper.saveLocalWallpaper(
                            this, firstLocal.second.uri, firstLocal.first, profiles.activeId
                        )
                        return WallpaperLoadPlan(
                            firstLocal.second.uri,
                            localIndex?.let { "aurora_bg_$it.mp4 missing in Download/" }
                        )
                    }
                    local["aurora_bg.mp4"]?.let { video ->
                        WallpaperManagerHelper.saveLiveWallpaper(this, video.uri, profiles.activeId)
                        return WallpaperLoadPlan(
                            video.uri,
                            localIndex?.let { "aurora_bg_$it.mp4 missing in Download/" }
                        )
                    }
                }
                val playlist = discoverVideoPlaylist()
                val selected = playlist.firstOrNull { it.uri == savedUri } ?: playlist.firstOrNull()
                if (selected != null) {
                    WallpaperManagerHelper.saveLiveWallpaper(this, selected.uri, profiles.activeId)
                    return WallpaperLoadPlan(
                        selected.uri,
                        if (localIndex != null) "aurora_bg_$localIndex.mp4 missing in Download/" else null
                    )
                }
                if (savedUri != null) {
                    return WallpaperLoadPlan(
                        savedUri,
                        listOfNotNull(
                            localIndex?.let { "aurora_bg_$it.mp4 missing in Download/" },
                            "No wallpapers assigned to ${selectedWallpaperCategory()}; keeping the current wallpaper"
                        ).joinToString(" ")
                    )
                }
                return WallpaperLoadPlan(
                    message = listOfNotNull(
                        localIndex?.let { "aurora_bg_$it.mp4 missing in Download/" },
                        "No wallpapers found for ${selectedWallpaperCategory()}"
                    ).joinToString(" ")
                )
            }
            else -> return WallpaperLoadPlan()
        }
    }

    private fun scanLocalWallpapers(): Map<String, WallpaperVideo> {
        val local = WallpaperLibrary.scanLocalDownloads(this)
        if (nativeWallpaperIndex.isNotEmpty()) {
            return local.filterKeys { it in nativeWallpaperIndex }
        }
        return local
    }

    private fun loadVideo(uri: Uri, successMessage: String? = null) {
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.GONE
        shaderEngine.setAdjustments(pictureAdjustments)
        shaderEngine.play(uri)
        if (successMessage != null) {
            handler.postDelayed({ showToast(successMessage) }, 450L)
        }
    }

    private fun applyPicturePreset(preset: String) {
        val adjustments = PictureSettingsStore.adjustmentsForPreset(preset)
        pictureAdjustments = adjustments
        selectedPicturePreset = preset
        shaderEngine.setAdjustments(adjustments)
        appExecutor.execute { PictureSettingsStore.applyPreset(this, preset) }
    }

    private fun updatePictureAdjustment(label: String, value: Float) {
        val current = pictureAdjustments
        pictureAdjustments = when (label) {
            "Brightness" -> current.copy(brightness = value)
            "Contrast" -> current.copy(contrast = value)
            "Saturation" -> current.copy(saturation = value)
            "Sharpness" -> current.copy(sharpness = value)
            else -> current.copy(blur = value)
        }
        shaderEngine.setAdjustments(pictureAdjustments)
        val key = PictureSettingsStore.preferenceKey(label)
        appExecutor.execute { PictureSettingsStore.save(this, key, value) }
    }

    private fun applyStaticWallpaper(uri: Uri) {
        shaderEngine.stop()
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

    private fun showWallpaperFallback() = showAnimatedBackground()

    private fun showAnimatedBackground() {
        shaderEngine.stop()
        bgImage.visibility = View.GONE
        bgAurora.visibility = View.VISIBLE
    }

    private fun hasVideoPermission(): Boolean {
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

    private fun showAmbientTimeoutOptions() {
        val options = arrayOf("Off", "5 min", "15 min")
        val values = longArrayOf(0L, 300_000L, 900_000L)
        AlertDialog.Builder(this)
            .setTitle("Pure Wallpaper Idle Timer")
            .setItems(options) { _, selected ->
                appPreferences().edit().putLong(KEY_AMBIENT_TIMEOUT, values[selected]).apply()
                ambientTimeoutMillis = values[selected]
                resetIdleTimer()
                refreshControlCenter()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun ambientTimeoutLabel(): String {
        val timeout = ambientTimeoutMillis
        return when (timeout) {
            0L -> "Off"
            900_000L -> "15 min"
            else -> "5 min"
        }
    }

    private fun resetIdleTimer() {
        lastInteractionAtMillis = System.currentTimeMillis()
        cancelIdleTimer()
        if (!activityResumed || ambientMode) return
        val timeout = ambientTimeoutMillis
        if (timeout == 0L) return
        ambientRunnable = Runnable { startAmbientMode() }
        val remaining = (timeout - (System.currentTimeMillis() - lastInteractionAtMillis))
            .coerceAtLeast(0L)
        handler.postDelayed(ambientRunnable!!, remaining)
    }

    private fun cancelIdleTimer() {
        ambientRunnable?.let(handler::removeCallbacks)
        ambientRunnable = null
    }

    private fun startAmbientMode() {
        if (ambientMode) return
        ambientMode = true
        cancelIdleTimer()
        quickOverlay.hide()
        myPageDrawer.hide()
        if (controlPanelOpen) closeControlPanel(false)
        controlPanel.animate().cancel()
        controlScrim.animate().cancel()
        controlPanel.animate().alpha(0f).setDuration(700L)
            .withEndAction { controlPanel.visibility = View.GONE }.start()
        controlScrim.animate().alpha(0f).setDuration(700L)
            .withEndAction { controlScrim.visibility = View.GONE }.start()
        uiOverlay.animate().cancel()
        uiOverlay.animate().alpha(0f).setDuration(900L).withEndAction {
            if (ambientMode) uiOverlay.visibility = View.INVISIBLE
        }.start()
    }

    private fun wakeFromAmbient() {
        ambientMode = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        uiOverlay.animate().cancel()
        uiOverlay.visibility = View.VISIBLE
        if (uiOverlay.alpha < 1f) uiOverlay.animate().alpha(1f).setDuration(380L).start()
    }

    private fun resetTileAnimations() {
        if (!::rvDock.isInitialized) return
        for (index in 0 until rvDock.childCount) {
            val tile = rvDock.getChildAt(index)
            tile.animate().cancel()
            tile.applyTvOSFocus(tile.hasFocus(), 1.12f)
        }
    }

    private fun settleTileGrid() {
        if (!::rvDock.isInitialized) return
        for (index in 0 until rvDock.childCount) {
            AppTileAnimator.settle(rvDock.getChildAt(index))
        }
    }

    private fun persistPackageLists() {
        appExecutor.execute {
            val preferences = appPreferences()
            val profilePreferences = getSharedPreferences(PROFILE_PREFS, MODE_PRIVATE)
            val pinned = profilePreferences.getStringSet(profiles.pinnedKey(), null)
                ?: preferences.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty()
            RustCore.savePackageLists(
                File(filesDir, "app-package-lists.json"),
                pinned,
                preferences.getStringSet(KEY_HIDDEN_APPS, emptySet()).orEmpty()
            )
        }
    }

    private fun isLastAppRowFocused(): Boolean {
        val itemCount = rvDock.adapter?.itemCount ?: return false
        val focusedItem = currentFocus?.let(rvDock::findContainingViewHolder)
            ?.bindingAdapterPosition ?: return false
        return focusedItem != RecyclerView.NO_POSITION &&
            itemCount > 0 && focusedItem / 5 == (itemCount - 1) / 5
    }

    private fun updateGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        tvGreeting.text = when (hour) {
            in 5..11 -> "Good Morning"
            in 12..16 -> "Good Afternoon"
            in 17..20 -> "Good Evening"
            else -> profiles.name().takeIf { it.isNotBlank() }
                ?.let { "Good Night, $it" } ?: "Good Night"
        }
    }

    private fun scheduleGreetingUpdate() {
        greetingRunnable?.let(handler::removeCallbacks)
        val now = Calendar.getInstance()
        val untilMinute = 60_000L - now.get(Calendar.SECOND) * 1_000L -
            now.get(Calendar.MILLISECOND)
        greetingRunnable = Runnable {
            updateGreeting()
            scheduleGreetingUpdate()
        }
        handler.postDelayed(greetingRunnable!!, untilMinute)
    }

    private fun scheduleAutoTimeMode() {
        autoTimeRunnable?.let(handler::removeCallbacks)
        autoTimeRunnable = null
        if (!activityResumed || !autoTimeEnabled) return
        autoTimeRunnable = Runnable {
            applyAutoTimeMood()
            scheduleAutoTimeMode()
        }
        handler.postDelayed(autoTimeRunnable!!, 60_000L)
    }

    private fun applyAutoTimeMood() {
        if (!autoTimeEnabled) return
        val (category, preset) = AutoTimeMode.currentMood(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        appPreferences().edit().putString(KEY_WALLPAPER_CATEGORY, category).apply()
        applyPicturePreset(preset)
        appExecutor.execute {
            val video = discoverVideoPlaylist().firstOrNull()
            val saved = WallpaperManagerHelper.savedVideoUri(this, profiles.activeId)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (video != null && video.uri != saved) {
                    WallpaperManagerHelper.saveLiveWallpaper(this, video.uri, profiles.activeId)
                    loadVideo(video.uri)
                }
            }
        }
        refreshControlCenter()
    }

    private fun handleMyPageAction(action: String) {
        myPageDrawer.hide()
        when (action) {
            "HDMI / AV Inputs" -> {
                if (!openSystemSetting("android.settings.TV_INPUT_SETTINGS")) {
                    showToast("TV input settings are unavailable")
                }
            }
            "Recent Apps" -> showRecentApps()
            "Picture Presets" -> showPicturePresets()
            "Wallpaper Categories" -> showWallpaperCategories()
        }
    }

    private fun handleQuickAction(action: String) {
        when (action) {
            "Search Apps" -> showAppsManager()
            "Wallpapers" -> showWallpaperSwitcher()
            "Control Center" -> openControlPanel()
        }
    }

    private fun showRecentApps() {
        val availableApps = allApps
        appExecutor.execute {
            val recent = appPreferences().getString(KEY_RECENT_APPS, "")
                .orEmpty().split("|").filter(String::isNotBlank)
            val apps = recent.mapNotNull { packageName ->
                availableApps.firstOrNull { it.activityInfo.packageName == packageName }
            }
            val labels = apps.map { presentationCache.label(applicationContext, it) }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (apps.isEmpty()) {
                    showToast("No recent apps")
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("Recent Apps")
                    .setItems(labels.toTypedArray()) { _, index ->
                        launchApp(apps[index], currentFocus ?: rvDock)
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    private fun registerScreenReceiver() {
        ContextCompat.registerReceiver(
            this,
            screenOnReceiver,
            IntentFilter(Intent.ACTION_SCREEN_ON),
            ContextCompat.RECEIVER_EXPORTED
        )
        screenReceiverRegistered = true
    }

    private fun openHomeAppSettings() {
        if (!openSystemSetting("android.settings.HOME_SETTINGS") &&
            !openSystemSetting(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) &&
            !openSystemSetting(Settings.ACTION_SETTINGS)
        ) showToast("Home settings are unavailable")
    }

    private fun openSystemSetting(action: String): Boolean =
        startIntentSafely(Intent(action))

    private fun startIntentSafely(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun isDndEnabled(): Boolean = try {
        val manager = getSystemService(NotificationManager::class.java)
        manager.isNotificationPolicyAccessGranted &&
            manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: SecurityException) {
        false
    }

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
            showToast("Do Not Disturb access is restricted")
        }
    }

    private fun appPreferences() = getSharedPreferences(APP_PREFS, MODE_PRIVATE)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

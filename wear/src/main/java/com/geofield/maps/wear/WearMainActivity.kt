package com.geofield.maps.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.wear.ambient.AmbientLifecycleObserver
import com.geofield.maps.wear.ui.AmmWearApp
import com.geofield.maps.wear.ui.WearScreen
import com.geofield.maps.wear.ui.WearViewModel
import kotlin.math.min

class WearMainActivity : ComponentActivity(), SensorEventListener {

    private val viewModel: WearViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return WearViewModel(application) as T
            }
        }
    }

    private val sensorManager: SensorManager? by lazy {
        runCatching { getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()
    }
    private val proximitySensor: Sensor? by lazy {
        runCatching { sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY) }.getOrNull()
    }
    private var proximityRegistered = false
    private var aodEnteredAtUptimeMs: Long = 0L

    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            runCatching {
                aodEnteredAtUptimeMs = SystemClock.uptimeMillis()
                viewModel.enterAodMode()
            }
        }

        override fun onUpdateAmbient() {
            runCatching { viewModel.tickAodClock() }
        }

        override fun onExitAmbient() {
            runCatching {
                restoreNormalScreenBrightness()
                viewModel.exitAodMode()
            }
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        runCatching { viewModel.onLocationPermissionResult(ok) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep AMM Maps visible over lock/ambient so palm-cover stays in AMM Maps AOD instead of watch face
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { setShowWhenLocked(true) }
        }

        // Register official Wear OS Ambient Mode observer (keeps AMM Maps alive in hardware ambient mode)
        runCatching {
            val ambientObserver = AmbientLifecycleObserver(this, ambientCallback)
            lifecycle.addObserver(ambientObserver)
        }

        runCatching {
            viewModel.onLocationPermissionResult(hasLocationPermission())
        }

        setContent {
            val state by viewModel.uiState.collectAsState()

            // Manage wake flag & proximity palm-cover detector for Map Viewer and In-App AOD
            LaunchedEffect(state.screen, state.isAmbientAod) {
                if (state.isAmbientAod) {
                    unregisterProximity()
                    runCatching {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        val lp = window.attributes
                        lp.screenBrightness = 0.08f
                        window.attributes = lp
                    }
                } else if (state.screen == WearScreen.MAP_VIEWER) {
                    registerProximityForMapPalmCover()
                    runCatching {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        restoreNormalScreenBrightness()
                    }
                } else {
                    unregisterProximity()
                    runCatching {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        restoreNormalScreenBrightness()
                    }
                }
            }

            BackHandler(enabled = state.isAmbientAod || state.screen != WearScreen.DASHBOARD) {
                if (state.isAmbientAod) {
                    exitPalmCoverAod()
                } else {
                    viewModel.goBack()
                }
            }

            AmmWearApp(
                state = state,
                osmTileStore = viewModel.osmTileStore,
                onExitAod = { exitPalmCoverAod() },
                onRequestLocationPermission = { requestLocationPermission() },
                onToggleBatterySaver = { viewModel.toggleBatterySaver() },
                onRequestOneShotGps = { viewModel.requestOneShotGps() },
                onToggleCoordFormat = { viewModel.toggleCoordFormat() },
                onOpenMapViewer = { focusPt -> viewModel.openMapViewer(focusPt) },
                onToggleMapMode = { viewModel.toggleWatchMapMode() },
                onRequestHighResTile = { mapId, l, t, r, b ->
                    viewModel.requestHighResMapTile(mapId, l, t, r, b)
                },
                onClearHighResTile = { viewModel.clearHighResTile() },
                onQuickMark = { viewModel.quickMarkCurrentGps() },
                onQuickMarkAtGeo = { lat, lon -> viewModel.quickMarkFromMap(lat, lon) },
                onOpenQuickAdd = { viewModel.navigateTo(WearScreen.QUICK_ADD) },
                onOpenGloveQuickTag = { viewModel.navigateTo(WearScreen.GLOVE_QUICK_TAG) },
                onGloveTag = { label, sym -> viewModel.quickGloveTag(label, sym) },
                onToggleTriggerPhoneCamera = { viewModel.toggleTriggerPhoneCamera() },
                onToggleHapticRadar = { viewModel.toggleHapticRadar() },
                onDismissGeofenceAlert = { viewModel.dismissGeofenceAlert() },
                onOpenPointList = { viewModel.navigateTo(WearScreen.POINT_LIST) },
                onRefreshSync = { viewModel.refreshSync(silent = false) },
                onCycleSymbol = { viewModel.cycleSymbol() },
                onCycleGrade = { viewModel.cycleGrade() },
                onCycleMethod = { viewModel.cycleMethod() },
                onAdjustAssay = { viewModel.adjustAssay(it) },
                onClearAssay = { viewModel.clearAssay() },
                onSubmitDraftPoint = { viewModel.submitDraftPoint() },
                onSelectNavPoint = { viewModel.openCompassNav(it) },
                onFocusPointOnPhone = { pt -> viewModel.focusPointOnPhone(pt) },
                onFocusTargetOnPhone = { viewModel.focusPointOnPhone() },
                onShowBanner = { msg -> viewModel.showBanner(msg) },
                onBack = { viewModel.goBack() }
            )
        }
    }

    /**
     * Detects palm-cover while viewing the watch map and transitions the app itself
     * into its low-power pure-black OLED Always-On Display (AOD) mode (never exiting to watch face).
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val state = viewModel.uiState.value

        if (state.isAmbientAod) {
            val elapsed = SystemClock.uptimeMillis() - aodEnteredAtUptimeMs
            // Ignore palm lift-off events for 850ms after entering AOD so lifting hand doesn't wake map
            if (elapsed < 850L) {
                return true
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP && ev.pointerCount == 1) {
                val minDim = min(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                    .toFloat().coerceAtLeast(1f)
                val isSmallTap = ev.touchMajor < minDim * 0.34f && ev.size < 0.42f
                if (isSmallTap) {
                    exitPalmCoverAod()
                }
            }
            return true
        }

        if (state.screen == WearScreen.MAP_VIEWER && isPalmCoverEvent(ev)) {
            enterPalmCoverAod()
            return true
        }

        return super.dispatchTouchEvent(ev)
    }

    private fun isPalmCoverEvent(ev: MotionEvent): Boolean {
        val action = ev.actionMasked
        // 1. OS-level Wear OS palm rejection signal (ACTION_CANCEL on palm cover)
        if (action == MotionEvent.ACTION_CANCEL) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (ev.flags and MotionEvent.FLAG_CANCELED) != 0
            ) return true
            if (ev.pointerCount >= 2) return true
        }
        // 2. Palm pressing 3+ touch points simultaneously on a watch display
        if (ev.pointerCount >= 3) return true
        // 3. Broad palm contact area on DOWN / MOVE / POINTER_DOWN
        if (action == MotionEvent.ACTION_DOWN ||
            action == MotionEvent.ACTION_POINTER_DOWN ||
            action == MotionEvent.ACTION_MOVE
        ) {
            val dm = resources.displayMetrics
            val minDim = min(dm.widthPixels, dm.heightPixels).toFloat().coerceAtLeast(1f)
            for (i in 0 until ev.pointerCount) {
                if (ev.getTouchMajor(i) >= minDim * 0.34f || ev.getSize(i) >= 0.44f) {
                    return true
                }
            }
        }
        return false
    }

    private fun enterPalmCoverAod() {
        aodEnteredAtUptimeMs = SystemClock.uptimeMillis()
        unregisterProximity()
        viewModel.enterAodMode()
        runCatching {
            // Keep AMM Maps itself awake as dim pure-black OLED AOD instead of falling back to watch face
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = window.attributes
            lp.screenBrightness = 0.08f
            window.attributes = lp
        }
    }

    private fun exitPalmCoverAod() {
        restoreNormalScreenBrightness()
        viewModel.exitAodMode()
    }

    private fun restoreNormalScreenBrightness() {
        runCatching {
            val lp = window.attributes
            if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }
        }
    }

    private fun registerProximityForMapPalmCover() {
        if (proximityRegistered) return
        val sensor = proximitySensor ?: return
        runCatching {
            sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            proximityRegistered = true
        }
    }

    private fun unregisterProximity() {
        if (!proximityRegistered) return
        runCatching { sensorManager?.unregisterListener(this) }
        proximityRegistered = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_PROXIMITY && event.values.isNotEmpty()) {
            val sensor = proximitySensor ?: return
            val dist = event.values[0]
            val covered = dist < sensor.maximumRange && dist <= 1.0f
            if (covered && viewModel.uiState.value.screen == WearScreen.MAP_VIEWER && !viewModel.uiState.value.isAmbientAod) {
                enterPalmCoverAod()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onResume() {
        super.onResume()
        runCatching {
            val granted = hasLocationPermission()
            viewModel.onLocationPermissionResult(granted)
            viewModel.onResumeWatch()
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterProximity()
        runCatching {
            viewModel.onPauseWatch()
        }
    }

    private fun hasLocationPermission(): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    private fun requestLocationPermission() {
        runCatching {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }
}

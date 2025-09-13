package com.nexusapps.guardiantorch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telephony.SmsManager
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.*

class MainActivity : AppCompatActivity(), SensorEventListener {
    
    // UI Components
    private lateinit var torchButton: FloatingActionButton
    private lateinit var statusText: android.widget.TextView
    private lateinit var brightnessSeekBar: SeekBar
    private lateinit var brightnessValue: android.widget.TextView
    private lateinit var brightnessCard: android.view.View
    private lateinit var modeCard: android.view.View
    private lateinit var effectsCard: android.view.View
    private lateinit var batteryCard: android.view.View
    private lateinit var batteryText: android.widget.TextView
    private lateinit var batteryDrainText: android.widget.TextView
    private lateinit var settingsButton: FloatingActionButton
    private lateinit var normalModeButton: MaterialButton
    private lateinit var sosModeButton: MaterialButton
    private lateinit var strobeButton: MaterialButton
    private lateinit var partyButton: MaterialButton
    private lateinit var candleButton: MaterialButton
    
    // Premium UI Effects
    private lateinit var glowRing: android.view.View
    private lateinit var innerHighlight: android.view.View
    private lateinit var torchControlCard: android.view.View
    
    // Camera and Flashlight
    private lateinit var cameraManager: CameraManager
    private var cameraId: String? = null
    private var isTorchOn = false
    private var maxTorchStrength = 1 // Default to 1 (on/off)
    private var currentBrightness = 100
    
    // Sensors
    private lateinit var sensorManager: SensorManager
    private var lightSensor: Sensor? = null
    private var accelerometer: Sensor? = null
    
    // Gesture Detection
    private var lastShakeTime = 0L
    private var shakeCount = 0
    private var lastToggleTime = 0L
    private var shakeHandler: Handler? = null
    private var shakeRunnable: Runnable? = null
    
    // User customizable settings
    private var shakeThreshold = 15f
    private var requiredShakes = 4
    private var shakeCooldown = 1000L // 1 second cooldown
    
    // Location Services
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var currentLocation: Location? = null
    
    
    // Power Management
    private lateinit var powerManager: PowerManager
    private var wakeLock: PowerManager.WakeLock? = null
    
    // Battery Monitoring
    private var batteryLevel = 100
    private var estimatedDrainRate = 0.0
    
    // Torch Modes
    private enum class TorchMode { NORMAL, SOS, STROBE, PARTY, CANDLE }
    private var currentMode = TorchMode.NORMAL
    
    // Effects
    private var strobeHandler: Handler? = null
    private var strobeRunnable: Runnable? = null
    private var partyHandler: Handler? = null
    private var partyRunnable: Runnable? = null
    private var candleHandler: Handler? = null
    private var candleRunnable: Runnable? = null
    
    // Auto-shutdown
    private var autoShutdownHandler: Handler? = null
    private var autoShutdownRunnable: Runnable? = null
    private var autoShutdownMinutes = 30 // Default 30 minutes
    
    companion object {
        private const val TAG = "GuardianTorch"
        private const val SOS_MESSAGE = "SOS! I need help! My location: "
        
        // Default shake settings (can be customized by user)
        private const val DEFAULT_SHAKE_THRESHOLD = 27f
        private const val DEFAULT_REQUIRED_SHAKES = 4
        private const val DEFAULT_SHAKE_COOLDOWN = 1000L
    }
    
    // New Permission Launchers
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            initializeCamera()
        } else {
            showPermissionDeniedDialog("Camera permission is required for flashlight functionality")
        }
    }
    
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            // Location permissions granted
        } else {
            showPermissionDeniedDialog("Location permission is required for SOS emergency features")
        }
    }
    
    private val smsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            // SMS permission granted
        } else {
            showPermissionDeniedDialog("SMS permission is required for emergency alerts")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        try {
            // Log device information for debugging
            Log.d(TAG, "=== DEVICE INFO ===")
            Log.d(TAG, "Manufacturer: ${Build.MANUFACTURER}")
            Log.d(TAG, "Model: ${Build.MODEL}")
            Log.d(TAG, "Android Version: ${Build.VERSION.RELEASE}")
            Log.d(TAG, "API Level: ${Build.VERSION.SDK_INT}")
            Log.d(TAG, "Hardware: ${Build.HARDWARE}")
            Log.d(TAG, "==================")
            
            enableEdgeToEdge()
            setContentView(R.layout.activity_main)
            
            // Keep screen on
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            
            initializeViews()
            initializeServices()
            loadShakeSettings() // Load user shake settings
            setupListeners()
            requestPermissions()
            setupSensors()
            // Voice recognition setup removed
            updateBatteryInfo()
        } catch (e: RuntimeException) {
            Log.e(TAG, "Runtime error in onCreate", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error in onCreate", e)
        }
        
        // Start background service for shake detection (optional)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 15+ has stricter foreground service requirements
                Log.d(TAG, "Skipping background service on Android 15+ due to permission restrictions")
            } else {
                TorchBackgroundService.startService(this)
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error starting background service", e)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Illegal state starting background service", e)
        }
        
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }
    
    private fun initializeViews() {
        torchButton = findViewById(R.id.torchButton)
        statusText = findViewById(R.id.statusText)
        brightnessSeekBar = findViewById(R.id.brightnessSeekBar)
        brightnessValue = findViewById(R.id.brightnessValue)
        brightnessCard = findViewById(R.id.brightnessCard)
        modeCard = findViewById(R.id.modeCard)
        effectsCard = findViewById(R.id.effectsCard)
        batteryCard = findViewById(R.id.batteryCard)
        batteryText = findViewById(R.id.batteryText)
        batteryDrainText = findViewById(R.id.batteryDrainText)
        settingsButton = findViewById(R.id.settingsButton)
        normalModeButton = findViewById(R.id.normalModeButton)
        sosModeButton = findViewById(R.id.sosModeButton)
        strobeButton = findViewById(R.id.strobeButton)
        partyButton = findViewById(R.id.partyButton)
        candleButton = findViewById(R.id.candleButton)
        
        // Premium UI Effects
        glowRing = findViewById(R.id.glowRing)
        innerHighlight = findViewById(R.id.innerHighlight)
        torchControlCard = findViewById(R.id.torchControlCard)
    }
    
    private fun initializeServices() {
        try {
            cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
            powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            
            // Initialize camera ID with better error handling
            initializeCamera()
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error initializing services", e)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Runtime error initializing services", e)
        }
    }
    
    private fun initializeCamera() {
        try {
            Log.d(TAG, "Initializing camera on device: ${Build.MANUFACTURER} ${Build.MODEL} API ${Build.VERSION.SDK_INT}")
            
            if (cameraManager.cameraIdList.isEmpty()) {
                Log.e(TAG, "No cameras available")
                return
            }
            
            Log.d(TAG, "Available cameras: ${cameraManager.cameraIdList.joinToString()}")
            
            // Try to find camera with flash, with better error handling for Samsung devices
            for (id in cameraManager.cameraIdList) {
                try {
                    val characteristics = cameraManager.getCameraCharacteristics(id)
                    val flashAvailable = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
                    val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
                    
                    Log.d(TAG, "Camera $id: flash=$flashAvailable, facing=$lensFacing")
                    
                    if (flashAvailable == true) {
                        cameraId = id
                        Log.d(TAG, "Camera with flash found: $id")
                        
                        // Check for native brightness support (Android 13+)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            try {
                                maxTorchStrength = characteristics.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                                Log.d(TAG, "Max torch strength: $maxTorchStrength")
                            } catch (e: CameraAccessException) {
                                Log.e(TAG, "Could not get torch strength level", e)
                                maxTorchStrength = 1
                            }
                        }
                        break
                    }
                } catch (e: CameraAccessException) {
                    Log.w(TAG, "Error checking camera $id", e)
                    continue
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Runtime error checking camera $id", e)
                    continue
                } catch (e: SecurityException) {
                    Log.w(TAG, "Security error checking camera $id", e)
                    continue
                }
            }
            
            // Samsung-specific fallback: try to use back camera even if flash detection fails
            if (cameraId == null && Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                Log.d(TAG, "Samsung device detected, trying fallback camera selection")
                for (id in cameraManager.cameraIdList) {
                    try {
                        val characteristics = cameraManager.getCameraCharacteristics(id)
                        val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
                        
                        // Use back camera as fallback
                        if (lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                            cameraId = id
                            Log.d(TAG, "Using Samsung back camera as fallback: $id")
                            break
                        }
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Runtime error checking Samsung camera $id", e)
                        continue
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Security error checking Samsung camera $id", e)
                        continue
                    }
                }
            }
            
            if (cameraId == null) {
                Log.e(TAG, "No camera with flash found")
                // Try to use the first available camera as fallback
                if (cameraManager.cameraIdList.isNotEmpty()) {
                    cameraId = cameraManager.cameraIdList[0]
                    Log.w(TAG, "Using fallback camera: $cameraId")
                }
            } else {
                // Test camera access to ensure it works
                try {
                    val testCharacteristics = cameraManager.getCameraCharacteristics(cameraId!!)
                    Log.d(TAG, "Camera $cameraId is accessible and ready")
                } catch (e: Exception) {
                    Log.e(TAG, "Camera $cameraId is not accessible", e)
                    cameraId = null
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error initializing camera", e)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Runtime error initializing camera", e)
        }
    }
    
    private fun setupListeners() {
        torchButton.setOnClickListener { toggleTorch() }
        settingsButton.setOnClickListener { showSettingsDialog() }
        
        // Set initial brightness and max value based on device capabilities
        brightnessSeekBar.max = 100 // Always use 0-100% for UI
        brightnessSeekBar.progress = currentBrightness
        brightnessValue.text = "$currentBrightness%"
        
        brightnessSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                brightnessValue.text = "$progress%"
                if (fromUser && isTorchOn) {
                    setTorchBrightness(progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        
        normalModeButton.setOnClickListener { setMode(TorchMode.NORMAL) }
        sosModeButton.setOnClickListener { setMode(TorchMode.SOS) }
        strobeButton.setOnClickListener { setMode(TorchMode.STROBE) }
        partyButton.setOnClickListener { setMode(TorchMode.PARTY) }
        candleButton.setOnClickListener { setMode(TorchMode.CANDLE) }
    }
    
    private fun requestPermissions() {
        // Request camera permission first (most important)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showCameraPermissionExplanation()
            return
        }
        
        // Request location permissions
        val locationPermissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        val locationPermissionsToRequest = locationPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (locationPermissionsToRequest.isNotEmpty()) {
            locationPermissionLauncher.launch(locationPermissionsToRequest.toTypedArray())
        }
        
        // Request SMS permission
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
        }
        
        // Other permissions are automatically granted or not critical
        initializeCamera()
    }
    
    private fun showCameraPermissionExplanation() {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Camera Permission Required")
            .setMessage("Guardian Torch needs camera permission to control the flashlight.\n\n" +
                    "🔦 We ONLY use camera access for flashlight control\n" +
                    "📷 We do NOT take photos or record videos\n" +
                    "🔒 We do NOT access your camera feed\n" +
                    "⚡ We only toggle the LED flash on/off\n\n" +
                    "This permission is required by Android to control the flashlight hardware.")
            .setPositiveButton("I Understand - Grant Permission") { _, _ ->
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
            .setNegativeButton("Cancel") { _, _ ->
                showPermissionDeniedDialog("Camera permission is required for flashlight functionality")
            }
            .setCancelable(false)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun showPermissionDeniedDialog(message: String) {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Permission Required")
            .setMessage(message)
            .setPositiveButton("Settings") { _, _ ->
                // Open app settings
                val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.fromParts("package", packageName, null)
                }
                startActivity(intent)
            }
            .setNegativeButton("Cancel", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun setupSensors() {
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        
        lightSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }
    
    
    private fun toggleTorch() {
        try {
            // Check camera permission before toggling
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions()
                return
            }
            
            // Check if camera is available
            if (cameraId == null) {
                return
            }
            
            if (isTorchOn) {
                turnOffTorch()
            } else {
                turnOnTorch()
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error toggling torch", e)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Runtime error toggling torch", e)
        }
    }
    
    private fun turnOnTorch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        
        if (cameraId == null) {
            // Try to reinitialize camera
            initializeCamera()
            return
        }
        
        try {
            val id = cameraId ?: run {
                Log.e(TAG, "Camera ID is null, cannot turn on torch")
                return
            }
            Log.d(TAG, "Turning on torch with camera: $id")
            
            // Check if camera is still available
            if (!cameraManager.cameraIdList.contains(id)) {
                Log.e(TAG, "Camera $id no longer available")
                // Try to reinitialize camera
                initializeCamera()
                return
            }
            
            // Stop any existing pulsing first
            stopBrightnessPulsing()
            
            cameraManager.setTorchMode(id, true)
            isTorchOn = true
            
            // Only apply brightness pulsing for very low brightness
            if (currentBrightness < 30) {
                applyBrightnessToTorch()
            }
            
            updateUI()
            startAutoShutdown()
            acquireWakeLock()
            updateWidgets()
            
            Log.d(TAG, "Torch turned on successfully")
        } catch (e: CameraAccessException) {
            Log.e(TAG, "CameraAccessException turning on torch", e)
            when (e.reason) {
                CameraAccessException.CAMERA_DISABLED -> {
                    Log.e(TAG, "Camera is disabled on this device")
                }
                CameraAccessException.CAMERA_DISCONNECTED -> {
                    Log.e(TAG, "Camera disconnected")
                    // Try to reinitialize camera
                    initializeCamera()
                }
                CameraAccessException.CAMERA_ERROR -> {
                    Log.e(TAG, "Camera error occurred")
                }
                CameraAccessException.CAMERA_IN_USE -> {
                    Log.e(TAG, "Camera is in use by another app")
                }
                CameraAccessException.MAX_CAMERAS_IN_USE -> {
                    Log.e(TAG, "Maximum cameras in use")
                }
                else -> {
                    Log.e(TAG, "Camera error: ${e.message}")
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error turning on torch", e)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Runtime error turning on torch", e)
        }
    }
    
    private fun turnOffTorch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        
        try {
            // Stop pulsing first
            stopBrightnessPulsing()
            
            cameraId?.let { id ->
                cameraManager.setTorchMode(id, false)
                isTorchOn = false
                stopAllEffects()
                updateUI()
                cancelAutoShutdown()
                releaseWakeLock()
                updateWidgets()
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error turning off torch", e)
        }
    }
    
    private fun setTorchBrightness(brightness: Int) {
        currentBrightness = brightness
        Log.d(TAG, "Setting torch brightness to: $brightness%")
        
        if (isTorchOn) {
            // Stop any existing pulsing first
            stopBrightnessPulsing()
            
            // Use native API if available (Android 13+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxTorchStrength > 1) {
                try {
                    val id = cameraId ?: run {
                        Log.e(TAG, "Camera ID is null, cannot set torch brightness")
                        return
                    }
                    
                    // Convert percentage to strength level (1 to maxTorchStrength)
                    val strengthLevel = ((brightness / 100f) * maxTorchStrength).toInt().coerceIn(1, maxTorchStrength)
                    
                    // Use reflection to call setTorchStrengthLevel if available
                    try {
                        val method = cameraManager.javaClass.getMethod("setTorchStrengthLevel", String::class.java, Int::class.java)
                        method.invoke(cameraManager, id, strengthLevel)
                        Log.d(TAG, "Set torch strength to $strengthLevel (brightness: $brightness%)")
                    } catch (e: Exception) {
                        Log.d(TAG, "setTorchStrengthLevel not available, using PWM fallback")
                        // Fallback to PWM method
                        if (brightness < 30) {
                            applyBrightnessToTorch()
                        } else {
                            cameraManager.setTorchMode(id, true)
                        }
                    }
                } catch (e: CameraAccessException) {
                    Log.e(TAG, "Error setting torch strength", e)
                    // Fallback to on/off if strength fails
                    turnOnTorch()
                }
            } else {
                // Fallback to PWM method for older devices or devices without variable brightness
                if (brightness < 30) {
                    applyBrightnessToTorch()
                } else {
                    // For normal brightness, just ensure torch is on
                    try {
                        cameraId?.let { id ->
                            cameraManager.setTorchMode(id, true)
                        }
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "Error setting torch brightness", e)
                    }
                }
            }
        }
    }
    
    private fun applyBrightnessToTorch() {
        if (!isTorchOn) return
        
        // Only use pulsing for very low brightness levels (below 30%)
        if (currentBrightness < 30) {
            startBrightnessPulsing()
        } else {
            stopBrightnessPulsing()
            // For higher brightness, keep torch on normally
            try {
                cameraId?.let { id ->
                    cameraManager.setTorchMode(id, true)
                }
            } catch (e: CameraAccessException) {
                Log.e(TAG, "Error applying brightness", e)
            }
        }
    }
    
    private var brightnessHandler: Handler? = null
    private var brightnessRunnable: Runnable? = null
    private var isPulsing = false
    
    private fun startBrightnessPulsing() {
        stopBrightnessPulsing()
        isPulsing = true
        
        brightnessHandler = Handler(Looper.getMainLooper())
        brightnessRunnable = object : Runnable {
            override fun run() {
                if (!isPulsing || !isTorchOn) return
                
                try {
                    cameraId?.let { id ->
                        // Calculate pulse timing based on brightness level
                        val onTime = (currentBrightness * 3).toLong() // 0-300ms
                        val offTime = (300 - currentBrightness).toLong() // 300-0ms
                        
                        // Turn torch on
                        cameraManager.setTorchMode(id, true)
                        
                        // Schedule turn off
                        brightnessHandler?.postDelayed({
                            if (isPulsing && isTorchOn) {
                                try {
                                    cameraManager.setTorchMode(id, false)
                                } catch (e: CameraAccessException) {
                                    Log.e(TAG, "Error in brightness pulsing", e)
                                }
                            }
                        }, onTime)
                        
                        // Schedule next pulse
                        brightnessHandler?.postDelayed(this, onTime + offTime)
                    }
                } catch (e: CameraAccessException) {
                    Log.e(TAG, "Error in brightness pulsing", e)
                }
            }
        }
        
        brightnessRunnable?.run()
    }
    
    private fun stopBrightnessPulsing() {
        isPulsing = false
        brightnessRunnable?.let { brightnessHandler?.removeCallbacks(it) }
        brightnessHandler = null
        brightnessRunnable = null
    }
    
    private fun setMode(mode: TorchMode) {
        currentMode = mode
        stopAllEffects()
        
        when (mode) {
            TorchMode.NORMAL -> {
                if (isTorchOn) turnOffTorch()
            }
            TorchMode.SOS -> {
                if (!isTorchOn) turnOnTorch()
                startSOSMode()
            }
            TorchMode.STROBE -> {
                if (!isTorchOn) turnOnTorch()
                startStrobeEffect()
            }
            TorchMode.PARTY -> {
                if (!isTorchOn) turnOnTorch()
                startPartyEffect()
            }
            TorchMode.CANDLE -> {
                if (!isTorchOn) turnOnTorch()
                startCandleEffect()
            }
        }
        
        updateModeButtons()
    }
    
    private fun startSOSMode() {
        // SOS pattern: ... --- ... (3 short, 3 long, 3 short)
        strobeHandler = Handler(Looper.getMainLooper())
        var step = 0
        val sosPattern = listOf(200, 200, 200, 600, 600, 600, 200, 200, 200, 1000) // ms
        
        strobeRunnable = object : Runnable {
            override fun run() {
                if (isTorchOn && currentMode == TorchMode.SOS) {
                    val isOn = step % 2 == 0
                    try {
                        cameraId?.let { id ->
                            cameraManager.setTorchMode(id, isOn)
                        }
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "Error in SOS mode", e)
                    }
                    
                    val delay = sosPattern[step].toLong() // Get delay for current step
                    step++
                    if (step >= sosPattern.size) step = 0
                    
                    strobeHandler?.postDelayed(this, delay)
                }
            }
        }
        strobeRunnable?.let { strobeHandler?.post(it) }
        
        // Send location after 5 seconds
        Handler(Looper.getMainLooper()).postDelayed({
            sendSOSLocation()
        }, 5000)
    }
    
    private fun startStrobeEffect() {
        strobeHandler = Handler(Looper.getMainLooper())
        strobeRunnable = object : Runnable {
            override fun run() {
                if (isTorchOn && currentMode == TorchMode.STROBE) {
                    try {
                        cameraId?.let { id ->
                            cameraManager.setTorchMode(id, !isTorchOn)
                            cameraManager.setTorchMode(id, isTorchOn)
                        }
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "Error in strobe effect", e)
                    }
                    strobeHandler?.postDelayed(this, 100) // 10Hz strobe
                }
            }
        }
        strobeRunnable?.let { strobeHandler?.post(it) }
    }
    
    private fun startPartyEffect() {
        partyHandler = Handler(Looper.getMainLooper())
        partyRunnable = object : Runnable {
            override fun run() {
                if (isTorchOn && currentMode == TorchMode.PARTY) {
                    try {
                        cameraId?.let { id ->
                            cameraManager.setTorchMode(id, false)
                            cameraManager.setTorchMode(id, true)
                        }
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "Error in party effect", e)
                    }
                    partyHandler?.postDelayed(this, (50..200).random().toLong()) // Random interval
                }
            }
        }
        partyRunnable?.let { partyHandler?.post(it) }
    }
    
    private fun startCandleEffect() {
        candleHandler = Handler(Looper.getMainLooper())
        candleRunnable = object : Runnable {
            override fun run() {
                if (isTorchOn && currentMode == TorchMode.CANDLE) {
                    try {
                        cameraId?.let { id ->
                            cameraManager.setTorchMode(id, false)
                            cameraManager.setTorchMode(id, true)
                        }
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "Error in candle effect", e)
                    }
                    candleHandler?.postDelayed(this, (100..500).random().toLong()) // Flickering effect
                }
            }
        }
        candleRunnable?.let { candleHandler?.post(it) }
    }
    
    private fun stopAllEffects() {
        strobeRunnable?.let { strobeHandler?.removeCallbacks(it) }
        partyRunnable?.let { partyHandler?.removeCallbacks(it) }
        candleRunnable?.let { candleHandler?.removeCallbacks(it) }
        stopBrightnessPulsing()
    }
    
    private fun sendSOSLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                location?.let {
                    currentLocation = it
                    val message = SOS_MESSAGE + "${it.latitude}, ${it.longitude}"
                    sendSMS(message)
                }
            }
        } else {
            // Fallback if location permission not granted
            val message = SOS_MESSAGE + "Location unavailable - check app permissions"
            sendSMS(message)
        }
    }
    
    private fun sendSMS(message: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            try {
                val smsManager = SmsManager.getDefault()
                val prefs = getSharedPreferences("emergency_contacts", Context.MODE_PRIVATE)
                val contacts = prefs.getStringSet("contacts", emptySet()) ?: emptySet()
                
                if (contacts.isNotEmpty()) {
                    // Send SMS to all emergency contacts
                    contacts.forEach { phoneNumber ->
                        try {
                            smsManager.sendTextMessage(phoneNumber, null, message, null, null)
                            Log.d(TAG, "SOS SMS sent to: $phoneNumber")
                        } catch (e: SecurityException) {
                            Log.e(TAG, "Security error sending SMS to $phoneNumber", e)
                        } catch (e: RuntimeException) {
                            Log.e(TAG, "Runtime error sending SMS to $phoneNumber", e)
                        }
                    }
                    Toast.makeText(this, "SOS alert sent to ${contacts.size} emergency contact(s)", Toast.LENGTH_LONG).show()
                } else {
                    // No emergency contacts configured
                    Toast.makeText(this, "SOS Location: $message\n\nNo emergency contacts configured. Add contacts in Settings.", Toast.LENGTH_LONG).show()
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Security error sending SMS", e)
                Toast.makeText(this, "SMS permission denied", Toast.LENGTH_SHORT).show()
            } catch (e: RuntimeException) {
                Log.e(TAG, "Runtime error sending SMS", e)
                Toast.makeText(this, "Error sending SOS alert", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "SMS permission required for SOS alerts", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun startAutoShutdown() {
        cancelAutoShutdown()
        autoShutdownHandler = Handler(Looper.getMainLooper())
        autoShutdownRunnable = Runnable {
            if (isTorchOn) {
                turnOffTorch()
                Toast.makeText(this, "Torch auto-shutdown to save battery", Toast.LENGTH_SHORT).show()
            }
        }
        autoShutdownRunnable?.let { autoShutdownHandler?.postDelayed(it, autoShutdownMinutes * 60 * 1000L) }
    }
    
    private fun cancelAutoShutdown() {
        autoShutdownRunnable?.let { autoShutdownHandler?.removeCallbacks(it) }
    }
    
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            wakeLock = powerManager.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "GuardianTorch::TorchWakeLock")
            wakeLock?.acquire(10*60*1000L /*10 minutes*/)
        }
    }
    
    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
    }
    
    private fun updateUI() {
        if (isTorchOn) {
            torchButton.setImageResource(R.drawable.ic_flashlight_on)
            statusText.text = "ACTIVE"
            brightnessCard.visibility = View.VISIBLE
            modeCard.visibility = View.VISIBLE
            effectsCard.visibility = View.VISIBLE
            batteryCard.visibility = View.VISIBLE
            
            // Premium visual effects for active state
            showPremiumEffects()
        } else {
            torchButton.setImageResource(R.drawable.ic_flashlight_off)
            statusText.text = "READY"
            brightnessCard.visibility = View.GONE
            modeCard.visibility = View.GONE
            effectsCard.visibility = View.GONE
            batteryCard.visibility = View.GONE
            
            // Hide premium effects for inactive state
            hidePremiumEffects()
        }
    }
    
    private fun showPremiumEffects() {
        // Show glow ring with animation
        glowRing.visibility = View.VISIBLE
        glowRing.alpha = 0f
        glowRing.animate()
            .alpha(1f)
            .setDuration(300)
            .start()
        
        // Show inner highlight with animation
        innerHighlight.visibility = View.VISIBLE
        innerHighlight.alpha = 0f
        innerHighlight.animate()
            .alpha(0.8f)
            .setDuration(400)
            .start()
        
        // Add pulsing animation to the glow ring
        val pulseAnimation = android.animation.ObjectAnimator.ofFloat(glowRing, "scaleX", 1f, 1.1f, 1f)
        pulseAnimation.duration = 2000
        pulseAnimation.repeatCount = android.animation.ObjectAnimator.INFINITE
        pulseAnimation.start()
        
        val pulseAnimationY = android.animation.ObjectAnimator.ofFloat(glowRing, "scaleY", 1f, 1.1f, 1f)
        pulseAnimationY.duration = 2000
        pulseAnimationY.repeatCount = android.animation.ObjectAnimator.INFINITE
        pulseAnimationY.start()
    }
    
    private fun hidePremiumEffects() {
        // Hide effects with animation
        glowRing.animate()
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                glowRing.visibility = View.GONE
            }
            .start()
        
        innerHighlight.animate()
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                innerHighlight.visibility = View.GONE
            }
            .start()
    }
    
    private fun updateModeButtons() {
        normalModeButton.isSelected = currentMode == TorchMode.NORMAL
        sosModeButton.isSelected = currentMode == TorchMode.SOS
        strobeButton.isSelected = currentMode == TorchMode.STROBE
        partyButton.isSelected = currentMode == TorchMode.PARTY
        candleButton.isSelected = currentMode == TorchMode.CANDLE
    }
    
    private fun updateBatteryInfo() {
        val batteryIntent = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        batteryIntent?.let {
            val level = it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
            batteryLevel = (level * 100 / scale.toFloat()).toInt()
            
            batteryText.text = "Battery: $batteryLevel%"
            
            if (isTorchOn) {
                estimatedDrainRate = 15.0 // 15% per hour when torch is on
                val remainingHours = batteryLevel / estimatedDrainRate
                batteryDrainText.text = "~${remainingHours.toInt()}h remaining"
            } else {
                batteryDrainText.text = "Tap torch to see drain rate"
            }
        }
    }
    
    private fun updateWidgets() {
        val intent = Intent(this, TorchWidgetProvider::class.java).apply {
            action = TorchWidgetProvider.ACTION_UPDATE_WIDGET
        }
        sendBroadcast(intent)
    }
    
    private fun setupDialogTextColors(dialog: AlertDialog) {
        dialog.setOnShowListener {
            // Set text colors for better visibility on white dialogs
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
    }
    
    private fun loadShakeSettings() {
        val prefs = getSharedPreferences("shake_settings", Context.MODE_PRIVATE)
        shakeThreshold = prefs.getFloat("shake_threshold", DEFAULT_SHAKE_THRESHOLD)
        requiredShakes = prefs.getInt("required_shakes", DEFAULT_REQUIRED_SHAKES)
        shakeCooldown = prefs.getLong("shake_cooldown", DEFAULT_SHAKE_COOLDOWN)
        Log.d(TAG, "Loaded shake settings: threshold=$shakeThreshold, shakes=$requiredShakes, cooldown=${shakeCooldown}ms")
    }
    
    private fun saveShakeSettings() {
        val prefs = getSharedPreferences("shake_settings", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putFloat("shake_threshold", shakeThreshold)
            putInt("required_shakes", requiredShakes)
            putLong("shake_cooldown", shakeCooldown)
            apply()
        }
        Log.d(TAG, "Saved shake settings: threshold=$shakeThreshold, shakes=$requiredShakes, cooldown=${shakeCooldown}ms")
    }
    
    private fun showShakeFeedback() {
        // Flash the torch button briefly to show shake detection
        shakeHandler = Handler(Looper.getMainLooper())
        shakeRunnable = Runnable {
            // Brief visual feedback - could be enhanced with animation
            statusText.text = "SHAKE DETECTED!"
            statusText.setTextColor(getColor(R.color.accent_primary))
            
            // Reset after 1 second
            shakeHandler?.postDelayed({
                statusText.text = if (isTorchOn) "ACTIVE" else "READY"
                statusText.setTextColor(getColor(R.color.accent_primary))
            }, 1000)
        }
        shakeRunnable?.let { shakeHandler?.post(it) }
    }
    
    private fun showScreenFlash() {
        // Brief screen flash for better visual feedback
        val rootView = findViewById<View>(R.id.main)
        rootView.setBackgroundColor(getColor(R.color.accent_primary))
        
        Handler(Looper.getMainLooper()).postDelayed({
            rootView.setBackgroundColor(getColor(R.color.background_primary))
        }, 100)
    }
    
    private fun showShakeSnackbar(message: String) {
        // Show snackbar instead of toast for better UX
        val snackbar = com.google.android.material.snackbar.Snackbar.make(
            findViewById(R.id.main),
            message,
            com.google.android.material.snackbar.Snackbar.LENGTH_SHORT
        )
        snackbar.setBackgroundTint(getColor(R.color.surface_elevated))
        snackbar.setTextColor(getColor(R.color.text_primary))
        snackbar.show()
    }
    
    private fun showShakeProgress(current: Int, total: Int) {
        // Show progress with better visual feedback
        statusText.text = "Shake $current/$total"
        statusText.setTextColor(getColor(R.color.warning))
        
        // Reset after 1 second
        Handler(Looper.getMainLooper()).postDelayed({
            statusText.text = if (isTorchOn) "ACTIVE" else "READY"
            statusText.setTextColor(getColor(R.color.accent_primary))
        }, 1000)
    }
    
    private fun showSettingsDialog() {
        val prefs = getSharedPreferences("emergency_contacts", Context.MODE_PRIVATE)
        val contacts = prefs.getStringSet("contacts", emptySet()) ?: emptySet()
        val contactCount = contacts.size
        
        val options = arrayOf(
            "🔧 ${getString(R.string.shake_settings)}",
            "⏰ ${getString(R.string.auto_shutdown)}: ${autoShutdownMinutes}min", 
            "🔄 ${getString(R.string.background_service)}", 
            "🚨 ${getString(R.string.emergency_contacts)}${if (contactCount > 0) " ($contactCount)" else ""}", 
            "ℹ️ ${getString(R.string.about)}"
        )
        
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("⚙️ SETTINGS")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showShakeSettingsDialog()
                    1 -> showAutoShutdownDialog()
                    2 -> showBackgroundServiceDialog()
                    3 -> showEmergencyContactsDialog()
                    4 -> showAboutDialog()
                }
            }
            .create()
        
        dialog.setOnShowListener {
            // Apply premium styling with glowing effects
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            
            // Style the title with glowing effect
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.apply {
                setTextColor(getColor(R.color.glow_blue_light))
                setShadowLayer(8f, 0f, 0f, getColor(R.color.glow_blue))
                textSize = 18f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            
            // Style the list items
            val listView = dialog.findViewById<android.widget.ListView>(android.R.id.list)
            listView?.divider = null
            listView?.dividerHeight = 0
            
            // Ensure all text in list items is white
            for (i in 0 until (listView?.adapter?.count ?: 0)) {
                val itemView = listView?.getChildAt(i)
                itemView?.findViewById<android.widget.TextView>(android.R.id.text1)?.setTextColor(getColor(R.color.text_primary))
            }
        }
        
        dialog.show()
    }
    
    private fun showShakeSettingsDialog() {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle(getString(R.string.shake_settings_title))
            .setMessage("Current Settings:\n• Sensitivity: ${shakeThreshold}f (lower = more sensitive)\n• Torch ON: 4 shakes required\n• Torch OFF: 2 shakes required\n• Cooldown: ${shakeCooldown}ms\n\nNote: Different shake counts for turning torch on vs off for better control.")
            .setPositiveButton(getString(R.string.adjust_sensitivity)) { _, _ ->
                showSensitivityDialog()
            }
            .setNeutralButton(getString(R.string.adjust_cooldown)) { _, _ ->
                showCooldownDialog()
            }
            .setNegativeButton(getString(R.string.ok), null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun showSensitivityDialog() {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.sensitivity_hint, shakeThreshold.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(shakeThreshold.toString())
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundColor(getColor(R.color.surface_secondary))
        }
        
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle(getString(R.string.sensitivity_title))
            .setMessage(getString(R.string.sensitivity_message))
            .setView(input)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val newThreshold = input.text.toString().toFloatOrNull()
                if (newThreshold != null && newThreshold in 10f..25f) {
                    shakeThreshold = newThreshold
                    saveShakeSettings()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    
    private fun showCooldownDialog() {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.cooldown_hint, shakeCooldown)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(shakeCooldown.toString())
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundColor(getColor(R.color.surface_secondary))
        }
        
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle(getString(R.string.cooldown_title))
            .setMessage(getString(R.string.cooldown_message))
            .setView(input)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val newCooldown = input.text.toString().toLongOrNull()
                if (newCooldown != null && newCooldown in 500L..5000L) {
                    shakeCooldown = newCooldown
                    saveShakeSettings()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun resetShakeSettings() {
        shakeThreshold = DEFAULT_SHAKE_THRESHOLD
        requiredShakes = DEFAULT_REQUIRED_SHAKES
        shakeCooldown = DEFAULT_SHAKE_COOLDOWN
        saveShakeSettings()
        Toast.makeText(this, "Shake settings reset: 4 shakes for ON, 2 shakes for OFF", Toast.LENGTH_SHORT).show()
    }
    
    private fun showAutoShutdownDialog() {
        val times = arrayOf("5 minutes", "15 minutes", "30 minutes", "1 hour", "2 hours", "Never")
        val values = arrayOf(5, 15, 30, 60, 120, 0)
        
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Auto-shutdown Timer")
            .setSingleChoiceItems(times, values.indexOf(autoShutdownMinutes)) { dialog, which ->
                autoShutdownMinutes = values[which]
                dialog.dismiss()
            }
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun showBackgroundServiceDialog() {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Background Service")
            .setMessage("Background shake detection is currently ACTIVE.\n\n" +
                    "✅ Shake detection works when app is closed\n" +
                    "✅ Persistent notification shows service status\n" +
                    "✅ Battery optimized for minimal drain\n\n" +
                    "To stop the background service:\n" +
                    "• Swipe down the notification\n" +
                    "• Tap 'Stop' button\n" +
                    "• Or use this dialog")
            .setPositiveButton("OK", null)
            .setNegativeButton("Stop Service") { _, _ ->
                TorchBackgroundService.stopService(this)
            }
            .setNeutralButton("View Notification", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun showEmergencyContactsDialog() {
        val options = arrayOf("➕ Add Emergency Contact", "👥 View Contacts", "🚨 Test SOS Alert")
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("🚨 EMERGENCY CONTACTS")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddContactDialog()
                    1 -> showContactsListDialog()
                    2 -> testSOSAlert()
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            
            // Style the title with glowing effect
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.apply {
                setTextColor(getColor(R.color.glow_blue_light))
                setShadowLayer(8f, 0f, 0f, getColor(R.color.glow_blue))
                textSize = 18f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            
            // Style the list items
            val listView = dialog.findViewById<android.widget.ListView>(android.R.id.list)
            listView?.divider = null
            listView?.dividerHeight = 0
            
            // Ensure all text in list items is white
            for (i in 0 until (listView?.adapter?.count ?: 0)) {
                val itemView = listView?.getChildAt(i)
                itemView?.findViewById<android.widget.TextView>(android.R.id.text1)?.setTextColor(getColor(R.color.text_primary))
            }
        }
        
        dialog.show()
    }
    
    private fun showAddContactDialog() {
        val input = android.widget.EditText(this).apply {
            hint = "Enter phone number (e.g., +1234567890)"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundColor(getColor(R.color.surface_secondary))
        }
        
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Add Emergency Contact")
            .setMessage("Enter the phone number for emergency alerts:")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val phoneNumber = input.text.toString().trim()
                if (phoneNumber.isNotEmpty()) {
                    addEmergencyContact(phoneNumber)
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun addEmergencyContact(phoneNumber: String) {
        val prefs = getSharedPreferences("emergency_contacts", Context.MODE_PRIVATE)
        val contacts = prefs.getStringSet("contacts", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
        contacts.add(phoneNumber)
        prefs.edit().putStringSet("contacts", contacts).apply()
        
        Toast.makeText(this, "Emergency contact added: $phoneNumber", Toast.LENGTH_SHORT).show()
    }
    
    private fun showContactsListDialog() {
        val prefs = getSharedPreferences("emergency_contacts", Context.MODE_PRIVATE)
        val contacts = prefs.getStringSet("contacts", emptySet()) ?: emptySet()
        
        if (contacts.isEmpty()) {
            val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
                .setTitle("Emergency Contacts")
                .setMessage("No emergency contacts added yet.\n\nAdd contacts to receive SOS alerts with your location.")
                .setPositiveButton("Add Contact") { _, _ -> showAddContactDialog() }
                .setNegativeButton("Cancel", null)
                .create()
            
            dialog.setOnShowListener {
                dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
                dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
                dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
            }
            
            dialog.show()
        } else {
            val contactList = contacts.joinToString("\n") { "• $it" }
            val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
                .setTitle("Emergency Contacts (${contacts.size})")
                .setMessage(contactList)
                .setPositiveButton("Add More") { _, _ -> showAddContactDialog() }
                .setNegativeButton("Remove All") { _, _ -> 
                    prefs.edit().remove("contacts").apply()
                }
                .setNeutralButton("OK", null)
                .create()
            
            dialog.setOnShowListener {
                dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
                dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
                dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
            }
            
            dialog.show()
        }
    }
    
    private fun testSOSAlert() {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Test SOS Alert")
            .setMessage("This will send a test SOS alert to all emergency contacts with your current location.\n\nContinue?")
            .setPositiveButton("Send Test") { _, _ ->
                sendSOSLocation()
            }
            .setNegativeButton("Cancel", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    private fun showAboutDialog() {
        val dialog = AlertDialog.Builder(this, R.style.PremiumDialogTheme)
            .setTitle("Guardian Torch")
            .setMessage("Version 1.0\n\nSmart torch app with:\n• Adaptive brightness\n• SOS mode with location\n• Gesture controls\n• Background shake detection\n• Battery optimization\n\n" +
                    "🔒 PRIVACY NOTICE:\n" +
                    "• Camera: Only for flashlight control\n" +
                    "• Location: Only for SOS emergency mode\n" +
                    "• SMS: Only for emergency alerts\n" +
                    "• No data collection or tracking")
            .setPositiveButton("OK", null)
            .create()
        
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.drawable.dialog_background)
            dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextColor(getColor(R.color.text_primary))
            dialog.findViewById<android.widget.TextView>(android.R.id.title)?.setTextColor(getColor(R.color.text_primary))
        }
        
        dialog.show()
    }
    
    // Sensor Event Listener
    override fun onSensorChanged(event: SensorEvent?) {
        event?.let {
            when (it.sensor.type) {
                Sensor.TYPE_LIGHT -> {
                    // Adaptive brightness based on ambient light
                    val lightLevel = it.values[0]
                    if (isTorchOn && currentMode == TorchMode.NORMAL) {
                        val brightness = when {
                            lightLevel < 10 -> 30  // Very dark - dim torch
                            lightLevel < 100 -> 60  // Dark - medium torch
                            else -> 100  // Bright - full torch
                        }
                        brightnessSeekBar.progress = brightness
                        setTorchBrightness(brightness)
                    }
                }
                
                Sensor.TYPE_ACCELEROMETER -> {
                    // Shake detection with improved algorithm
                    val x = it.values[0]
                    val y = it.values[1]
                    val z = it.values[2]
                    
                    // Calculate acceleration magnitude
                    val acceleration = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat()
                    
                    // Calculate acceleration change (more sensitive to sudden movements)
                    val currentTime = System.currentTimeMillis()
                    val timeDelta = currentTime - lastShakeTime
                    
                    if (timeDelta > 100) { // Minimum 100ms between readings
                        val accelerationChange = Math.abs(acceleration - 9.8f) // Compare to gravity
                        
                        if (accelerationChange > shakeThreshold) {
                            // Check cooldown period to prevent double triggers
                            if (currentTime - lastToggleTime < shakeCooldown) {
                                return@onSensorChanged
                            }
                            
                            if (currentTime - lastShakeTime < 2000) { // 2 seconds window
                                shakeCount++
                                
                                // Different shake requirements: 4 for ON, 2 for OFF
                                val requiredShakesForAction = if (isTorchOn) 2 else 4
                                
                                if (shakeCount >= requiredShakesForAction) {
                                    // Stop any brightness pulsing before toggling
                                    stopBrightnessPulsing()
                                    
                                    // Add haptic feedback
                                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                        vibrator.vibrate(android.os.VibrationEffect.createOneShot(100, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                                    } else {
                                        @Suppress("DEPRECATION")
                                        vibrator.vibrate(100)
                                    }
                                    
                                    toggleTorch()
                                    shakeCount = 0
                                    lastToggleTime = currentTime
                                    
                                    // Show visual feedback
                                    showShakeFeedback()
                                    
                                    // Show better feedback with screen flash
                                    showScreenFlash()
                                    
                                    // Silent operation for production
                                } else {
                                    // Silent progress tracking for production
                                    Log.d(TAG, "Shake progress: ${shakeCount}/$requiredShakesForAction")
                                }
                            } else {
                                shakeCount = 1
                            }
                            lastShakeTime = currentTime
                        }
                    }
                }
                
            }
        }
    }
    
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    
    
    
    override fun onResume() {
        super.onResume()
        updateBatteryInfo()
        
        // Re-register sensors for battery optimization
        setupSensors()
    }
    
    override fun onPause() {
        super.onPause()
        
        // Unregister sensors to save battery when app is not visible
        sensorManager.unregisterListener(this)
    }
    
    override fun onDestroy() {
        super.onDestroy()
        turnOffTorch()
        stopAllEffects()
        releaseWakeLock()
        shakeRunnable?.let { shakeHandler?.removeCallbacks(it) }
        brightnessRunnable?.let { brightnessHandler?.removeCallbacks(it) }
        sensorManager.unregisterListener(this)
        
        // Note: We don't stop the background service here
        // so shake detection continues working when app is closed
    }
}
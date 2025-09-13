package com.nexusapps.guardiantorch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import android.os.Vibrator
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat

class TorchBackgroundService : Service(), SensorEventListener {
    
    companion object {
        private const val TAG = "TorchBackgroundService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "torch_service_channel"
        private const val SHAKE_THRESHOLD = 20f
        private const val REQUIRED_SHAKES = 4
        private const val ACTION_START_SERVICE = "com.nexusapps.guardiantorch.START_SERVICE"
        private const val ACTION_STOP_SERVICE = "com.nexusapps.guardiantorch.STOP_SERVICE"
        private const val ACTION_TOGGLE_TORCH = "com.nexusapps.guardiantorch.TOGGLE_TORCH"
        
        private var isTorchOn = false
        private var cameraManager: CameraManager? = null
        private var cameraId: String? = null
        private var lastShakeTime = 0L
        private var shakeCount = 0
        
        fun startService(context: Context) {
            val intent = Intent(context, TorchBackgroundService::class.java).apply {
                action = ACTION_START_SERVICE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
        
        fun stopService(context: Context) {
            val intent = Intent(context, TorchBackgroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.stopService(intent)
        }
    }
    
    private lateinit var sensorManager: SensorManager
    private lateinit var accelerometer: Sensor
    private lateinit var vibrator: Vibrator
    private lateinit var notificationManager: NotificationManager
    
    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")
        
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)!!
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        
        initializeCamera()
        createNotificationChannel()
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_START_SERVICE -> {
                    startForegroundService()
                    startShakeDetection()
                }
                ACTION_STOP_SERVICE -> {
                    stopShakeDetection()
                    stopSelf()
                }
                ACTION_TOGGLE_TORCH -> {
                    toggleTorch()
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException in service: ${e.message}")
            // Don't crash the app, just log the error
            stopSelf()
            return START_NOT_STICKY
        } catch (e: Exception) {
            Log.e(TAG, "Error in service onStartCommand", e)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }
    
    override fun onBind(intent: Intent?): IBinder? = null
    
    private fun startForegroundService() {
        try {
            val notification = createNotification()
            startForeground(NOTIFICATION_ID, notification)
            Log.d(TAG, "Foreground service started")
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException starting foreground service: ${e.message}")
            // Fallback: try without foreground service
            Log.d(TAG, "Running as regular service without foreground notification")
        } catch (e: Exception) {
            Log.e(TAG, "Error starting foreground service: ${e.message}")
        }
    }
    
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Torch Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps torch shake detection active in background"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val stopIntent = Intent(this, TorchBackgroundService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val toggleIntent = Intent(this, TorchBackgroundService::class.java).apply {
            action = ACTION_TOGGLE_TORCH
        }
        val togglePendingIntent = PendingIntent.getService(
            this, 2, toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Guardian Torch")
            .setContentText("Shake detection active • Tap to toggle")
            .setSmallIcon(R.drawable.ic_flashlight_off)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_flashlight_off, "Toggle", togglePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
    
    private fun startShakeDetection() {
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL)
        Log.d(TAG, "Shake detection started")
    }
    
    private fun stopShakeDetection() {
        sensorManager.unregisterListener(this)
        turnOffTorch()
        Log.d(TAG, "Shake detection stopped")
    }
    
    private fun initializeCamera() {
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        
        try {
            for (id in cameraManager!!.cameraIdList) {
                val characteristics = cameraManager!!.getCameraCharacteristics(id)
                val flashAvailable = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
                if (flashAvailable == true) {
                    cameraId = id
                    break
                }
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error accessing camera", e)
        }
    }
    
    private fun toggleTorch() {
        if (isTorchOn) {
            turnOffTorch()
        } else {
            turnOnTorch()
        }
    }
    
    private fun turnOnTorch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Camera permission not granted, cannot turn on torch")
            return
        }
        
        try {
            cameraId?.let { id ->
                cameraManager?.setTorchMode(id, true)
                isTorchOn = true
                updateNotification()
                Log.d(TAG, "Torch turned ON")
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error turning on torch", e)
        }
    }
    
    private fun turnOffTorch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Camera permission not granted, cannot turn off torch")
            return
        }
        
        try {
            cameraId?.let { id ->
                cameraManager?.setTorchMode(id, false)
                isTorchOn = false
                updateNotification()
                Log.d(TAG, "Torch turned OFF")
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error turning off torch", e)
        }
    }
    
    private fun updateNotification() {
        val notification = createNotification()
        notificationManager.notify(NOTIFICATION_ID, notification)
    }
    
    override fun onSensorChanged(event: SensorEvent?) {
        event?.let {
            if (it.sensor.type == Sensor.TYPE_ACCELEROMETER) {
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
                    
                    if (accelerationChange > SHAKE_THRESHOLD) {
                        if (currentTime - lastShakeTime < 2000) { // 2 seconds window
                            shakeCount++
                            
                            // Different shake requirements: 4 for ON, 2 for OFF
                            val requiredShakesForAction = if (isTorchOn) 2 else 4
                            
                            if (shakeCount >= requiredShakesForAction) {
                                // Haptic feedback
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    vibrator.vibrate(android.os.VibrationEffect.createOneShot(100, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                                } else {
                                    @Suppress("DEPRECATION")
                                    vibrator.vibrate(100)
                                }
                                
                                toggleTorch()
                                shakeCount = 0
                                
                                // Silent operation for background service
                                
                                Log.d(TAG, "Shake detected - torch toggled: $isTorchOn")
                            } else {
                                // Silent progress tracking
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
    
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    
    override fun onDestroy() {
        super.onDestroy()
        stopShakeDetection()
        Log.d(TAG, "Service destroyed")
    }
}

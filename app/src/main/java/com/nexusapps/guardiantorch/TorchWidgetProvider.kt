package com.nexusapps.guardiantorch

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Log
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

class TorchWidgetProvider : AppWidgetProvider() {
    
    companion object {
        private const val TAG = "TorchWidget"
        const val ACTION_TOGGLE_TORCH = "com.nexusapps.guardiantorch.TOGGLE_TORCH"
        const val ACTION_UPDATE_WIDGET = "com.nexusapps.guardiantorch.UPDATE_WIDGET"
        
        private var isTorchOn = false
        private var cameraManager: CameraManager? = null
        private var cameraId: String? = null
        
        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_torch)
            
            // Set up click intent
            val intent = Intent(context, TorchWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_TORCH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, 0, intent, 
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            
            // Apply click listener
            views.setOnClickPendingIntent(R.id.widget_torch_button, pendingIntent)
            
            // Update UI based on torch state
            updateWidgetUI(context, views)
            
            // Update the widget
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
        
        private fun updateWidgetUI(context: Context, views: RemoteViews) {
            if (isTorchOn) {
                // Torch is ON
                views.setImageViewResource(R.id.widget_torch_button, R.drawable.ic_flashlight_on)
                views.setTextViewText(R.id.widget_status, "ACTIVE")
                views.setTextColor(R.id.widget_status, context.getColor(R.color.success))
            } else {
                // Torch is OFF
                views.setImageViewResource(R.id.widget_torch_button, R.drawable.ic_flashlight_off)
                views.setTextViewText(R.id.widget_status, "READY")
                views.setTextColor(R.id.widget_status, context.getColor(R.color.accent_primary))
            }
        }
        
        private fun initializeCamera(context: Context) {
            if (cameraManager == null) {
                cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                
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
        }
        
        private fun toggleTorch(context: Context) {
            // Check camera permission first
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) 
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Camera permission not granted, cannot toggle torch")
                return
            }
            
            initializeCamera(context)
            
            try {
                cameraId?.let { id ->
                    cameraManager?.setTorchMode(id, !isTorchOn)
                    isTorchOn = !isTorchOn
                    Log.d(TAG, "Torch toggled: $isTorchOn")
                }
            } catch (e: CameraAccessException) {
                Log.e(TAG, "Error toggling torch", e)
            }
        }
    }
    
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }
    
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        
        when (intent.action) {
            ACTION_TOGGLE_TORCH -> {
                val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                if (appWidgetId != -1) {
                    toggleTorch(context)
                    
                    // Update all widgets
                    val appWidgetManager = AppWidgetManager.getInstance(context)
                    val widgetIds = appWidgetManager.getAppWidgetIds(
                        android.content.ComponentName(context, TorchWidgetProvider::class.java)
                    )
                    for (widgetId in widgetIds) {
                        updateAppWidget(context, appWidgetManager, widgetId)
                    }
                }
            }
            ACTION_UPDATE_WIDGET -> {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val widgetIds = appWidgetManager.getAppWidgetIds(
                    android.content.ComponentName(context, TorchWidgetProvider::class.java)
                )
                for (widgetId in widgetIds) {
                    updateAppWidget(context, appWidgetManager, widgetId)
                }
            }
        }
    }
    
    override fun onEnabled(context: Context) {
        // Called when the first widget is created
        Log.d(TAG, "First widget created")
    }
    
    override fun onDisabled(context: Context) {
        // Called when the last widget is removed
        Log.d(TAG, "Last widget removed")
        // Turn off torch when last widget is removed
        if (isTorchOn) {
            toggleTorch(context)
        }
    }
}

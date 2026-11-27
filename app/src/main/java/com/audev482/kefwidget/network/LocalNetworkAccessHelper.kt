package com.audev482.kefwidget.network

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object LocalNetworkAccessPolicy {
    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    const val ANDROID_16_API_LEVEL = 36

    fun supportsRuntimePermission(sdkInt: Int): Boolean = sdkInt >= ANDROID_16_API_LEVEL

    fun isLocalNetworkDenied(sdkInt: Int, isPermissionGranted: Boolean): Boolean {
        return supportsRuntimePermission(sdkInt) && !isPermissionGranted
    }
}

object LocalNetworkAccessHelper {
    fun hasLocalNetworkPermission(context: Context): Boolean {
        if (!LocalNetworkAccessPolicy.supportsRuntimePermission(Build.VERSION.SDK_INT)) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            context,
            LocalNetworkAccessPolicy.PERMISSION_ACCESS_LOCAL_NETWORK
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

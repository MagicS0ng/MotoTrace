package com.mototrace.app.compat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class PermissionSnapshot(
    val hasFineLocation: Boolean,
    val hasCoarseOnly: Boolean,
    val hasMediaRead: Boolean,
    val hasPartialMediaOnly: Boolean,
    val hasMediaLocation: Boolean,
    val hasNotifications: Boolean
) {
    val canTrackPassively: Boolean get() = hasFineLocation
    val canScanGalleryWithGps: Boolean get() = (hasMediaRead || hasPartialMediaOnly) && hasMediaLocation
}

/**
 * Handles Android fragmentation across API 26 (Android 8.0) through API 35+ (Android 15+):
 * - API 26-28: READ_EXTERNAL_STORAGE + FINE/COARSE LOCATION
 * - API 29-32: + ACCESS_MEDIA_LOCATION (prevents silent 0,0 EXIF GPS redaction)
 * - API 33:    READ_MEDIA_IMAGES + ACCESS_MEDIA_LOCATION + POST_NOTIFICATIONS
 * - API 34+:   + READ_MEDIA_VISUAL_USER_SELECTED (graceful support for "Select Photos")
 */
object PermissionCompatHelper {

    fun requiredPermissionsForCurrentSdk(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.READ_MEDIA_IMAGES
            list += Manifest.permission.ACCESS_MEDIA_LOCATION
            list += Manifest.permission.POST_NOTIFICATIONS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                list += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            }
        } else {
            list += Manifest.permission.READ_EXTERNAL_STORAGE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                list += Manifest.permission.ACCESS_MEDIA_LOCATION
            }
        }
        return list.toTypedArray()
    }

    fun inspect(context: Context): PermissionSnapshot {
        val fine = isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

        val fullMedia = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            isGranted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        val partialMedia = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            !fullMedia && isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else {
            false
        }

        val mediaLoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isGranted(context, Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else {
            true
        }

        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        return PermissionSnapshot(
            hasFineLocation = fine,
            hasCoarseOnly = !fine && coarse,
            hasMediaRead = fullMedia,
            hasPartialMediaOnly = partialMedia,
            hasMediaLocation = mediaLoc,
            hasNotifications = notif
        )
    }

    private fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}

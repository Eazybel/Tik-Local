package com.localreels.app.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Shows [content] once video access is granted.
 *
 * Step 1: runtime media permission (required).
 * Step 2: "All files access" for instant, popup-free moves (API 30+, optional, skippable).
 */
@Composable
fun PermissionGate(
    requestAllFilesAccess: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current

    var mediaGranted by remember { mutableStateOf(context.hasMediaPermission()) }
    var allFilesGranted by remember { mutableStateOf(hasAllFilesAccess()) }
    var mediaRequested by rememberSaveable { mutableStateOf(false) }
    var allFilesSkipped by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        mediaRequested = true
        mediaGranted = context.hasMediaPermission()
    }

    // Re-check after returning from system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        mediaGranted = context.hasMediaPermission()
        allFilesGranted = hasAllFilesAccess()
    }

    val needsAllFiles = requestAllFilesAccess && !allFilesGranted && !allFilesSkipped

    when {
        !mediaGranted -> {
            val activity = context.findActivity()
            val permanentlyDenied = mediaRequested && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, mediaPermissions().first())

            GateScreen(
                title = "Allow access to your media",
                body = "This app plays the videos, photos and music stored on your device and needs permission to read them.",
                primaryLabel = if (permanentlyDenied) "Open settings" else "Grant access",
                onPrimary = {
                    if (permanentlyDenied) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            )
                        )
                    } else {
                        launcher.launch(mediaPermissions())
                    }
                },
            )
        }

        needsAllFiles -> GateScreen(
            title = "Enable instant file moves",
            body = "Allow \"All files access\" to move and delete videos instantly without a confirmation popup each time. You can skip this and still watch your videos.",
            primaryLabel = "Open settings",
            onPrimary = { context.openAllFilesSettings() },
            secondaryLabel = "Not now",
            onSecondary = { allFilesSkipped = true },
        )

        else -> content()
    }
}

@Composable
private fun GateScreen(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        Button(onClick = onPrimary) { Text(primaryLabel) }
        if (secondaryLabel != null && onSecondary != null) {
            TextButton(onClick = onSecondary) { Text(secondaryLabel) }
        }
    }
}

private fun mediaPermissions(): Array<String> = when {
    // Video is required; photo and audio are requested in the same prompt so every filter works from the start.
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

private fun Context.hasMediaPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, mediaPermissions().first()) == PackageManager.PERMISSION_GRANTED

/** Below API 30 there is no such permission, so it counts as granted. */
private fun hasAllFilesAccess(): Boolean =
    Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

private fun Context.openAllFilesSettings() {
    try {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.fromParts("package", packageName, null),
            )
        )
    } catch (e: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Permissions [filter] needs that are not granted yet. Installs upgraded from the video-only version have only
 * READ_MEDIA_VIDEO, so choosing Photo or Audio asks for the rest. Empty below Android 13, where one storage
 * permission covers everything.
 */
internal fun Context.missingPermissionsFor(filter: com.localreels.app.model.MediaFilter): Array<String> {
    if (Build.VERSION.SDK_INT < 33) return emptyArray()
    val needed = buildList {
        if (filter.matches(com.localreels.app.model.MediaType.VIDEO)) add(Manifest.permission.READ_MEDIA_VIDEO)
        if (filter.matches(com.localreels.app.model.MediaType.PHOTO)) add(Manifest.permission.READ_MEDIA_IMAGES)
        if (filter.matches(com.localreels.app.model.MediaType.AUDIO)) add(Manifest.permission.READ_MEDIA_AUDIO)
    }
    return needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()
}

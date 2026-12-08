package org.halo.fleet.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.halo.fleet.SignedInSession
import org.halo.fleet.notifications.UnifiedPush

/**
 * Settings for [signedIn]. Turning notifications on asks for permission to
 * post them first, and only then.
 */
@Composable
fun SettingsRoute(
    signedIn: SignedInSession,
    unreachable: Boolean,
    signingOut: Boolean,
    onBack: () -> Unit,
    onOpenRoles: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenUsage: () -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val device = signedIn.device
    val notifications by device.state.collectAsStateWithLifecycle()
    // Skills are offered when this Fleet stores them.
    val skills by signedIn.skills.available.collectAsStateWithLifecycle()
    LaunchedEffect(signedIn) { signedIn.findSkills() }
    // So is usage, when this Fleet records it.
    val usage by signedIn.usage.available.collectAsStateWithLifecycle()
    LaunchedEffect(signedIn) { signedIn.findUsage() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) device.turnOn(signedIn.session) else device.denied()
    }
    // Permission may have been given or taken away in system settings.
    LifecycleResumeEffect(device) {
        device.publish()
        onPauseOrDispose {}
    }
    SettingsScreen(
        server = signedIn.session.server.toString(),
        unreachable = unreachable,
        notifications = notifications,
        signingOut = signingOut,
        skills = skills,
        usage = usage,
        actions = SettingsActions(
            onBack = onBack,
            onOpenRoles = onOpenRoles,
            onOpenSkills = onOpenSkills,
            onOpenProviders = onOpenProviders,
            onOpenUsage = onOpenUsage,
            onNotificationsChange = { on ->
                when {
                    !on -> device.turnOff(signedIn.session)
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ->
                        device.turnOn(signedIn.session)
                    else -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onOpenNotificationSettings = {
                context.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            },
            onFindPushApp = { context.open(Intent(Intent.ACTION_VIEW, UnifiedPush.distributorsPage)) },
            onSignOut = onSignOut,
        ),
    )
}

private fun android.content.Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // Nothing on the device can show it.
    }
}

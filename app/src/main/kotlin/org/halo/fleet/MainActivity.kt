package org.halo.fleet

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.DragEvent
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.activity.enableEdgeToEdge
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.session.SessionState
import org.halo.fleet.ui.ACTION_NEW_AGENT
import org.halo.fleet.ui.shortcutFor
import org.halo.fleet.ui.shortcutList
import org.halo.fleet.ui.FleetApp
import org.halo.fleet.ui.theme.FleetTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as FleetApplication).container
        if (savedInstanceState == null) receive(intent)
        val content = ComposeView(this).apply {
            setContent {
                FleetTheme {
                    FleetApp(container)
                }
            }
        }
        setContentView(DropPermissions(this).apply { addView(content) })
        keepSplashScreenWhileLoading(container)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        val shortcut = shortcutFor(keyCode, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed, event.isMetaPressed)
            ?: return super.onKeyShortcut(keyCode, event)
        if (event.repeatCount == 0) (application as FleetApplication).container.shortcuts.tryEmit(shortcut)
        return true
    }

    /** Lists the shortcuts in the system's keyboard shortcuts helper. */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        val shortcuts = shortcutList.map { KeyboardShortcutInfo(getString(it.label), it.keyCode, it.modifiers) }
        data += KeyboardShortcutGroup(getString(R.string.app_name), shortcuts)
    }

    private fun receive(intent: Intent?) {
        val container = (application as FleetApplication).container
        receiveShared(intent)
        receiveText(intent)
        AgentNotifications.agentOf(intent)?.let { container.openAgent.value = it }
        if (intent?.action == ACTION_NEW_AGENT) container.openNewAgent.value = true
    }

    /** Images shared to the app go to the new-agent page. */
    private fun receiveShared(intent: Intent?) {
        if (intent?.type?.startsWith("image/") != true) return
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        val shared = (application as FleetApplication).container.sharedImages
        if (uris.isNotEmpty()) shared.value += uris
    }

    /** Text shared to the app, which a sign-in waiting for the address its page finished on takes. */
    private fun receiveText(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        (application as FleetApplication).container.sharedText.value = text
    }

    /** Holds the first frame, and so the system splash screen, until the session is read. */
    private fun keepSplashScreenWhileLoading(container: AppContainer) {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (container.sessions.state.value == SessionState.Loading) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}

/**
 * Asks for access to content dropped from other apps, such as images, so
 * that the composer can read it.
 */
private class DropPermissions(context: Context) : FrameLayout(context) {
    override fun dispatchDragEvent(event: DragEvent): Boolean {
        if (event.action == DragEvent.ACTION_DROP && event.clipData != null) {
            (context as? Activity)?.requestDragAndDropPermissions(event)
        }
        return super.dispatchDragEvent(event)
    }
}

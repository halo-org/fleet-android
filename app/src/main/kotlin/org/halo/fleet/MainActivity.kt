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
import androidx.activity.viewModels
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.session.SessionState
import org.halo.fleet.shortcuts.AgentShortcuts
import org.halo.fleet.ui.ACTION_NEW_AGENT
import org.halo.fleet.ui.shortcutFor
import org.halo.fleet.ui.shortcutList
import org.halo.fleet.ui.FleetApp
import org.halo.fleet.ui.Request
import org.halo.fleet.ui.ScreenRequests
import org.halo.fleet.ui.theme.FleetTheme

class MainActivity : ComponentActivity() {
    private val screen: ScreenRequests by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as FleetApplication).container
        if (savedInstanceState == null) receive(intent)
        val content = ComposeView(this).apply {
            setContent {
                FleetTheme {
                    FleetApp(container, screen.requests)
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
        receiveShared(intent)
        AgentNotifications.agentOf(intent)?.let { screen.add(Request.OpenAgent(it)) }
        if (intent?.action == ACTION_NEW_AGENT) screen.add(Request.NewAgent)
    }

    /**
     * Text and media shared to the app go into a draft: that of the agent
     * whose shortcut they were shared to, or else a new agent's. Text shared
     * to **Finish sign-in** goes to the sign-in waiting for it.
     */
    private fun receiveShared(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_SEND_MULTIPLE) return
        val container = (application as FleetApplication).container
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
        if (intent.component?.className == SIGN_IN_ADDRESS) {
            container.sharedText.value = text
            return
        }
        val streams = if (intent.type?.substringBefore('/') !in setOf("image", "audio", "video", "*")) {
            emptyList()
        } else if (intent.action == Intent.ACTION_SEND) {
            listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        } else {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        }
        val images = streams.filter { it.scheme == "content" && it.authority?.substringAfterLast('@') != "$packageName.files" }
        if (text == null && images.isEmpty()) return
        screen.add(Request.Share(AgentShortcuts.agentOf(intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)), text, images))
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

private const val SIGN_IN_ADDRESS = "org.halo.fleet.SignInAddress"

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

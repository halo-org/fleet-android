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
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.activity.enableEdgeToEdge
import org.halo.fleet.session.SessionState
import org.halo.fleet.ui.FleetApp
import org.halo.fleet.ui.theme.FleetTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as FleetApplication).container
        if (savedInstanceState == null) receiveShared(intent)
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
        receiveShared(intent)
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

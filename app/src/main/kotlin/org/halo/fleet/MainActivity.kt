package org.halo.fleet

import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.halo.fleet.session.SessionState
import org.halo.fleet.ui.FleetApp
import org.halo.fleet.ui.theme.FleetTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as FleetApplication).container
        keepSplashScreenWhileLoading(container)
        setContent {
            FleetTheme {
                FleetApp(container)
            }
        }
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

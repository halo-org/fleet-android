package org.halo.fleet.api

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Follows the device's default network, which is where Fleet's connections go. */
class DefaultNetwork(context: Context, scope: CoroutineScope) {

    private val mutableOnline = MutableStateFlow(true)
    private val mutableRegained = signal()

    /** Whether the device has a network at all. */
    val online: StateFlow<Boolean> = mutableOnline.asStateFlow()

    /** Emits when a network becomes the default, so streams on the old one should reconnect. */
    val regained: SharedFlow<Unit> = mutableRegained.asSharedFlow()

    init {
        // Both calls go to the system server, so they stay off the main thread.
        scope.launch(Dispatchers.IO) {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val callback = object : ConnectivityManager.NetworkCallback() {
                // Callbacks arrive one at a time on the system's connectivity thread.
                @Volatile
                var current: Network? = manager.activeNetwork

                override fun onAvailable(network: Network) {
                    if (network == current) return
                    current = network
                    mutableOnline.value = true
                    mutableRegained.tryEmit(Unit)
                }

                override fun onLost(network: Network) {
                    if (network != current) return
                    current = null
                    mutableOnline.value = false
                }
            }
            mutableOnline.value = callback.current != null
            manager.registerDefaultNetworkCallback(callback)
        }
    }
}

/** Notices when the app returns to the foreground, ignoring activities recreated for a configuration change. */
class AppForeground(application: Application) {

    private val mutableReturns = signal()

    val returns: SharedFlow<Unit> = mutableReturns.asSharedFlow()

    private var started = 0
    private var everStarted = false
    private var recreating = false

    init {
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    if (started++ == 0 && everStarted && !recreating) mutableReturns.tryEmit(Unit)
                    everStarted = true
                    recreating = false
                }

                override fun onActivityStopped(activity: Activity) {
                    started--
                    recreating = activity.isChangingConfigurations
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }
}

private fun signal() = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

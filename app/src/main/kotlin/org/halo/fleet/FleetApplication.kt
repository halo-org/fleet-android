package org.halo.fleet

import android.app.Application

/** Holds the [AppContainer] for the life of the process. */
class FleetApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

package org.halo.fleet.notifications

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * A UnifiedPush distributor binds to this while it delivers a message, which
 * lets the app run as if it were in the foreground until it has handled it.
 */
class RaiseToForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder = Binder()
}

package org.halo.fleet.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.halo.fleet.FleetApplication

/**
 * Receives broadcasts from the UnifiedPush distributor. Anyone may send
 * them, so only those carrying the subscription's secret token are heard.
 */
class UnifiedPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val push = (context.applicationContext as FleetApplication).container.unifiedPush
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                push.receive(intent)
            } finally {
                pending.finish()
            }
        }
    }
}

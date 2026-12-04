package org.halo.fleet.notifications

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import org.halo.fleet.FleetApplication

/**
 * Asks which UnifiedPush distributor to use when several are installed
 * without a default. The system lists them, and the chosen one answers with
 * a PendingIntent of its own, which says which app it is. It has no window
 * of its own.
 */
class DistributorChoiceActivity : ComponentActivity() {

    private var answered = false

    private val link = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val distributor = if (result.resultCode == RESULT_OK) {
            result.data?.getParcelableExtra(EXTRA_PI, PendingIntent::class.java)?.creatorPackage
        } else {
            null
        }
        answer(distributor)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        try {
            link.launch(UnifiedPush.linkIntent())
        } catch (_: ActivityNotFoundException) {
            answer(null)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) answer(null)
    }

    private fun answer(distributor: String?) {
        if (answered) return
        answered = true
        (application as FleetApplication).container.unifiedPush.chosen(distributor)
        finish()
    }

    private companion object {
        const val EXTRA_PI = "pi"
    }
}

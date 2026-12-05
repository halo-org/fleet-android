package org.halo.fleet.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Opens a web page in the user's browser, or the app that handles its
 * address, and says whether anything could. Addresses other than `http` and
 * `https` are refused, since they come from Fleet or its plugins.
 */
fun Context.openWebPage(url: String): Boolean {
    val uri = url.toUri()
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
    val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

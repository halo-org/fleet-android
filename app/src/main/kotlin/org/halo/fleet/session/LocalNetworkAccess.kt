package org.halo.fleet.session

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/** Android's permission to reach the local network, as `Nearby devices`. */
const val LOCAL_NETWORK_PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

/** Whether reaching [server] needs the local network permission first. */
fun Context.needsLocalNetworkAccess(server: ServerAddress): Boolean =
    server.onLocalNetwork && checkSelfPermission(LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED

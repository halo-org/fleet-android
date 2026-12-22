package org.halo.fleet.homelab

import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneTest(private val design: Design, private val cleared: Boolean) {
    @Test fun phone() {
        RuntimeEnvironment.setQualifiers(RobolectricDeviceQualifiers.Pixel7)
        val state = if (cleared) "cleared" else "ready"
        captureRoboImage("screenshots/${design.name}-${design.title.lowercase()}-$state.png") {
            Gallery(design, cleared, controls = false)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-cleared={1}")
        fun examples() = Design.entries.flatMap { listOf(arrayOf<Any>(it, false), arrayOf<Any>(it, true)) }
    }
}

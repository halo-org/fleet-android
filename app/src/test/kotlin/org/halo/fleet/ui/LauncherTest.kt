package org.halo.fleet.ui

import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.MainActivity
import org.halo.fleet.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser

/** The launcher icon, in full color and as a themed icon, and the **New agent** shortcut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `the New agent shortcut opens the app with the action it handles`() {
        val parser = context.resources.getXml(R.xml.shortcuts)
        val intents = mutableListOf<Pair<String?, String?>>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "intent") {
                intents += parser.getAttributeValue(ANDROID, "action") to parser.getAttributeValue(ANDROID, "targetClass")
            }
        }

        assertEquals(listOf(ACTION_NEW_AGENT to MainActivity::class.java.name), intents)
    }

    @Test
    fun `MainActivity keeps one task`() {
        val activity = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, activity.launchMode)
    }

    @Test
    fun `icons have every adaptive layer`() {
        for (id in listOf(R.mipmap.ic_launcher, R.drawable.ic_shortcut_new_agent, R.drawable.ic_shortcut_agent)) {
            val icon = context.getDrawable(id) as AdaptiveIconDrawable
            assertNotNull(icon.background)
            assertNotNull(icon.foreground)
            assertNotNull(icon.monochrome)
        }
        render(context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable).captureRoboImage("src/test/screenshots/launcher_icon.png")
        render(context.getDrawable(R.drawable.ic_shortcut_new_agent) as AdaptiveIconDrawable)
            .captureRoboImage("src/test/screenshots/launcher_shortcut_new_agent.png")
    }

    /** The icon in a circle, as most launchers mask it, beside its themed form in a dark theme. */
    private fun render(icon: AdaptiveIconDrawable): Bitmap {
        val size = 216
        val bitmap = Bitmap.createBitmap(size * 2, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        fun layer(drawable: Drawable, left: Int, tint: Int? = null) {
            drawable.setBounds(left - size / 4, -size / 4, left + size + size / 4, size + size / 4)
            tint?.let { drawable.setTint(it); drawable.setTintMode(PorterDuff.Mode.SRC_IN) }
            drawable.draw(canvas)
        }
        val circle = Path().apply { addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(circle)
        layer(icon.background, 0)
        layer(icon.foreground, 0)
        canvas.restore()
        canvas.save()
        canvas.translate(size.toFloat(), 0f)
        canvas.clipPath(circle)
        canvas.drawColor(THEMED_BACKGROUND)
        layer(icon.monochrome!!.mutate(), 0, THEMED_FOREGROUND)
        canvas.restore()
        return bitmap
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val THEMED_BACKGROUND = 0xFF2B2D35.toInt()
        const val THEMED_FOREGROUND = 0xFFD2E4FF.toInt()
    }
}

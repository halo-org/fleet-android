package org.halo.fleet.ui

import android.content.ComponentName
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.conversation.AudioCard
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.Gallery
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.GalleryVideo
import org.halo.fleet.ui.conversation.GalleryViewer
import org.halo.fleet.ui.conversation.LocalChatPlayback
import org.halo.fleet.ui.conversation.OpenedGallery
import org.halo.fleet.ui.conversation.Playback
import org.halo.fleet.ui.conversation.PlaybackKey
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Images in chat, alone and in collages, and the viewer they open in. Each
 * capture waits for the images to load, so it shows them rather than their
 * placeholders.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImagesScreenshotTest(private val appearance: Appearance) {

    private val motion = object : MotionDurationScale {
        override var scaleFactor = 0f
    }

    @get:Rule
    val compose = createEmptyComposeRule(ComposeUiTestConfig(effectContext = motion))

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Messages with one, two and three images. */
    @Test
    fun images() = capture("chat_images", Appearance.entries) { Chat(SampleConversation.pictures()) }

    /** A message with more images than its collage shows, and images from a tool. */
    @Test
    fun collage() = capture("chat_collage", Appearance.entries) { Chat(SampleConversation.collage()) }

    @Test
    fun videos() = capture("chat_videos", Appearance.entries) { Chat(SampleConversation.videos()) }

    @Test
    fun players() = capture("media_players", Appearance.entries, animated = true) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val video = ContentBlock.Attachment("82", "video/mp4", "Garden.mp4")
            Gallery(listOf(GalleryItem(video.blobId, video)), SampleConversation.images, MaterialTheme.shapes.large) {}
            SampleAudio(ContentBlock.Attachment("2", "audio/mp4", "Birdsong.m4a"), playing = true)
            SampleAudio(ContentBlock.Attachment("3", "audio/mp4", "Stream.m4a"), playing = false)
        }
    }

    @Test
    fun rtlAudio() = capture("audio_rtl", listOf(Appearance.PhoneLight), animated = true) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                SampleAudio(ContentBlock.Attachment("2", "audio/mp4", "Birdsong.m4a"), playing = true)
            }
        }
    }

    @Test
    fun shortVideo() = capture("video_viewer", listOf(Appearance.PhoneWallpaper, Appearance.PhoneLargeFont, Appearance.TabletDark)) {
        val file = ContentBlock.Attachment("3", "video/mp4", "Video.mp4")
        val images = remember { sampleMedia(file, "gallery", short = true) }
        Surface(color = Color.Black, contentColor = Color.White) { GalleryVideo(file, images, "gallery") }
    }

    @Test
    fun longVideo() = capture("video_long", listOf(Appearance.PhoneDark, Appearance.TabletLight)) {
        val file = ContentBlock.Attachment("1", "video/mp4", "Garden.mp4")
        val images = remember { sampleMedia(file, "gallery") }
        Surface(color = Color.Black, contentColor = Color.White) { GalleryVideo(file, images, "gallery") }
    }

    /** The second of a message's three images, a tall one, fitted below the bar. The viewer is black in either theme. */
    @Test
    fun viewer() = capture("image_viewer", listOf(Appearance.PhoneLight, Appearance.PhoneLargeFont, Appearance.TabletLight)) {
        GalleryViewer(OpenedGallery(listOf("1", "5", "3").map(::GalleryItem), start = 1), SampleConversation.images, onClose = {})
    }

    @Composable
    private fun Chat(chat: ChatState) {
        ConversationBody(chat, SampleConversation.images, connectionDown = false, onRetry = {}, onLoadOlder = {}, onLeave = {})
    }

    private fun capture(screen: String, only: List<Appearance>, animated: Boolean = false, content: @Composable () -> Unit) {
        assumeTrue(appearance in only)
        val application = RuntimeEnvironment.getApplication()
        if (animated) {
            motion.scaleFactor = 1f
            compose.mainClock.autoAdvance = false
        }
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { FleetTheme(appearance.colorScheme) { Surface(content = content) } }
            }
            if (animated) compose.mainClock.advanceTimeBy(320)
            compose.waitForIdle()
            ShadowLooper.idleMainLooper()
            val suffix = appearance.name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()
            captureScreenRoboImage("src/test/screenshots/${screen}_$suffix.png")
        }
        if (animated) {
            // Drain the last frame after disposal so a paused clock cannot stall later captures.
            compose.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

@Composable
internal fun SampleAudio(file: ContentBlock.Attachment, playing: Boolean) {
    val host = remember { ChatState() }
    val images = remember(file, playing) { sampleMedia(file, host, playing) }
    CompositionLocalProvider(LocalChatPlayback provides host) { AudioCard(file, images) }
}

/** Exercise the real controls without loading a codec or a network source. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun sampleMedia(
    file: ContentBlock.Attachment,
    host: Any,
    playing: Boolean = false,
    short: Boolean = false,
    positionMs: () -> Long = { if (short) 200L else 32_000L },
): BlobImages {
    val player = object : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState() = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().remove(Player.COMMAND_SET_VIDEO_SURFACE).build())
            .setPlaylist(listOf(MediaItemData.Builder(file.blobId).setIsSeekable(true).setDurationUs(if (short) 1_000_000 else 130_000_000).build()))
            .setPlaybackState(Player.STATE_READY)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setContentPositionMs { positionMs() }
            .build()
    }
    val poster = when {
        file.mediaType != "video/mp4" -> null
        short -> SampleConversation.gradient(360, 660, 0xFFB66078.toInt(), 0xFFFFD495.toInt()).asImageBitmap()
        else -> SampleConversation.gradient(640, 360, 0xFF21666C.toInt(), 0xFFBAD875.toInt()).asImageBitmap()
    }
    return BlobImages(fetch = { error("Not an image") }).apply {
        play(Playback(player, PlaybackKey(host, "", file.blobId), poster))
    }
}

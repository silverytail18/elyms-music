package my.elyms.music.playback

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackNotificationsTest {
    @Test
    fun channelIdRemainsStable() {
        assertEquals("elyms_playback", PlaybackNotifications.CHANNEL_ID)
    }

    @Test
    fun playbackModuleContainsNotificationIcon() {
        val icon = File("src/main/res/drawable/ic_notification.xml")
        assertTrue(icon.isFile && icon.length() > 0)
    }
}

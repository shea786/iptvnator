package org.iptvnator.androidtv.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerRemoteKeyTest {

    private class Recorder {
        var toggleCount = 0
        var resumeCount = 0
        var pauseCount = 0
        var drawerCount = 0
        val seeks = mutableListOf<Long>()
        val osdEvents = mutableListOf<Boolean>()
        val zaps = mutableListOf<Int>()

        fun dispatch(
            keyCode: Int,
            repeatCount: Int = 0,
            isLive: Boolean = false,
            showOsd: Boolean = false,
            hasOverlay: Boolean = false,
            hasError: Boolean = false,
            hasChannels: Boolean = true,
            canZap: Boolean = true
        ): Boolean = handleRemoteKey(
            keyCode = keyCode,
            repeatCount = repeatCount,
            isLive = isLive,
            showOsd = showOsd,
            hasOverlay = hasOverlay,
            hasError = hasError,
            hasChannels = hasChannels,
            canZap = canZap,
            onTogglePlayPause = { toggleCount++ },
            onResumeOrReplay = { resumeCount++ },
            onPause = { pauseCount++ },
            onSeekBy = { seeks += it },
            onSetShowOsd = { osdEvents += it },
            onOpenDrawer = { drawerCount++ },
            onZap = { zaps += it }
        )
    }

    @Test
    fun selectKeys_revealOsdWithoutPausingLiveButToggleVod() {
        listOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER
        ).forEach { code ->
            val liveRec = Recorder()
            assertTrue(liveRec.dispatch(code, isLive = true, showOsd = false))
            assertEquals(listOf(true), liveRec.osdEvents)
            assertEquals(0, liveRec.toggleCount)

            val vodRec = Recorder()
            assertTrue(vodRec.dispatch(code, isLive = false, showOsd = false))
            assertEquals(listOf(true), vodRec.osdEvents)
            assertEquals(1, vodRec.toggleCount)

            val visibleRec = Recorder()
            assertFalse(visibleRec.dispatch(code, isLive = false, showOsd = true))
            assertTrue(visibleRec.osdEvents.isEmpty())
            assertEquals(0, visibleRec.toggleCount)

            val overlayRec = Recorder()
            assertFalse(overlayRec.dispatch(code, isLive = false, showOsd = false, hasOverlay = true))
            assertTrue(overlayRec.osdEvents.isEmpty())
            assertEquals(0, overlayRec.toggleCount)
        }
    }

    @Test
    fun dpadLeftRight_opensDrawerOrOsdOnLiveAndSeeksOnVod() {
        val liveDrawer = Recorder()
        assertTrue(liveDrawer.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, isLive = true, showOsd = false, hasChannels = true))
        assertEquals(1, liveDrawer.drawerCount)
        assertTrue(liveDrawer.osdEvents.isEmpty())

        val liveNoChannels = Recorder()
        assertTrue(liveNoChannels.dispatch(KeyEvent.KEYCODE_DPAD_RIGHT, isLive = true, showOsd = false, hasChannels = false))
        assertEquals(0, liveNoChannels.drawerCount)
        assertEquals(listOf(true), liveNoChannels.osdEvents)

        val vodSeek = Recorder()
        assertTrue(vodSeek.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, isLive = false, showOsd = false))
        assertTrue(vodSeek.dispatch(KeyEvent.KEYCODE_DPAD_RIGHT, isLive = false, showOsd = false))
        assertEquals(listOf(-10_000L, 10_000L), vodSeek.seeks)
        assertEquals(listOf(true, true), vodSeek.osdEvents)

        val osdVisible = Recorder()
        assertFalse(osdVisible.dispatch(KeyEvent.KEYCODE_DPAD_LEFT, isLive = false, showOsd = true))
        assertTrue(osdVisible.seeks.isEmpty())
    }

    @Test
    fun repeatCount_suppressesToggleAndSelectActions() {
        val rec = Recorder()
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_MENU, repeatCount = 1))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_INFO, repeatCount = 2))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, repeatCount = 1))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_DPAD_CENTER, repeatCount = 1))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_ENTER, repeatCount = 1))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_NUMPAD_ENTER, repeatCount = 1))
        assertTrue(rec.osdEvents.isEmpty())
        assertEquals(0, rec.toggleCount)

        // Held MEDIA_PLAY / MEDIA_PAUSE should not re-trigger commands.
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_MEDIA_PLAY, repeatCount = 1))
        assertTrue(rec.dispatch(KeyEvent.KEYCODE_MEDIA_PAUSE, repeatCount = 1))
        assertEquals(0, rec.resumeCount)
        assertEquals(0, rec.pauseCount)
    }

    @Test
    fun mediaKeys_guardErrorsAndOverlaysAndRoutePlayToResumeOrReplay() {
        val errRec = Recorder()
        listOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        ).forEach { code ->
            assertTrue(errRec.dispatch(code, isLive = false, hasError = true))
        }
        assertEquals(0, errRec.toggleCount)
        assertEquals(0, errRec.resumeCount)
        assertEquals(0, errRec.pauseCount)
        assertTrue(errRec.seeks.isEmpty())
        assertTrue(errRec.osdEvents.isEmpty())

        val overlayRec = Recorder()
        assertTrue(overlayRec.dispatch(KeyEvent.KEYCODE_MENU, hasOverlay = true))
        assertTrue(overlayRec.dispatch(KeyEvent.KEYCODE_MEDIA_PLAY, hasOverlay = true))
        assertTrue(overlayRec.dispatch(KeyEvent.KEYCODE_MEDIA_PAUSE, hasOverlay = true))
        assertTrue(overlayRec.osdEvents.isEmpty())
        assertEquals(1, overlayRec.resumeCount)
        assertEquals(1, overlayRec.pauseCount)

        val playRec = Recorder()
        assertTrue(playRec.dispatch(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(1, playRec.resumeCount)
        assertEquals(0, playRec.toggleCount)
        assertEquals(listOf(true), playRec.osdEvents)

        val pauseRec = Recorder()
        assertTrue(pauseRec.dispatch(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(1, pauseRec.pauseCount)
        assertEquals(listOf(true), pauseRec.osdEvents)
    }

    @Test
    fun channelKeys_zapWhenOsdVisibleButDpadUpDownOnlyWhenHidden() {
        val chOsd = Recorder()
        assertTrue(chOsd.dispatch(KeyEvent.KEYCODE_CHANNEL_UP, isLive = true, showOsd = true, canZap = true))
        assertTrue(chOsd.dispatch(KeyEvent.KEYCODE_CHANNEL_DOWN, isLive = true, showOsd = true, canZap = true))
        assertEquals(listOf(1, -1), chOsd.zaps)

        val chOverlay = Recorder()
        assertFalse(chOverlay.dispatch(KeyEvent.KEYCODE_CHANNEL_UP, isLive = true, showOsd = true, hasOverlay = true, canZap = true))
        assertTrue(chOverlay.zaps.isEmpty())

        val dpadOsd = Recorder()
        assertFalse(dpadOsd.dispatch(KeyEvent.KEYCODE_DPAD_UP, isLive = true, showOsd = true, canZap = true))
        assertFalse(dpadOsd.dispatch(KeyEvent.KEYCODE_DPAD_DOWN, isLive = true, showOsd = true, canZap = true))
        assertTrue(dpadOsd.zaps.isEmpty())

        val dpadHidden = Recorder()
        assertTrue(dpadHidden.dispatch(KeyEvent.KEYCODE_DPAD_UP, isLive = true, showOsd = false, canZap = true))
        assertTrue(dpadHidden.dispatch(KeyEvent.KEYCODE_DPAD_DOWN, isLive = true, showOsd = false, canZap = true))
        assertEquals(listOf(-1, 1), dpadHidden.zaps)

        val vodCh = Recorder()
        assertFalse(vodCh.dispatch(KeyEvent.KEYCODE_CHANNEL_UP, isLive = false, showOsd = false, canZap = true))
        assertFalse(vodCh.dispatch(KeyEvent.KEYCODE_CHANNEL_UP, isLive = true, showOsd = false, canZap = false))
    }

    @Test
    fun computeSeekStepMs_scalesOnRepeat() {
        assertEquals(10_000L, computeSeekStepMs(0))
        assertEquals(10_000L, computeSeekStepMs(3))
        assertEquals(20_000L, computeSeekStepMs(4))
        assertEquals(20_000L, computeSeekStepMs(9))
        assertEquals(30_000L, computeSeekStepMs(10))
        assertEquals(30_000L, computeSeekStepMs(25))
    }
}

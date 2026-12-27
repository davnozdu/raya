package com.davnozdu.openvision

import android.media.session.PlaybackState.STATE_BUFFERING
import android.media.session.PlaybackState.STATE_PAUSED
import android.media.session.PlaybackState.STATE_PLAYING
import android.media.session.PlaybackState.STATE_STOPPED
import com.davnozdu.openvision.tools.Player
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTest {
    @Test fun aTouchGoesOnWithTheLastPaused() {
        assertEquals(0, Player.paused(listOf(STATE_PAUSED, STATE_PAUSED)))
        assertEquals(1, Player.paused(listOf(STATE_STOPPED, STATE_PAUSED)))
    }

    @Test fun whatPlaysIsNotDoubled() {
        for (s in listOf(STATE_PLAYING, STATE_BUFFERING)) assertEquals(null, Player.paused(listOf(STATE_PAUSED, s)))
        assertEquals(null, Player.paused(listOf(STATE_STOPPED, null)))
        assertEquals(null, Player.paused(emptyList()))
    }
}

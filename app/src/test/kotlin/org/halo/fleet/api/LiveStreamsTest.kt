package org.halo.fleet.api

import org.halo.fleet.api.SubscriptionStatus.Connecting
import org.halo.fleet.api.SubscriptionStatus.Live
import org.halo.fleet.api.SubscriptionStatus.Offline
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStreamsTest {

    private val streams = LiveStreams()

    @Test
    fun `live needs the list's stream, and a loaded conversation's stream too`() {
        val conversation = Any()
        assertFalse(streams.live.value)

        streams.list(Live)
        assertTrue(streams.live.value)

        streams.conversation(conversation, Offline)
        assertFalse(streams.live.value)

        streams.conversation(conversation, Live)
        streams.list(Connecting)
        assertFalse(streams.live.value)
    }

    @Test
    fun `a closing conversation's late report does not count once the next one has opened`() {
        val closing = Any()
        val opening = Any()
        streams.list(Live)
        streams.conversation(closing, Live)
        streams.conversation(opening, Offline)

        streams.conversation(closing, null)
        assertFalse(streams.live.value)

        streams.conversation(opening, null)
        assertTrue(streams.live.value)
    }
}

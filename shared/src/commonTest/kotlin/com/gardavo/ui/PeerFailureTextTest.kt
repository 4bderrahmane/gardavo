package com.gardavo.ui

import com.gardavo.engine.Role
import com.gardavo.protocol.HandshakeFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerFailureTextTest {
    @Test
    fun aPeerThatDidNotAnswerIsDescribedAsRetriedNotAsARefusal() {
        val texts =
            listOf(
                authenticationFailedText(Role.GUARDED, peerName = "ThinkPad", failure = HandshakeFailure.NO_ANSWER),
                noAnswerText("ThinkPad"),
                noAnswerStatus("ThinkPad"),
            )

        for (text in texts) {
            assertFalse("refused" in text, text)
        }
        assertTrue("keeps retrying" in noAnswerText("ThinkPad"))
        assertTrue("refused" in authenticationFailedText(Role.GUARDED, peerName = "ThinkPad", failure = HandshakeFailure.BAD_TOKEN))
    }

    @Test
    fun aReconnectAttemptCountsOnlyRealRefusalsAsRefusals() {
        val silent = PairedLinkAttempt(connected = false, connectionError = null, failure = HandshakeFailure.NO_ANSWER)
        val forgotten = PairedLinkAttempt(connected = false, connectionError = null, failure = HandshakeFailure.UNKNOWN_PEER)

        assertNull(silent.refusal)
        assertTrue(silent.unanswered)
        assertEquals(HandshakeFailure.UNKNOWN_PEER, forgotten.refusal)
        assertFalse(forgotten.unanswered)
    }
}

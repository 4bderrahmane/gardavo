package com.gardavo.ui

import com.gardavo.engine.Role
import com.gardavo.protocol.HandshakeFailure
import kotlin.test.Test
import kotlin.test.assertFalse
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
}

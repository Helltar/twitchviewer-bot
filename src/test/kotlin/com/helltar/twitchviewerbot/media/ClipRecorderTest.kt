package com.helltar.twitchviewerbot.media

import com.helltar.twitchviewerbot.media.ClipRecorder.Companion.MAX_UPLOAD_SIZE_BYTES
import com.helltar.twitchviewerbot.media.ClipRecorder.Companion.durationWithinLimit
import kotlin.test.Test
import kotlin.test.assertEquals

class ClipRecorderTest {

    @Test
    fun `a clip twice the limit is cut to a little under half`() =
        assertEquals(57, durationWithinLimit(durationSec = 120, sizeBytes = MAX_UPLOAD_SIZE_BYTES * 2))

    @Test
    fun `a clip barely over the limit still gets shorter`() =
        assertEquals(28, durationWithinLimit(durationSec = 30, sizeBytes = MAX_UPLOAD_SIZE_BYTES + 1))

    @Test
    fun `a cut is never empty`() =
        assertEquals(1, durationWithinLimit(durationSec = 1, sizeBytes = MAX_UPLOAD_SIZE_BYTES * 100))
}

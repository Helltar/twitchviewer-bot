package com.helltar.twitchviewerbot.bot

import kotlinx.coroutines.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandExecutorTest {

    private fun CountDownLatch.reached() = await(5, TimeUnit.SECONDS)

    @Test
    fun `a task that fails reports it`() {
        val reported = CountDownLatch(1)
        CommandExecutor.tryLaunch("fails@1", onFailure = { reported.countDown() }) { error("on purpose") }

        assertTrue(reported.reached())
    }

    @Test
    fun `a canceled task is not a failure`() {
        val reported = AtomicBoolean()
        val ended = CountDownLatch(1)

        CommandExecutor.tryLaunch("canceled@1", onFailure = { reported.set(true) }) {
            try {
                throw CancellationException("on purpose")
            } finally {
                ended.countDown()
            }
        }

        assertTrue(ended.reached())
        Thread.sleep(100) // the report, if there were one, would come right after
        assertFalse(reported.get())
    }

    @Test
    fun `one task per key at a time`() {
        val running = CountDownLatch(1)
        val release = CountDownLatch(1)

        assertTrue(CommandExecutor.tryLaunch("busy@1") { running.countDown(); release.await() })
        assertTrue(running.reached())
        assertFalse(CommandExecutor.tryLaunch("busy@1") {})

        release.countDown()
    }
}

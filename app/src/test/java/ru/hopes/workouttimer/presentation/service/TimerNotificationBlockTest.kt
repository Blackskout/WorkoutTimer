package ru.hopes.workouttimer.presentation.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerNotificationBlockTest {
    @Test
    fun `app block takes priority over channel block`() {
        assertEquals(TimerNotificationBlock.APP, timerNotificationBlock(false, true))
        assertEquals(TimerNotificationBlock.APP, timerNotificationBlock(false, false))
    }

    @Test
    fun `enabled app shows a settings action only for a blocked channel`() {
        assertEquals(TimerNotificationBlock.CHANNEL, timerNotificationBlock(true, true))
        assertNull(timerNotificationBlock(true, false))
    }
}

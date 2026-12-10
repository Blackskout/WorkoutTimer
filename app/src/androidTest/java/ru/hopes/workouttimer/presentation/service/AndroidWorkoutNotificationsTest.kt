package ru.hopes.workouttimer.presentation.service

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidWorkoutNotificationsTest {
    private class RecordingContext : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        val delivered = mutableListOf<Intent>()
        var rejectStart = false

        override fun startService(service: Intent): ComponentName? {
            if (rejectStart) throw IllegalStateException("Background service start rejected")
            delivered += service
            return service.component
        }
    }

    @Test
    fun доставка_сохраняет_компонент_действия_и_данные_сервиса() {
        val context = RecordingContext()
        val delivery = AndroidWorkoutNotifications(context)
        delivery.startNotification("Тяга", 2, 4, 123_000L)
        delivery.updateNotification("Тяга", 2, 4, 153_000L)
        delivery.stopNotification()
        delivery.showRestFinishedNotification("Жим", 3, 5, true)
        delivery.showIdleReminderNotification("Присед", 1, 3)

        val intents = context.delivered
        assertEquals(listOf(TimerNotificationService.ACTION_START, TimerNotificationService.ACTION_UPDATE,
            TimerNotificationService.ACTION_STOP, TimerNotificationService.ACTION_SHOW_FINISHED,
            TimerNotificationService.ACTION_SHOW_IDLE_REMINDER), intents.map { it.action })
        assertTrue(intents.all { it.component == ComponentName(context, TimerNotificationService::class.java) })
        assertEquals(123_000L, intents[0].getLongExtra(TimerNotificationService.EXTRA_FINISH_AT, -1))
        assertEquals(153_000L, intents[1].getLongExtra(TimerNotificationService.EXTRA_FINISH_AT, -1))
        assertEquals("Тяга", intents[0].getStringExtra(TimerNotificationService.EXTRA_EXERCISE_NAME))
        assertEquals(2, intents[1].getIntExtra(TimerNotificationService.EXTRA_CURRENT_SET, -1))
        assertEquals(4, intents[1].getIntExtra(TimerNotificationService.EXTRA_TOTAL_SETS, -1))
        assertTrue(intents[3].getBooleanExtra(TimerNotificationService.EXTRA_TRANSITION, false))
        assertEquals("Жим", intents[3].getStringExtra(TimerNotificationService.EXTRA_EXERCISE_NAME))
        assertEquals(3, intents[3].getIntExtra(TimerNotificationService.EXTRA_CURRENT_SET, -1))
        assertEquals(5, intents[3].getIntExtra(TimerNotificationService.EXTRA_TOTAL_SETS, -1))
        assertEquals("Присед", intents[4].getStringExtra(TimerNotificationService.EXTRA_EXERCISE_NAME))
        assertEquals(1, intents[4].getIntExtra(TimerNotificationService.EXTRA_CURRENT_SET, -1))
        assertEquals(3, intents[4].getIntExtra(TimerNotificationService.EXTRA_TOTAL_SETS, -1))
        assertFalse(intents[2].hasExtra(TimerNotificationService.EXTRA_EXERCISE_NAME))
    }

    @Test
    fun запрет_фонового_запуска_напоминания_о_простое_остаётся_best_effort() {
        val context = RecordingContext().apply { rejectStart = true }
        AndroidWorkoutNotifications(context).showIdleReminderNotification("Тяга", 2, 4)
        assertTrue(context.delivered.isEmpty())
    }

    @Test(expected = IllegalStateException::class)
    fun ошибки_старта_таймера_не_скрываются_как_ошибки_напоминания() {
        val context = RecordingContext().apply { rejectStart = true }
        AndroidWorkoutNotifications(context).startNotification("Тяга", 2, 4, 123_000L)
    }
}

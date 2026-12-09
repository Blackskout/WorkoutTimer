package ru.hopes.workouttimer.presentation.service

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import ru.hopes.workouttimer.presentation.session.WorkoutNotifications
import javax.inject.Inject

/** Android-доставка; состояние и политика уведомлений остаются у менеджера сессии. */
class AndroidWorkoutNotifications @Inject constructor(
    @ApplicationContext private val context: Context
) : WorkoutNotifications {
    override fun startNotification(
        exerciseName: String,
        currentSet: Int,
        totalSets: Int,
        finishAtMillis: Long
    ) {
        val intent = Intent(context, TimerNotificationService::class.java).apply {
            action = TimerNotificationService.ACTION_START
            putExtra(TimerNotificationService.EXTRA_EXERCISE_NAME, exerciseName)
            putExtra(TimerNotificationService.EXTRA_CURRENT_SET, currentSet)
            putExtra(TimerNotificationService.EXTRA_TOTAL_SETS, totalSets)
            putExtra(TimerNotificationService.EXTRA_FINISH_AT, finishAtMillis)
        }
        context.startService(intent)
    }

    override fun updateNotification(
        exerciseName: String,
        currentSet: Int,
        totalSets: Int,
        finishAtMillis: Long
    ) {
        val intent = Intent(context, TimerNotificationService::class.java).apply {
            action = TimerNotificationService.ACTION_UPDATE
            putExtra(TimerNotificationService.EXTRA_EXERCISE_NAME, exerciseName)
            putExtra(TimerNotificationService.EXTRA_CURRENT_SET, currentSet)
            putExtra(TimerNotificationService.EXTRA_TOTAL_SETS, totalSets)
            putExtra(TimerNotificationService.EXTRA_FINISH_AT, finishAtMillis)
        }
        context.startService(intent)
    }

    override fun stopNotification() {
        val intent = Intent(context, TimerNotificationService::class.java).apply {
            action = TimerNotificationService.ACTION_STOP
        }
        context.startService(intent)
    }

    override fun showRestFinishedNotification(
        exerciseName: String,
        currentSet: Int,
        totalSets: Int,
        isTransition: Boolean
    ) {
        val intent = Intent(context, TimerNotificationService::class.java).apply {
            action = TimerNotificationService.ACTION_SHOW_FINISHED
            putExtra(TimerNotificationService.EXTRA_EXERCISE_NAME, exerciseName)
            putExtra(TimerNotificationService.EXTRA_CURRENT_SET, currentSet)
            putExtra(TimerNotificationService.EXTRA_TOTAL_SETS, totalSets)
            putExtra(TimerNotificationService.EXTRA_TRANSITION, isTransition)
        }
        context.startService(intent)
    }

    override fun showIdleReminderNotification(exerciseName: String, currentSet: Int, totalSets: Int) {
        val intent = Intent(context, TimerNotificationService::class.java).apply {
            action = TimerNotificationService.ACTION_SHOW_IDLE_REMINDER
            putExtra(TimerNotificationService.EXTRA_EXERCISE_NAME, exerciseName)
            putExtra(TimerNotificationService.EXTRA_CURRENT_SET, currentSet)
            putExtra(TimerNotificationService.EXTRA_TOTAL_SETS, totalSets)
        }
        try {
            context.startService(intent)
        } catch (e: IllegalStateException) {
            // Best-effort: приложение может быть целиком в фоне без сервиса переднего плана
            // (ровно тот случай, ради которого напоминание есть), и тогда Android (API 26+)
            // запрещает запуск сервиса и бросает IllegalStateException (на API 31+ — его
            // подкласс ForegroundServiceStartNotAllowedException). Проглатываем.
        }
    }

}

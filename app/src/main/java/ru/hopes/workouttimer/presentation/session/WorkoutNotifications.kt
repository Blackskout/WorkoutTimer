package ru.hopes.workouttimer.presentation.session

/** Доставка уведомлений не владеет состоянием или временем жизни тренировки. */
interface WorkoutNotifications {
    fun startNotification(exerciseName: String, currentSet: Int, totalSets: Int, finishAtMillis: Long)
    fun updateNotification(exerciseName: String, currentSet: Int, totalSets: Int, finishAtMillis: Long)
    fun stopNotification()
    fun showRestFinishedNotification(exerciseName: String, currentSet: Int, totalSets: Int, isTransition: Boolean)
    fun showIdleReminderNotification(exerciseName: String, currentSet: Int, totalSets: Int)
}

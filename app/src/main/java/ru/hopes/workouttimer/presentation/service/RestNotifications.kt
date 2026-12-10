package ru.hopes.workouttimer.presentation.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ru.hopes.workouttimer.R
import ru.hopes.workouttimer.presentation.MainActivity

private const val REST_FINISHED_CHANNEL_ID = "rest_finished_notification_channel"

internal enum class TimerNotificationBlock { APP, CHANNEL }

internal fun timerNotificationBlock(appEnabled: Boolean, timerChannelBlocked: Boolean): TimerNotificationBlock? =
    when {
        !appEnabled -> TimerNotificationBlock.APP
        timerChannelBlocked -> TimerNotificationBlock.CHANNEL
        else -> null
    }

internal fun Context.timerNotificationBlock(): TimerNotificationBlock? {
    val channelBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(TimerNotificationService.TIMER_CHANNEL_ID)
            ?.importance == NotificationManager.IMPORTANCE_NONE
    return timerNotificationBlock(NotificationManagerCompat.from(this).areNotificationsEnabled(), channelBlocked)
}

internal fun Context.openTimerNotificationSettings(block: TimerNotificationBlock) {
    val intent = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
    } else {
        val action = if (block == TimerNotificationBlock.CHANNEL) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            else Settings.ACTION_APP_NOTIFICATION_SETTINGS
        Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).apply {
            if (block == TimerNotificationBlock.CHANNEL) {
                putExtra(Settings.EXTRA_CHANNEL_ID, TimerNotificationService.TIMER_CHANNEL_ID)
            }
        }
    }
    startActivity(intent)
}

internal fun Context.postRestFinishedNotification(
    exerciseName: String,
    currentSet: Int,
    totalSets: Int,
    isTransition: Boolean
) {
    val manager = getSystemService(NotificationManager::class.java) ?: return
    if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        manager.createNotificationChannel(
            NotificationChannel(
                REST_FINISHED_CHANNEL_ID,
                getString(R.string.notification_channel_rest_finished),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.notification_channel_rest_finished_description)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )
    }
    manager.notify(
        WorkoutAlerts.FINISHED_NOTIFICATION_ID,
        createFinishedNotification(exerciseName, currentSet, totalSets, isTransition)
    )
}

internal fun Context.createFinishedNotification(
    exerciseName: String,
    currentSet: Int,
    totalSets: Int,
    isTransition: Boolean
): Notification {
    val intent = Intent(this, MainActivity::class.java).apply {
        // Свой action: при идущей сессии тап возвращает в неё с любого экрана.
        action = MainActivity.ACTION_OPEN_ACTIVE_WORKOUT
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

    val pendingIntent = PendingIntent.getActivity(
        this,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val title = getString(
        if (isTransition) R.string.notification_transition_finished_title else R.string.notification_rest_finished_title
    )
    val content = getString(R.string.notification_set_content, exerciseName, currentSet, totalSets)

    return NotificationCompat.Builder(this, REST_FINISHED_CHANNEL_ID)
        .setContentTitle(title)
        .setContentText(content)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentIntent(pendingIntent)
        .setOngoing(false)
        .setShowWhen(false)
        .setAutoCancel(true)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()
}

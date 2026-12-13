package app.vpn.client.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.vpn.client.MainActivity
import app.vpn.client.R
import app.vpn.client.VpnApp
import app.vpn.core.AdminPost
import java.util.concurrent.TimeUnit

object AdminPostNotifications {
    private const val CHANNEL = "admin_posts_v2"

    /** 15 минут — самый короткий период фоновой проверки в Android. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<AdminPostsWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("admin-posts", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun show(context: Context, post: AdminPost) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Сообщения сервиса", NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_NEWS, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(context, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF27E7FF.toInt())
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.app_logo))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentTitle(post.title)
            .setContentText(post.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(post.text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(10_000 + post.id.toInt(), notification)
        } catch (_: SecurityException) {
            // Пользователь запретил уведомления: запись останется на вкладке «Новости».
        }
    }
}

class AdminPostsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as VpnApp
        if (app.newsForeground.value) return Result.success()
        val posts = app.posts.fetch() ?: return Result.success()
        if (app.newsForeground.value) return Result.success()
        app.posts.takeUnseen(posts).filterNot { it.news && app.cabinet.subscriptionOnly }.forEach { AdminPostNotifications.show(app, it) }
        return Result.success()
    }
}

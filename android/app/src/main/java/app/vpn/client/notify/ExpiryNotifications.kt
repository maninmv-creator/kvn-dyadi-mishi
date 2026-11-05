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
import app.vpn.client.data.SecureStore
import app.vpn.core.AppUpdate
import app.vpn.core.ExpiryNotice
import app.vpn.core.ExpiryPlanner
import app.vpn.core.ExpiryWatch
import app.vpn.core.Json
import app.vpn.core.RemoteConfig
import app.vpn.core.Subscription
import app.vpn.core.asList
import app.vpn.core.asObj
import app.vpn.core.long
import app.vpn.core.parseIsoEpochSeconds
import app.vpn.core.str
import java.util.concurrent.TimeUnit

/** Показывает уведомления об окончании подписки. Дата окончания запоминается, поэтому они работают и без связи с ботом. */
class ExpiryNotifications(private val context: Context, private val store: SecureStore, private val config: () -> RemoteConfig) {

    fun schedule() {
        val request = PeriodicWorkRequestBuilder<ExpiryWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("subscription-expiry", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun remember(subscriptions: List<Subscription>) {
        val watches = subscriptions.mapNotNull { s ->
            parseIsoEpochSeconds(s.endDate)?.let { linkedMapOf("id" to s.id, "name" to s.displayName, "end" to it) }
        }
        store.put(KEY_WATCHES, Json.write(watches))
    }

    fun check(now: Long = System.currentTimeMillis() / 1000) {
        val cfg = config()
        if (!cfg.notificationsEnabled) return
        val sent = store.get(KEY_SENT)?.let { raw -> runCatching { Json.parse(raw).asList().filterIsInstance<String>() }.getOrNull() }.orEmpty().toMutableSet()
        val before = sent.size
        for (watch in watches()) {
            val notice = ExpiryPlanner.plan(watch, now, cfg.expirySettings, sent) ?: continue
            show(cfg, notice)
            sent += notice.keys
        }
        if (sent.size != before) store.put(KEY_SENT, Json.write(sent.toList().takeLast(MAX_SENT)))
    }

    fun clear() {
        store.put(KEY_WATCHES, null)
        store.put(KEY_SENT, null)
    }

    private fun watches(): List<ExpiryWatch> {
        val raw = store.get(KEY_WATCHES) ?: return emptyList()
        return runCatching { Json.parse(raw).asList().map { it.asObj() }.map { ExpiryWatch(it.str("id"), it.str("name"), it.long("end")) } }.getOrDefault(emptyList())
    }

    private fun show(cfg: RemoteConfig, notice: ExpiryNotice) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(NotificationChannel(CHANNEL, "Подписка", NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CABINET, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = ExpiryPlanner.render(if (notice.expired) cfg.notificationExpired else cfg.notificationExpiring, notice)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF27E7FF.toInt())
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.app_logo))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentTitle(cfg.notificationTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(notice.watch.subscriptionId.hashCode(), notification)
        } catch (_: SecurityException) {
            // Пользователь запретил уведомления: баннер на главном экране всё равно останется.
        }
    }

    private companion object {
        const val CHANNEL = "subscription_v2"
        const val KEY_WATCHES = "expiry_watches"
        const val KEY_SENT = "expiry_sent"
        const val MAX_SENT = 200
    }
}

class ExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as VpnApp
        app.updates.check()?.let { update ->
            // An unavailable update server must not prevent subscription reminders.
            try {
                app.updates.download(update) { }
                notifyUpdate(app, update)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { /* Retry on the next background or foreground check. */ }
        }
        if (!app.cabinet.loggedIn.value) return Result.success()
        // Если бот недоступен, проверка идёт по последней известной дате.
        runCatching { app.expiry.remember(app.cabinet.subscriptions()) }
        if (app.cabinet.loggedIn.value) app.expiry.check()
        return Result.success()
    }

    /** О каждой новой версии сообщаем один раз. */
    private fun notifyUpdate(app: VpnApp, update: AppUpdate) {
        if (app.store.get(KEY_NOTIFIED) == update.versionCode.toString()) return
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL_UPDATES, "Обновления", NotificationManager.IMPORTANCE_DEFAULT))
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL_REQUIRED, "Обязательные обновления", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(app, 2, Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_UPDATES, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(app, if (update.mandatory) CHANNEL_REQUIRED else CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Обновление ${update.versionName} готово")
            .setContentText("Новая версия уже скачана. Нажмите и подтвердите установку в приложении.")
            .setPriority(if (update.mandatory) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(UPDATE_NOTIFICATION_ID, notification)
            app.store.put(KEY_NOTIFIED, update.versionCode.toString())
        } catch (_: SecurityException) {
            // Диалог при открытии приложения всё равно покажет обновление.
        }
    }

    private companion object {
        const val KEY_NOTIFIED = "update_notified"
        const val CHANNEL_UPDATES = "updates"
        const val CHANNEL_REQUIRED = "updates_required"
        const val UPDATE_NOTIFICATION_ID = 9001
    }
}

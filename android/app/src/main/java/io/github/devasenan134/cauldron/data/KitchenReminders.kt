package io.github.devasenan134.cauldron.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.devasenan134.cauldron.CauldronApp
import io.github.devasenan134.cauldron.MainActivity
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.TimeUnit

object KitchenReminders {
    private const val WORK = "kitchen-reminders"
    private const val PREFS = "kitchen-reminders"
    const val CHANNEL = "kitchen"

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
        val manager = WorkManager.getInstance(context)
        if (enabled) {
            val work = PeriodicWorkRequestBuilder<KitchenReminderWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, work)
        } else {
            manager.cancelUniqueWork(WORK)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    fun send(context: Context, key: String, text: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!enabled(context) || prefs.getBoolean(key, false) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Kitchen reminders", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Cauldron kitchen reminder").setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(intent).setAutoCancel(true).build()
        try {
            NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
            prefs.edit().putBoolean(key, true).apply()
        } catch (_: SecurityException) { /* Permission may have been removed. */ }
    }
}

class KitchenReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!KitchenReminders.enabled(applicationContext)) return Result.success()
        val app = applicationContext as CauldronApp
        val state = app.session.state.first { it !is Session.State.Loading }
        if (state !is Session.State.SignedIn) return Result.success()
        val day = LocalDate.now()
        val prefix = state.me.email + ":"
        return try {
            val stock = app.api.inventory()
            val plan = app.api.plan(day.toString(), 1)
            for (item in stock) {
                if (item.quantity <= item.reorderAt)
                    KitchenReminders.send(applicationContext, "${prefix}low-${item.id}-$day", "${item.name} is running low. Consider adding it to groceries.")
                if (item.stockedOn == day.toString())
                    KitchenReminders.send(applicationContext, "${prefix}stock-${item.id}-$day", "${item.name} was stocked today.")
                val expiry = item.expiresOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (expiry != null && !expiry.isAfter(day.plusDays(3)))
                    KitchenReminders.send(applicationContext, "${prefix}expiry-${item.id}-$expiry", "${item.name} has a recorded expiry of $expiry.")
            }
            for (entry in plan.days[day.toString()].orEmpty()) {
                if (entry.status == null && !entry.isPrep && entry.recipeId != null)
                    KitchenReminders.send(applicationContext, "${prefix}cook-${entry.id}-$day", "${entry.title} is on today's cooking plan.")
            }
            // Shared household changes can originate on another account or device.
            val home = runCatching { app.api.household().household }.getOrNull()
            if (home != null) {
                val prefs = applicationContext.getSharedPreferences("kitchen-reminders", Context.MODE_PRIVATE)
                val homeKey = "${prefix}household-${home.id}"
                val initialized = prefs.getBoolean(homeKey, false)
                val edit = prefs.edit()
                for (item in home.items) {
                    val itemKey = "$homeKey-item-${item.id}"
                    val previous = prefs.getInt(itemKey, 0)
                    if (initialized && previous != item.revision) {
                        when (item.kind) {
                            "grocery" -> KitchenReminders.send(applicationContext, "$itemKey-grocery-${item.revision}", "Shared grocery list updated: ${item.name}.")
                            "fridge" -> if (previous == 0) KitchenReminders.send(applicationContext, "$itemKey-stock-${item.revision}", "${item.name} was added to the shared fridge.")
                        }
                    }
                    val due = item.dueOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    if (item.kind == "fridge" && due != null && !due.isAfter(day.plusDays(3)))
                        KitchenReminders.send(applicationContext, "$itemKey-expiry-$due", "${item.name} has a recorded expiry of $due.")
                    if (item.kind == "meal" && !item.checked && due == day)
                        KitchenReminders.send(applicationContext, "$itemKey-cook-$day", "${item.name} is on today's shared cooking plan.")
                    edit.putInt(itemKey, item.revision)
                }
                edit.putBoolean(homeKey, true).apply()
            }
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }
}

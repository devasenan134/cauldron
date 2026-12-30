package io.github.devasenan134.cauldron.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.devasenan134.cauldron.CauldronApp
import kotlinx.coroutines.flow.first
import java.io.IOException

/** Sends changes made offline once there's a connection, also when the app has been closed since. */
class SendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as CauldronApp
        if (app.session.state.first { it !is Session.State.Loading } !is Session.State.SignedIn) return Result.success()
        return try {
            app.outbox.flush()
            if (app.grocery.pending.value > 0) app.grocery.sync()
            Result.success()
        } catch (_: IOException) { Result.retry() }
    }

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("send-changes", ExistingWorkPolicy.KEEP, work)
        }
    }
}

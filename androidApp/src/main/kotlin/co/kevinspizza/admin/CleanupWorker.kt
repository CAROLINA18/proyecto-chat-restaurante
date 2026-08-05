package co.kevinspizza.admin

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.time.Instant
import java.time.temporal.ChronoUnit

class CleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AdminDatabase.get(applicationContext).orders().deleteFinishedBefore(Instant.now().minus(30, ChronoUnit.DAYS).toString())
        return Result.success()
    }
}

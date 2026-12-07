package com.wabi25.rentease

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import javax.inject.Inject
import javax.inject.Singleton
import com.wabi25.rentease.core.domain.billing.GenerateDueChargeDraftsUseCase
import com.wabi25.rentease.core.domain.invoice.GenerateUpcomingInvoiceDraftsUseCase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

@HiltWorker
class ChargeDraftWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParameters: WorkerParameters,
    private val generateDueDrafts: GenerateDueChargeDraftsUseCase,
    private val generateUpcomingInvoiceDrafts: GenerateUpcomingInvoiceDraftsUseCase,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID_KEY)
            ?: return Result.failure()
        return try {
            generateDueDrafts(userId, INVOICE_LEAD_DAYS)
            generateUpcomingInvoiceDrafts(userId, INVOICE_LEAD_DAYS)
            Result.success()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(TAG, "Local charge draft generation failed.", exception)
            Result.retry()
        }
    }

    companion object {
        const val USER_ID_KEY = "user_id"
        private const val INVOICE_LEAD_DAYS = 7L
        private const val TAG = "ChargeDraftWorker"
    }
}

@Singleton
class ChargeDraftScheduler @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val workManager = WorkManager.getInstance(context)

    fun schedule(userId: String) {
        val input = workDataOf(ChargeDraftWorker.USER_ID_KEY to userId)
        val immediate = OneTimeWorkRequestBuilder<ChargeDraftWorker>()
            .setInputData(input)
            .build()
        val periodic = PeriodicWorkRequestBuilder<ChargeDraftWorker>(1, TimeUnit.DAYS)
            .setInputData(input)
            .build()
        workManager.enqueueUniqueWork(
            "charge-drafts-now-$userId",
            ExistingWorkPolicy.KEEP,
            immediate,
        )
        workManager.enqueueUniquePeriodicWork(
            "charge-drafts-daily-$userId",
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic,
        )
    }

    fun cancel(userId: String) {
        workManager.cancelUniqueWork("charge-drafts-now-$userId")
        workManager.cancelUniqueWork("charge-drafts-daily-$userId")
    }
}
